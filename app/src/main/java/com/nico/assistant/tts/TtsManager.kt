package com.nico.assistant.tts

import android.content.Context
import android.speech.tts.TextToSpeech
import android.util.Log
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * Synthèse vocale (gratuite, moteur Android natif) en français.
 * Le moteur s'initialise de façon asynchrone ; on met en file d'attente les
 * messages émis avant la fin de l'initialisation.
 */
class TtsManager(context: Context) : TextToSpeech.OnInitListener {

    private val appContext = context.applicationContext
    private val tts = TextToSpeech(context.applicationContext, this)
    private var ready = false
    private val pending = mutableListOf<String>()

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val result = tts.setLanguage(Locale.FRANCE)
            if (result == TextToSpeech.LANG_MISSING_DATA ||
                result == TextToSpeech.LANG_NOT_SUPPORTED
            ) {
                Log.w(TAG, "Français indisponible pour la TTS, repli sur la locale par défaut")
                tts.language = Locale.getDefault()
            }
            ready = true
            applyVoice()
            // On vide la file des messages accumulés pendant l'init.
            pending.forEach { speakNow(it) }
            pending.clear()
        } else {
            Log.e(TAG, "Échec d'initialisation de la TTS (status=$status)")
        }
    }

    /** Prononce [text] ; si le moteur n'est pas prêt, le message est mis en file. */
    fun speak(text: String) {
        if (text.isBlank()) return
        if (ready) speakNow(text) else pending.add(text)
    }

    /** Vitesse et hauteur réglées pour Talos (Réglages › Intelligence › Voix). */
    fun applyVoice() {
        val reglages = com.nico.assistant.ia.ReglagesIa(appContext)
        tts.setSpeechRate(reglages.vitesseVoix)
        tts.setPitch(reglages.hauteurVoix)
    }

    private fun speakNow(text: String) {
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nico_${System.currentTimeMillis()}")
    }

    fun shutdown() {
        tts.stop()
        tts.shutdown()
    }

    /** Vrai tant qu'une phrase est en cours de lecture ou en attente d'initialisation. */
    val isSpeaking: Boolean
        get() = pending.isNotEmpty() || (ready && tts.isSpeaking)

    /**
     * Attend la fin de la phrase en cours (au plus [timeoutMs]) : avant de rouvrir le micro,
     * sinon l'assistant s'entend lui-même.
     */
    suspend fun awaitSilence(timeoutMs: Long = 8_000) {
        // Le moteur met un instant à commencer : on lui laisse le temps de démarrer.
        delay(250)
        val start = System.currentTimeMillis()
        while (isSpeaking && System.currentTimeMillis() - start < timeoutMs) delay(100)
    }

    companion object {
        private const val TAG = "NICO_TTS"

        @Volatile
        private var instance: TtsManager? = null

        /**
         * Moteur partagé par tout le processus (session d'écoute, service Talos) : l'initialiser
         * coûte une demi-seconde, inutile de le refaire à chaque phrase.
         */
        fun shared(context: Context): TtsManager =
            instance ?: synchronized(this) {
                instance ?: TtsManager(context.applicationContext).also { instance = it }
            }
    }
}
