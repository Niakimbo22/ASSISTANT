package com.nico.assistant.ia.local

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
 * Le cerveau local : Gemma 4 E2B (Google, licence Apache 2.0), environ 2,5 Go, téléchargé une
 * seule fois par le gestionnaire de téléchargements d'Android (reprise après coupure, progression
 * dans la notification). Rien n'est envoyé : le modèle tourne ensuite hors ligne.
 */
object ModeleLocal {

    /**
     * Version figée du modèle : celle de mai 2026, lisible par LiteRT-LM 0.16. Les fichiers plus
     * récents du dépôt visent des versions de LiteRT-LM qui exigent Kotlin 2.4.
     */
    const val URL = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/" +
        "2e12bfd869b2962984f97a1f2a26807316d534cc/gemma-4-E2B-it.litertlm"
    const val NOM = "gemma-4-E2B-it.litertlm"
    const val TAILLE_ANNONCEE = "2,5 Go"

    /** En dessous, le fichier est forcément incomplet. */
    private const val TAILLE_MINIMUM = 1_500_000_000L

    sealed interface Etat {
        data object Absent : Etat
        data class EnCours(val octets: Long, val total: Long, val enPause: Boolean = false) : Etat {
            val progression: Float get() = if (total > 0) (octets.toFloat() / total).coerceIn(0f, 1f) else 0f
        }
        data class Pret(val taille: Long) : Etat
        data class Erreur(val message: String) : Etat
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var suivi: Job? = null
    private val _etat = MutableStateFlow<Etat>(Etat.Absent)
    val etat: StateFlow<Etat> = _etat.asStateFlow()

    fun fichier(context: Context): File = File(dossier(context), NOM)

    private fun partiel(context: Context): File = File(dossier(context), "$NOM.part")

    private fun dossier(context: Context): File =
        (context.getExternalFilesDir("modeles") ?: File(context.filesDir, "modeles")).apply { mkdirs() }

    fun estPret(context: Context): Boolean = fichier(context).let { it.exists() && it.length() >= TAILLE_MINIMUM }

    /** Relit l'état réel (à l'ouverture d'un écran) et reprend le suivi d'un téléchargement en cours. */
    @Synchronized
    fun rafraichir(context: Context) {
        val app = context.applicationContext
        val id = idEnCours(app)
        when {
            estPret(app) -> _etat.value = Etat.Pret(fichier(app).length())
            id != null -> suivre(app, id)
            _etat.value !is Etat.Erreur -> _etat.value = Etat.Absent
        }
    }

    @Synchronized
    fun telecharger(context: Context, wifiSeulement: Boolean) {
        val app = context.applicationContext
        if (estPret(app) || idEnCours(app) != null) return rafraichir(app)
        partiel(app).delete()
        val requete = DownloadManager.Request(Uri.parse(URL))
            .setTitle("Cerveau de Talos")
            .setDescription("IA hors ligne · $TAILLE_ANNONCEE")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationUri(Uri.fromFile(partiel(app)))
            .setAllowedOverMetered(!wifiSeulement)
            .setAllowedOverRoaming(false)
        val id = try {
            gestionnaire(app).enqueue(requete)
        } catch (e: Exception) {
            Log.e(TAG, "Téléchargement impossible", e)
            _etat.value = Etat.Erreur("Téléchargement impossible. Vérifie la place libre, puis réessaie.")
            return
        }
        prefs(app).edit().putLong(K_ID, id).apply()
        _etat.value = Etat.EnCours(0, 0)
        suivre(app, id)
    }

    fun annuler(context: Context) {
        val app = context.applicationContext
        val id = idEnCours(app)
        oublierId(app)
        id?.let { gestionnaire(app).remove(it) }
        suivi?.cancel()
        partiel(app).delete()
        _etat.value = Etat.Absent
    }

    fun supprimer(context: Context) {
        annuler(context)
        MoteurLocal.liberer()
        fichier(context.applicationContext).delete()
        _etat.value = Etat.Absent
    }

    @Synchronized
    private fun suivre(app: Context, id: Long) {
        if (suivi?.isActive == true) return
        suivi = scope.launch {
            while (isActive) {
                val fini = lireAvancement(app, id)
                if (fini) break
                delay(800)
            }
        }
    }

    /** @return vrai quand le téléchargement est terminé (réussi ou non). */
    private fun lireAvancement(app: Context, id: Long): Boolean {
        val curseur = gestionnaire(app).query(DownloadManager.Query().setFilterById(id))
        curseur.use { c ->
            if (c == null || !c.moveToFirst()) {
                if (idEnCours(app) != id) return true
                oublierId(app)
                _etat.value = if (estPret(app)) Etat.Pret(fichier(app).length()) else Etat.Erreur("Téléchargement interrompu")
                return true
            }
            val statut = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val octets = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            when (statut) {
                DownloadManager.STATUS_SUCCESSFUL -> {
                    oublierId(app)
                    val ok = partiel(app).length() >= TAILLE_MINIMUM && partiel(app).renameTo(fichier(app))
                    _etat.value = if (ok) Etat.Pret(fichier(app).length()) else Etat.Erreur("Fichier incomplet, recommence")
                    if (!ok) partiel(app).delete()
                    return true
                }
                DownloadManager.STATUS_FAILED -> {
                    val raison = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                    Log.w(TAG, "Échec du téléchargement ($raison)")
                    gestionnaire(app).remove(id)
                    oublierId(app)
                    _etat.value = Etat.Erreur(
                        if (raison == DownloadManager.ERROR_INSUFFICIENT_SPACE) "Pas assez de place sur le téléphone"
                        else "Le téléchargement a échoué, réessaie"
                    )
                    return true
                }
                DownloadManager.STATUS_PAUSED -> _etat.value = Etat.EnCours(octets, total, enPause = true)
                else -> _etat.value = Etat.EnCours(octets, total)
            }
        }
        return false
    }

    private fun idEnCours(app: Context): Long? = prefs(app).getLong(K_ID, -1L).takeIf { it >= 0 }

    private fun oublierId(app: Context) = prefs(app).edit().remove(K_ID).apply()

    private fun gestionnaire(app: Context) = app.getSystemService(DownloadManager::class.java)

    private fun prefs(app: Context) = app.getSharedPreferences("talos_modele", Context.MODE_PRIVATE)

    private const val K_ID = "telechargement"
    private const val TAG = "NICO_IA"
}
