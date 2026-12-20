package com.nico.assistant.core.session

import android.content.Context
import com.nico.assistant.core.executor.Speaker
import com.nico.assistant.core.matching.MatchResult
import com.nico.assistant.core.matching.TextNormalizer
import com.nico.assistant.core.pipeline.AssistantPipeline
import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.core.stt.SpeechEvent
import com.nico.assistant.core.stt.SpeechManager
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.tts.TtsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Une seule session d'écoute pour tout le processus.
 *
 * Qu'on appuie sur le micro dans l'app, sur la tuile, ou qu'on dise « Talos » écran éteint,
 * c'est le même pipeline et le même état : la pastille de l'app montre donc aussi ce que
 * l'écoute permanente est en train de faire.
 *
 * Le micro ne peut servir qu'à un seul à la fois : avant d'écouter une commande, la session
 * demande à la détection du mot d'activation ([MicArbiter]) de lâcher le micro, et le lui
 * rend à la fin.
 */
object AssistantSession {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private lateinit var appContext: Context

    private val pipeline: AssistantPipeline by lazy {
        AssistantPipeline.create(appContext, speaker, voiceYesNo = ::listenYesNo)
    }

    /** Respecte le réglage « Réponses à voix haute ». */
    private val speaker = Speaker { text ->
        if (Prefs(appContext).speakReplies) TtsManager.shared(appContext).speak(text)
    }

    val state: StateFlow<AssistantState> get() = pipeline.state

    fun init(context: Context) {
        if (!::appContext.isInitialized) appContext = context.applicationContext
    }

    val isBusy: Boolean
        get() = ::appContext.isInitialized && job?.isActive == true

    /**
     * Écoute une commande et l'exécute. [fromWakeWord] : déclenché par le mot d'activation,
     * auquel cas une demande de précision (« Tu voulais dire… ? ») se règle aussi à la voix,
     * puisqu'il n'y a peut-être personne devant l'écran.
     */
    fun listen(context: Context, fromWakeWord: Boolean = false) {
        init(context)
        job?.cancel()
        // La voix naturelle se charge pendant qu'on parle : la réponse partira sans attente.
        TtsManager.shared(appContext).warmUp()
        job = scope.launch {
            MicArbiter.borrow()
            try {
                pipeline.listenAndRun()
                var current = pipeline.state.value
                if (fromWakeWord && current is AssistantState.Choosing) {
                    answerByVoice(current)
                }
                // Conversation suivie : une fois la réponse dite, le micro se rouvre pour la suite.
                // Un silence la termine sans bruit.
                while (current is AssistantState.Answered && current.followUp) {
                    TtsManager.shared(appContext).awaitSilence(timeoutMs = 60_000)
                    pipeline.listenAndRun(followUp = true, lastReply = current.reply)
                    current = pipeline.state.value
                }
            } finally {
                MicArbiter.giveBack()
            }
        }
    }

    fun choose(result: MatchResult, heard: String) {
        job?.cancel()
        job = scope.launch { pipeline.confirm(result, heard) }
    }

    fun cancel() {
        job?.cancel()
        if (::appContext.isInitialized) pipeline.cancel()
    }

    /** Oui / Non aux boutons de la carte, quand l'IA demande confirmation. */
    fun confirm(yes: Boolean) {
        if (::appContext.isInitialized) pipeline.answerConfirmation(yes)
    }

    /** Repart de zéro avec l'IA (elle oublie le fil, pas ce qu'elle a mémorisé). */
    fun newConversation() {
        if (::appContext.isInitialized) pipeline.forgetConversation()
    }

    /** Écoute « oui » ou « non » après une question de l'IA ; `null` si rien de clair. */
    private suspend fun listenYesNo(): Boolean? {
        TtsManager.shared(appContext).awaitSilence()
        val answer = SpeechManager(appContext).listen()
            .first { it is SpeechEvent.Final || it is SpeechEvent.Failed }
        val heard = (answer as? SpeechEvent.Final)?.let { listOf(it.best) + it.alternatives } ?: return null
        return AssistantPipeline.readYesNo(heard)
    }

    /**
     * Réponse vocale à « Tu voulais dire A ou B ? » : « oui » prend la première, un nom
     * prend la candidate qui le porte, tout le reste annule.
     */
    private suspend fun answerByVoice(choosing: AssistantState.Choosing) {
        // Laisse la question se terminer avant de rouvrir le micro.
        TtsManager.shared(appContext).awaitSilence()
        val answer = SpeechManager(appContext).listen()
            .first { it is SpeechEvent.Final || it is SpeechEvent.Failed }
        val heard = (answer as? SpeechEvent.Final)?.let { listOf(it.best) + it.alternatives }.orEmpty()
        val picked = pickAnswer(heard, choosing.choices)
        if (picked != null) {
            pipeline.confirm(picked, choosing.heard)
        } else {
            speaker.speak("D'accord, j'annule")
            pipeline.cancel()
        }
    }

    /** Logique pure de [answerByVoice], testable sans micro. */
    internal fun pickAnswer(heard: List<String>, choices: List<MatchResult>): MatchResult? {
        val normalized = heard.map { TextNormalizer.normalize(it) }
        if (normalized.any { it in YES || it.startsWith("oui ") }) return choices.firstOrNull()
        return choices.firstOrNull { choice ->
            val name = TextNormalizer.normalize(choice.automation.name)
            name.isNotEmpty() && normalized.any { it.contains(name) || name.contains(it) && it.length >= 3 }
        }
    }

    private val YES = setOf("oui", "ouais", "yes", "exactement", "c'est ca", "c est ca", "vas y", "ok", "d'accord", "d accord")
}

/**
 * Arbitre du micro entre la détection du mot d'activation et la reconnaissance d'une commande.
 *
 * La détection s'inscrit avec [register] ; la session appelle [borrow] avant d'écouter et
 * [giveBack] après. Sans détection active, ces appels ne font rien.
 */
object MicArbiter {

    interface Holder {
        /** Libère le micro (arrêt de la détection). */
        fun pause()

        /** Reprend le micro (reprise de la détection). */
        fun resume()
    }

    private var holder: Holder? = null
    private var borrowed = false

    fun register(value: Holder) {
        holder = value
        if (borrowed) value.pause()
    }

    fun unregister(value: Holder) {
        if (holder === value) holder = null
    }

    fun borrow() {
        borrowed = true
        holder?.pause()
    }

    fun giveBack() {
        borrowed = false
        holder?.resume()
    }
}
