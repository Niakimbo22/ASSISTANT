package com.nico.assistant.core.pipeline

import android.content.Context
import android.util.Log
import com.nico.assistant.core.executor.ActionExecutor
import com.nico.assistant.core.executor.ExecutionReport
import com.nico.assistant.core.executor.Speaker
import com.nico.assistant.core.matching.MatchEngine
import com.nico.assistant.core.matching.MatchOutcome
import com.nico.assistant.core.matching.MatchResult
import com.nico.assistant.core.matching.MatchThresholds
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.core.stt.SpeechEvent
import com.nico.assistant.core.stt.SpeechManager
import com.nico.assistant.data.db.ExecutionLogEntity
import com.nico.assistant.data.repo.AutomationRepository
import com.nico.assistant.core.voix.Locuteur
import com.nico.assistant.ia.Confirmateur
import com.nico.assistant.ia.EnvironnementAndroid
import com.nico.assistant.ia.ErreurCerveau
import com.nico.assistant.ia.EtapeIa
import com.nico.assistant.ia.LigneAction
import com.nico.assistant.ia.Parole
import com.nico.assistant.ia.Personnalite
import com.nico.assistant.ia.TalosIa
import com.nico.assistant.shizuku.ShizukuManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Où en est l'assistant, du micro au retour vocal (spec §2). */
sealed interface AssistantState {
    data object Idle : AssistantState
    /** @param lastReply réponse précédente de l'IA, gardée à l'écran pendant qu'on enchaîne. */
    data class Listening(val partial: String = "", val level: Float = 0f, val lastReply: String? = null) : AssistantState

    /** @param brain le cerveau de l'IA qui réfléchit, `null` pour le matching des raccourcis. */
    data class Thinking(val heard: String, val brain: String? = null) : AssistantState

    /** Plusieurs candidates crédibles : on demande plutôt que de deviner (spec §4.4). */
    data class Choosing(val heard: String, val choices: List<MatchResult>) : AssistantState

    data class Running(val name: String, val type: com.nico.assistant.action.ActionType? = null) : AssistantState
    data class Done(val report: ExecutionReport) : AssistantState

    /**
     * L'IA a répondu. [followUp] : le micro va se rouvrir pour la suite de la conversation.
     * [enCours] : la suite de la réponse arrive encore. [coupableALaVoix] : faux quand Talos vient
     * de lancer de la musique ou une appli, dont les voix le couperaient.
     */
    data class Answered(
        val heard: String,
        val reply: String,
        val steps: List<LigneAction>,
        val brain: String,
        val followUp: Boolean,
        val enCours: Boolean = false,
        val coupableALaVoix: Boolean = true
    ) : AssistantState

    /** L'IA veut lancer une action sensible : elle attend un oui (bouton ou voix). */
    data class Confirming(val heard: String, val question: String) : AssistantState

    /** C'est ici que le catalogue s'enrichit : on propose de créer l'automatisation manquante. */
    data class NotUnderstood(val heard: String) : AssistantState

    data class Failed(val message: String) : AssistantState
}

/**
 * Pipeline complet : micro → matching → conditions → exécution → retour vocal.
 *
 * Aucune commande n'est connue d'ici : le pipeline ne sait qu'interroger le moteur.
 */
class AssistantPipeline(
    private val speech: SpeechManager,
    private val engine: MatchEngine,
    private val executor: ActionExecutor,
    private val repository: AutomationRepository,
    private val speaker: Speaker,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Mots d'activation à retirer en tête de phrase (« Talos, bonne nuit » → « bonne nuit »). */
    private val wakeWords: () -> List<String> = { emptyList() },
    /** L'IA, quand aucun raccourci ne correspond. `null` : comportement d'avant (raccourcis seuls). */
    private val ia: TalosIa? = null,
    /** Écoute un « oui » ou un « non » à voix haute ; `null` : seulement les boutons. */
    private val voiceYesNo: (suspend () -> Boolean?)? = null
) {

    private var pendingConfirmation: CompletableDeferred<Boolean>? = null

    private val _state = MutableStateFlow<AssistantState>(AssistantState.Idle)
    val state: StateFlow<AssistantState> = _state.asStateFlow()

    /**
     * Écoute une phrase et va jusqu'au bout de la chaîne. À collecter depuis une coroutine.
     *
     * @param followUp suite d'une conversation avec l'IA : la phrase va droit à l'IA, et un
     * silence clôt simplement l'échange au lieu d'afficher une erreur.
     * @param discret réveillé par le mot d'activation : si personne ne parle, c'était sans doute
     * un faux réveil, et Talos se rendort sans rien dire.
     */
    suspend fun listenAndRun(followUp: Boolean = false, lastReply: String? = null, discret: Boolean = false, avant: ShortArray = ShortArray(0)) {
        _state.value = AssistantState.Listening(lastReply = lastReply)
        speech.listen(avant = avant).collect { event ->
            when (event) {
                is SpeechEvent.Ready -> _state.value = AssistantState.Listening(lastReply = lastReply)
                is SpeechEvent.Level -> updateLevel(event.rms)
                is SpeechEvent.Partial -> updatePartial(event.text)
                is SpeechEvent.Final -> handle(event.best, event.alternatives, followUp, event.qui)
                is SpeechEvent.Failed -> if (followUp || (discret && event.rienEntendu)) _state.value = AssistantState.Idle else fail(event.message)
            }
        }
    }

    /** Point d'entrée testable : ce que ferait le pipeline pour une phrase déjà transcrite. */
    suspend fun handle(rawHeard: String, rawAlternatives: List<String> = emptyList(), followUp: Boolean = false, qui: Deferred<Locuteur?>? = null) {
        // Dit d'une traite, le mot d'activation arrive parfois dans la transcription.
        val words = wakeWords()
        val heard = stripWakeWord(rawHeard, words)
        val alternatives = rawAlternatives.map { stripWakeWord(it, words) }
        _state.value = AssistantState.Thinking(heard)
        Log.i(TAG, "Entendu « $heard » (+${alternatives.size} alternatives)")

        // « Stop », « tais-toi » : l'échange s'arrête là, sans rien répondre.
        if (followUp && Personnalite.estUnStop(heard)) {
            speaker.taire()
            _state.value = AssistantState.Idle
            return
        }

        val brain = ia?.takeIf { it.estPrete }
        // En pleine conversation, la suite revient à l'IA : elle a le contexte, pas les raccourcis.
        if (brain != null && (followUp || brain.enConversation)) {
            val outcome = engine.match(heard, alternatives)
            if (!followUp && outcome is MatchOutcome.Confident) return execute(outcome.result, heard)
            return askAi(brain, heard, qui)
        }

        // La voie rapide : un raccourci sûr part tout de suite, sans IA ni réseau.
        when (val outcome = engine.match(heard, alternatives)) {
            is MatchOutcome.Confident -> execute(outcome.result, heard)
            is MatchOutcome.Ambiguous -> if (brain != null) askAi(brain, heard, qui) else ask(heard, outcome.top)
            MatchOutcome.NoMatch -> if (brain != null) askAi(brain, heard, qui) else notUnderstood(heard)
        }
    }

    /** Réponse de l'utilisateur à [AssistantState.Confirming], par bouton. */
    fun answerConfirmation(yes: Boolean) {
        pendingConfirmation?.complete(yes)
    }

    /** À lancer pendant que l'utilisateur parle : la réponse partira plus vite. */
    suspend fun prechauffer() {
        ia?.prechauffer()
    }

    /** Oublie le fil de la conversation avec l'IA (« Nouvelle conversation »). */
    fun forgetConversation() {
        ia?.oublierConversation()
    }

    private suspend fun askAi(brain: TalosIa, heard: String, qui: Deferred<Locuteur?>?) {
        _state.value = AssistantState.Thinking(heard, brain.cerveauProbable)
        var cerveau = brain.cerveauProbable.orEmpty()
        // Calculé pendant la transcription ; s'il tarde, on fait comme dans le doute.
        val locuteur = qui?.let { withTimeoutOrNull(QUI_MS) { it.await() to true }?.let { r -> r.first } ?: if (it.isCompleted) null else Locuteur.INCERTAIN }
        var ecranQuitte = false
        val dit = StringBuilder()
        val echange = currentCoroutineContext().job
        val parole = object : Parole {
            override fun phrase(texte: String) {
                // Coupé entre-temps : les phrases encore en route ne comptent plus.
                if (!echange.isActive) return
                if (dit.isNotEmpty()) dit.append(' ')
                dit.append(texte)
                speaker.ajouter(texte)
                _state.value = AssistantState.Answered(heard, dit.toString(), emptyList(), cerveau, followUp = false, enCours = true, coupableALaVoix = !ecranQuitte)
            }

            override fun annuler() {
                dit.clear()
                speaker.taire()
            }
        }
        try {
            val result = brain.traiter(
                phrase = heard,
                suivi = { step ->
                    dit.clear()
                    _state.value = when (step) {
                        is EtapeIa.Reflechit -> {
                            cerveau = step.cerveau
                            AssistantState.Thinking(heard, step.cerveau)
                        }
                        is EtapeIa.Agit -> {
                            if (step.type in TalosIa.QUITTENT_L_ECRAN) ecranQuitte = true
                            AssistantState.Running(step.libelle, step.type)
                        }
                    }
                },
                confirmateur = Confirmateur { question -> confirm(heard, question) },
                parole = parole,
                qui = locuteur
            )
            if (!result.dejaDit) speaker.ajouter(result.texte)
            speaker.finir()
            _state.value = AssistantState.Answered(
                heard, result.texte, result.actions, if (brain.avecInvite) "${result.cerveau} · invité" else result.cerveau, result.relancer, coupableALaVoix = !ecranQuitte
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: ErreurCerveau) {
            Log.w(TAG, "IA indisponible : ${e.message}")
            journalMiss(heard, 0f, "IA : ${e.message}")
            speaker.speak(e.message ?: "Je n'arrive pas à réfléchir")
            _state.value = AssistantState.Failed(e.message ?: "L'IA ne répond pas")
        }
    }

    /** Demande un oui : boutons de la carte et, si possible, réponse à voix haute. */
    private suspend fun confirm(heard: String, question: String): Boolean {
        val answer = CompletableDeferred<Boolean>()
        pendingConfirmation = answer
        speaker.speak(question)
        _state.value = AssistantState.Confirming(heard, question)
        return try {
            coroutineScope {
                val byVoice = voiceYesNo?.let { listen -> launch { listen()?.let { answer.complete(it) } } }
                val yes = withTimeoutOrNull(CONFIRM_TIMEOUT_MS) { answer.await() } ?: false
                byVoice?.cancel()
                yes
            }
        } finally {
            pendingConfirmation = null
        }
    }

    /** Choix fait par l'utilisateur dans l'état [AssistantState.Choosing]. */
    suspend fun confirm(result: MatchResult, heard: String) {
        execute(result, heard)
    }

    /** Referme la carte si elle montre encore [vu] (l'utilisateur a pu relancer Talos entre-temps). */
    fun ranger(vu: AssistantState) {
        _state.compareAndSet(vu, AssistantState.Idle)
    }

    fun cancel() {
        pendingConfirmation?.complete(false)
        _state.value = AssistantState.Idle
    }

    private suspend fun execute(result: MatchResult, heard: String) {
        val automation = result.automation
        _state.value = AssistantState.Running(automation.name)
        Log.i(TAG, "Exécution de « ${automation.name} » (score ${result.score})")

        val report = executor.run(
            automation = automation,
            slots = result.slots,
            heardText = heard,
            matchScore = result.score
        )
        speaker.speak(report.feedbackText())
        _state.value = AssistantState.Done(report)
    }

    private fun ask(heard: String, choices: List<MatchResult>) {
        val question = if (choices.size == 1) {
            "Tu voulais dire ${choices.first().automation.name} ?"
        } else {
            "Tu veux " + choices.joinToString(" ou ") { it.automation.name } + " ?"
        }
        speaker.speak(question)
        _state.value = AssistantState.Choosing(heard, choices)
    }

    private suspend fun notUnderstood(heard: String) {
        speaker.speak("J'ai pas compris")
        journalMiss(heard, 0f, "NoMatch")
        _state.value = AssistantState.NotUnderstood(heard)
    }

    private suspend fun fail(message: String) {
        journalMiss("", 0f, message)
        _state.value = AssistantState.Failed(message)
    }

    private fun updateLevel(rms: Float) {
        val current = _state.value
        _state.value = if (current is AssistantState.Listening) {
            current.copy(level = rms)
        } else {
            AssistantState.Listening(level = rms)
        }
    }

    private fun updatePartial(text: String) {
        val current = _state.value
        _state.value = if (current is AssistantState.Listening) {
            current.copy(partial = text)
        } else {
            AssistantState.Listening(partial = text)
        }
    }

    /** Un échec de reconnaissance mérite une ligne de journal autant qu'une exécution ratée. */
    private suspend fun journalMiss(heard: String, score: Float, reason: String) {
        runCatching {
            repository.log(
                ExecutionLogEntity(
                    automationId = null,
                    heardText = heard,
                    matchScore = score,
                    success = false,
                    errorMessage = reason,
                    timestamp = clock()
                )
            )
        }
    }

    companion object {
        private const val TAG = "NICO_MATCH"
        private const val QUI_MS = 700L
        private const val CONFIRM_TIMEOUT_MS = 30_000L

        private val YES = setOf("oui", "ouais", "yes", "vas y", "vas-y", "ok", "d'accord", "d accord", "carrément", "exactement", "confirme", "go")
        private val NO = setOf("non", "nan", "annule", "laisse tomber", "stop", "pas maintenant", "arrête", "surtout pas")

        /** Lit un oui ou un non dans ce qu'a entendu le micro ; `null` si ce n'est ni l'un ni l'autre. */
        fun readYesNo(heard: List<String>): Boolean? {
            val phrases = heard.map { it.lowercase().trim().trimEnd('.', '!', ' ') }
            fun matches(words: Set<String>) = phrases.any { p -> words.any { w -> p == w || p.startsWith("$w ") || p.startsWith("$w,") } }
            return when {
                matches(NO) -> false
                matches(YES) -> true
                else -> null
            }
        }

        /**
         * Retire un mot d'activation en tête de [text], avec la ponctuation qui le suit :
         * « Talos, bonne nuit » → « bonne nuit ». Le reste est rendu tel quel.
         */
        fun stripWakeWord(text: String, words: List<String>): String {
            val trimmed = text.trim()
            for (word in words.filter { it.isNotBlank() }) {
                val pattern = Regex("^(?:(?:dis|hey|ok|eh)\\s+)?" + Regex.escape(word.trim()) + "(?=[\\s,.!?:;-]|$)[\\s,.!?:;-]*", RegexOption.IGNORE_CASE)
                val match = pattern.find(trimmed) ?: continue
                val rest = trimmed.substring(match.range.last + 1).trim()
                if (rest.isNotEmpty()) return rest
            }
            return trimmed
        }

        /** Câblage standard, tel qu'utilisé par l'app. */
        fun create(context: Context, speaker: Speaker, voiceYesNo: (suspend () -> Boolean?)? = null): AssistantPipeline {
            val repository = AutomationRepository.from(context)
            val executor = ActionExecutor(
                appContext = context.applicationContext,
                speaker = speaker,
                repository = repository,
                shizuku = ShizukuManager.shared()
            )
            return AssistantPipeline(
                speech = SpeechManager(context),
                engine = MatchEngine(repository, MatchThresholds.from(Prefs(context))),
                executor = executor,
                repository = repository,
                speaker = speaker,
                wakeWords = { listOf(com.nico.assistant.core.wake.TalosService.wordLabel(context), "hey jarvis", "talos", "jarvis") },
                ia = TalosIa(EnvironnementAndroid(context, executor, repository)),
                voiceYesNo = voiceYesNo
            )
        }
    }
}
