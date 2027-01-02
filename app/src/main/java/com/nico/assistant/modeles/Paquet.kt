package com.nico.assistant.modeles

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * Un modèle en plusieurs fichiers, téléchargé une fois : par le gestionnaire d'Android, en Wi-Fi par
 * défaut, dans un dossier temporaire renommé quand tout est arrivé.
 *
 * @param base adresse d'une version figée : un changement chez l'éditeur ne casse pas l'appli
 * @param nom « de la voix » : pour dire ce qui a raté
 */
abstract class Paquet(
    private val dossierFinal: String,
    private val dossierTemporaire: String,
    private val base: String,
    private val fichiers: List<String>,
    /** Le plus gros : lui seul montre une notification. */
    private val principal: String,
    private val titre: String,
    private val description: String,
    private val nom: String,
    private val preferences: String,
    /** Tailles connues : un fichier tronqué ferait planter le moteur au chargement. */
    private val tailles: Map<String, Long> = emptyMap()
) {

    sealed interface Etat {
        data object Absent : Etat
        data class EnCours(val octets: Long, val total: Long, val enPause: Boolean) : Etat {
            val progression: Float get() = if (total > 0) (octets.toFloat() / total).coerceIn(0f, 1f) else 0f
        }
        data object Pret : Etat
        data class Erreur(val message: String) : Etat
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var suivi: Job? = null
    private val _etat = MutableStateFlow<Etat>(Etat.Absent)
    val etat: StateFlow<Etat> = _etat.asStateFlow()

    /** Le moteur qui se sert de ces fichiers doit les lâcher. */
    protected abstract fun liberer()

    private fun racine(context: Context): File =
        context.applicationContext.getExternalFilesDir(null) ?: context.applicationContext.filesDir

    fun dossier(context: Context): File = File(racine(context), dossierFinal)

    /** Même volume que [dossier] : le renommage final est instantané. */
    private fun temporaire(context: Context): File = File(racine(context), dossierTemporaire)

    fun estPret(context: Context): Boolean = complet(dossier(context))

    private fun complet(d: File): Boolean = fichiers.all { f -> File(d, f).let { it.exists() && it.length() > 0 && it.length() == (tailles[f] ?: it.length()) } }

    @Synchronized
    fun rafraichir(context: Context) {
        val app = context.applicationContext
        when {
            estPret(app) -> _etat.value = Etat.Pret
            ids(app).isNotEmpty() -> suivre(app)
            _etat.value !is Etat.Erreur -> _etat.value = Etat.Absent
        }
    }

    /** Sans effet si c'est déjà prêt ou en cours. */
    @Synchronized
    fun telecharger(context: Context, wifiSeulement: Boolean) {
        val app = context.applicationContext
        if (estPret(app) || ids(app).isNotEmpty()) return rafraichir(app)
        temporaire(app).deleteRecursively()
        try {
            lancer(app, wifiSeulement)
        } catch (e: Exception) {
            // Un refus d'Android (autorisation, stockage) ne doit jamais faire planter l'app.
            Log.e(TAG, "Téléchargement $nom impossible", e)
            annuler(app)
            _etat.value = Etat.Erreur("Téléchargement impossible. Vérifie la place libre, puis réessaie.")
        }
    }

    private fun lancer(app: Context, wifiSeulement: Boolean) {
        val gestionnaire = app.getSystemService(DownloadManager::class.java)
        val ids = mutableListOf<Long>()
        fichiers.forEach { chemin ->
            val cible = File(temporaire(app), chemin).apply { parentFile?.mkdirs() }
            ids += gestionnaire.enqueue(
                DownloadManager.Request(Uri.parse(base + chemin))
                    .setTitle(titre)
                    .setDescription(description)
                    .setNotificationVisibility(if (chemin == principal) DownloadManager.Request.VISIBILITY_VISIBLE else DownloadManager.Request.VISIBILITY_HIDDEN)
                    .setDestinationUri(Uri.fromFile(cible))
                    .setAllowedOverMetered(!wifiSeulement)
                    .setAllowedOverRoaming(false)
            )
            // Enregistré au fur et à mesure : en cas d'échec, annuler() retire ceux déjà lancés.
            prefs(app).edit().putString(K_IDS, ids.joinToString(",")).apply()
        }
        _etat.value = Etat.EnCours(0, 0, enPause = false)
        suivre(app)
    }

    fun annuler(context: Context) {
        val app = context.applicationContext
        val liste = ids(app)
        prefs(app).edit().remove(K_IDS).apply()
        if (liste.isNotEmpty()) app.getSystemService(DownloadManager::class.java).remove(*liste.toLongArray())
        suivi?.cancel()
        temporaire(app).deleteRecursively()
        _etat.value = Etat.Absent
    }

    fun supprimer(context: Context) {
        annuler(context)
        liberer()
        dossier(context).deleteRecursively()
        _etat.value = Etat.Absent
    }

    @Synchronized
    private fun suivre(app: Context) {
        if (suivi?.isActive == true) return
        suivi = scope.launch {
            while (isActive) {
                if (lire(app)) break
                delay(800)
            }
        }
    }

    /** @return vrai quand c'est fini, dans un sens ou dans l'autre. */
    private fun lire(app: Context): Boolean {
        val liste = ids(app)
        if (liste.isEmpty()) return true
        val gestionnaire = app.getSystemService(DownloadManager::class.java)
        var octets = 0L
        var total = 0L
        var finis = 0
        var enPause = false
        var echec = false
        var lignes = 0
        val curseur = gestionnaire.query(DownloadManager.Query().setFilterById(*liste.toLongArray())) ?: return false
        curseur.use { c ->
            while (c.moveToNext()) {
                lignes++
                val statut = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                octets += c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)).coerceAtLeast(0)
                total += c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)).coerceAtLeast(0)
                when (statut) {
                    DownloadManager.STATUS_SUCCESSFUL -> finis++
                    DownloadManager.STATUS_FAILED -> echec = true
                    DownloadManager.STATUS_PAUSED -> enPause = true
                }
            }
        }
        if (echec) {
            annuler(app)
            _etat.value = Etat.Erreur("Le téléchargement $nom a échoué, réessaie")
            return true
        }
        // Annulé depuis la notification : la ligne disparaît, elle ne passe jamais en échec.
        if (lignes < liste.size) {
            // Annulé depuis les réglages pendant la lecture : rien à signaler.
            if (ids(app).isEmpty()) return true
            annuler(app)
            _etat.value = Etat.Erreur("Le téléchargement $nom a été interrompu, réessaie")
            return true
        }
        if (finis == liste.size) {
            prefs(app).edit().remove(K_IDS).apply()
            dossier(app).deleteRecursively()
            val ok = temporaire(app).renameTo(dossier(app))
            _etat.value = if (ok && estPret(app)) Etat.Pret else Etat.Erreur("Fichiers $nom incomplets, recommence")
            return true
        }
        _etat.value = Etat.EnCours(octets, total, enPause)
        return false
    }

    private fun ids(app: Context): List<Long> =
        prefs(app).getString(K_IDS, null).orEmpty().split(',').mapNotNull { it.toLongOrNull() }

    private fun prefs(app: Context) = app.getSharedPreferences(preferences, Context.MODE_PRIVATE)

    private companion object {
        const val TAG = "NICO_MODELE"
        const val K_IDS = "telechargements"
    }
}
