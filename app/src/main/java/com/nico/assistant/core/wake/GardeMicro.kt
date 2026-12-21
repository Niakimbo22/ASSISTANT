package com.nico.assistant.core.wake

import android.content.Context
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper

/** Pourquoi Talos n'écoute plus son nom pour le moment. */
enum class RaisonPause(val texte: String) {
    APPEL("En pause pendant l'appel"),
    MICRO("En pause : une autre appli utilise le micro")
}

/**
 * Pendant un appel (téléphone, WhatsApp, Meet…) ou une dictée dans une autre appli, entendre
 * « Talos » ne veut pas dire qu'on lui parle. On met alors l'écoute en pause, sans rien demander,
 * et elle reprend toute seule quand le micro se libère.
 */
class GardeMicro(context: Context, private val surChangement: (RaisonPause?) -> Unit) {

    private val audio = context.getSystemService(AudioManager::class.java)
    private val fil = Handler(Looper.getMainLooper())

    /** Session audio de notre propre écoute, à ne pas compter comme « une autre appli ». */
    @Volatile
    var notreSession: Int = -1

    private var actuelle: RaisonPause? = null
    private var occupeDepuis = 0L

    private val rappel = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) = verifier()
    }

    private val tic = object : Runnable {
        override fun run() {
            verifier()
            fil.postDelayed(this, PERIODE_MS)
        }
    }

    fun demarrer() {
        runCatching { audio.registerAudioRecordingCallback(rappel, fil) }
        fil.post(tic)
    }

    fun arreter() {
        runCatching { audio.unregisterAudioRecordingCallback(rappel) }
        fil.removeCallbacks(tic)
    }

    private fun verifier() {
        val autres = runCatching { audio.activeRecordingConfigurations }.getOrDefault(emptyList())
            .map { Enregistrement(it.clientAudioSessionId, it.clientAudioSource, it.isClientSilenced) }
        val maintenant = System.currentTimeMillis()
        val brute = raison(audio.mode, autres, notreSession)
        // Un micro pris une fraction de seconde (une notification vocale) ne coupe rien.
        val raison = if (brute == RaisonPause.MICRO) {
            if (occupeDepuis == 0L) occupeDepuis = maintenant
            if (maintenant - occupeDepuis >= ATTENTE_MS) brute else actuelle.takeIf { it == RaisonPause.MICRO }
        } else {
            occupeDepuis = 0L
            brute
        }
        if (raison != actuelle) {
            actuelle = raison
            surChangement(raison)
        }
    }

    data class Enregistrement(val session: Int, val source: Int, val muet: Boolean)

    companion object {
        private const val PERIODE_MS = 2_000L
        private const val ATTENTE_MS = 1_000L

        /** Les sources d'une vraie prise de son par une appli (dictée, vocal, vidéo, appel). */
        private val SOURCES = setOf(
            MediaRecorder.AudioSource.DEFAULT, MediaRecorder.AudioSource.MIC, MediaRecorder.AudioSource.CAMCORDER,
            MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.UNPROCESSED, MediaRecorder.AudioSource.VOICE_PERFORMANCE
        )

        private val EN_APPEL = setOf(AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION, 4, 5, 6)

        /** Logique pure : le mode audio du téléphone et les prises de son en cours. */
        fun raison(mode: Int, enregistrements: List<Enregistrement>, notreSession: Int): RaisonPause? = when {
            mode in EN_APPEL -> RaisonPause.APPEL
            enregistrements.any { it.session != notreSession && it.source in SOURCES && !it.muet } -> RaisonPause.MICRO
            else -> null
        }
    }
}
