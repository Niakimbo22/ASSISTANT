package com.nico.assistant.core.session

import android.content.Context
import android.util.Log
import com.nico.assistant.core.interruption.EcouteInterruption
import com.nico.assistant.core.executor.Speaker
import com.nico.assistant.core.matching.MatchResult
import com.nico.assistant.core.matching.TextNormalizer
import com.nico.assistant.core.pipeline.AssistantPipeline
import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.data.model.Automation
import com.nico.assistant.core.stt.SpeechEvent
import com.nico.assistant.core.stt.SpeechManager
import com.nico.assistant.core.stt.Vocabulaire
import com.nico.assistant.core.voix.MicroEcouteurs
import com.nico.assistant.core.voix.MoteurPartage
import com.nico.assistant.core.wake.JournalReveils
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.ia.savoir.Cartes
import com.nico.assistant.MainActivity
import com.nico.assistant.core.moteur.Accord
import com.nico.assistant.core.moteur.OuiNon
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.tts.TtsManager
import com.nico.assistant.ui.assist.AssistActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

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

    private const val TAG = "NICO_SESSION"

    /** Entre la fin de sa phrase et la réouverture du micro. */
    private const val TEMPS_MORT_MS = 350L

    /** Environ quatre secondes de parole. */
    private const val REPONSE_COURTE = 60

    /** Une appli met un instant à s'ouvrir après l'action de Talos. */
    private const val APRES_ACTION_MS = 4_000L
    private const val FIN_DE_PHRASE_MS = 6_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private lateinit var appContext: Context

    private val pipeline: AssistantPipeline by lazy {
        AssistantPipeline.create(appContext, speaker, voiceYesNo = { autre -> ecouterAccord(autre) })
    }

    /** Respecte le réglage « Réponses à voix haute ». */
    private val speaker = object : Speaker {
        private val tts get() = TtsManager.shared(appContext)
        private val aVoixHaute get() = Prefs(appContext).speakReplies

        override fun speak(text: String) {
            if (aVoixHaute) tts.speak(text)
        }

        override fun ajouter(text: String) {
            if (aVoixHaute) tts.ajouter(text)
        }

        override fun finir() = tts.finir()
        override fun taire() = tts.stop()
    }

    val state: StateFlow<AssistantState> get() = pipeline.state

    fun init(context: Context) {
        if (!::appContext.isInitialized) {
            appContext = context.applicationContext
            MoteurPartage.verifierApresPlantage(Prefs(appContext))
            Plantages.surveiller(appContext)
            Vocabulaire.rafraichir(appContext)
            scope.launch { pipeline.state.collect { if (it is AssistantState.Running && !it.surPlace) derniereAction = System.currentTimeMillis() } }
        }
    }

    val isBusy: Boolean
        get() = ::appContext.isInitialized && job?.isActive == true

    /**
     * Écoute une commande et l'exécute. [fromWakeWord] : déclenché par le mot d'activation,
     * auquel cas une demande de précision (« Tu voulais dire… ? ») se règle aussi à la voix,
     * puisqu'il n'y a peut-être personne devant l'écran.
     */
    fun listen(context: Context, fromWakeWord: Boolean = false, parEcouteurs: Boolean = false) {
        init(context)
        // Déjà pris par l'écoute permanente : on continue avec.
        val ecouteurs = parEcouteurs || MicroEcouteurs.tenu
        job?.cancel()
        val tts = TtsManager.shared(appContext)
        // Talos parlait encore : il se tait, sinon le micro l'entendrait.
        tts.stop()
        debutDePhrase = ShortArray(0)
        // Pendant qu'on parle, la voix naturelle se charge et la connexion à l'IA s'ouvre : la
        // réponse partira sans attente.
        tts.warmUp()
        scope.launch { pipeline.prechauffer() }
        job = scope.launch {
            val ticket = MicArbiter.borrow()
            try {
                val coupe = echange(discret = fromWakeWord, parEcouteurs = ecouteurs, bip = !fromWakeWord)
                val current = pipeline.state.value
                if (fromWakeWord && current is AssistantState.Idle) JournalReveils.pourRien(Prefs(appContext))
                if (fromWakeWord && current is AssistantState.Choosing) {
                    answerByVoice(current)
                }
                poursuivre(coupe, ecouteurs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Une erreur imprévue fermait toute l'appli.
                pipeline.souci(e)
            } finally {
                // Rappelé entre-temps, l'échange suivant tient déjà le micro : ce n'est plus à nous de le rendre.
                if (ecouteurs && MicArbiter.tient(ticket)) MicroEcouteurs.rendre(appContext)
                MicArbiter.giveBack(ticket)
            }
            // À part : pendant ces quelques secondes, Talos peut déjà être rappelé.
            scope.launch { rangerReponse() }
        }
    }

    /**
     * Conversation suivie : une fois la réponse dite (ou coupée), le micro se rouvre pour la
     * suite. Un silence la termine sans bruit.
     */
    private suspend fun poursuivre(dejaCoupe: Boolean = false, ecouteurs: Boolean = false) {
        var coupe = dejaCoupe
        var current = pipeline.state.value
        var derniere = current as? AssistantState.Answered
        while (coupe || (current as? AssistantState.Answered)?.followUp == true) {
            // Un temps mort après sa phrase, comme entre deux personnes. Coupé, il réécoute aussitôt.
            if (!coupe) delay(TEMPS_MORT_MS)
            coupe = echange(followUp = true, lastReply = (current as? AssistantState.Answered)?.reply, parEcouteurs = ecouteurs, bip = true)
            current = pipeline.state.value
            (current as? AssistantState.Answered)?.let { derniere = it }
        }
        // Personne n'a rien ajouté : on lui laisse regarder les images.
        if (current is AssistantState.Idle && !pipeline.arrete && Cartes.flux.value.isNotEmpty()) derniere?.let(pipeline::remontrer)
    }

    /** Lance un raccourci sans qu'on l'ait dit : il peut poser ses questions et écouter les réponses. */
    fun essayer(context: Context, automation: Automation) {
        init(context)
        sansPhrase { pipeline.essayer(automation) }
    }

    /** Ce qui part d'un toucher et peut finir en conversation. */
    private fun sansPhrase(faire: suspend () -> Unit) {
        job?.cancel()
        val tts = TtsManager.shared(appContext)
        tts.stop()
        tts.warmUp()
        job = scope.launch {
            val ticket = MicArbiter.borrow()
            try {
                faire()
                if ((pipeline.state.value as? AssistantState.Answered)?.followUp == true) tts.awaitSilence(timeoutMs = 120_000)
                poursuivre()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                pipeline.souci(e)
            } finally {
                MicArbiter.giveBack(ticket)
            }
            scope.launch { rangerReponse() }
        }
    }

    /** Ce que l'utilisateur a dit pour couper Talos, à ajouter à la phrase qui suit. */
    @Volatile
    private var debutDePhrase = ShortArray(0)

    /** Complété quand l'utilisateur touche la carte pour couper Talos. */
    private var toucher: CompletableDeferred<Unit>? = null

    /**
     * Un échange complet : écouter, répondre, laisser parler Talos jusqu'au bout.
     * @return vrai s'il a été coupé (à la voix ou d'un toucher) : il faut réécouter tout de suite
     */
    private suspend fun echange(followUp: Boolean = false, lastReply: String? = null, discret: Boolean = false, parEcouteurs: Boolean = false, bip: Boolean = false): Boolean =
        coroutineScope {
            val tts = TtsManager.shared(appContext)
            val coupure = CompletableDeferred<Unit>().also { toucher = it }
            val travail = async {
                val avant = debutDePhrase
                debutDePhrase = ShortArray(0)
                if (parEcouteurs && MicroEcouteurs.prendre(appContext)) {
                    if (bip) MicroEcouteurs.bip()
                }
                pipeline.listenAndRun(followUp, lastReply, discret, avant)
                if (pipeline.state.value is AssistantState.Answered) tts.awaitSilence(timeoutMs = 120_000)
            }
            // Demande entendue : les écouteurs repassent en bonne qualité pour la réponse.
            val retour = if (!parEcouteurs) null else launch {
                pipeline.state.first { it is AssistantState.Listening }
                pipeline.state.first { it !is AssistantState.Listening }
                MicroEcouteurs.rendre(appContext)
            }
            val guet = launch {
                // Le micro sert d'abord à écouter la demande : on ne guette que pendant la réponse.
                val dite = pipeline.state.first { it is AssistantState.Answered && it.coupableALaVoix && !tropCourte(it) && tts.isSpeaking }
                Log.d(TAG, "Coupure à la voix possible (${(dite as AssistantState.Answered).reply.length} caractères)")
                val ecoute = EcouteInterruption(appContext)
                ecoute.attendre(ReglagesIa(appContext).interruption, tts)
                debutDePhrase = ecoute.debut
                coupure.complete(Unit)
            }
            val coupe = select {
                travail.onAwait { false }
                coupure.onAwait { true }
            }
            toucher = null
            if (coupe) {
                tts.stop()
                travail.cancelAndJoin()
            }
            // Le micro doit être rendu avant que la reconnaissance vocale ne l'ouvre.
            guet.cancelAndJoin()
            retour?.cancel()
            coupe
        }

    /**
     * « On est mardi 22 décembre » : trop bref pour qu'on ait à le couper, et trop bref pour que
     * Talos apprenne à reconnaître son propre écho. Il se coupait lui-même. Le toucher marche toujours.
     */
    internal fun tropCourte(reponse: AssistantState.Answered): Boolean = reponse.reply.length < REPONSE_COURTE

    /** Coupe la parole à Talos d'un toucher : il se tait et réécoute. */
    fun interrompre() {
        if (pipeline.state.value is AssistantState.Answered) toucher?.complete(Unit)
    }

    /** Dernier instant où Talos agissait sur le téléphone : l'écran a pu changer à cause de lui. */
    @Volatile
    private var derniereAction = 0L

    /**
     * L'utilisateur a quitté la carte ou l'appli : Talos se tait et arrête d'écouter. Sauf si c'est
     * lui qui vient d'ouvrir une appli : il finit alors sa courte confirmation, pas plus.
     */
    fun quitter() {
        if (!::appContext.isInitialized) return
        if (!agissait(pipeline.state.value, System.currentTimeMillis() - derniereAction)) return cancel()
        val enCours = job
        scope.launch {
            delay(FIN_DE_PHRASE_MS)
            if (job === enCours && !MainActivity.visible && !AssistActivity.visible) {
                TtsManager.shared(appContext).stop()
                if (pipeline.state.value is AssistantState.Answered) cancel()
            }
        }
    }

    internal fun agissait(etat: AssistantState, depuisMs: Long): Boolean = when (etat) {
        is AssistantState.Running -> !etat.surPlace
        is AssistantState.Done -> true
        is AssistantState.Answered -> !etat.coupableALaVoix || depuisMs < APRES_ACTION_MS
        else -> depuisMs < APRES_ACTION_MS
    }

    /** Une réponse sans suite reste le temps d'être lue, puis la carte se referme. */
    private suspend fun rangerReponse() {
        val reponse = pipeline.state.value as? AssistantState.Answered ?: return
        val lecture = if (Cartes.flux.value.isNotEmpty()) 25_000L else if (Prefs(appContext).speakReplies) 1_800L else (2_500L + reponse.reply.length * 55L).coerceAtMost(16_000L)
        // La carte ne disparaît jamais pendant qu'il parle encore.
        TtsManager.shared(appContext).awaitSilence(timeoutMs = 120_000)
        delay(lecture)
        // Une image ou la météo en plein écran se regarde le temps qu'on veut.
        Cartes.agrandie.first { it == null }
        pipeline.ranger(reponse)
    }

    /** Referme la carte une fois la phrase en cours terminée (résultat d'un raccourci). */
    fun ranger() {
        if (!::appContext.isInitialized) return
        val vu = pipeline.state.value
        scope.launch {
            TtsManager.shared(appContext).awaitSilence(timeoutMs = 60_000)
            pipeline.ranger(vu)
        }
    }

    fun choose(result: MatchResult, heard: String) = sansPhrase { pipeline.confirm(result, heard) }

    fun cancel() {
        job?.cancel()
        if (!::appContext.isInitialized) return
        TtsManager.shared(appContext).stop()
        pipeline.cancel()
    }

    /** Oui / Non aux boutons de la carte, quand l'IA demande confirmation. */
    fun confirm(yes: Boolean) {
        if (::appContext.isInitialized) pipeline.answerConfirmation(yes)
    }

    /** Repart de zéro avec l'IA (elle oublie le fil, pas ce qu'elle a mémorisé). */
    fun newConversation() {
        if (::appContext.isInitialized) pipeline.forgetConversation()
    }

    /**
     * Écoute « oui » ou « non » hors d'une conversation (propositions de Talos). `null` si rien
     * de clair, ou si une conversation occupe déjà le micro.
     */
    suspend fun ecouterOuiNon(context: Context): Boolean? {
        init(context)
        if (isBusy) return null
        val ticket = MicArbiter.borrow()
        return try {
            when (ecouterAccord({ false }, essais = 1)) {
                Accord.Oui -> true
                null -> null
                // « Non, plutôt demain » : pas maintenant.
                else -> false
            }
        } finally {
            // Une conversation a pu commencer entre-temps : c'est alors elle qui rendra le micro.
            MicArbiter.giveBack(ticket)
        }
    }

    /**
     * Écoute « oui », « non » ou « non, plutôt Luca » après une question ; `null` si rien de clair.
     * Un mot pas compris ou un temps de réflexion ne vaut pas un refus : on réécoute, les boutons
     * restent là.
     */
    private suspend fun ecouterAccord(autre: (String) -> Boolean, essais: Int = 3): Accord? {
        repeat(essais) { n ->
            TtsManager.shared(appContext).awaitSilence()
            val answer = SpeechManager(appContext).listen()
                .first { it is SpeechEvent.Final || it is SpeechEvent.Failed }
            when (answer) {
                is SpeechEvent.Final -> {
                    val entendus = (listOf(answer.best) + answer.alternatives).map { AssistantPipeline.stripWakeWord(it, listOf("talos")) }
                    OuiNon.accord(entendus)?.let { return it }
                    if (autre(entendus.first())) return Accord.Corrige(entendus)
                    if (n < essais - 1) speaker.speak("Oui ou non ?")
                }
                is SpeechEvent.Failed -> if (!answer.rienEntendu && !answer.pasCompris) return null
                else -> Unit
            }
        }
        return null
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

    private var preteA = 0L
    internal var horloge: () -> Long = { System.nanoTime() / 1_000_000 }

    /** Depuis combien de temps le micro est prêté ; 0 s'il ne l'est pas. */
    fun preteDepuisMs(): Long = if (borrowed) horloge() - preteA else 0L

    /** L'emprunteur a disparu sans rendre le micro. */
    fun reprendre() = giveBack(tour)

    /** Numéro du dernier emprunt : seul le dernier à avoir pris le micro peut le rendre. */
    private var tour = 0

    fun register(value: Holder) {
        holder = value
        if (borrowed) value.pause()
    }

    fun unregister(value: Holder) {
        if (holder === value) holder = null
    }

    /** @return un ticket, à redonner à [giveBack] */
    fun borrow(): Int {
        tour++
        borrowed = true
        preteA = horloge()
        holder?.pause()
        return tour
    }

    /** Vrai si personne n'a pris le micro depuis [ticket]. */
    fun tient(ticket: Int): Boolean = borrowed && ticket == tour

    /**
     * Rend le micro à la détection. Sans effet si un autre l'a pris entre-temps : relancer Talos
     * pendant qu'il répondait rouvrait la détection par-dessus l'écoute, et il n'entendait rien.
     */
    fun giveBack(ticket: Int = tour) {
        if (!tient(ticket)) return
        borrowed = false
        holder?.resume()
    }
}
