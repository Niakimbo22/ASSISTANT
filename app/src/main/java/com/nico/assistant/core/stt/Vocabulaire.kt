package com.nico.assistant.core.stt

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import android.speech.SpeechRecognizer
import com.nico.assistant.core.ecoute.Carnet
import com.nico.assistant.core.ecoute.Ecoutes
import com.nico.assistant.core.ecoute.MotAttendu
import com.nico.assistant.core.moteur.RepertoireAndroid
import com.nico.assistant.core.noms.MesMots
import com.nico.assistant.core.noms.MotAppris
import com.nico.assistant.core.noms.NomsConnus
import com.nico.assistant.core.noms.Reentendus
import com.nico.assistant.ia.MemoireTalos
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.ia.Souvenir
import com.nico.assistant.ncos.AppNcos
import com.nico.assistant.prefs.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Les mots propres à l'utilisateur (son prénom, ses contacts, ses applis), soufflés au moteur
 * vocal : entre « Clément » et « Clermont », il préférera celui qui existe ici.
 */
object Vocabulaire {

    private const val FRAICHEUR_MS = 10 * 60_000L
    private const val COUPURE_MS = 3 * 60_000L
    private const val MAX_CONTACTS = 150
    private const val MAX_APPLIS = 80

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val enCours = AtomicBoolean(false)

    private data class Mots(val siens: List<String>, val applis: List<String>, val contacts: List<String>, val contactsSurPlace: Boolean, val luA: Long)

    @Volatile
    private var noms: Triple<Mots?, Pair<List<MotAppris>, List<Souvenir>>, NomsConnus>? = null

    @Volatile
    private var mots: Mots? = null

    /** Relit en arrière-plan si besoin : l'écoute n'attend jamais après. */
    fun rafraichir(context: Context) {
        val app = context.applicationContext
        val dernier = mots
        if (dernier != null && SystemClock.elapsedRealtime() - dernier.luA < FRAICHEUR_MS) return
        if (!enCours.compareAndSet(false, true)) return
        scope.launch {
            try {
                val repertoire = RepertoireAndroid(app)
                val reglages = ReglagesIa(app)
                mots = Mots(
                    siens = listOf("Talos", "Doom", "Avengers", reglages.prenom, reglages.appellation) + AppNcos.entries.map { it.titre },
                    applis = runCatching { repertoire.applis().map { it.label } }.getOrDefault(emptyList()),
                    contacts = runCatching { repertoire.contacts()?.map { it.nom } }.getOrNull().orEmpty().let { Carnet.trier(app, it) },
                    // Sinon ils partiraient avec le son.
                    contactsSurPlace = androidSurPlace(app),
                    luA = SystemClock.elapsedRealtime()
                )
            } finally {
                enCours.set(false)
            }
        }
    }

    /** Le moteur vocal d'Android sait écouter sans Internet, sur ce téléphone. */
    fun androidSurPlace(context: Context): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)

    /** @param enLigne la demande peut quitter le téléphone : les contacts n'y vont pas */
    fun pour(context: Context, enLigne: Boolean): ArrayList<String> {
        // Les mots qu'il a lui-même appris à Talos, et les noms de ses souvenirs, servent partout.
        val a = MesMots.de(context).mots.value.map { it.ecrit } + Reentendus.de(context).mots() + MemoireTalos.de(context).souvenirs.value.flatMap { NomsConnus.nomsPropres(it.texte) }
        val m = mots ?: return ArrayList(a.distinct())
        return choisir(a + m.siens, m.applis, m.contacts, enLigne || !m.contactsSurPlace)
    }

    /** Les noms de son carnet, les plus appelés d'abord. Vide tant qu'il n'a pas été lu. */
    fun contacts(): List<String> = mots?.contacts.orEmpty()

    /**
     * Ce qu'on souffle à Google quand il écoute (choix de Nico, 02/01/2027 : les noms de ses contacts,
     * jamais un numéro). Une liste trop longue l'embrouille : les prénoms courants, qu'il écrit déjà
     * bien, laissent la place aux autres.
     */
    fun pourGoogle(context: Context): List<String> = soufflees(context).google

    /** Pour l'oreille du téléphone : tout son carnet, rien ne sort d'ici. */
    fun pourTelephone(context: Context): List<MotAttendu> = soufflees(context).telephone

    private class Soufflees(val cle: Any, val google: List<String>, val telephone: List<MotAttendu>)

    @Volatile
    private var soufflees: Soufflees? = null

    /** Les mêmes listes d'une phrase à l'autre, tant que rien n'a changé. */
    private fun soufflees(context: Context): Soufflees {
        val cle = Triple(mots, Ecoutes.appris(context), MemoireTalos.de(context).souvenirs.value)
        soufflees?.takeIf { it.cle == cle }?.let { return it }
        val siens = cle.second + cle.third.flatMap { NomsConnus.nomsPropres(it.texte) } + mots?.siens.orEmpty()
        val applis = mots?.applis.orEmpty()
        return Soufflees(cle, Carnet.pourGoogle(siens, contacts(), applis), Carnet.pourTelephone(siens, contacts(), applis)).also { soufflees = it }
    }

    /** De quoi retrouver un nom écorché, tout se passe sur le téléphone. */
    fun noms(context: Context): NomsConnus {
        val appris = MesMots.de(context).mots.value
        val souvenirs = MemoireTalos.de(context).souvenirs.value
        val m = mots
        noms?.takeIf { it.first === m && it.second.first === appris && it.second.second === souvenirs }?.let { return it.third }
        return NomsConnus(appris, m?.contacts.orEmpty() + souvenirs.flatMap { NomsConnus.nomsPropres(it.texte) })
            .also { noms = Triple(m, appris to souvenirs, it) }
    }

    internal fun choisir(siens: List<String>, applis: List<String>, contacts: List<String>, enLigne: Boolean): ArrayList<String> =
        ArrayList((siens + (if (enLigne) emptyList() else contacts.take(MAX_CONTACTS)) + applis.take(MAX_APPLIS)).map { it.trim() }.filter { it.length > 1 }.distinct())

    @Volatile
    private var coupureJusqua = 0L

    /** Internet a lâché pendant une écoute : on reste sur le téléphone quelques minutes. */
    fun internetALache() {
        coupureJusqua = SystemClock.elapsedRealtime() + COUPURE_MS
    }

    /** Le téléphone est passé à un autre réseau : celui qui avait lâché ne compte plus. */
    fun internetAChange() {
        coupureJusqua = 0L
    }

    /** Écoute précise voulue, et Internet vraiment là : sinon le moteur échouerait au lieu d'écouter. */
    fun enLigne(context: Context): Boolean = Prefs(context).ecoutePrecise && ligneSure(context)

    /** Internet est là, et n'a pas lâché pendant une écoute récente. */
    fun ligneSure(context: Context): Boolean = SystemClock.elapsedRealtime() >= coupureJusqua && internet(context)

    fun internet(context: Context): Boolean = runCatching {
        val reseau = context.getSystemService(ConnectivityManager::class.java)
        reseau.getNetworkCapabilities(reseau.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }.getOrDefault(false)
}
