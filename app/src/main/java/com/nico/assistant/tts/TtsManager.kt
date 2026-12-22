package com.nico.assistant.tts

import android.content.Context
import android.speech.tts.TextToSpeech
import android.util.Log
import com.nico.assistant.core.pipeline.Chrono
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.tts.naturelle.VoixNaturelle
import com.nico.assistant.tts.naturelle.VoixSupertonic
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
            pending.forEach { speakNow(it, TextToSpeech.QUEUE_ADD) }
            pending.clear()
        } else {
            Log.e(TAG, "Échec d'initialisation de la TTS (status=$status)")
        }
    }

    /**
     * Prononce [texte] avec la voix naturelle si elle est téléchargée et choisie, sinon avec la
     * synthèse d'Android (mise en file si le moteur n'est pas encore prêt).
     */
    fun speak(texte: String) {
        if (texte.isBlank()) return
        val text = prononcer(texte)
        val naturelle = voixNaturelle()
        if (naturelle != null) {
            if (ready) tts.stop()
            VoixNaturelle.dire(appContext, text, naturelle, ReglagesIa(appContext).vitesseVoix, ::addSystem)
        } else {
            speakSystem(text)
        }
    }

    /** Ajoute une phrase à la suite de ce qui se dit déjà ; terminer par [finir]. */
    fun ajouter(texte: String) {
        if (texte.isBlank()) return
        val text = prononcer(texte)
        val naturelle = voixNaturelle()
        if (naturelle != null) {
            VoixNaturelle.ajouter(appContext, text, naturelle, ReglagesIa(appContext).vitesseVoix, ::addSystem)
        } else {
            addSystem(text)
        }
    }

    fun finir() = VoixNaturelle.finir()

    private fun prononcer(texte: String): String =
        ReglagesIa(appContext).let { Prononciation.appliquer(texte, it.appellation, it.prononciation) }

    private fun addSystem(text: String) {
        if (ready) speakNow(text, TextToSpeech.QUEUE_ADD) else pending.add(text)
    }

    /** La synthèse d'Android, toujours disponible : voix de secours. */
    fun speakSystem(text: String) {
        if (text.isBlank()) return
        VoixNaturelle.arreter()
        if (ready) speakNow(text) else pending.add(text)
    }

    /** La voix naturelle à utiliser, ou `null` pour la synthèse d'Android. */
    private fun voixNaturelle(): VoixSupertonic? {
        val choix = ReglagesIa(appContext).voix
        if (choix == ReglagesIa.VOIX_SYSTEME || !VoixNaturelle.estDisponible(appContext)) return null
        return runCatching { VoixSupertonic.valueOf(choix) }.getOrDefault(VoixSupertonic.M5)
    }

    /** Charge la voix naturelle pendant que l'utilisateur parle : la réponse part plus vite. */
    fun warmUp() {
        voixNaturelle()?.let { VoixNaturelle.prechauffer(appContext, it) }
    }

    fun stop() {
        VoixNaturelle.arreter()
        pending.clear()
        if (ready) tts.stop()
    }

    /** Baisse la voix le temps de savoir qui parle. La synthèse d'Android ne sait pas le faire en cours de phrase. */
    fun baisser(oui: Boolean) = VoixNaturelle.baisser(oui)

    /** Vitesse et hauteur réglées pour Talos (Réglages › Intelligence › Voix). */
    fun applyVoice() {
        val reglages = ReglagesIa(appContext)
        tts.setSpeechRate(reglages.vitesseVoix)
        tts.setPitch(reglages.hauteurVoix)
    }

    private fun speakNow(text: String, mode: Int = TextToSpeech.QUEUE_FLUSH) {
        Chrono.premierSon()
        tts.speak(text, mode, null, "nico_${System.currentTimeMillis()}")
    }

    fun shutdown() {
        tts.stop()
        tts.shutdown()
    }

    /** Vrai tant qu'une phrase est en cours de lecture ou en attente d'initialisation. */
    val isSpeaking: Boolean
        get() = VoixNaturelle.parle || pending.isNotEmpty() || (ready && tts.isSpeaking)

    /**
     * Attend la fin de la phrase en cours (au plus [timeoutMs]) : avant de rouvrir le micro,
     * sinon l'assistant s'entend lui-même.
     */
    suspend fun awaitSilence(timeoutMs: Long = 20_000) {
        // La synthèse d'Android met un instant à commencer ; la voix naturelle s'annonce tout de suite.
        if (!VoixNaturelle.parle) delay(250)
        val start = System.currentTimeMillis()
        while (isSpeaking && System.currentTimeMillis() - start < timeoutMs) delay(40)
    }

    /**
     * Volume que joue le haut-parleur en ce moment (0..1). La synthèse d'Android ne le dit pas :
     * on la suppose alors constante.
     */
    fun volumeJoue(): Float = when {
        VoixNaturelle.parle -> VoixNaturelle.volumeJoue()
        isSpeaking -> 0.1f
        else -> 0f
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
