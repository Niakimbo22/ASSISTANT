package com.nico.assistant.tts.naturelle

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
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

/** Une des voix livrées avec Supertonic 3. */
enum class VoixSupertonic(val titre: String, val homme: Boolean) {
    M5("Homme · posé", true),
    M1("Homme · clair", true),
    M2("Homme · grave", true),
    M3("Homme · jeune", true),
    M4("Homme · doux", true),
    F1("Femme · claire", false),
    F2("Femme · douce", false),
    F3("Femme · posée", false),
    F4("Femme · vive", false),
    F5("Femme · chaude", false)
}

/**
 * Les fichiers de la voix naturelle (~400 Mo, une fois) : téléchargés par le gestionnaire
 * d'Android, en Wi-Fi par défaut, dans un dossier temporaire renommé quand tout est arrivé.
 */
object ModeleVoix {

    /** Version figée du dépôt : un changement de format côté Supertone ne casse pas l'app. */
    private const val BASE = "https://huggingface.co/Supertone/supertonic-3/resolve/3cadd1ee6394adea1bd021217a0e650ede09a323/"
    const val TAILLE_ANNONCEE = "400 Mo"

    private val FICHIERS = listOf(
        "onnx/duration_predictor.onnx", "onnx/text_encoder.onnx", "onnx/vector_estimator.onnx",
        "onnx/vocoder.onnx", "onnx/tts.json", "onnx/unicode_indexer.json"
    ) + VoixSupertonic.entries.map { "voice_styles/${it.name}.json" }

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

    private fun racine(context: Context): File =
        context.applicationContext.getExternalFilesDir(null) ?: context.applicationContext.filesDir

    fun dossier(context: Context): File = File(racine(context), "voix-supertonic-3")

    /** Les modèles ONNX, `tts.json` et l'index des caractères (sous-dossier `onnx/` du dépôt). */
    fun dossierModele(context: Context): File = File(dossier(context), "onnx")

    /** Le style d'une voix (`voice_styles/M5.json`). */
    fun fichierStyle(context: Context, voix: VoixSupertonic): File = File(dossier(context), "voice_styles/${voix.name}.json")

    /** Même volume que [dossier] : le renommage final est instantané. */
    private fun temporaire(context: Context): File = File(racine(context), "voix-telechargement")

    fun estPret(context: Context): Boolean = FICHIERS.all { File(dossier(context), it).let { f -> f.exists() && f.length() > 0 } }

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
            android.util.Log.e("NICO_VOIX", "Téléchargement de la voix impossible", e)
            annuler(app)
            _etat.value = Etat.Erreur("Téléchargement impossible. Vérifie la place libre, puis réessaie.")
        }
    }

    private fun lancer(app: Context, wifiSeulement: Boolean) {
        val gestionnaire = app.getSystemService(DownloadManager::class.java)
        val ids = mutableListOf<Long>()
        FICHIERS.forEach { chemin ->
            val cible = File(temporaire(app), chemin).apply { parentFile?.mkdirs() }
            ids += gestionnaire.enqueue(
                DownloadManager.Request(Uri.parse(BASE + chemin))
                    .setTitle("Voix de Talos")
                    .setDescription("Voix naturelle · $TAILLE_ANNONCEE")
                    .setNotificationVisibility(
                        if (chemin.endsWith("vector_estimator.onnx")) DownloadManager.Request.VISIBILITY_VISIBLE
                        else DownloadManager.Request.VISIBILITY_HIDDEN
                    )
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
        VoixNaturelle.liberer()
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
            _etat.value = Etat.Erreur("Le téléchargement de la voix a échoué, réessaie")
            return true
        }
        // Annulé depuis la notification : la ligne disparaît, elle ne passe jamais en échec.
        if (lignes < liste.size) {
            // Annulé depuis les réglages pendant la lecture : rien à signaler.
            if (ids(app).isEmpty()) return true
            annuler(app)
            _etat.value = Etat.Erreur("Le téléchargement de la voix a été interrompu, réessaie")
            return true
        }
        if (finis == liste.size) {
            prefs(app).edit().remove(K_IDS).apply()
            dossier(app).deleteRecursively()
            val ok = temporaire(app).renameTo(dossier(app))
            _etat.value = if (ok && estPret(app)) Etat.Pret else Etat.Erreur("Fichiers de voix incomplets, recommence")
            return true
        }
        _etat.value = Etat.EnCours(octets, total, enPause)
        return false
    }

    private fun ids(app: Context): List<Long> =
        prefs(app).getString(K_IDS, null).orEmpty().split(',').mapNotNull { it.toLongOrNull() }

    private fun prefs(app: Context) = app.getSharedPreferences("talos_voix", Context.MODE_PRIVATE)

    private const val K_IDS = "telechargements"
}
