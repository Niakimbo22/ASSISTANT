package com.nico.assistant.core.ecoute

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * L'oreille du téléphone : écrit une phrase sans Internet. Elle se charge pendant qu'il parle, et rend
 * sa mémoire (environ 700 Mo) après quelques minutes sans servir.
 */
object OreilleTelephone {

    private const val TAG = "NICO_OREILLE"
    private const val GARDE_MS = 6 * 60_000L

    /** En dessous, la charger fermerait d'autres applis : seulement si c'est la seule oreille possible. */
    private const val MEMOIRE_CONFORT = 2_200_000_000L

    /** Un téléphone vendu avec 6 Go en annonce un peu moins. */
    private const val MEMOIRE_TOTALE = 5_000_000_000L
    private const val K_CHARGE = "chargement_en_cours"
    private const val K_PANNES = "pannes"
    private const val PANNES_MAX = 2

    /** Plus de six dixièmes de seconde de calcul par seconde de son : deux à trois secondes pour une phrase. */
    private const val TROP_LENTE = 0.6f
    private const val POIDS_NOUVEAU = 0.4f

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val verrou = Mutex()
    private var moteur: Parakeet? = null
    private var liberation: Job? = null

    /** Les mots à lui souffler, découpés une fois pour toutes tant qu'ils ne changent pas. */
    private var noms: Pair<List<MotAttendu>, NomsAttendus>? = null

    /** Le calcul qu'il lui faut pour une seconde de son. Suivi de phrase en phrase : un téléphone chaud ralentit. */
    @Volatile
    private var allure = 0f
    private var phrases = 0

    val chargee: Boolean get() = moteur != null

    /** En millisecondes, le temps qu'elle mettra à peu près à écrire ce son ; 0 tant qu'on ne sait pas. */
    fun cout(echantillons: Int): Long = (allure * echantillons / 16).toLong()

    /** Il attendrait ses réponses : sans Internet, le moteur vocal d'Android fera mieux, s'il y est. */
    val tropLente: Boolean get() = phrases > 0 && allure > TROP_LENTE

    /** Assez de mémoire en tout pour la charger un jour : en dessous, Android fermerait Talos à chaque phrase. */
    fun supportee(context: Context): Boolean = (memoire(context)?.totalMem ?: 0L) >= MEMOIRE_TOTALE

    /** Téléchargée, et pas mise de côté après un plantage. */
    fun estPrete(context: Context): Boolean = ModeleOreille.estPret(context) && prefs(context).getInt(K_PANNES, 0) < PANNES_MAX

    /** Assez de mémoire pour la garder à côté de l'écoute en ligne. */
    fun aLaise(context: Context): Boolean = chargee || memoire(context)?.let { !it.lowMemory && it.availMem > MEMOIRE_CONFORT } == true

    private fun memoire(context: Context): ActivityManager.MemoryInfo? = runCatching {
        ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
    }.getOrNull()

    /** @return faux si elle n'a pas pu se charger */
    suspend fun prechauffer(context: Context): Boolean = verrou.withLock { charger(context) != null }

    /** @return ce qui a été dit, puis les autres lectures ; `null` si l'oreille est en panne, vide si personne n'a parlé */
    suspend fun ecrire(context: Context, son: ShortArray, mots: List<MotAttendu> = emptyList()): List<String>? = verrou.withLock {
        val m = charger(context) ?: return null
        val debut = SystemClock.elapsedRealtime()
        // Un calcul commencé ne s'arrête pas en route : le moteur ne doit pas être rendu pendant ce temps.
        withContext(NonCancellable + Dispatchers.Default) {
            try {
                m.ecrire(son, attendus(m, mots)).also {
                    val ms = SystemClock.elapsedRealtime() - debut
                    mesurer(son.size, ms)
                    phrases++
                    Log.i(TAG, "${son.size / 16_000f} s écrites en $ms ms : ${it.firstOrNull().orEmpty()}")
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Écoute impossible", e)
                null
            }
        }
    }

    private fun mesurer(echantillons: Int, ms: Long) {
        if (echantillons < 8_000) return
        val mesure = ms * 16f / echantillons
        allure = if (allure == 0f) mesure else allure + (mesure - allure) * POIDS_NOUVEAU
    }

    private fun attendus(m: Parakeet, mots: List<MotAttendu>): NomsAttendus = noms?.takeIf { it.first == mots }?.second
        ?: NomsAttendus.de(mots, m.morceaux).also { noms = mots to it }

    private suspend fun charger(context: Context): Parakeet? {
        garder()
        moteur?.let { return it }
        val app = context.applicationContext
        if (!estPrete(app)) return null
        val sp = prefs(app)
        // Encore là au prochain lancement : l'appli est morte en la chargeant.
        sp.edit().putBoolean(K_CHARGE, true).commit()
        return withContext(NonCancellable + Dispatchers.IO) {
            val debut = SystemClock.elapsedRealtime()
            try {
                Parakeet(ModeleOreille.dossier(app)).also {
                    // Une seconde de silence pour se chauffer : le premier calcul est le plus lent, et il dit son allure.
                    val t = SystemClock.elapsedRealtime()
                    val seconde = ShortArray(16_000)
                    it.ecrire(seconde)
                    allure = 0f
                    mesurer(seconde.size, SystemClock.elapsedRealtime() - t)
                    moteur = it
                    noms = null
                    sp.edit().remove(K_PANNES).apply()
                    Log.i(TAG, "Chargée en ${SystemClock.elapsedRealtime() - debut} ms, ${cout(16_000)} ms par seconde de son")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "Chargement impossible", e)
                sp.edit().putInt(K_PANNES, sp.getInt(K_PANNES, 0) + 1).apply()
                null
            } finally {
                sp.edit().remove(K_CHARGE).commit()
            }
        }
    }

    /** À l'ouverture du processus : la dernière fois, l'appli est-elle morte en la chargeant ? */
    fun verifierApresPlantage(context: Context) {
        val sp = prefs(context)
        if (!sp.getBoolean(K_CHARGE, false)) return
        Log.w(TAG, "L'appli s'est arrêtée pendant le chargement")
        sp.edit().remove(K_CHARGE).putInt(K_PANNES, sp.getInt(K_PANNES, 0) + 1).commit()
    }

    /** Nouvelle chance, demandée dans les réglages. */
    fun reessayer(context: Context) = prefs(context).edit().remove(K_PANNES).apply()

    fun enPanne(context: Context): Boolean = prefs(context).getInt(K_PANNES, 0) >= PANNES_MAX

    @Synchronized
    private fun garder() {
        liberation?.cancel()
        liberation = scope.launch {
            delay(GARDE_MS)
            liberer()
        }
    }

    fun liberer() {
        scope.launch {
            verrou.withLock {
                moteur?.close()
                moteur = null
                noms = null
            }
        }
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("talos_oreille", Context.MODE_PRIVATE)
}
