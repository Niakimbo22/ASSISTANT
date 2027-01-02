package com.nico.assistant.core.session

import android.content.Context
import android.util.Log
import com.nico.assistant.core.discussion.Discussion
import com.nico.assistant.core.ecoute.Ecoutes
import com.nico.assistant.core.ecoute.OreilleTelephone
import com.nico.assistant.core.interruption.EcouteInterruption
import com.nico.assistant.core.executor.Speaker
import com.nico.assistant.core.matching.MatchResult
import com.nico.assistant.core.matching.TextNormalizer
import com.nico.assistant.core.pipeline.AssistantPipeline
import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.core.pipeline.Coupure
import com.nico.assistant.core.pipeline.Suite
import com.nico.assistant.data.model.Automation
import com.nico.assistant.core.stt.SpeechEvent
import com.nico.assistant.core.stt.SpeechManager
import com.nico.assistant.core.stt.Vocabulaire
import com.nico.assistant.core.voix.MicroEcouteurs
import com.nico.assistant.core.voix.MoteurPartage
import com.nico.assistant.core.voix.RelaisMicro
import com.nico.assistant.core.wake.JournalReveils
import com.nico.assistant.ia.ModeInterruption
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.ia.TalosIa
import com.nico.assistant.ia.gemini.Reseau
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

    /** Le temps de lire une petite question avant que le micro ne se rouvre. */
    private const val LIRE_LA_QUESTION_MS = 1_200L
    private const val QUESTION_COURTE = 120

    /** Entre la fin de sa phrase et la réouverture du micro. */
    private const val TEMPS_MORT_MS = 350L

    /** Environ quatre secondes de parole. */
    private const val REPONSE_COURTE = 60

    /** Une appli met un instant à s'ouvrir après l'action de Talos. */
    private const val APRES_ACTION_MS = 4_000L
    private const val FIN_DE_PHRASE_MS = 6_000L

    /** Une recette complète se dit en deux ou trois minutes. */
    private const val REPONSE_MAX_MS = 15 * 60_000L

    /** Une réponse à suivre (recette, étapes) reste affichée le temps de s'en servir un peu. */
    private const val LONGUE_REPONSE = 280
    private const val LECTURE_LONGUE_MS = 90_000L

    /** Après trop de fausses alertes, seul un toucher coupe encore cette réponse. */
    private const val ALERTES_MAX = 3
    private const val EXIGENCE = 0.08f

    /** « J'appelle Angelina en haut-parleur. » : au-delà, la voix est en panne et l'appel n'attend plus. */
    private const val PHRASE_MAX_MS = 7_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private lateinit var appContext: Context

    private val pipeline: AssistantPipeline by lazy {
        AssistantPipeline.create(appContext, speaker, voiceYesNo = { autre -> ecouterAccordSiVoix(autre) }, auClavier = { _ecrit.value }, phraseRecue = { if (enTexte) _ecrit.value = true })
    }

    /** Il tape, ou vient d'ouvrir le clavier : inutile d'écouter sa réponse. */
    private val tape = MutableStateFlow(false)

    /** Demandé depuis le bouton des écouteurs, le téléphone dans la poche : la réponse se dit, quel que soit le mode. */
    private var sansEcran = false

    /** Mode Texte : on lui parle, il répond par écrit. */
    private val enTexte get() = !sansEcran && !Prefs(appContext).speakReplies

    private val _ecrit = MutableStateFlow(false)

    /** La réponse s'écrit : Talos se tait et la carte reste ouverte. Toujours au clavier ; à la voix, en mode Texte. */
    val ecrit: StateFlow<Boolean> = _ecrit.asStateFlow()

    private val _lecture = MutableStateFlow<String?>(null)

    /** La réponse écrite que Talos est en train de lire, à la demande. */
    val lecture: StateFlow<String?> = _lecture.asStateFlow()
    private var lecteur: Job? = null

    /** Ce qu'il vient de taper, pour réessayer. */
    private var dernierTexte = ""

    /** La demande que Talos est en train de traiter, tapée ou dite. */
    private val _demande = MutableStateFlow("")
    val demande: StateFlow<String> = _demande.asStateFlow()

    /** Respecte le réglage « Réponses à voix haute ». */
    private val speaker = object : Speaker {
        private val tts get() = TtsManager.shared(appContext)
        private val aVoixHaute get() = !_ecrit.value && (sansEcran || Prefs(appContext).speakReplies)

        override fun speak(text: String) {
            if (aVoixHaute) tts.speak(text)
        }

        override fun ajouter(text: String) {
            if (aVoixHaute) tts.ajouter(text)
        }

        override fun finir() = tts.finir()
        override fun taire() = tts.taireLaReponse()
        override fun parleEncore() = aVoixHaute && tts.aDire
        override fun patienter(texte: String) = aVoixHaute && tts.patienter(texte)
        override fun sonner() {
            if (aVoixHaute) tts.sonner()
        }
        override fun redire(phrases: List<String>) {
            if (aVoixHaute) tts.redire(phrases)
        }
        override suspend fun attendre() {
            if (aVoixHaute) tts.awaitSilence(PHRASE_MAX_MS)
        }
    }

    val state: StateFlow<AssistantState> get() = pipeline.state

    fun init(context: Context) {
        if (!::appContext.isInitialized) {
            appContext = context.applicationContext
            MoteurPartage.verifierApresPlantage(Prefs(appContext))
            OreilleTelephone.verifierApresPlantage(appContext)
            Plantages.surveiller(appContext)
            Vocabulaire.rafraichir(appContext)
            // Un schéma finit de se dessiner après la réponse : il rejoint la discussion.
            scope.launch { Cartes.flux.collect { discussion.montrer(it) } }
            // La carte s'est refermée : la prochaine fois repart à neuf.
            scope.launch {
                pipeline.state.collect {
                    if (it is AssistantState.Idle) {
                        _ecrit.value = false
                        tape.value = false
                    }
                }
            }
            scope.launch { pipeline.state.collect { if (it is AssistantState.Thinking) _demande.value = it.heard } }
            // Sa réponse était fausse, et il ne l'apprend qu'après l'avoir dite.
            scope.launch { pipeline.corrections.collect { if (!_ecrit.value && pipeline.peutSeCorriger(it)) sansPhrase { pipeline.seCorriger(it) } } }
            scope.launch { pipeline.state.collect { if (it is AssistantState.Running && !it.surPlace) derniereAction = System.currentTimeMillis() } }
        }
    }

    private val discussion get() = Discussion.de(appContext)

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
        taireLecture()
        _ecrit.value = false
        tape.value = false
        sansEcran = parEcouteurs
        val tts = TtsManager.shared(appContext)
        // Talos parlait encore : il se tait, sinon le micro l'entendrait.
        tts.stop()
        debutDePhrase = ShortArray(0)
        coupee = null
        alertes = 0
        if (Reseau.verifier(appContext)) Vocabulaire.internetAChange()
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
                RelaisMicro.jeter()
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
        while (coupe || rouvrir(current)) {
            // Un temps mort après sa phrase, comme entre deux personnes. Coupé, il réécoute aussitôt.
            if (!coupe) delay(if (_ecrit.value) LIRE_LA_QUESTION_MS else if (Ecoutes.aLesSiennes(appContext)) 0L else TEMPS_MORT_MS)
            if (tape.value) break
            _ecrit.value = false
            coupe = echange(followUp = true, lastReply = (current as? AssistantState.Answered)?.reply, parEcouteurs = ecouteurs, bip = true)
            current = pipeline.state.value
            (current as? AssistantState.Answered)?.let { derniere = it }
        }
        // Personne n'a rien ajouté : on lui laisse regarder les images, ou lire la question.
        if (current is AssistantState.Idle && !pipeline.arrete && (enTexte || Cartes.flux.value.isNotEmpty())) derniere?.let {
            pipeline.remontrer(it)
            _ecrit.value = enTexte
        }
    }

    /**
     * Le micro se rouvre-t-il tout seul ? À l'écrit, seulement si Talos vient de poser une petite
     * question : sinon la carte changerait pendant qu'on lit. Le bouton micro, lui, est toujours là.
     */
    private fun rouvrir(etat: AssistantState): Boolean {
        val reponse = (etat as? AssistantState.Answered)?.takeIf { it.followUp } ?: return false
        if (!_ecrit.value) return true
        return !tape.value && reponse.reply.length < QUESTION_COURTE && reponse.reply.trimEnd().endsWith("?")
    }

    /** Lance un raccourci sans qu'on l'ait dit : il peut poser ses questions et écouter les réponses. */
    fun essayer(context: Context, automation: Automation) {
        init(context)
        _ecrit.value = false
        tape.value = false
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
                discussion.commencer()
                faire()
                consigner(ecrit = tape.value)
                if ((pipeline.state.value as? AssistantState.Answered)?.followUp == true) laisserFinir(REPONSE_MAX_MS)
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

    /** La réponse qu'on vient de lui couper, qu'il pourra reprendre. */
    private var coupee: Coupure? = null

    /** Combien de fois cette réponse a été coupée pour rien. */
    private var alertes = 0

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
                val avortee = coupee
                coupee = null
                if (parEcouteurs && MicroEcouteurs.prendre(appContext)) {
                    if (bip) MicroEcouteurs.bip()
                }
                discussion.commencer()
                pipeline.listenAndRun(followUp, lastReply, discret, avant, avortee)
                // Reprise telle quelle, la réponse est déjà dans la discussion.
                if (pipeline.suite == Suite.RIEN || avortee?.reponse?.enCours == true) consigner(ecrit = tape.value, suite = followUp)
                if (pipeline.state.value is AssistantState.Answered) laisserFinir(REPONSE_MAX_MS)
            }
            // Demande entendue : les écouteurs repassent en bonne qualité pour la réponse.
            val retour = if (!parEcouteurs) null else launch {
                pipeline.state.first { it is AssistantState.Listening }
                pipeline.state.first { it !is AssistantState.Listening }
                MicroEcouteurs.rendre(appContext)
            }
            var aLaVoix = false
            val guet = launch {
                // Le micro sert d'abord à écouter la demande : on ne guette que pendant la réponse.
                val dite = pipeline.state.first { it is AssistantState.Answered && it.coupableALaVoix && !tropCourte(it) && tts.isSpeaking }
                Log.d(TAG, "Coupure à la voix possible (${(dite as AssistantState.Answered).reply.length} caractères)")
                // Reprise après une fausse alerte : elle compte pour la suite de la même réponse.
                alertes = if (pipeline.suite == Suite.FAUSSE_ALERTE) alertes + 1 else 0
                val ecoute = EcouteInterruption(appContext, exigence = alertes * EXIGENCE)
                ecoute.attendre(if (alertes >= ALERTES_MAX) ModeInterruption.TOUCHER else ReglagesIa(appContext).interruption, tts)
                debutDePhrase = ecoute.debut
                aLaVoix = true
                coupure.complete(Unit)
            }
            // Il préfère finir au clavier : plus question d'ouvrir le micro pour guetter sa voix.
            val clavier = launch {
                _ecrit.first { it }
                guet.cancel()
            }
            val coupe = select {
                travail.onAwait { false }
                coupure.onAwait { true }
            }
            toucher = null
            if (coupe) {
                val etat = pipeline.state.value as? AssistantState.Answered
                // D'abord la réponse en route, sinon une phrase de plus se glisserait après la coupure.
                travail.cancel()
                val reste = tts.couper()
                coupee = etat?.let { Coupure(it, reste, aLaVoix) }
                travail.join()
            }
            // Le micro doit être rendu avant que la reconnaissance vocale ne l'ouvre.
            guet.cancelAndJoin()
            clavier.cancel()
            retour?.cancel()
            coupe
        }

    /**
     * « On est mardi 22 décembre » : trop bref pour qu'on ait à le couper, et trop bref pour que
     * Talos apprenne à reconnaître son propre écho. Il se coupait lui-même. Le toucher marche toujours.
     */
    internal fun tropCourte(reponse: AssistantState.Answered): Boolean = reponse.reply.length < REPONSE_COURTE

    /**
     * Attend que Talos ait fini avant de l'écouter. Quand il tient lui-même le micro, son dernier mot
     * suffit : il fallait près d'une seconde pour qu'il réécoute, et un « oui » dit du tac au tac se perdait.
     */
    private suspend fun laisserFinir(timeoutMs: Long = 20_000) {
        val tts = TtsManager.shared(appContext)
        if (Ecoutes.aLesSiennes(appContext)) tts.attendreDernierMot(timeoutMs) else tts.awaitSilence(timeoutMs)
    }

    /** Coupe la parole à Talos d'un toucher : il se tait et réécoute. */
    fun interrompre() {
        if (_ecrit.value) return
        if (pipeline.state.value is AssistantState.Answered) toucher?.complete(Unit)
    }

    /** Dernier instant où Talos agissait sur le téléphone : l'écran a pu changer à cause de lui. */
    @Volatile
    private var derniereAction = 0L

    /**
     * L'utilisateur a quitté la carte ou l'appli : Talos se tait et arrête d'écouter. Sauf si c'est
     * lui qui vient d'ouvrir une appli : il finit alors sa courte confirmation, pas plus.
     *
     * Une discussion écrite, elle, attend dans l'appli : on part copier un texte, puis on revient.
     * @param pourDeBon la carte par-dessus les autres applis se ferme, elle ne reviendra pas
     */
    fun quitter(pourDeBon: Boolean = false) {
        if (!::appContext.isInitialized) return
        taireLecture()
        if (_ecrit.value && !pourDeBon) return
        Discussion.ouverte.value = false
        if (!agissait(pipeline.state.value, System.currentTimeMillis() - derniereAction)) return cancel()
        val enCours = job
        scope.launch {
            delay(FIN_DE_PHRASE_MS)
            // Il touche encore un interrupteur dans les réglages : coupé là, il les laisserait ouverts.
            while (job === enCours && pipeline.state.value.let { it is AssistantState.Running && !it.surPlace }) delay(250)
            if (job === enCours && !MainActivity.visible && !AssistActivity.visible) {
                TtsManager.shared(appContext).stop()
                if (_ecrit.value || pipeline.state.value is AssistantState.Answered) cancel()
            }
        }
    }

    internal fun agissait(etat: AssistantState, depuisMs: Long): Boolean = when (etat) {
        is AssistantState.Running -> !etat.surPlace
        is AssistantState.Done -> true
        is AssistantState.Answered -> !etat.coupableALaVoix || depuisMs < APRES_ACTION_MS
        is AssistantState.Ecriture -> false
        else -> depuisMs < APRES_ACTION_MS
    }

    /** Une réponse sans suite reste le temps d'être lue, puis la carte se referme. */
    private suspend fun rangerReponse() {
        val reponse = pipeline.state.value as? AssistantState.Answered ?: return
        // À l'écrit, c'est lui qui referme. Sauf « Lampe allumée », demandé à la voix : vu, et rangé.
        if (tape.value || _ecrit.value && reponse.brain != AssistantPipeline.SUR_LE_TELEPHONE) return
        val longue = !enTexte && reponse.reply.length > LONGUE_REPONSE && Prefs(appContext).texteVisible
        val lecture = if (longue) LECTURE_LONGUE_MS else if (Cartes.flux.value.isNotEmpty()) 25_000L else if (!enTexte) 1_800L else (2_500L + reponse.reply.length * 55L).coerceAtMost(16_000L)
        // La carte ne disparaît jamais pendant qu'il parle encore.
        TtsManager.shared(appContext).awaitSilence(timeoutMs = REPONSE_MAX_MS)
        val montree = if (longue) pipeline.laisser(reponse) ?: return else reponse
        delay(lecture)
        // Une image ou la météo en plein écran se regarde le temps qu'on veut.
        Cartes.agrandie.first { it == null }
        if (!tape.value) pipeline.ranger(montree)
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
        taireLecture()
        TtsManager.shared(appContext).stop()
        pipeline.cancel()
        _ecrit.value = false
        tape.value = false
    }

    // --- Au clavier ---------------------------------------------------------------

    /**
     * Ouvre le clavier sur la carte. Une réponse en cours continue, sans la voix ; une écoute s'arrête.
     * @param brouillon la phrase mal entendue, à corriger
     */
    fun clavier(context: Context, brouillon: String = "") {
        init(context)
        val etat = pipeline.state.value
        val dejaLa = tape.value
        // Il arrive pour écrire : page blanche, l'ancienne discussion ne vient pas brouiller la nouvelle.
        val arrive = etat is AssistantState.Idle || etat is AssistantState.Listening && etat.lastReply == null
        if (arrive && brouillon.isEmpty() && !Discussion.ouverte.value) pageBlanche()
        prendreLeClavier()
        taireLecture()
        if (brouillon.isEmpty() && (occupe(etat) || etat is AssistantState.Answered || etat is AssistantState.Confirming)) return
        // Le micro attendait un nom : il se ferme, les choix restent à l'écran.
        if (etat is AssistantState.Choosing) job?.cancel()
        if (brouillon.isEmpty() && (etat is AssistantState.Choosing || dejaLa && etat is AssistantState.Ecriture)) return
        job?.cancel()
        scope.launch { pipeline.prechauffer() }
        pipeline.ecrire(brouillon)
    }

    /** Il touche le champ de la carte : ce qui est affiché reste, Talos se tait et n'écoute plus. */
    fun prendreLeClavier() {
        if (!::appContext.isInitialized) return
        _ecrit.value = true
        tape.value = true
        TtsManager.shared(appContext).stop()
    }

    /** Talos travaille : la phrase suivante attend, ou on l'arrête. */
    fun occupe(etat: AssistantState): Boolean =
        etat is AssistantState.Thinking || etat is AssistantState.Running || (etat as? AssistantState.Answered)?.enCours == true

    /** Une phrase tapée : une demande, ou la réponse à la question affichée. [corrige] : elle remplace ce qu'il avait entendu. */
    fun ecrire(context: Context, texte: String, corrige: Boolean = false) {
        init(context)
        val phrase = texte.trim()
        if (phrase.isEmpty()) return
        _ecrit.value = true
        tape.value = true
        if (pipeline.repondreALaQuestion(phrase)) return
        val choix = pipeline.state.value as? AssistantState.Choosing
        choix?.let { pickAnswer(listOf(phrase), it.choices) }?.let { return choose(it, choix.heard) }
        dernierTexte = phrase
        _demande.value = phrase
        Reseau.verifier(appContext)
        job?.cancel()
        taireLecture()
        TtsManager.shared(appContext).stop()
        job = scope.launch {
            try {
                discussion.commencer()
                if (corrige) pipeline.corrigerAuClavier(phrase) else pipeline.repondreAuClavier(phrase)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                pipeline.souci(e, phrase)
            }
            consigner(ecrit = true)
        }
    }

    /** Bouton « Réessayer » : au clavier, la même phrase repart ; à la voix, il réécoute. */
    fun reessayer(context: Context) {
        if (!tape.value || dernierTexte.isEmpty()) return listen(context)
        discussion.echanges.value.lastOrNull()?.takeIf { it.souci && it.toi == dernierTexte }?.let { discussion.retirer(it.id) }
        ecrire(context, dernierTexte)
    }

    /** Arrête Talos en pleine réponse écrite, sans refermer la carte : ce qui est déjà écrit reste. */
    fun arreter() {
        if (!_ecrit.value) return cancel()
        val etat = pipeline.state.value
        job?.cancel()
        TtsManager.shared(appContext).stop()
        val dit = (etat as? AssistantState.Answered)?.reply.orEmpty()
        if (_demande.value.isNotBlank()) discussion.ajouter(_demande.value, dit.ifBlank { "Arrêté." }, souci = dit.isBlank())
        pipeline.cancel()
        _ecrit.value = true
        tape.value = true
        pipeline.ecrire(clavier = false)
    }

    /** Lit une réponse écrite à voix haute, ou se tait si c'est déjà elle. */
    fun lire(context: Context, texte: String) {
        init(context)
        val deja = _lecture.value == texte
        taireLecture()
        if (deja) return
        _lecture.value = texte
        lecteur = scope.launch {
            val tts = TtsManager.shared(appContext)
            // S'il se lit lui-même, il n'a pas à guetter son nom.
            val ticket = MicArbiter.borrow()
            try {
                tts.speak(texte)
                tts.awaitSilence(timeoutMs = 300_000)
                _lecture.value = null
            } finally {
                MicArbiter.giveBack(ticket)
            }
        }
    }

    private fun taireLecture() {
        if (_lecture.value == null) return
        lecteur?.cancel()
        _lecture.value = null
        TtsManager.shared(appContext).stop()
    }

    /**
     * Ajoute l'échange qui vient de finir à la discussion. À la voix, seulement ce qui en est
     * vraiment une : « allume la lampe » n'a rien à y faire.
     */
    private fun consigner(ecrit: Boolean, suite: Boolean = false) {
        val etat = pipeline.state.value
        val cartes = Cartes.flux.value
        // À la voix, le fil se perd au bout de quelques minutes : la discussion affichée aussi.
        if (!ecrit && !Discussion.ouverte.value && discussion.perimee(TalosIa.FIL_MS)) discussion.nouvelle()
        when (etat) {
            is AssistantState.Answered -> {
                val discute = ecrit || suite || Discussion.ouverte.value || etat.followUp || etat.brain != AssistantPipeline.SUR_LE_TELEPHONE
                if (etat.aGarder && discute) discussion.ajouter(etat.heard, etat.reply.ifBlank { "C'est fait." }, etat.riche, pourIa = etat.pourIa, cartes = cartes)
            }
            is AssistantState.Done -> if (ecrit) discussion.ajouter(etat.heard, etat.report.feedbackText(), souci = !etat.report.success, cartes = cartes)
            is AssistantState.NotUnderstood -> if (ecrit) discussion.ajouter(etat.heard, "Je n'ai pas compris.", souci = true)
            is AssistantState.Failed -> if (ecrit) discussion.ajouter(etat.heard.ifBlank { dernierTexte }, etat.message, souci = true)
            else -> Unit
        }
    }

    /** Un des boutons de la carte, quand Talos demande confirmation. */
    fun confirm(accord: Accord) {
        if (::appContext.isInitialized) pipeline.answerConfirmation(accord)
    }

    /** La discussion en cours part dans l'historique, et l'IA en oublie le fil. */
    private fun pageBlanche() {
        pipeline.forgetConversation()
        discussion.nouvelle()
    }

    /** Rouvre une ancienne discussion : l'IA en retrouve les derniers échanges. */
    fun reprendre(context: Context, id: Long) {
        init(context)
        cancel()
        pipeline.forgetConversation()
        discussion.reprendre(id)
        Discussion.historiqueOuvert.value = false
    }

    /** Depuis l'accueil : l'historique, en plein écran. */
    fun historique(context: Context) {
        init(context)
        pageBlanche()
        Discussion.historiqueOuvert.value = true
        Discussion.ouverte.value = true
    }

    /** Repart de zéro : la discussion se range et l'IA oublie le fil, pas ce qu'elle a mémorisé. */
    fun newConversation() {
        if (!::appContext.isInitialized) return
        val auClavier = _ecrit.value
        cancel()
        pageBlanche()
        Discussion.historiqueOuvert.value = false
        if (auClavier) clavier(appContext)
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
                Accord.Oui, Accord.Toujours -> true
                null -> null
                // « Non, plutôt demain » : pas maintenant.
                else -> false
            }
        } finally {
            // Une conversation a pu commencer entre-temps : c'est alors elle qui rendra le micro.
            MicArbiter.giveBack(ticket)
        }
    }

    /** Pendant un échange écrit, ou dès que le clavier s'ouvre, la question ne se répond plus à la voix. */
    private suspend fun ecouterAccordSiVoix(autre: (String) -> Boolean): Accord? = coroutineScope {
        if (tape.value) return@coroutineScope null
        val oral = async { ecouterAccord(autre) }
        val clavier = launch {
            // Il ouvre le clavier pendant la question : le micro se ferme, les boutons restent.
            tape.first { it }
            oral.cancel()
        }
        try {
            oral.await()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } finally {
            clavier.cancel()
        }
    }

    /**
     * Écoute « oui », « non » ou « non, plutôt Luca » après une question ; `null` si rien de clair.
     * Un mot pas compris ou un temps de réflexion ne vaut pas un refus : on réécoute, les boutons
     * restent là.
     */
    private suspend fun ecouterAccord(autre: (String) -> Boolean, essais: Int = 3): Accord? {
        repeat(essais) { n ->
            laisserFinir()
            val answer = SpeechManager(appContext).listen(apresTalos = true)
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
        laisserFinir()
        val answer = SpeechManager(appContext).listen(apresTalos = true)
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
