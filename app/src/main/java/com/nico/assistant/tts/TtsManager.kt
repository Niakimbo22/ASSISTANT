package com.nico.assistant.tts

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.nico.assistant.core.ecoute.ModeleOreille
import com.nico.assistant.core.pipeline.Chrono
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.ia.local.ModeleLocal
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.tts.naturelle.ClipsAttente
import com.nico.assistant.tts.naturelle.Meuble
import com.nico.assistant.tts.naturelle.ModeleVoix
import com.nico.assistant.tts.naturelle.TexteSupertonic
import com.nico.assistant.tts.naturelle.VoixNaturelle
import com.nico.assistant.tts.naturelle.VoixSupertonic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Synthèse vocale (gratuite, moteur Android natif) en français.
 * Le moteur s'initialise de façon asynchrone ; on met en file d'attente les
 * messages émis avant la fin de l'initialisation.
 */
class TtsManager(context: Context) : TextToSpeech.OnInitListener, Meuble {

    private val appContext = context.applicationContext
    // Avant [tts] : Android peut appeler onInit depuis le constructeur même.
    private var ready = false
    private var enEchec = false
    private val pending = mutableListOf<String>()

    /** Phrases confiées à Android et pas encore finies : le focus audio les attend. */
    private val enVol = linkedMapOf<String, String>()

    /** Vrai entre la première phrase ajoutée et [finir] : la suivante peut encore arriver. */
    private var ouvert = false

    private val tts = TextToSpeech(context.applicationContext, this)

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
            enEchec = false
            tts.setOnUtteranceProgressListener(suivi)
            applyVoice()
            // On vide la file des messages accumulés pendant l'init.
            pending.forEach { speakNow(it, TextToSpeech.QUEUE_ADD) }
            pending.clear()
        } else {
            Log.e(TAG, "Échec d'initialisation de la TTS (status=$status)")
            // Sans moteur, rien ne sera jamais dit : le micro n'a pas à attendre.
            enEchec = true
            pending.clear()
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
            taireAndroid()
            VoixNaturelle.dire(appContext, text, naturelle, ReglagesIa(appContext).vitesseVoix, ::addSystem)
        } else {
            speakSystem(text)
        }
    }

    /** Ajoute une phrase à la suite de ce qui se dit déjà ; terminer par [finir]. */
    fun ajouter(texte: String) = ajouter(ligne(texte), groupee = true)

    private fun ajouter(texte: String, groupee: Boolean) {
        if (texte.isBlank()) return
        dire(prononcer(texte), groupee)
    }

    private fun dire(text: String, groupee: Boolean) {
        val naturelle = voixNaturelle()
        if (naturelle != null) {
            VoixNaturelle.ajouter(appContext, text, naturelle, ReglagesIa(appContext).vitesseVoix, groupee, ::addSystem)
        } else {
            synchronized(enVol) { ouvert = true }
            addSystem(text)
        }
    }

    /**
     * Lit [lignes] d'une traite, avec la même voix que les réponses. Une seule prise de parole : dites
     * une par une, chaque ligne repartait dans la qualité rapide du premier mot, avec un blanc avant.
     * Rend la main une fois la dernière dite ; [surLigne] suit la ligne qu'on entend.
     */
    suspend fun lire(lignes: List<String>, surLigne: (Int) -> Unit) = coroutineScope {
        stop()
        if (voixNaturelle() == null) {
            lignes.forEachIndexed { i, l -> surLigne(i); speak(l); awaitSilence(LECTURE_MAX_MS) }
            return@coroutineScope
        }
        var somme = 0
        val fins = lignes.map { l -> somme += TexteSupertonic.morceaux(prononcer(l)).size; somme }
        lignes.forEach { ajouter(it, groupee = false) }
        finir()
        val suivi = launch { VoixNaturelle.entames.collect { n -> surLigne(fins.indexOfFirst { n <= it }.coerceAtLeast(0)) } }
        awaitSilence(LECTURE_MAX_MS)
        suivi.cancel()
    }

    /** Pourquoi on entendrait la voix d'Android alors que Talos a la sienne ; `null` si tout va bien ou si c'est voulu. */
    fun souciVoix(): String? = when {
        ReglagesIa(appContext).voix == ReglagesIa.VOIX_SYSTEME -> null
        !VoixNaturelle.estDisponible(appContext) -> "Ma voix n'est pas téléchargée, celle d'Android lit à ma place. Tu peux la télécharger dans mes réglages."
        else -> VoixNaturelle.erreur.value?.let { "Ma voix n'a pas pu démarrer. $it" }
    }

    fun finir() {
        VoixNaturelle.finir()
        synchronized(enVol) {
            ouvert = false
            rendreSiFini()
        }
    }

    private fun prononcer(texte: String): String =
        ReglagesIa(appContext).let { Prononciation.appliquer(Prononciation.sansEmojis(texte), it.appellation, it.prononciation) }

    private fun addSystem(text: String) {
        if (ready) speakNow(text, TextToSpeech.QUEUE_ADD) else if (!enEchec) pending.add(text)
    }

    /** La synthèse d'Android, toujours disponible : voix de secours. */
    fun speakSystem(text: String) {
        if (text.isBlank()) return
        VoixNaturelle.arreter()
        if (ready) speakNow(text) else if (!enEchec) pending.add(text)
    }

    /** La voix naturelle à utiliser, ou `null` pour la synthèse d'Android. */
    private fun voixNaturelle(): VoixSupertonic? {
        val choix = ReglagesIa(appContext).voix
        if (choix == ReglagesIa.VOIX_SYSTEME || !VoixNaturelle.estDisponible(appContext)) return null
        return runCatching { VoixSupertonic.valueOf(choix) }.getOrDefault(VoixSupertonic.M5)
    }

    /** Charge la voix naturelle pendant que l'utilisateur parle : la réponse part plus vite. */
    fun warmUp() {
        // Muet : inutile de charger 400 Mo.
        if (!Prefs(appContext).speakReplies) return
        voixNaturelle()?.let { VoixNaturelle.prechauffer(appContext, it) }
    }

    fun stop() {
        ClipsAttente.couper()
        taireLaReponse()
    }

    /** Oublie ce qu'il disait. « Je réfléchis. », lui, se finit : ce qui suit l'attendra. */
    fun taireLaReponse() {
        VoixNaturelle.arreter()
        pending.clear()
        taireAndroid()
    }

    /** Voir [ClipsAttente]. La voix d'Android, elle, n'a pas de phrase prête d'avance : les notes suffiront. */
    override fun patienter(texte: String): Boolean =
        !isSpeaking && voixNaturelle()?.let { ClipsAttente.phrase(appContext, texte, it, ReglagesIa(appContext).vitesseVoix) } == true

    override fun sonner() {
        if (!isSpeaking) ClipsAttente.notes(appContext)
    }

    /** Il reste quelque chose à entendre de ce qu'on lui a confié, même s'il attend la suite. */
    val aDire: Boolean get() = if (VoixNaturelle.parle) !VoixNaturelle.aToutDit() else isSpeaking

    private fun taireAndroid() {
        if (ready) tts.stop()
        synchronized(enVol) {
            enVol.clear()
            ouvert = false
            rendreSiFini()
        }
    }

    private fun rendreSiFini() {
        if (enVol.isEmpty() && !ouvert) FocusVoix.rendre(this)
    }

    private fun terminee(id: String?) {
        synchronized(enVol) { if (enVol.remove(id) != null) rendreSiFini() }
    }

    private val suivi = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit
        override fun onDone(utteranceId: String?) = terminee(utteranceId)

        @Deprecated("Ancienne signature, encore appelée par certains moteurs")
        override fun onError(utteranceId: String?) = terminee(utteranceId)
        override fun onError(utteranceId: String?, errorCode: Int) = terminee(utteranceId)
        override fun onStop(utteranceId: String?, interrupted: Boolean) = terminee(utteranceId)
    }

    /** La voix naturelle se met en pause et reprend au même mot. Celle d'Android ne sait que s'arrêter. */
    fun pauser(oui: Boolean) = VoixNaturelle.pauser(oui)

    /** Ce que joue le haut-parleur en ce moment, à 16 kHz ; faux si on ne peut pas le savoir. */
    fun sonJoue(trame: FloatArray): Boolean = VoixNaturelle.sonJoue(trame)

    /** Se tait, et rend ce qu'il n'a pas eu le temps de dire, pour [redire]. */
    fun couper(): List<String> {
        val reste = VoixNaturelle.reste().ifEmpty { synchronized(enVol) { enVol.values.toList() } }
        stop()
        return reste
    }

    /** Reprend des phrases rendues par [couper], déjà prêtes à être dites. */
    fun redire(phrases: List<String>) = phrases.forEach { dire(it, groupee = true) }

    /** Vitesse et hauteur réglées pour Talos (Réglages › Intelligence › Voix). */
    fun applyVoice() {
        val reglages = ReglagesIa(appContext)
        tts.setSpeechRate(reglages.vitesseVoix)
        tts.setPitch(reglages.hauteurVoix)
    }

    private fun speakNow(text: String, mode: Int = TextToSpeech.QUEUE_FLUSH) {
        Chrono.premierSon()
        val id = "nico_${numero.incrementAndGet()}"
        synchronized(enVol) {
            // Une phrase qui remplace tout clôt aussi la réponse en cours.
            if (mode == TextToSpeech.QUEUE_FLUSH) {
                enVol.clear()
                ouvert = false
            }
            enVol[id] = text
        }
        FocusVoix.prendre(appContext, this)
        if (tts.speak(text, mode, null, id) == TextToSpeech.ERROR) terminee(id)
    }

    fun shutdown() {
        taireAndroid()
        tts.shutdown()
    }

    /** Vrai tant qu'une phrase est en cours de lecture ou en attente d'initialisation. */
    val isSpeaking: Boolean
        get() = VoixNaturelle.parle || ClipsAttente.enCours || pending.isNotEmpty() || (ready && tts.isSpeaking)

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
     * Comme [awaitSilence], mais sans attendre le blanc qui suit le dernier mot : à « je l'appelle ? »,
     * on répond oui dans la demi-seconde.
     */
    suspend fun attendreDernierMot(timeoutMs: Long = 20_000) {
        if (!VoixNaturelle.parle) return awaitSilence(timeoutMs)
        val start = System.currentTimeMillis()
        while (isSpeaking && !(VoixNaturelle.parle && VoixNaturelle.dernierMotDit()) && System.currentTimeMillis() - start < timeoutMs) delay(20)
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
        private const val LECTURE_MAX_MS = 3 * 3_600_000L
        private val numero = AtomicLong()

        private val ETAPE = Regex("^(\\d{1,2})[.)]\\s+(?=\\p{L})")

        /**
         * Une ligne de liste, comme elle se dit. Sans point, les ingrédients d'une recette s'enchaînaient
         * d'un seul souffle ; « 1. Épluche » se coupait après le chiffre.
         */
        internal fun ligne(texte: String): String {
            val t = texte.trim().replace(ETAPE, "$1 : ")
            return if (t.lastOrNull()?.let { it.isLetterOrDigit() || it in ")%€°" } == true) "$t." else t
        }

        @Volatile
        private var instance: TtsManager? = null

        /**
         * Moteur partagé par tout le processus (session d'écoute, service Talos) : l'initialiser
         * coûte une demi-seconde, inutile de le refaire à chaque phrase.
         */
        fun shared(context: Context): TtsManager =
            instance ?: synchronized(this) {
                instance ?: TtsManager(context.applicationContext).also {
                    instance = it
                    finirLesTelechargements(context.applicationContext)
                }
            }

        /**
         * Un téléchargement fini pendant que l'appli était morte n'est mis en place qu'à la
         * relecture de son état : on la fait une fois par processus, sans attendre les réglages.
         */
        private fun finirLesTelechargements(app: Context) {
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { ModeleVoix.rafraichir(app) }.onFailure { Log.w(TAG, "Voix : état illisible", it) }
                runCatching { ModeleOreille.rafraichir(app) }.onFailure { Log.w(TAG, "Oreille : état illisible", it) }
                runCatching { ModeleLocal.rafraichir(app) }.onFailure { Log.w(TAG, "IA locale : état illisible", it) }
            }
        }
    }
}
