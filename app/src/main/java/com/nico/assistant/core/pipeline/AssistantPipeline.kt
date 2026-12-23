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
import com.nico.assistant.core.noms.NomsConnus
import com.nico.assistant.core.stt.SpeechManager
import com.nico.assistant.core.stt.Vocabulaire
import com.nico.assistant.data.db.ExecutionLogEntity
import com.nico.assistant.data.repo.AutomationRepository
import com.nico.assistant.core.session.Plantages
import com.nico.assistant.core.voix.Locuteur
import com.nico.assistant.ia.savoir.Cartes
import com.nico.assistant.ia.Confirmateur
import com.nico.assistant.ia.EnvironnementAndroid
import com.nico.assistant.ia.ErreurCerveau
import com.nico.assistant.ia.EtapeIa
import com.nico.assistant.ia.LigneAction
import com.nico.assistant.ia.Parole
import com.nico.assistant.ia.Personnalite
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.ia.TalosIa
import com.nico.assistant.action.ActionResult
import com.nico.assistant.action.ActionType
import com.nico.assistant.core.executor.SystemSlots
import com.nico.assistant.core.moteur.Arbitrage
import com.nico.assistant.core.moteur.Comprehension
import com.nico.assistant.core.moteur.Instant
import com.nico.assistant.core.moteur.MoteurInterne
import com.nico.assistant.core.moteur.Oreille
import com.nico.assistant.core.moteur.Phrase
import com.nico.assistant.core.moteur.Precision
import com.nico.assistant.core.moteur.Question
import com.nico.assistant.core.moteur.RepertoireAndroid
import com.nico.assistant.core.moteur.StyleReponse
import com.nico.assistant.data.model.Automation
import com.nico.assistant.shizuku.ShizukuManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

    /** [surPlace] : une recherche ou un dessin, rien qui change l'écran. */
    data class Running(val name: String, val type: com.nico.assistant.action.ActionType? = null, val surPlace: Boolean = false) : AssistantState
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
        val coupableALaVoix: Boolean = true,
        /** [reply] avec ses mots importants entre ** et ses puces, pour l'écran. */
        val riche: String = ""
    ) : AssistantState

    /** L'IA veut lancer une action sensible : elle attend un oui (bouton ou voix). */
    data class Confirming(val heard: String, val question: String, val detail: String? = null) : AssistantState

    /** C'est ici que le catalogue s'enrichit : on propose de créer l'automatisation manquante. */
    data class NotUnderstood(val heard: String) : AssistantState

    data class Failed(val message: String) : AssistantState
}

/**
 * Pipeline complet : micro → raccourcis → moteur interne → IA → retour vocal.
 *
 * Aucune commande n'est connue d'ici : le pipeline ne sait qu'interroger les uns puis les autres.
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
    private val voiceYesNo: (suspend () -> Boolean?)? = null,
    /** Les demandes simples, comprises et faites sur le téléphone. `null` : raccourcis et IA seuls. */
    private val moteur: MoteurInterne? = null,
    private val instant: () -> Instant = { Instant(clock(), null) },
    private val style: () -> StyleReponse = { StyleReponse() },
    /** Les noms de l'utilisateur, pour rattraper ceux que le moteur vocal a écorchés. */
    private val noms: () -> NomsConnus = { NomsConnus(emptyList(), emptyList()) }
) {

    /** Talos vient de demander une précision ; [conversation] : on discutait déjà avec l'IA. */
    private data class Attente(val precision: Precision, val conversation: Boolean)

    private var attente: Attente? = null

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
                is SpeechEvent.Failed -> if (event.pasCompris) {
                    speaker.speak(event.message)
                    fail(event.message)
                } else if (followUp || (discret && event.rienEntendu)) _state.value = AssistantState.Idle else fail(event.message)
            }
        }
    }

    /** Point d'entrée testable : ce que ferait le pipeline pour une phrase déjà transcrite. */
    suspend fun handle(rawHeard: String, rawAlternatives: List<String> = emptyList(), followUp: Boolean = false, qui: Deferred<Locuteur?>? = null) {
        // Dit d'une traite, le mot d'activation arrive parfois dans la transcription.
        val words = wakeWords()
        val noms = noms()
        val heard = noms.corriger(stripWakeWord(rawHeard, words))
        // Les versions avec un nom connu passent en premier : ce sont les plus instructives.
        val alternatives = (noms.variantes(heard) + rawAlternatives.map { noms.corriger(stripWakeWord(it, words)) }).distinct()
        Cartes.vider()
        arrete = false
        _state.value = AssistantState.Thinking(heard)
        Log.i(TAG, "Entendu « $heard » (+${alternatives.size} alternatives)")

        val enAttente = attente
        attente = null

        // « Stop », « tais-toi » : l'échange s'arrête là, sans rien répondre.
        if (followUp && Personnalite.estUnStop(heard)) {
            speaker.taire()
            arrete = true
            _state.value = AssistantState.Idle
            return
        }

        if (followUp && enAttente != null) {
            (listOf(heard) + alternatives).firstNotNullOfOrNull { runCatching { enAttente.precision.suite(it) }.getOrNull() }
                ?.let { return agir(it, heard, qui, enAttente.conversation) }
        }

        val brain = ia?.takeIf { it.estPrete }
        val outcome = engine.match(heard, alternatives)
        val compris = comprendre(heard, alternatives)
        val raccourci = (outcome as? MatchOutcome.Confident)?.result
            ?.takeIf { Arbitrage.raccourciDabord(it, compris, suite = followUp, iaPrete = brain != null) }

        // La voie rapide : un raccourci sûr, puis le moteur interne. Tout de suite, sans IA ni
        // réseau, même en pleine conversation. Le reste revient à l'IA.
        if (raccourci != null) return execute(raccourci, heard, qui)
        if (compris != null) return agir(compris, heard, qui, conversation = followUp)
        if (brain != null) return askAi(brain, heard, qui, alternatives)
        when (outcome) {
            is MatchOutcome.Confident -> execute(outcome.result, heard, qui)
            is MatchOutcome.Ambiguous -> ask(heard, outcome.top)
            MatchOutcome.NoMatch -> notUnderstood(heard)
        }
    }

    /** Réponse de l'utilisateur à [AssistantState.Confirming], par bouton. */
    fun answerConfirmation(yes: Boolean) {
        pendingConfirmation?.complete(yes)
    }

    /** À lancer pendant que l'utilisateur parle : la réponse partira plus vite. */
    suspend fun prechauffer() {
        withContext(Dispatchers.Default) { runCatching { moteur?.prechauffer() } }
        ia?.prechauffer()
    }

    /** Oublie le fil de la conversation avec l'IA (« Nouvelle conversation »). */
    fun forgetConversation() {
        attente = null
        ia?.oublierConversation()
    }

    private suspend fun comprendre(heard: String, alternatives: List<String>): Comprehension? {
        val moteur = moteur ?: return null
        val musique = runCatching { Arbitrage.musique(repository.enabledAutomations()) }.getOrNull()
        return withContext(Dispatchers.Default) {
            // Un pépin (carnet d'adresses illisible…) ne doit pas empêcher l'IA de répondre.
            runCatching { moteur.comprendre(heard, alternatives, instant(), musique) }
                .onFailure { Log.w(TAG, "Moteur interne en panne", it) }
                .getOrNull()
        }
    }

    /** Fait ce que le moteur interne a compris, puis demande ce qui manque. */
    private suspend fun agir(compris: Comprehension, heard: String, qui: Deferred<Locuteur?>?, conversation: Boolean) {
        val etapes = mutableListOf<LigneAction>()
        val reponses = mutableListOf<String>()
        val aDire = mutableListOf<String>()
        var dejaDit = false
        var toutVaBien = true
        var ecranQuitte = false

        var prive = false

        for (commande in compris.commandes) {
            if (commande.actions.any(Arbitrage::litDesMessages)) {
                // Choix de Nico : ses messages ne se lisent pas à la voix de quelqu'un d'autre.
                if (quiParle(qui) == Locuteur.AUTRE) {
                    etapes += LigneAction(commande.libelle, commande.type, false, "Refusé")
                    reponses += PAS_A_TOI
                    aDire += PAS_A_TOI
                    toutVaBien = false
                    continue
                }
                prive = true
            }
            val question = commande.confirmation
            if (question != null && !confirm(heard, question)) {
                etapes += LigneAction(commande.libelle, commande.type, false, "Annulé")
                reponses += ANNULE
                aDire += ANNULE
                toutVaBien = false
                continue
            }
            if (commande.actions.isEmpty()) {
                reponses += commande.reponse
                aDire += commande.reponse
                journal(heard)
                continue
            }
            if (commande.direAvant) {
                Chrono.premiersMots(SUR_LE_TELEPHONE)
                // La question vient de dire qui on appelle : inutile de le répéter.
                speaker.ajouter(if (question != null) "C'est parti." else commande.reponse)
                dejaDit = true
            }
            // Notre carte n'a rien à faire sur la capture d'écran.
            _state.value = if (commande.type == ActionType.TAKE_SCREENSHOT) AssistantState.Idle else AssistantState.Running(commande.libelle, commande.type)
            val rapport = executor.run(
                Automation(name = commande.libelle, actions = commande.actions),
                heardText = heard,
                checkConditions = false
            )
            val ok = rapport.succeeded > 0
            val raison = rapport.errorMessage ?: "ça n'a pas marché"
            etapes += LigneAction(commande.libelle, commande.type, ok, if (ok) "" else raison)
            if (commande.type?.repond == true) {
                // L'appli a répondu par une phrase : c'est elle qu'on dit.
                val dit = if (ok) (rapport.outcomes.firstOrNull()?.result as? ActionResult.Success)?.message.orEmpty().ifBlank { commande.reponse } else raison
                if (commande.type in TalosIa.QUITTENT_L_ECRAN) ecranQuitte = true
                reponses += dit
                if (!ok || !commande.muette) aDire += dit
                if (!ok) toutVaBien = false
                continue
            }
            // L'action n'a pas pu aller au bout et a ouvert un écran à la place : le dire.
            val repli = if (ok) rapport.outcomes.firstNotNullOfOrNull { (it.result as? ActionResult.Success)?.message }?.let(::repli) else null
            if (commande.type in TalosIa.QUITTENT_L_ECRAN || repli != null) ecranQuitte = true
            val reponse = if (!ok) phraseEchec(raison) else repli ?: commande.reponse
            reponses += reponse
            if (!ok || repli != null || (!commande.muette && !commande.direAvant)) aDire += reponse
            if (!ok || repli != null) toutVaBien = false
        }

        val faits = reponses.joinToString(" ")
        compris.question?.let {
            attente = Attente(it, conversation)
            reponses += it.question
            aDire += it.question
        }
        if (aDire.isNotEmpty()) {
            val texte = aDire.joinToString(" ")
            val simple = toutVaBien && compris.commandes.none { it.type?.repond == true } && compris.question == null && !dejaDit && etapes.isNotEmpty()
            Chrono.premiersMots(SUR_LE_TELEPHONE)
            speaker.ajouter(if (simple) style().habiller(texte) else texte)
            dejaDit = true
        }
        if (dejaDit) speaker.finir()
        // Un ordre isolé termine l'échange ; en pleine conversation, elle continue.
        val enchainer = conversation && toutVaBien && !ecranQuitte && ia?.conversationSuivie == true && !Personnalite.estUneFin(heard)
        _state.value = AssistantState.Answered(
            heard, reponses.joinToString(" "), etapes, SUR_LE_TELEPHONE,
            followUp = compris.question != null || enchainer, coupableALaVoix = !ecranQuitte
        )
        // Le contenu des messages reste sur le téléphone : l'IA sait seulement qu'ils ont été lus.
        // Elle apprend aussi ce que Talos vient de demander, sinon « vers sept heures » ne lui dit rien.
        val su = listOfNotNull((if (prive) MESSAGES_LUS else faits).takeIf { faits.isNotEmpty() }, compris.question?.question).joinToString(" ")
        if (su.isNotEmpty()) ia?.takeIf { it.estPrete }?.noter(heard, su, quiParle(qui))
    }

    /** Une raison qui est déjà une phrase (« Le SMS n'est pas parti : pas de réseau. ») se dit telle quelle. */
    private fun phraseEchec(raison: String): String =
        if (raison.trimEnd().endsWith('.')) raison.trim() else "Je n'ai pas pu : ${raison.replaceFirstChar { it.lowercase() }}."

    /** Ce que disent les actions quand elles n'ont pu qu'ouvrir un écran. */
    private fun repli(message: String): String? = when {
        message == "Composeur pré-rempli" -> "Le numéro est prêt, appuie pour appeler."
        message == "SMS pré-rempli" -> "Le message est prêt, appuie sur envoyer."
        message.startsWith("Autorise ") -> "$message, puis redemande-moi."
        message.startsWith("Fenêtre ") -> "Touche Autoriser, et c'est fait."
        " déjà " in message && message.endsWith("activé") -> "$message."
        message.startsWith("Panneau ") || message.startsWith("Réglages ") -> "Je t'ai ouvert l'écran, touche l'interrupteur."
        else -> null
    }

    /** Qui a parlé : calculé pendant la transcription ; s'il tarde, on fait comme dans le doute. */
    private suspend fun quiParle(qui: Deferred<Locuteur?>?): Locuteur? = qui?.let {
        withTimeoutOrNull(QUI_MS) { it.await() to true }?.let { r -> r.first } ?: if (it.isCompleted) null else Locuteur.INCERTAIN
    }

    private suspend fun askAi(brain: TalosIa, heard: String, qui: Deferred<Locuteur?>?, variantes: List<String> = emptyList()) {
        _state.value = AssistantState.Thinking(heard, brain.cerveauProbable)
        var cerveau = brain.cerveauProbable.orEmpty()
        val locuteur = quiParle(qui)
        var ecranQuitte = false
        val dit = StringBuilder()
        val riche = StringBuilder()
        val echange = currentCoroutineContext().job
        val parole = object : Parole {
            override fun affiche(brut: String) {
                riche.append(brut)
            }

            override fun phrase(texte: String) {
                // Coupé entre-temps : les phrases encore en route ne comptent plus.
                if (!echange.isActive) return
                if (dit.isNotEmpty()) dit.append(' ')
                dit.append(texte)
                speaker.ajouter(texte)
                _state.value = AssistantState.Answered(heard, dit.toString(), emptyList(), cerveau, followUp = false, enCours = true, coupableALaVoix = !ecranQuitte, riche = riche.toString())
            }

            override fun annuler() {
                dit.clear()
                riche.clear()
                speaker.taire()
            }
        }
        try {
            val result = brain.traiter(
                phrase = heard,
                suivi = { step ->
                    dit.clear()
                    riche.clear()
                    _state.value = when (step) {
                        is EtapeIa.Reflechit -> {
                            cerveau = step.cerveau
                            AssistantState.Thinking(heard, step.cerveau)
                        }
                        is EtapeIa.Agit -> {
                            if (step.type in TalosIa.QUITTENT_L_ECRAN) ecranQuitte = true
                            AssistantState.Running(step.libelle, step.type, step.surPlace)
                        }
                    }
                },
                confirmateur = Confirmateur { confirm(heard, it) },
                parole = parole,
                qui = locuteur,
                variantes = variantes
            )
            if (!result.dejaDit) speaker.ajouter(result.texte)
            speaker.finir()
            _state.value = AssistantState.Answered(
                heard, result.texte, result.actions, if (brain.avecInvite) "${result.cerveau} · invité" else if (result.surTelephone) SUR_LE_TELEPHONE else result.cerveau, result.relancer, coupableALaVoix = !ecranQuitte, riche = result.riche
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e !is ErreurCerveau) return souci(e, heard)
            Log.w(TAG, "IA indisponible : ${e.message}")
            journalMiss(heard, 0f, "IA : ${e.message}${e.cause?.message?.takeIf { it.startsWith("code ") }?.let { " ($it)" }.orEmpty()}")
            speaker.speak(e.message ?: "Je n'arrive pas à réfléchir")
            _state.value = AssistantState.Failed(e.message ?: "L'IA ne répond pas")
        }
    }

    /** Demande un oui : boutons de la carte et, si possible, réponse à voix haute. */
    private suspend fun confirm(heard: String, question: Question): Boolean {
        val answer = CompletableDeferred<Boolean>()
        pendingConfirmation = answer
        speaker.speak(question.texte)
        _state.value = AssistantState.Confirming(heard, question.texte, question.detail)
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

    /** L'utilisateur a dit « stop » : rien à remontrer. */
    @Volatile
    var arrete = false
        private set

    /** Le micro s'est rouvert pour rien : la réponse et ses images reviennent, le temps d'être regardées. */
    fun remontrer(reponse: AssistantState.Answered) {
        _state.compareAndSet(AssistantState.Idle, reponse.copy(followUp = false, enCours = false))
    }

    fun cancel() {
        Cartes.vider()
        pendingConfirmation?.complete(false)
        attente = null
        _state.value = AssistantState.Idle
    }

    private suspend fun execute(result: MatchResult, heard: String, qui: Deferred<Locuteur?>? = null) {
        val automation = result.automation
        val prive = Arbitrage.litDesMessages(automation, repository::getById)
        if (prive && quiParle(qui) == Locuteur.AUTRE) {
            speaker.speak(PAS_A_TOI)
            _state.value = AssistantState.Answered(heard, PAS_A_TOI, emptyList(), SUR_LE_TELEPHONE, followUp = false)
            return
        }
        val engagement = Arbitrage.engagement(automation, repository::getById)
        val question = engagement?.let { Arbitrage.question(automation, it, result.slots) }
            ?: Question("Je lance « ${automation.name} » ?").takeIf { automation.confirmBeforeRun }
        if (question != null && !confirm(heard, question)) {
            speaker.speak(ANNULE)
            _state.value = AssistantState.Answered(heard, ANNULE, emptyList(), SUR_LE_TELEPHONE, followUp = false)
            return
        }
        _state.value = AssistantState.Running(automation.name)
        Log.i(TAG, "Exécution de « ${automation.name} » (score ${result.score})")

        val report = executor.run(
            automation = automation,
            slots = result.slots,
            heardText = heard,
            matchScore = result.score
        )
        // La chaîne a peut-être déjà parlé (« Bonne nuit ») : un « OK » lui couperait la parole.
        report.texteADire().takeIf { it.isNotBlank() }?.let(speaker::speak)
        _state.value = AssistantState.Done(report)
        ia?.takeIf { it.estPrete }?.noter(heard, if (prive) MESSAGES_LUS else report.feedbackText(), quiParle(qui))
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

    /** Une erreur que personne n'avait prévue : on le dit et on la note, l'appli continue. */
    suspend fun souci(e: Throwable, heard: String = "") {
        Log.e(TAG, "Erreur imprévue", e)
        journalMiss(heard, 0f, "Souci interne : ${Plantages.resumer(e)}")
        speaker.taire()
        speaker.speak(SOUCI)
        _state.value = AssistantState.Failed(SOUCI)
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

    /** Heure, date, batterie : rien n'a été lancé, mais le journal garde la demande. */
    private suspend fun journal(heard: String) {
        runCatching {
            repository.log(ExecutionLogEntity(automationId = null, heardText = heard, matchScore = 1f, success = true, errorMessage = null, timestamp = clock()))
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
        private const val ANNULE = "D'accord, j'annule."
        private const val PAS_A_TOI = "Je ne lis ces messages qu'à leur propriétaire."
        private const val MESSAGES_LUS = EnvironnementAndroid.MESSAGES_LUS

        /** Affiché à la place du nom de l'IA quand elle n'a servi à rien. */
        const val SUR_LE_TELEPHONE = "Sur le téléphone"
        private const val SOUCI = "J'ai eu un souci. Redemande-moi ?"

        /** Le temps de relire un long message à voix haute, puis d'y réfléchir. */
        private const val CONFIRM_TIMEOUT_MS = 45_000L

        private val HESITE = Regex("^(?:(?:euh|heu|ah|eh|bah|ben|bon|alors|hum|talos) )+")
        private val OUI = Regex(
            "^(?:oui|ouais|ouaip|ouai|yes|yep|vas y|ok|okay|d accord|carrement|exact|exactement|(?:je )?confirme|go|c est (?:bon|ca|ok|parti)|parfait|bien sur|" +
                "evidemment|absolument|tout a fait|volontiers|ca marche|ca roule|nickel|affirmatif|pourquoi pas|pas de (?:souci|probleme))\\b"
        )
        /** Seuls : « envoie » veut dire oui, « envoie plutôt à Luca » sûrement pas. */
        private val OUI_SEUL = Regex("(?:envoie|appelle|lance|valide|note|fais|allez)(?: (?:le|la|ca))?")
        private val NON = Regex("\\b(?:non|nan|nope|annule|annuler|stop|arrete|laisse (?:tomber|beton)|surtout pas|jamais)\\b")
        private val PAS_UN_REFUS = Regex("\\b(?:pourquoi pas|pas de (?:souci|probleme)|pas mal)\\b")
        /** Il change d'avis en route : ni oui ni non, on redemande. */
        private val RESERVE = Regex("\\b(?:mais|plutot|attends|sauf|enfin)\\b")

        /** Lit un oui ou un non dans ce qu'a entendu le micro ; `null` si ce n'est ni l'un ni l'autre. */
        fun readYesNo(heard: List<String>): Boolean? {
            val phrases = heard.map { Phrase.normer(it).replace(HESITE, "") }.filter { it.isNotEmpty() }
            return when {
                // « n'envoie pas », « pas ça » : au moindre refus, on ne fait rien.
                phrases.any { NON.containsMatchIn(it) || Regex("\\bpas\\b").containsMatchIn(it.replace(PAS_UN_REFUS, "")) } -> false
                phrases.any { (OUI.containsMatchIn(it) && !RESERVE.containsMatchIn(it)) || OUI_SEUL.matches(it) } -> true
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
            // « Thalos, allume la lampe » : la dictée l'écrit rarement comme il faut.
            Regex("^(?:(?:dis|hey|ok|eh)\\s+)?(\\p{L}+)[\\s,.!?:;-]+(?=\\S)", RegexOption.IGNORE_CASE).find(trimmed)
                ?.takeIf { Oreille.estTalos(it.groupValues[1]) }?.let { return trimmed.substring(it.range.last + 1).trim() }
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
                voiceYesNo = voiceYesNo,
                moteur = MoteurInterne(RepertoireAndroid(context)),
                instant = { Instant(System.currentTimeMillis(), SystemSlots.current(context)[SystemSlots.BATTERIE]?.toIntOrNull()) },
                style = { ReglagesIa(context).let { StyleReponse(it.ton, it.appellation) } },
                noms = { Vocabulaire.noms(context) }
            )
        }
    }
}
