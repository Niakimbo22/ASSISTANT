package com.nico.assistant.core.wake

import android.content.Context
import android.net.Uri
import android.util.Log
import ai.picovoice.porcupine.Porcupine
import ai.picovoice.porcupine.PorcupineActivationException
import ai.picovoice.porcupine.PorcupineActivationLimitException
import ai.picovoice.porcupine.PorcupineActivationRefusedException
import ai.picovoice.porcupine.PorcupineActivationThrottledException
import ai.picovoice.porcupine.PorcupineException
import ai.picovoice.porcupine.PorcupineInvalidArgumentException
import ai.picovoice.porcupine.PorcupineKeyException
import ai.picovoice.porcupine.PorcupineManager
import com.nico.assistant.prefs.Prefs
import java.io.File

/** Ce qui empêche la détection de tourner, dit simplement. */
sealed interface WakeProblem {
    val message: String

    data object MissingKey : WakeProblem {
        override val message = "Ajoute ta clé Picovoice pour activer l'écoute."
    }

    data object InvalidKey : WakeProblem {
        override val message = "Ta clé Picovoice est refusée. Vérifie-la sur console.picovoice.ai."
    }

    data object LimitReached : WakeProblem {
        override val message = "Ta clé Picovoice a atteint sa limite d'appareils ou d'usage."
    }

    data object Offline : WakeProblem {
        override val message = "Picovoice doit vérifier ta clé une première fois : connecte-toi à Internet."
    }

    data object BadKeywordFile : WakeProblem {
        override val message = "Le fichier du mot d'activation est illisible. Régénère-le pour Android, en français."
    }

    data object MicUnavailable : WakeProblem {
        override val message = "Le micro est indisponible (autorisation refusée, ou une autre appli l'utilise)."
    }

    data class Other(override val message: String) : WakeProblem
}

/**
 * Détection du mot d'activation par Porcupine (Picovoice), 100 % sur le téléphone : l'audio
 * ne quitte jamais l'appareil, seule la clé est vérifiée en ligne de temps en temps.
 *
 * Deux sources de mot :
 * - un fichier `.ppn` importé (« Talos », créé sur console.picovoice.ai, plateforme Android,
 *   langue française) : il faut alors le modèle de langue française, embarqué dans les
 *   assets ;
 * - à défaut, le mot intégré « Jarvis », en anglais.
 */
class WakeEngine(private val context: Context) {

    @Volatile
    private var manager: PorcupineManager? = null

    val isRunning: Boolean get() = manager != null

    /**
     * Démarre la détection (appel bloquant : la clé peut être vérifiée en ligne, à faire hors du
     * fil principal). [onWake] est appelé sur le thread audio : à rebasculer soi-même.
     * Renvoie le problème rencontré, ou `null` si tout tourne.
     */
    @Synchronized
    fun start(onWake: () -> Unit, onError: (WakeProblem) -> Unit): WakeProblem? {
        stop()
        val prefs = Prefs(context)
        val key = prefs.picovoiceKey
        if (key.isBlank()) return WakeProblem.MissingKey

        val keywordFile = customKeywordFile(context).takeIf { it.exists() && prefs.customWakeWord.isNotBlank() }
        val sensitivity = prefs.wakeSensitivity
        val errorCallback = { error: PorcupineException ->
            Log.w(TAG, "Erreur pendant la détection", error)
            onError(problemOf(error))
        }

        // Le fichier importé porte sa langue ; on essaie le français, puis l'anglais.
        val attempts: List<PorcupineManager.Builder.() -> Unit> = if (keywordFile != null) {
            listOf(
                { setKeywordPath(keywordFile.absolutePath); setModelPath(frenchModel(context).absolutePath) },
                { setKeywordPath(keywordFile.absolutePath) }
            )
        } else {
            listOf({ setKeyword(Porcupine.BuiltInKeyword.JARVIS) })
        }

        var lastProblem: WakeProblem = WakeProblem.Other("Détection impossible")
        for (configure in attempts) {
            try {
                val built = PorcupineManager.Builder()
                    .setAccessKey(key)
                    .setSensitivity(sensitivity)
                    .setErrorCallback(errorCallback)
                    .apply(configure)
                    .build(context) { onWake() }
                built.start()
                manager = built
                Log.i(TAG, "Détection active (${if (keywordFile != null) "mot importé" else "Jarvis"}, sensibilité $sensitivity)")
                return null
            } catch (error: PorcupineInvalidArgumentException) {
                // Langue du fichier ≠ langue du modèle : on passe à la tentative suivante.
                Log.i(TAG, "Combinaison mot/modèle refusée : ${error.message}")
                lastProblem = if (keywordFile != null) WakeProblem.BadKeywordFile else problemOf(error)
            } catch (error: PorcupineException) {
                Log.w(TAG, "Démarrage impossible", error)
                return problemOf(error)
            } catch (error: SecurityException) {
                return WakeProblem.MicUnavailable
            }
        }
        return lastProblem
    }

    @Synchronized
    fun stop() {
        val current = manager ?: return
        manager = null
        runCatching { current.stop() }
        runCatching { current.delete() }
    }

    private fun problemOf(error: PorcupineException): WakeProblem = when (error) {
        is PorcupineActivationLimitException -> WakeProblem.LimitReached
        is PorcupineActivationRefusedException, is PorcupineKeyException -> WakeProblem.InvalidKey
        is PorcupineActivationThrottledException -> WakeProblem.LimitReached
        is PorcupineActivationException -> WakeProblem.Offline
        is PorcupineInvalidArgumentException ->
            if ((error.message ?: "").contains("access", ignoreCase = true)) WakeProblem.InvalidKey
            else WakeProblem.BadKeywordFile
        else -> {
            val message = error.message.orEmpty()
            if (message.contains("audio", ignoreCase = true) || message.contains("record", ignoreCase = true)) {
                WakeProblem.MicUnavailable
            } else {
                WakeProblem.Other(message.ifBlank { "Détection impossible" })
            }
        }
    }

    companion object {
        private const val TAG = "NICO_WAKE"
        private const val FRENCH_MODEL_ASSET = "porcupine_params_fr.pv"

        /** Le fichier `.ppn` importé par l'utilisateur. */
        fun customKeywordFile(context: Context): File = File(context.filesDir, "wake/mot.ppn")

        /**
         * Copie un `.ppn` choisi dans les fichiers du téléphone. Renvoie `false` si ce n'est
         * visiblement pas un mot d'activation (vide, ou bien trop gros).
         */
        fun importKeyword(context: Context, uri: Uri): Boolean {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return false
            if (bytes.size < 512 || bytes.size > 512 * 1024) return false
            val target = customKeywordFile(context)
            target.parentFile?.mkdirs()
            target.writeBytes(bytes)
            return true
        }

        fun removeKeyword(context: Context) {
            customKeywordFile(context).delete()
        }

        /** Nom proposé à partir du nom de fichier (« Talos_fr_android_v4_0_0.ppn » → « Talos »). */
        fun suggestedName(fileName: String?): String {
            val base = fileName.orEmpty().substringAfterLast('/').substringBefore('.')
            val word = base.substringBefore("_fr_").substringBefore("_en_").substringBefore("_android")
            return word.replace('_', ' ').replace('-', ' ').trim()
                .replaceFirstChar { it.uppercase() }
                .ifBlank { "Talos" }
        }

        /** Le modèle de langue française, extrait des assets une fois pour toutes. */
        private fun frenchModel(context: Context): File {
            val target = File(context.filesDir, "wake/$FRENCH_MODEL_ASSET")
            if (!target.exists()) {
                target.parentFile?.mkdirs()
                context.assets.open(FRENCH_MODEL_ASSET).use { input ->
                    target.outputStream().use { input.copyTo(it) }
                }
            }
            return target
        }
    }
}
