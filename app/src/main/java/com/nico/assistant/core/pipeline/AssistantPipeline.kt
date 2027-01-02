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
import com.nico.assistant.core.noms.MesMots
import com.nico.assistant.core.noms.NomsConnus
import com.nico.assistant.core.noms.Reentendus
import com.nico.assistant.core.stt.Doute
import com.nico.assistant.core.stt.SpeechManager
import com.nico.assistant.core.stt.Vocabulaire
import com.nico.assistant.data.db.ExecutionLogEntity
import com.nico.assistant.data.repo.AutomationRepository
import com.nico.assistant.core.ecoute.Ecoutes
import com.nico.assistant.core.ecoute.Ouie
import com.nico.assistant.core.session.Plantages
import com.nico.assistant.core.voix.Locuteur
import com.nico.assistant.ia.savoir.Cartes
import com.nico.assistant.ia.ChoixEcoute
import com.nico.assistant.ia.ChoixReecoute
import com.nico.assistant.ia.Confirmateur
import com.nico.assistant.ia.gemini.Reecoute
import com.nico.assistant.ia.gemini.ReecouteGemini
import com.nico.assistant.ia.EnvironnementAndroid
import com.nico.assistant.ia.ErreurCerveau
import com.nico.assistant.ia.EtapeIa
import com.nico.assistant.ia.LigneAction
import com.nico.assistant.ia.Parole
import com.nico.assistant.ia.Personnalite
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.ia.Relecture
import com.nico.assistant.ia.TalosIa
import com.nico.assistant.action.ActionResult
import com.nico.assistant.a11y.MusicAccessibilityService
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.impl.AiTaskAction
import com.nico.assistant.action.impl.ConnectBluetoothAction
import com.nico.assistant.core.apprentissage.Confiance
import com.nico.assistant.core.apprentissage.Habitudes
import com.nico.assistant.core.creation.Avancement
import com.nico.assistant.core.discussion.Discussion
import com.nico.assistant.core.creation.Compositeur
import com.nico.assistant.core.creation.Createur
import com.nico.assistant.core.creation.Creation
import com.nico.assistant.core.creation.Demande
import com.nico.assistant.core.creation.Idee
import com.nico.assistant.core.creation.Phase
import com.nico.assistant.core.creation.Progres
import com.nico.assistant.core.recette.Deroule
import com.nico.assistant.core.recette.Recit
import com.nico.assistant.core.recette.Reponses
import com.nico.assistant.core.recette.conversent
import com.nico.assistant.core.apprentissage.Reformulation
import com.nico.assistant.core.apprentissage.Repere
import com.nico.assistant.core.apprentissage.Reperes
import com.nico.assistant.core.executor.SystemSlots
import com.nico.assistant.core.moteur.Accord
import com.nico.assistant.core.moteur.Arbitrage
import com.nico.assistant.core.moteur.Commande
import com.nico.assistant.core.moteur.Comprehension
import com.nico.assistant.core.moteur.Instant
import com.nico.assistant.core.moteur.MoteurInterne
import com.nico.assistant.core.moteur.Oreille
import com.nico.assistant.core.moteur.OuiNon
import com.nico.assistant.core.moteur.Phrase
import com.nico.assistant.core.moteur.Precision
import com.nico.assistant.core.moteur.Proche
import com.nico.assistant.core.moteur.Question
import com.nico.assistant.core.moteur.Reprise
import com.nico.assistant.core.moteur.RepertoireAndroid
import com.nico.assistant.core.moteur.StyleReponse
import com.nico.assistant.core.verrou.Verrou
import com.nico.assistant.core.verrou.VerrouAndroid
import com.nico.assistant.data.model.Automation
import com.nico.assistant.shizuku.ShizukuManager
import com.nico.assistant.tts.naturelle.Patience
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Où en est l'assistant, du micro au retour vocal (spec §2). */
sealed interface AssistantState {
    data object Idle : AssistantState

    /**
     * Il va écrire. [brouillon] : la phrase à reprendre ; [malEntendu] : elle avait été dite.
     * [clavier] : l'ouvrir tout de suite.
     */
    data class Ecriture(val brouillon: String = "", val clavier: Boolean = true, val malEntendu: Boolean = false) : AssistantState

    /** @param lastReply réponse précédente de l'IA, gardée à l'écran pendant qu'on enchaîne. */
    data class Listening(val partial: String = "", val level: Float = 0f, val lastReply: String? = null) : AssistantState

    /**
     * @param brain le cerveau de l'IA qui réfléchit, `null` pour le matching des raccourcis.
     * @param progres où il en est, quand ça prend du temps
     */
    data class Thinking(val heard: String, val brain: String? = null, val progres: Progres? = null) : AssistantState

    /** Plusieurs candidates crédibles : on demande plutôt que de deviner (spec §4.4). */
    data class Choosing(val heard: String, val choices: List<MatchResult>) : AssistantState

    /** [surPlace] : une recherche ou un dessin, rien qui change l'écran. */
    data class Running(
        val name: String, val type: com.nico.assistant.action.ActionType? = null, val surPlace: Boolean = false,
        /** Ce qu'il a demandé, qui reste affiché ; `null` : [name] prend sa place. */
        val heard: String? = null
    ) : AssistantState
    data class Done(val report: ExecutionReport, val heard: String = "") : AssistantState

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
        val riche: String = "",
        /** Ce que l'IA a le droit d'en savoir ; `null` : rien. */
        val pourIa: String? = null,
        /** Faux pour quelqu'un d'autre que l'utilisateur : sa demande n'entre pas dans la discussion. */
        val aGarder: Boolean = true,
        /** Tout est dit, le micro est fermé : elle reste là pour être suivie (une recette). */
        val aSuivre: Boolean = false
    ) : AssistantState

    /** L'IA veut lancer une action sensible : elle attend un oui (bouton ou voix). */
    data class Confirming(
        val heard: String, val question: String, val detail: String? = null,
        /** On peut aussi répondre « toujours » : la question ne sera plus posée. */
        val toujours: Boolean = false
    ) : AssistantState

    /** C'est ici que le catalogue s'enrichit : on propose de créer l'automatisation manquante. */
    data class NotUnderstood(val heard: String) : AssistantState

    data class Failed(val message: String, val heard: String = "") : AssistantState
}

/**
 * Talos vient d'être coupé en pleine réponse.
 * @param reste ce qu'il n'avait pas encore dit
 * @param aLaVoix d'une voix, pas d'un toucher : si rien ne suit, c'était sans doute une fausse alerte
 */
class Coupure(val reponse: AssistantState.Answered, val reste: List<String>, val aLaVoix: Boolean)

/** Une réponse donnée vite, et fausse : [juste] est ce qu'il aurait fallu dire. */
class Correction(val phrase: String, val donnee: String, val juste: String, val quand: Long, internal val tour: Int, internal val qui: Locuteur?)

/** Ce qui s'est passé après une [Coupure]. */
enum class Suite { RIEN, FAUSSE_ALERTE, POURSUIT }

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
    /**
     * Écoute la réponse à une question ; `null` : seulement les boutons. On lui passe de quoi
     * reconnaître une correction dite sans « non » : « J'appelle Papa ? — Maman ».
     */
    private val voiceYesNo: (suspend ((String) -> Boolean) -> Accord?)? = null,
    /** Les demandes simples, comprises et faites sur le téléphone. `null` : raccourcis et IA seuls. */
    private val moteur: MoteurInterne? = null,
    private val instant: () -> Instant = { Instant(clock(), null) },
    private val style: () -> StyleReponse = { StyleReponse() },
    /** Les noms de l'utilisateur, pour rattraper ceux que le moteur vocal a écorchés. */
    private val noms: () -> NomsConnus = { NomsConnus(emptyList(), emptyList()) },
    private val verrou: Verrou = Verrou.OUVERT,
    /** Ce que l'utilisateur lui apprend. `null` : il ne retient rien. */
    private val reperes: Reperes? = null,
    private val habitudes: Habitudes? = null,
    /** Ceux qu'il appelle sans qu'on lui redemande. `null` : on demande toujours. */
    private val confiance: Confiance? = null,
    /** Transforme « quand je te dis…, tu fais… » en raccourci. `null` : seulement dans l'appli. */
    private val createur: (suspend (Demande) -> Creation)? = null,
    /** Fait réécouter une phrase mal entendue. `null` : on fait avec ce que le téléphone a écrit. */
    private val reecoute: Reecoute? = null,
    private val accordReecoute: AccordReecoute = AccordReecoute.IMPOSSIBLE,
    /** L'accord pour que Google écoute chaque phrase. */
    private val accordEcoute: AccordEcoute = AccordEcoute.IMPOSSIBLE,
    private val reentendus: Reentendus? = null,
    /** Les échanges affichés, pour reprendre une discussion là où elle en était ; reçoit vrai si la phrase est tapée. */
    private val passe: (Boolean) -> List<Pair<String, String>> = { emptyList() },
    /** Le clavier est ouvert sur la carte. */
    private val auClavier: () -> Boolean = { false },
    /** Une phrase dite vient d'être entendue en entier. */
    private val phraseRecue: () -> Unit = {},
    /** Talos a ouvert une appli, puis il a une question : sa carte revient devant. */
    private val revenir: () -> Unit = {},
    /** Talos a le droit de toucher l'écran : sans lui, un réglage ne peut que s'ouvrir. */
    private val pilotage: () -> Boolean = { true },
    /** Ce qui continue une fois la réponse dite : sa vérification. */
    private val apres: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
) {

    private val patience = Patience(speaker)

    /** Dit une fois : le répéter à chaque réglage lasserait. */
    private var pilotageDit = false

    /** Ce que l'utilisateur a décidé pour sa voix, et si Gemini est joignable. */
    interface AccordReecoute {
        val possible: Boolean
        var choix: ChoixReecoute

        companion object {
            val IMPOSSIBLE = object : AccordReecoute {
                override val possible = false
                override var choix = ChoixReecoute.NON
            }
        }
    }

    /** Le même accord, pour toutes ses phrases et pas seulement les douteuses. */
    interface AccordEcoute {
        val possible: Boolean
        var choix: ChoixEcoute

        companion object {
            val IMPOSSIBLE = object : AccordEcoute {
                override val possible = false
                override var choix = ChoixEcoute.NON
            }
        }
    }

    /** Ce que Talos avait cru entendre. La prochaine phrase s'enregistre, sans le moteur vocal qui s'est trompé. */
    private var aRedire: String? = null

    /** La phrase d'avant, telle que le moteur vocal l'a écrite. */
    private var precedente: Dite? = null

    /** Pas de réponse à « je peux faire réécouter ? » : on ne le redemande pas à chaque phrase. */
    private var accordIgnore = false
    private var ecouteIgnoree = false

    /**
     * Talos vient de demander une précision ; [conversation] : on discutait déjà avec l'IA.
     * [voix] : qui a posé la demande. Un « Angelina » tout court ne suffit pas à le reconnaître.
     */
    private data class Attente(val precision: Precision, val conversation: Boolean, val voix: Locuteur?)

    private var attente: Attente? = null

    /**
     * Le raccourci que l'utilisateur est en train d'expliquer. [question] : ce que Talos vient de
     * lui demander ; `null` : il vient de le redire en entier et attend un « oui ».
     */
    private data class Chantier(val idee: Idee, val question: String?, val voix: Locuteur?, val explications: List<String>)

    private var chantier: Chantier? = null

    private var pendingConfirmation: CompletableDeferred<Accord>? = null

    /** La dernière phrase pas comprise, et celle que l'IA ou une habitude vient de traiter. */
    private data class Dite(val phrase: String, val quand: Long)
    private var ratee: Dite? = null
    private var derniere: Dite? = null

    /** Ce qu'il vient de faire sur le téléphone, prêt à être refait. Voir [Reprise]. */
    private class AReprendre(val types: Set<ActionType>, val rate: Boolean, val quand: Long, val refaire: suspend (String, Deferred<Locuteur?>?) -> Unit)
    private var aReprendre: AReprendre? = null

    /** Qui a demandé, pendant que Talos propose plusieurs raccourcis. */
    private var voixDuChoix: Deferred<Locuteur?>? = null

    /** Les corrections qui arrivent une fois la réponse finie. Voir [seCorriger]. */
    val corrections: SharedFlow<Correction> get() = _corrections
    private val _corrections = MutableSharedFlow<Correction>(extraBufferCapacity = 1)

    /** Celle qui n'a pas pu se dire : il avait déjà repris la parole. L'IA la lui dira avec sa réponse. */
    private var aDire: Correction? = null

    /** Change à chaque demande, et quand il ferme la carte. */
    private var tour = 0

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
    suspend fun listenAndRun(followUp: Boolean = false, lastReply: String? = null, discret: Boolean = false, avant: ShortArray = ShortArray(0), coupure: Coupure? = null) {
        suite = Suite.RIEN
        // « Talos ? » tout seul : il vérifie qu'on l'écoute. On réécoute aussitôt, sans rien demander à l'IA.
        var rappels = 0
        while (ecouterUneFois(followUp, lastReply, discret, if (rappels == 0) avant else ShortArray(0), dernier = rappels == RAPPELS_MAX, coupure = coupure, rappele = rappels > 0)) rappels++
    }

    /** Coupé, a-t-il repris sa réponse ? */
    @Volatile
    var suite = Suite.RIEN
        private set

    /** Reprend la réponse là où il l'avait laissée, comme si personne n'avait rien dit. */
    private suspend fun reprendre(c: Coupure, pourquoi: Suite) {
        suite = pourquoi
        Log.i(TAG, "Il reprend sa réponse ($pourquoi, ${c.reste.size} phrases)")
        speaker.redire(c.reste)
        val brain = ia?.takeIf { it.estPrete }
        if (c.reponse.enCours && brain != null) {
            // La fin n'était pas encore écrite : l'IA la reprend, et la carte garde le début.
            _state.value = c.reponse
            return askAi(brain, c.reponse.heard, null, suite = true, consigne = "$TERMINE « … ${c.reponse.reply.takeLast(120)} »]", debut = c.reponse)
        }
        speaker.finir()
        _state.value = c.reponse.copy(enCours = false)
    }

    /** @return vrai s'il n'a dit que son nom */
    private suspend fun ecouterUneFois(followUp: Boolean, lastReply: String?, discret: Boolean, avant: ShortArray, dernier: Boolean, coupure: Coupure?, rappele: Boolean): Boolean {
        var appele = false
        _state.value = AssistantState.Listening(lastReply = lastReply)
        val redite = aRedire.takeIf { followUp }
        aRedire = null
        // Avec ses propres oreilles, rien de spécial : elles entendront mieux que celle qui s'est trompée.
        val ecoute = if (redite != null && !speech.parSesOreilles) speech.enregistrer(avant)
        else speech.listen(
            avant = avant, explication = followUp && chantier?.question != null, dictee = followUp && attente?.precision?.dictee == true,
            patienceMs = COUPE_MS.takeIf { coupure?.aLaVoix == true && !rappele }, apresTalos = followUp && coupure == null && !rappele
        )
        ecoute.collect { event ->
            when (event) {
                is SpeechEvent.Ready -> _state.value = AssistantState.Listening(lastReply = lastReply)
                is SpeechEvent.Level -> updateLevel(event.rms)
                is SpeechEvent.Partial -> updatePartial(event.text)
                is SpeechEvent.Final -> if (seulementSonNom(event.best, wakeWords())) {
                    if (dernier) _state.value = AssistantState.Idle else appele = true
                } else if (coupure == null || !apresCoupure(coupure, event)) {
                    redite?.let { retenirJuste(it, event.best, event.qui) }
                    handle(
                        event.best, event.alternatives, followUp, event.qui, event.son, event.confiance, sure = redite != null,
                        note = coupure?.let(::pasEntendu).orEmpty(), oreille = event.oreille
                    )
                } else if (Personnalite.cherche(stripWakeWord(event.best, wakeWords()))) {
                    if (dernier) _state.value = AssistantState.Idle else appele = true
                }
                is SpeechEvent.Enregistre -> entendreRedite(event.son, redite.orEmpty(), event.qui)
                is SpeechEvent.Failed -> if (coupure?.aLaVoix == true && !rappele && event.rienEntendu) {
                    reprendre(coupure, Suite.FAUSSE_ALERTE)
                } else if (event.pasCompris) {
                    speaker.speak(event.message)
                    fail(event.message)
                } else if (followUp || (discret && event.rienEntendu)) _state.value = AssistantState.Idle else fail(event.message)
            }
        }
        return appele
    }

    /**
     * Coupé, on ne lui demande pas toujours autre chose : « continue », « ok », ou la télé d'à côté.
     * @return vrai si la phrase est réglée ici
     */
    internal suspend fun apresCoupure(c: Coupure, dite: SpeechEvent.Final): Boolean {
        val phrase = stripWakeWord(dite.best, wakeWords())
        when {
            Personnalite.estUnStop(phrase) || Personnalite.estUneFin(phrase) -> {
                arrete = true
                _state.value = AssistantState.Idle
            }
            Personnalite.cherche(phrase) -> Unit
            // « Tu veux que je l'ajoute ? — Oui » : là, il répond.
            Personnalite.laisseFinir(phrase) && (Personnalite.ditDeContinuer(phrase) || !questionPosee(c)) -> reprendre(c, Suite.POURSUIT)
            // Quelqu'un d'autre parlait à côté : ce n'était pas pour lui.
            c.aLaVoix && quiParle(dite.qui) == Locuteur.AUTRE -> reprendre(c, Suite.FAUSSE_ALERTE)
            else -> return false
        }
        return true
    }

    private fun questionPosee(c: Coupure) = attente != null || chantier != null || c.reponse.reply.trimEnd(' ', '»', '*').endsWith('?')

    /** Ce que l'IA croit avoir dit, l'utilisateur ne l'a pas forcément entendu. */
    private fun pasEntendu(c: Coupure): String = c.reste.firstOrNull()?.let {
        "\n[Il vient de te couper la parole : il n'a pas entendu la fin de ta réponse, à partir de « ${it.take(80)} ». Réponds à ce qu'il dit maintenant, sans la répéter.]"
    }.orEmpty()

    /** Point d'entrée testable : ce que ferait le pipeline pour une phrase déjà transcrite. */
    suspend fun handle(
        rawHeard: String, rawAlternatives: List<String> = emptyList(), followUp: Boolean = false, qui: Deferred<Locuteur?>? = null,
        /** Le son de la phrase, si on l'a, et ce que le moteur vocal pense de sa transcription. */
        son: (() -> ShortArray)? = null, confiance: Float? = null,
        /** Déjà réécoutée : on ne doute plus. */
        sure: Boolean = false,
        /** Tapé au clavier : chaque mot est le bon. [note] : ce que l'IA doit en savoir. */
        ecrit: Boolean = false, note: String = "",
        oreille: Ouie = Ouie.ANDROID
    ) {
        if (!ecrit) phraseRecue()
        tour++
        // Sa réponse sera lue : Talos peut prendre son temps et développer.
        val aLire = ecrit || auClavier()
        // Dit d'une traite, le mot d'activation arrive parfois dans la transcription.
        val words = wakeWords()
        val noms = noms()
        val ecrite = stripWakeWord(rawHeard, words).let { if (ecrit) it else noms.corriger(it) }
        // La même phrase a déjà été mal écrite, puis comprise : inutile de la réécouter.
        val connue = if (sure || ecrit) null else reentendus?.juste(ecrite)
        val heard = connue ?: ecrite
        val avant = precedente?.takeIf { clock() - it.quand < REDITE_MS }
        precedente = Dite(ecrite, clock()).takeIf { !ecrit }
        // Les versions avec un nom connu passent en premier : ce sont les plus instructives.
        val alternatives = if (ecrit) emptyList() else (noms.variantes(heard) + rawAlternatives.map { noms.corriger(stripWakeWord(it, words)) }).distinct()
        Cartes.vider()
        arrete = false
        _state.value = AssistantState.Thinking(heard)
        Log.i(TAG, "Entendu « $heard » (+${alternatives.size} alternatives)")

        val enAttente = attente
        attente = null
        val enChantier = chantier.takeIf { followUp }
        chantier = null

        // « Stop », « tais-toi » : l'échange s'arrête là, sans rien répondre.
        if (followUp && Personnalite.estUnStop(heard)) {
            speaker.taire()
            arrete = true
            _state.value = AssistantState.Idle
            return
        }

        if (enChantier != null) return poursuivre(enChantier, heard, qui)

        // « Vas-y, rappelle-les » : avant tout le reste, sinon il prendrait ça pour un nom ou pour une question à l'IA.
        aReprendre?.takeIf { r -> clock() - r.quand < Reprise.DELAI_MS && (listOf(heard) + alternatives.take(2)).any { Reprise.reconnait(it, r.types, r.rate) } }
            ?.let { return it.refaire(heard, if (enAttente != null) heriter(qui, enAttente.voix) else qui) }

        if (followUp && enAttente != null) {
            (listOf(heard) + alternatives).firstNotNullOfOrNull { runCatching { enAttente.precision.suite(it) }.getOrNull() }
                ?.let { return agir(it, heard, heriter(qui, enAttente.voix), enAttente.conversation, reponse = true) }
        }
        if (oublierHabitude(heard, qui)) return
        // « Quand je te dis bonne nuit, coupe le son » : il explique un raccourci, il ne commande rien.
        if (createur != null && Compositeur.explique(heard) && expliquer(heard, qui)) return

        val brain = ia?.takeIf { it.estPrete }
        val outcome = engine.match(heard, alternatives)
        val compris = comprendre(heard, alternatives)
            // En pleine discussion avec l'IA, « j'ai la flemme » lui répond : ce n'est pas une réplique isolée.
            .takeUnless { followUp && brain != null && it?.pourRire == true }
        val raccourci = (outcome as? MatchOutcome.Confident)?.result
            ?.takeIf { Arbitrage.raccourciDabord(it, compris, suite = followUp, iaPrete = brain != null) }

        // Une demande comprise en entier sur le téléphone a été bien entendue. Un titre de chanson, lui,
        // passe toujours : c'est là que les mots rares se perdent. Ce qui touche à ses proches ne part pas.
        val musique = compris?.commandes?.any { it.type == ActionType.PLAY_MUSIC_SEARCH } == true
        val google = oreille == Ouie.GOOGLE
        var repete = false
        if (!sure && !ecrit && brain != null && raccourci == null && (compris == null || musique) && enAttente?.precision?.prive != true) {
            // Une phrase corrigée de mémoire est sûre, sauf s'il est en train de dire le contraire.
            val doute = Doute.chercher(ecrite, rawAlternatives.map { stripWakeWord(it, words) }, confiance, followUp, avant?.phrase)
                ?.takeIf { connue == null }
                ?.takeUnless { musique && (it == Doute.Raison.MOTS_SEULS || it == Doute.Raison.MOT_RARE) }
            if (google) {
                // Déjà écrite par la meilleure oreille. S'il se répète, c'est la réponse qui n'allait pas.
                if (doute == Doute.Raison.CORRIGE && corriger(ecrite, avant, followUp, qui, enAttente)) return
                repete = doute == Doute.Raison.REDIT
            } else if (doute != null && reentendre(doute, ecrite, rawAlternatives, avant, followUp, qui, son, enAttente)) return
        }

        // La voie rapide : un raccourci sûr, puis le moteur interne. Tout de suite, sans IA ni
        // réseau, même en pleine conversation. Le reste revient à l'IA.
        if (raccourci != null) return execute(raccourci, heard, qui)
        if (compris != null) return agir(compris, heard, qui, conversation = followUp)
        // Il a répondu à côté : redemander, ou annuler.
        if (followUp && enAttente != null) runCatching { enAttente.precision.sinon?.invoke(heard) }.getOrNull()
            ?.let { return agir(it, heard, heriter(qui, enAttente.voix), enAttente.conversation, reponse = true) }
        if (brain != null) {
            if (!ecrit) proposerLOreille(heard, qui)
            // Ce que les autres oreilles ont écrit n'aide que si la meilleure manquait.
            return askAi(
                brain, heard, qui, if (google) emptyList() else alternatives, suite = followUp, son = son, sure = sure || ecrit || google || connue != null,
                note = (if (ecrit) AU_CLAVIER else "") + (if (aLire) A_LIRE else "") + (if (repete) SE_REPETE else "") + note, pose = aLire, passe = passe(ecrit)
            )
        }
        when (outcome) {
            is MatchOutcome.Confident -> execute(outcome.result, heard, qui)
            is MatchOutcome.Ambiguous -> ask(heard, outcome.top, qui)
            MatchOutcome.NoMatch -> notUnderstood(heard)
        }
    }

    // --- Une phrase mal entendue ---------------------------------------------------

    /** « Non, j'ai dit bouc émissaire » : cette fois c'est bien écrit. Reste à oublier l'ancienne et à reprendre. */
    private suspend fun corriger(ecrite: String, avant: Dite?, suite: Boolean, qui: Deferred<Locuteur?>?, enAttente: Attente?): Boolean {
        if (quiParle(qui) == Locuteur.AUTRE) return false
        if (avant != null) reentendus?.oublier(avant.phrase)
        val phrase = Doute.apresCorrection(ecrite)?.takeUnless { Doute.corrigeSansRedire(ecrite) }
        if (phrase == null) {
            repondre(ecrite, REDIS_MOI, followUp = true)
            return true
        }
        if (avant != null) retenirJuste(avant.phrase, phrase, qui)
        attente = enAttente
        handle(phrase, followUp = suite, qui = qui, sure = true, note = SE_CORRIGE)
        return true
    }

    /** Une seule fois : Google peut-il écouter chaque phrase ? Sa voix à lui, téléphone ouvert. */
    private suspend fun proposerLOreille(heard: String, qui: Deferred<Locuteur?>?) {
        if (!accordEcoute.possible || accordEcoute.choix != ChoixEcoute.A_DEMANDER || ecouteIgnoree) return
        if (verrou.ferme || quiParle(qui) == Locuteur.AUTRE) return
        when (demander(heard, Question(DEMANDE_ECOUTE, DETAIL_ECOUTE))) {
            Accord.Oui -> accordEcoute.choix = ChoixEcoute.TOUJOURS
            // Pas de réponse : la question reviendra, mais pas à chaque phrase.
            null -> ecouteIgnoree = true
            else -> accordEcoute.choix = ChoixEcoute.NON
        }
    }

    /**
     * Fait réécouter la phrase par Gemini si on en a le son ; sinon, et seulement s'il se plaint
     * d'avoir été mal compris, la lui fait redire.
     * @return vrai si la suite est prise en main ici
     */
    private suspend fun reentendre(
        doute: Doute.Raison, ecrite: String, autres: List<String>, avant: Dite?, suite: Boolean, qui: Deferred<Locuteur?>?, son: (() -> ShortArray)?, enAttente: Attente?
    ): Boolean {
        val corrige = doute == Doute.Raison.CORRIGE
        // Ce qu'on croyait avoir appris de cette phrase était faux.
        if (corrige && avant != null && quiParle(qui) != Locuteur.AUTRE) reentendus?.oublier(avant.phrase)
        val rienARedire = corrige && Doute.corrigeSansRedire(ecrite)
        if (son == null && !corrige) return false
        if (!peutReecouter(ecrite, qui)) return false
        if (son == null || rienARedire) {
            faireRedire(ecrite, if (rienARedire) avant?.phrase.orEmpty() else ecrite)
            return true
        }
        val juste = transcrire(son(), listOf(ecrite) + autres) ?: return false
        val phrase = (if (corrige) Doute.apresCorrection(juste) else juste) ?: return false
        retenirJuste(ecrite, phrase, qui)
        if (corrige && avant != null) retenirJuste(avant.phrase, phrase, qui)
        attente = enAttente
        handle(phrase, followUp = suite, qui = qui, sure = true)
        return true
    }

    /** Sa voix à lui, téléphone ouvert, et avec son accord : demandé une fois, au premier doute. */
    private suspend fun peutReecouter(heard: String, qui: Deferred<Locuteur?>?): Boolean {
        if (reecoute == null || !accordReecoute.possible || accordReecoute.choix == ChoixReecoute.NON) return false
        if (quiParle(qui) == Locuteur.AUTRE || (verrou.ferme && !verrou.reconnait(quiParle(qui, VERROU_MS)))) return false
        if (accordReecoute.choix == ChoixReecoute.OUI) return true
        if (accordIgnore) return false
        when (demander(heard, Question(DEMANDE_REECOUTE, DETAIL_REECOUTE))) {
            Accord.Oui -> accordReecoute.choix = ChoixReecoute.OUI
            null -> accordIgnore = true
            else -> accordReecoute.choix = ChoixReecoute.NON
        }
        return accordReecoute.choix == ChoixReecoute.OUI
    }

    private suspend fun transcrire(son: ShortArray, hypotheses: List<String>): String? {
        _state.value = AssistantState.Running("Je réécoute ta phrase", surPlace = true, heard = hypotheses.firstOrNull { it.isNotBlank() })
        return runCatching { reecoute?.transcrire(son, hypotheses.filter { it.isNotBlank() }.distinct()) }
            .onFailure { if (it is CancellationException) throw it else Log.w(TAG, "Réécoute impossible", it) }
            .getOrNull()?.let { stripWakeWord(it, wakeWords()) }?.takeIf { it.isNotBlank() }
    }

    private fun faireRedire(heard: String, cru: String) {
        aRedire = cru
        repondre(heard, TalosIa.REDIS, followUp = true)
    }

    /** Il vient de redire une phrase : elle a été enregistrée, sans passer par le moteur vocal. */
    internal suspend fun entendreRedite(son: ShortArray, cru: String, qui: Deferred<Locuteur?>?) {
        val juste = transcrire(son, listOf(cru))?.let { Doute.apresCorrection(it) ?: it }
            // Hors ligne ou inaudible : la prochaine fois, le moteur vocal reprend la main.
            ?: return repondre(cru, "Je n'y arrive pas cette fois. Dis-le autrement ?", followUp = true)
        retenirJuste(cru, juste, qui)
        handle(juste, followUp = true, qui = qui, sure = true)
    }

    /** La même erreur ne se paiera pas deux fois. */
    private suspend fun retenirJuste(ecrite: String, juste: String, qui: Deferred<Locuteur?>?) {
        if (quiParle(qui) == Locuteur.AUTRE || reentendus?.retenir(ecrite, juste) != true) return
        runCatching {
            repository.log(ExecutionLogEntity(automationId = null, heardText = juste, matchScore = 1f, success = true, errorMessage = "J'avais d'abord écrit « $ecrite »", timestamp = clock()))
        }
    }

    /** Une réponse trop courte pour reconnaître sa voix vaut par la demande qui l'a précédée. */
    private suspend fun heriter(qui: Deferred<Locuteur?>?, avant: Locuteur?): Deferred<Locuteur?>? =
        if (qui == null || avant == null || quiParle(qui) == Locuteur.AUTRE) qui else CompletableDeferred(avant)

    /** « Non, pas ça » juste après : Talos avait mal appris. @return vrai s'il n'y a rien d'autre à faire */
    private suspend fun oublierHabitude(heard: String, qui: Deferred<Locuteur?>?): Boolean {
        val avant = derniere?.takeIf { clock() - it.quand < REGRET_MS }
        derniere = null
        val regret = PAS_CA.matchEntire(Phrase.normer(heard)) ?: return false
        if (avant == null || quiParle(qui) == Locuteur.AUTRE || habitudes?.oublier(avant.phrase) != true) return false
        if (regret.groupValues[1].isNotBlank()) return false
        repondre(heard, "D'accord, j'oublie cette habitude. Tu voulais quoi ?", followUp = true)
        return true
    }

    /** Une phrase dite telle quelle, sans rien faire. */
    private fun repondre(heard: String, texte: String, followUp: Boolean = false) {
        speaker.speak(texte)
        _state.value = AssistantState.Answered(heard, texte, emptyList(), SUR_LE_TELEPHONE, followUp = followUp)
    }

    /** Réponse de l'utilisateur à [AssistantState.Confirming], par bouton. */
    fun answerConfirmation(accord: Accord) {
        pendingConfirmation?.complete(accord)
    }

    // --- Au clavier -------------------------------------------------------------

    /** Talos attend la suite : la réponse à sa question, ou un réflexe qu'on lui explique. */
    private val attendLaSuite: Boolean get() = attente != null || chantier != null || ia?.enConversation == true

    /** La carte attend une phrase tapée. */
    fun ecrire(brouillon: String = "", clavier: Boolean = true) {
        _state.value = AssistantState.Ecriture(brouillon, clavier, malEntendu = brouillon.isNotEmpty() && precedente != null)
    }

    /** Une phrase tapée. Le téléphone est ouvert et c'est lui qui tient le clavier : pas de voix à reconnaître. */
    suspend fun repondreAuClavier(texte: String) = handle(texte, followUp = attendLaSuite, ecrit = true)

    /**
     * La phrase que Talos avait mal entendue, corrigée au clavier. La même erreur ne se paiera
     * pas deux fois, si les deux textes peuvent venir du même son.
     */
    suspend fun corrigerAuClavier(juste: String) {
        // Tapée elle aussi : il n'y avait rien à mieux entendre.
        val ecrite = precedente?.phrase ?: return repondreAuClavier(juste)
        if (Phrase.normer(ecrite) != Phrase.normer(juste)) {
            // Ce qu'il croyait savoir de cette phrase était faux.
            reentendus?.oublier(ecrite)
            retenirJuste(ecrite, juste, null)
        }
        // Ce qu'il attendait partait de la mauvaise phrase.
        attente = null
        chantier = null
        handle(juste, followUp = ia?.enConversation == true, ecrit = true, note = SE_CORRIGE)
    }

    /** « Oui », « non » ou « plutôt Luca », tapés sous une question. @return faux si rien n'est demandé */
    fun repondreALaQuestion(texte: String): Boolean {
        val question = pendingConfirmation ?: return false
        return question.complete(OuiNon.accord(listOf(texte)) ?: Accord.Corrige(listOf(texte)))
    }

    /** À lancer pendant que l'utilisateur parle : la réponse partira plus vite. */
    suspend fun prechauffer() {
        withContext(Dispatchers.Default) { runCatching { moteur?.prechauffer() } }
        ia?.prechauffer()
    }

    /** Oublie le fil de la conversation avec l'IA (« Nouvelle conversation »). */
    fun forgetConversation() {
        attente = null
        chantier = null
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

    /**
     * Téléphone verrouillé : l'inoffensif passe, le reste demande sa voix ou le code.
     * @return ce que Talos répond s'il ne peut pas, `null` si c'est bon
     */
    private suspend fun retenuParLeVerrou(inoffensif: Boolean, qui: Deferred<Locuteur?>?): String? {
        if (inoffensif || !verrou.ferme || verrou.reconnait(quiParle(qui, VERROU_MS))) return null
        if (!verrou.peutDemanderLeCode) return "${verrou.raison()} Déverrouille-le, puis redemande-moi."
        speaker.speak("${verrou.raison()} Déverrouille-le, et je le fais.")
        _state.value = AssistantState.Running("Déverrouille ton téléphone", surPlace = true)
        return if (verrou.deverrouiller()) null else "D'accord, je n'ai rien fait."
    }

    /** Ce que Talos refuse de faire pour cette voix, avec la phrase qui le dit. */
    private suspend fun refus(commande: Commande, qui: Deferred<Locuteur?>?): String? {
        // Choix de Nico : ses messages et sa vie ne se racontent pas à la voix de quelqu'un d'autre.
        val messages = commande.actions.any(Arbitrage::litDesMessages)
        if ((messages || commande.personnel) && quiParle(qui) == Locuteur.AUTRE) return if (messages) PAS_A_TOI else PERSONNEL
        return retenuParLeVerrou(!commande.personnel && commande.actions.all(Verrou::inoffensive), qui)
    }

    /**
     * Fait ce que le moteur interne a compris, puis demande ce qui manque.
     * @param reponse la phrase répond à une question de Talos : ce qu'elle lui apprend est sûr
     */
    private suspend fun agir(compris: Comprehension, heard: String, qui: Deferred<Locuteur?>?, conversation: Boolean, reponse: Boolean = false) {
        val etapes = mutableListOf<LigneAction>()
        val reponses = mutableListOf<String>()
        val aDire = mutableListOf<String>()
        var dejaDit = false
        var toutVaBien = true
        var ecranQuitte = false
        /** Une commande annulée par lui ; une commande que Talos n'a pas le droit de faire. */
        var annule = false
        var refuse = false
        /** « non, dis-lui plutôt que… » quand seule l'IA peut comprendre la suite. */
        var pourIa: String? = null
        /** Ce que le raccourci confie à l'IA, une fois tout le reste fait. */
        val consignes = mutableListOf<String>()
        /** Ce qui a vraiment été tenté, pour « recommence ». */
        val tentees = mutableListOf<Commande>()

        var prive = false
        var question = compris.question
        // Dit en réponse à sa question, c'est sûr, même s'il annule ensuite l'appel.
        if (reponse) retenir(compris.apprend, qui)

        val file = ArrayDeque(compris.commandes)
        while (file.isNotEmpty()) {
            val commande = file.removeFirst()
            val non = refus(commande, qui)
            if (non != null) {
                etapes += LigneAction(commande.libelle, commande.type, false, "Refusé")
                reponses += non
                aDire += non
                toutVaBien = false
                refuse = true
                // Un refus suffit : le reste attendra le même déverrouillage.
                if (verrou.ferme) break
                continue
            }
            if (commande.type == ActionType.AI_TASK) {
                consignes += commande.actions.first().params[AiTaskAction.PARAM_CONSIGNE].orEmpty()
                continue
            }
            if (commande.actions.any(Arbitrage::litDesMessages)) prive = true
            val confirmation = commande.confirmation
            if (confirmation != null) {
                val accord = confirm(heard, confirmation, qui) { commande.corriger?.invoke(it) != null }
                if (accord is Accord.Corrige) {
                    val nouveau = corriger(commande, accord.quoi)
                    if (nouveau != null) {
                        // La nouvelle commande repose sa propre question.
                        nouveau.commandes.asReversed().forEach(file::addFirst)
                        question = nouveau.question ?: question
                        retenir(nouveau.apprend, qui)
                        continue
                    }
                    if (ia?.estPrete == true && file.isEmpty() && aDire.isEmpty()) {
                        ia.noter(heard, "${confirmation.texte} Il a répondu non.", quiParle(qui))
                        pourIa = accord.quoi.first()
                        break
                    }
                }
                if (accord != Accord.Oui) {
                    etapes += LigneAction(commande.libelle, commande.type, false, "Annulé")
                    // Il vient de dire non : il le sait.
                    reponses += ANNULE
                    toutVaBien = false
                    annule = true
                    continue
                }
            }
            if (commande.actions.isEmpty()) {
                reponses += commande.reponse
                aDire += commande.reponse
                journal(heard)
                continue
            }
            if (commande.direAvant) {
                // La question vient de dire qui on appelle, et il a dit oui : la sonnerie suffit.
                if (confirmation == null) {
                    Chrono.premiersMots(SUR_LE_TELEPHONE)
                    speaker.ajouter(commande.reponse)
                    speaker.finir()
                    // La sonnerie part après le dernier mot, pas au milieu.
                    speaker.attendre()
                    dejaDit = true
                }
            }
            // Notre carte n'a rien à faire sur la capture d'écran.
            _state.value = if (commande.type == ActionType.TAKE_SCREENSHOT) AssistantState.Idle else AssistantState.Running(commande.libelle, commande.type, heard = heard)
            val rapport = executor.run(
                Automation(name = commande.libelle, actions = commande.actions),
                heardText = heard,
                checkConditions = false
            )
            val ok = rapport.succeeded > 0
            val raison = rapport.errorMessage ?: "ça n'a pas marché"
            etapes += LigneAction(commande.libelle, commande.type, ok, if (ok) "" else raison)
            tentees += commande
            if (!ok) commande.siRate?.invoke(raison)?.let { question = it }
            if (!ok && commande.bloquante) {
                file.clear()
                consignes.clear()
                question = null
            }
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
            val repli = if (ok) rapport.outcomes.firstNotNullOfOrNull { (it.result as? ActionResult.Success)?.message }?.let(::repli)
                // « Respawn » : que le mode avion soit déjà coupé n'intéresse personne.
                ?.takeUnless { commande.sansMots && " déjà " in it } else null
            if (commande.type in TalosIa.QUITTENT_L_ECRAN || repli != null) ecranQuitte = true
            val reponse = if (!ok) phraseEchec(raison) else repli ?: commande.reponse
            reponses += reponse
            if (!ok || repli != null || (!commande.sansMots && !commande.direAvant)) aDire += reponse
            if (!ok || repli != null) toutVaBien = false
        }

        if (toutVaBien) compris.replique?.let {
            reponses += it
            aDire += it
            if (compris.pourRire) journal(heard)
        }
        if (tentees.isNotEmpty()) tentees.filterNot { it.duMoment }.let { ordres ->
            aReprendre = if (ordres.isEmpty()) null else AReprendre(ordres.mapNotNull { it.type }.toSet(), !toutVaBien, clock()) { dit, voix ->
                agir(Comprehension(ordres, replique = compris.replique), dit, voix, conversation = false)
            }
        }
        pourIa?.let { return askAi(ia!!, it, qui, suite = true) }
        if (consignes.isNotEmpty() && question == null && !refuse && !annule) {
            val brain = ia?.takeIf { it.estPrete }
            val deja = aDire.filter { it.isNotBlank() }.joinToString(" ")
            if (brain != null) {
                if (deja.isNotEmpty()) speaker.ajouter(deja)
                if (!prive) reponses.filter { it.isNotBlank() }.joinToString(" ").takeIf { it.isNotEmpty() }?.let { brain.noter(heard, it, quiParle(qui)) }
                return askAi(brain, heard, qui, suite = true, consigne = CONSIGNE + consignes.joinToString(" Puis : "))
            }
            reponses += SANS_CERVEAU
            aDire += SANS_CERVEAU
            toutVaBien = false
        }
        if (!reponse && !refuse && !annule) retenir(compris.apprend, qui)
        if (toutVaBien && quiParle(qui) != Locuteur.AUTRE) compris.oublie.forEach { reperes?.oublier(it) }
        if (question == null && toutVaBien && !ecranQuitte && etapes.isNotEmpty()) question = redite(heard)
        val aDemander = question
        val faits = reponses.filter { it.isNotBlank() }.joinToString(" ")
        if (aDemander != null && !refuse) {
            val non = if (aDemander.prive && quiParle(qui) == Locuteur.AUTRE) PERSONNEL else retenuParLeVerrou(aDemander.inoffensive, qui)
            val texte = non ?: aDemander.question
            if (non == null) attente = Attente(aDemander, conversation, quiParle(qui)) else question = null
            // Une appli est passée devant : sans la carte, on ne verrait pas la question.
            if (non == null && ecranQuitte) revenir()
            reponses += texte
            aDire += texte
        } else question = null
        if (aDire.isNotEmpty()) {
            val texte = aDire.filter { it.isNotBlank() }.joinToString(" ")
            val simple = toutVaBien && compris.replique == null && compris.commandes.none { it.type?.repond == true } && question == null && !dejaDit && etapes.isNotEmpty()
            Chrono.premiersMots(SUR_LE_TELEPHONE)
            speaker.ajouter(if (simple) style().habiller(texte) else texte)
            dejaDit = true
        }
        if (dejaDit) speaker.finir()
        // Une action réussie sans un mot termine l'échange : rouvrir le micro couvrirait la musique.
        val sansMots = !dejaDit && etapes.isNotEmpty()
        derniere = Dite(heard, clock())
        // Un ordre isolé termine l'échange ; en pleine conversation, elle continue.
        // Le contenu des messages reste sur le téléphone : l'IA sait seulement qu'ils ont été lus.
        // Elle apprend aussi ce que Talos vient de demander, sinon « vers sept heures » ne lui dit rien.
        // Ses proches et ses adresses non plus : ce qu'il vient d'en dire ne part pas chez Google.
        val secret = compris.apprend.isNotEmpty() || compris.oublie.isNotEmpty() || question?.prive == true || compris.commandes.any { it.personnel }
        val su = if (secret) "" else listOfNotNull((if (prive) MESSAGES_LUS else faits).takeIf { faits.isNotEmpty() }, question?.question).joinToString(" ")
        val enchainer = conversation && toutVaBien && !sansMots && !ecranQuitte && ia?.conversationSuivie == true && !Personnalite.estUneFin(heard)
        _state.value = AssistantState.Answered(
            heard, reponses.filter { it.isNotBlank() }.joinToString(" "), etapes, SUR_LE_TELEPHONE,
            followUp = question != null || enchainer, coupableALaVoix = !ecranQuitte,
            pourIa = su.ifEmpty { null }, aGarder = quiParle(qui) != Locuteur.AUTRE
        )
        if (su.isNotEmpty()) ia?.takeIf { it.estPrete }?.noter(heard, su, quiParle(qui))
    }

    /** « non, plutôt Luca », « non, mets un minuteur » : ce qu'il voulait à la place. */
    private suspend fun corriger(commande: Commande, quoi: List<String>): Comprehension? =
        quoi.firstNotNullOfOrNull { runCatching { commande.corriger?.invoke(it) }.getOrNull() }
            ?: (if (commande.type == ActionType.CALL_NUMBER) comprendre("appelle ${quoi.first()}", emptyList()) else null)
            ?: comprendre(quoi.first(), quoi.drop(1))

    /** Garde ce qu'il vient d'apprendre, si c'est bien lui qui parle. */
    private suspend fun retenir(appris: List<Repere>, qui: Deferred<Locuteur?>?) {
        if (appris.isEmpty() || quiParle(qui) == Locuteur.AUTRE) return
        appris.forEach { reperes?.apprendre(it) }
    }

    /** Pas compris, puis redit autrement : faut-il retenir la première phrase ? */
    private fun redite(heard: String): Precision? {
        val avant = ratee?.takeIf { clock() - it.quand < Reformulation.DELAI_MS } ?: return null
        ratee = null
        return if (reperes == null) null else Reformulation.proposer(avant.phrase, heard)
    }

    /** Une raison qui est déjà une phrase (« Le SMS n'est pas parti : pas de réseau. ») se dit telle quelle. */
    private fun phraseEchec(raison: String): String =
        if (raison.trimEnd().endsWith('.')) raison.trim() else "Je n'ai pas pu : ${raison.replaceFirstChar { it.lowercase() }}."

    /** Ce que disent les actions quand elles n'ont pu qu'ouvrir un écran. */
    private fun repli(message: String): String? = when {
        message == "Composeur pré-rempli" -> "Le numéro est prêt, appuie pour appeler."
        message == "SMS pré-rempli" -> "Le message est prêt, appuie sur envoyer."
        message.startsWith("Autorise ") -> "$message, puis redemande-moi."
        message.startsWith("${ConnectBluetoothAction.A_TOUCHER} ") -> "$message."
        message.startsWith("Fenêtre ") -> "Touche Autoriser, et c'est fait."
        " déjà " in message && DEJA.containsMatchIn(message) -> "$message."
        message.startsWith("Panneau ") || message.startsWith("Réglages ") -> "Je t'ai ouvert l'écran, touche l'interrupteur." + if (pilotage() || pilotageDit) "" else PILOTAGE.also { pilotageDit = true }
        else -> null
    }

    /** Qui a parlé : calculé pendant la transcription ; s'il tarde, on fait comme dans le doute. */
    private suspend fun quiParle(qui: Deferred<Locuteur?>?, attendre: Long = QUI_MS): Locuteur? = qui?.let {
        withTimeoutOrNull(attendre) { it.await() to true }?.let { r -> r.first } ?: if (it.isCompleted) null else Locuteur.INCERTAIN
    }

    private suspend fun askAi(
        brain: TalosIa, entendu: String, qui: Deferred<Locuteur?>?, variantes: List<String> = emptyList(), suite: Boolean = false, consigne: String? = null,
        son: (() -> ShortArray)? = null, sure: Boolean = false, note: String = "", pose: Boolean = false, passe: List<Pair<String, String>> = emptyList(),
        /** Le début de la réponse, déjà à l'écran : la suite s'y ajoute. */
        debut: AssistantState.Answered? = null
    ) {
        // Ce qui suit se passe avec l'IA : « recommence » s'adressera à elle.
        aReprendre = null
        // Devient la vraie phrase si l'IA la fait réécouter.
        var heard = entendu
        if (debut == null) _state.value = AssistantState.Thinking(heard, brain.cerveauProbable)
        var cerveau = brain.cerveauProbable.orEmpty()
        val ferme = verrou.ferme
        val locuteur = quiParle(qui, if (ferme) VERROU_MS else QUI_MS)
        val restreint = ferme && !verrou.reconnait(locuteur)
        var ecranQuitte = false
        val dit = StringBuilder()
        val riche = StringBuilder()
        fun ecrite() = listOfNotNull(debut?.reply, dit.toString()).filter { it.isNotBlank() }.joinToString(" ")
        fun enrichie(suite: String) = if (debut == null) suite else debut.riche.ifBlank { debut.reply }.trimEnd() + "\n" + suite.trimStart()
        val echange = currentCoroutineContext().job
        // À la voix, un blanc fait croire qu'il n'a pas entendu.
        val meuble = if (auClavier()) null else CoroutineScope(currentCoroutineContext()).launch { meubler() }
        val parole = object : Parole {
            override fun affiche(brut: String) {
                riche.append(brut)
            }

            override fun phrase(texte: String) {
                // Coupé entre-temps : les phrases encore en route ne comptent plus.
                if (!echange.isActive) return
                meuble?.cancel()
                if (dit.isNotEmpty()) dit.append(' ')
                dit.append(texte)
                speaker.ajouter(texte)
                _state.value = AssistantState.Answered(heard, ecrite(), emptyList(), cerveau, followUp = false, enCours = true, coupableALaVoix = !ecranQuitte, riche = enrichie(riche.toString()))
            }

            override fun annuler() {
                dit.clear()
                riche.clear()
                speaker.taire()
            }
        }
        val premierCerveau = cerveau
        var lache: EtapeIa.Relais? = null
        try {
            val result = brain.traiter(
                phrase = consigne ?: heard,
                suivi = { step ->
                    dit.clear()
                    riche.clear()
                    // Une recherche peut être longue : là, il continue de faire patienter.
                    if (step is EtapeIa.Agit && !step.surPlace) meuble?.cancel()
                    _state.value = when (step) {
                        is EtapeIa.Relais -> {
                            lache = step
                            _state.value
                        }
                        is EtapeIa.Reflechit -> {
                            // Gemma prend le relais, bien plus lentement : autant le dire.
                            if (step.cerveau != premierCerveau && premierCerveau == TalosIa.NOM_GEMINI && !auClavier()) {
                                speaker.ajouter(if (lache?.erreur?.type == ErreurCerveau.Type.QUOTA) RELAIS_QUOTA else RELAIS)
                            }
                            cerveau = step.cerveau
                            debut ?: AssistantState.Thinking(heard, step.cerveau)
                        }
                        is EtapeIa.Agit -> {
                            if (step.type in TalosIa.QUITTENT_L_ECRAN) ecranQuitte = true
                            AssistantState.Running(step.libelle, step.type, step.surPlace, heard)
                        }
                    }
                },
                confirmateur = Confirmateur { confirm(heard, it, qui) },
                parole = parole,
                qui = locuteur,
                variantes = variantes,
                verrouille = restreint,
                reecouter = {
                    if (sure || consigne != null) heard
                    else if (!peutReecouter(heard, qui) || son == null) null
                    else transcrire(son(), listOf(heard) + variantes)?.also {
                        retenirJuste(entendu, it, qui)
                        heard = it
                    }
                },
                note = enRetard() + note,
                pose = pose,
                passe = passe,
                enchaine = suite && consigne == null
            )
            // Il a quand même répondu, mais l'historique garde pourquoi Gemini, lui, ne l'a pas fait.
            lache?.let { journalMiss(heard, 0f, "${it.cerveau} n'a pas répondu : ${raison(it.erreur)}") }
            if (!result.dejaDit && !result.muet) speaker.ajouter(result.texte)
            val aLui = !restreint && locuteur != Locuteur.AUTRE
            val appris = aLui && !suite && habitudes?.observer(heard, result.lances) == true
            if (appris && !ecranQuitte && !result.muet) speaker.ajouter(JE_RETIENS)
            val erreur = if (result.aRelire && debut == null && !auClavier()) relire(brain, heard, result.texte, locuteur) else null
            if (erreur != null) {
                speaker.ajouter(erreur)
                brain.noter(heard, erreur, locuteur)
            }
            speaker.finir()
            derniere = Dite(heard, clock()).takeIf { aLui }
            ratee = Dite(heard, clock()).takeIf { aLui && result.lances.isEmpty() && PAS_COMPRIS.containsMatchIn(Phrase.normer(result.texte)) }
            // Il va répéter : autant ne pas confier la même phrase au moteur vocal qui vient de la rater.
            if ((result.aRedire || (ratee != null && result.relancer)) && !sure && accordReecoute.possible && accordReecoute.choix == ChoixReecoute.OUI && !restreint && aLui) aRedire = entendu
            _state.value = AssistantState.Answered(
                heard, listOfNotNull(debut?.reply, result.texte, erreur, JE_RETIENS.takeIf { appris }).joinToString(" "), debut?.steps.orEmpty() + result.actions, if (restreint) "${result.cerveau} · verrouillé" else if (brain.avecInvite) "${result.cerveau} · invité" else if (result.surTelephone) SUR_LE_TELEPHONE else result.cerveau, result.relancer, coupableALaVoix = !ecranQuitte, riche = enrichie(if (result.riche.isNotEmpty()) listOfNotNull(result.riche, erreur, JE_RETIENS.takeIf { appris }).joinToString("\n\n") else if (debut == null) "" else result.texte),
                pourIa = listOfNotNull(result.connu, erreur).joinToString(" "), aGarder = aLui
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e !is ErreurCerveau) return souci(e, heard)
            Log.w(TAG, "IA indisponible : ${e.message}")
            journalMiss(heard, 0f, "IA : ${raison(e)}")
            // À la suite : « Gemini ne répond pas… », s'il le dit encore, va jusqu'au bout.
            speaker.ajouter(e.message ?: "Je n'arrive pas à réfléchir")
            speaker.finir()
            _state.value = AssistantState.Failed(e.message ?: "L'IA ne répond pas", heard)
        } finally {
            meuble?.cancel()
        }
    }

    /** Il n'a rien à dire pour l'instant : un son ou une courte phrase, de loin en loin. Rien pendant qu'il attend un oui. */
    private suspend fun meubler() = patience.meubler(
        silence = { !speaker.parleEncore() && _state.value.let { it is AssistantState.Thinking || it is AssistantState.Running && it.surPlace } },
        cherche = { _state.value is AssistantState.Running }
    )

    /**
     * Un modèle plus malin relit ce qu'il vient de dire. L'avis arrive souvent pendant qu'il parle encore : la
     * correction vient dans la foulée. Sinon, elle passera par [corrections].
     * @return la phrase à ajouter, ou `null`
     */
    private suspend fun relire(brain: TalosIa, heard: String, donnee: String, qui: Locuteur?): String? {
        // Tout de suite : le fil de la conversation se lit ici, avant qu'une autre phrase ne le change.
        val avis = apres.async(start = CoroutineStart.UNDISPATCHED) { brain.relire(heard, donnee) }
        val cetteFois = tour
        while (!avis.isCompleted && speaker.parleEncore()) delay(40)
        withTimeoutOrNull(RELECTURE_FINIE_MS) { avis.join() }
        if (avis.isCompleted) return avis.await()?.let { Relecture.dire(donnee, it) }
        apres.launch { avis.await()?.let { _corrections.emit(Correction(heard, donnee, it, clock(), cetteFois, qui)) } }
        return null
    }

    /** Rien d'autre n'a commencé depuis : il peut se corriger tout de suite. Sinon, l'IA le fera avec sa prochaine réponse. */
    fun peutSeCorriger(c: Correction): Boolean {
        val etat = _state.value
        val libre = c.tour == tour && !arrete && when (etat) {
            is AssistantState.Idle -> true
            is AssistantState.Answered -> etat.heard == c.phrase && !etat.enCours
            // Le micro s'est rouvert, mais il n'a encore rien dit.
            is AssistantState.Listening -> etat.lastReply != null && etat.partial.isBlank()
            else -> false
        }
        aDire = c.takeUnless { libre }
        return libre
    }

    /** « Je me corrige… » : la réponse est déjà dite, celle-ci la remplace. */
    fun seCorriger(c: Correction) {
        val ecoutait = _state.value is AssistantState.Listening
        val texte = Relecture.dire(c.donnee, c.juste)
        speaker.speak(texte)
        ia?.noter(c.phrase, texte, c.qui)
        _state.value = AssistantState.Answered(c.phrase, texte, emptyList(), TalosIa.NOM_GEMINI, followUp = ecoutait, pourIa = texte, aGarder = c.qui != Locuteur.AUTRE)
    }

    private fun enRetard(): String = aDire?.takeIf { clock() - it.quand < EN_RETARD_MS }
        ?.let { "\n[Ta réponse d'avant, à « ${it.phrase} », était fausse. La bonne : ${it.juste} Commence par le lui dire en une phrase, puis réponds à ce qu'il dit maintenant.]" }.orEmpty().also { aDire = null }

    /**
     * Demande un oui : boutons de la carte et, si possible, réponse à voix haute.
     * @param autre reconnaît une correction dite sans « non »
     */
    private suspend fun confirm(heard: String, question: Question, qui: Deferred<Locuteur?>?, autre: (String) -> Boolean = { false }): Accord {
        // La voix d'un autre ne profite pas de sa confiance, et n'en donne pas.
        val proche = question.appel?.takeIf { confiance != null && quiParle(qui) != Locuteur.AUTRE }
            ?: return demander(heard, question, autre) ?: Accord.Non
        if (confiance!!.acquise(proche)) {
            // Il sait qui on appelle avant que ça sonne, et peut encore arrêter.
            _state.value = AssistantState.Running("Appel", ActionType.CALL_NUMBER, heard = heard)
            speaker.speak(question.texte.trimEnd('?', ' ', '\u00a0') + ".")
            speaker.attendre()
            return Accord.Oui
        }
        // À l'écran, le bouton le dit déjà.
        val dite = if (confiance.aProposer(proche)) "${question.texte} ${offre(proche)}" else question.texte
        val accord = demander(heard, question, autre, toujours = true, dite = dite) ?: return Accord.Non
        when (accord) {
            Accord.Toujours -> confiance.accorder(proche)
            Accord.Oui -> confiance.noter(proche)
            else -> return accord
        }
        return Accord.Oui
    }

    private fun offre(p: Proche) = "Réponds « toujours », et je ne te demanderai plus pour ${p.nom}."

    /**
     * @param dite la question à voix haute, si elle en dit plus que l'écran
     * @param toujours il peut aussi répondre « toujours » ; sinon, c'est un simple oui
     * @return `null` s'il n'a pas répondu
     */
    private suspend fun demander(heard: String, question: Question, autre: (String) -> Boolean = { false }, toujours: Boolean = false, dite: String = question.texte): Accord? {
        val answer = CompletableDeferred<Accord>()
        pendingConfirmation = answer
        speaker.speak(dite)
        _state.value = AssistantState.Confirming(heard, question.texte, question.detail, toujours)
        return try {
            coroutineScope {
                val byVoice = voiceYesNo?.let { listen -> launch { listen(autre)?.let { answer.complete(it) } } }
                var accord = withTimeoutOrNull(CONFIRM_TIMEOUT_MS) { answer.await() }
                // Il écrit : on lui laisse le temps, la carte reste ouverte.
                while (accord == null && auClavier()) accord = withTimeoutOrNull(CONFIRM_TIMEOUT_MS) { answer.await() }
                byVoice?.cancel()
                if (accord == Accord.Toujours && !toujours) Accord.Oui else accord
            }
        } finally {
            pendingConfirmation = null
        }
    }

    /** Choix fait par l'utilisateur dans l'état [AssistantState.Choosing]. */
    suspend fun confirm(result: MatchResult, heard: String) {
        execute(result, heard, voixDuChoix)
    }

    /** Referme la carte si elle montre encore [vu] (l'utilisateur a pu relancer Talos entre-temps). */
    fun ranger(vu: AssistantState) {
        _state.compareAndSet(vu, AssistantState.Idle)
    }

    /** La réponse est dite en entier, elle reste affichée. @return ce que montre la carte, ou `null` si elle a changé entre-temps */
    fun laisser(reponse: AssistantState.Answered): AssistantState.Answered? =
        reponse.copy(aSuivre = true, followUp = false).takeIf { _state.compareAndSet(reponse, it) }

    /** L'utilisateur a dit « stop » : rien à remontrer. */
    @Volatile
    var arrete = false
        private set

    /** Le micro s'est rouvert pour rien : la réponse et ses images reviennent, le temps d'être regardées. */
    fun remontrer(reponse: AssistantState.Answered) {
        _state.compareAndSet(AssistantState.Idle, reponse.copy(followUp = false, enCours = false))
    }

    fun cancel() {
        tour++
        Cartes.vider()
        pendingConfirmation?.complete(Accord.Non)
        attente = null
        chantier = null
        aRedire = null
        _state.value = AssistantState.Idle
    }

    /** « Tester maintenant » sur un raccourci qui pose des questions : il faut une vraie conversation. */
    suspend fun essayer(automation: Automation) {
        Cartes.vider()
        arrete = false
        tour++
        attente = null
        chantier = null
        execute(MatchResult(automation, emptyMap(), 1f), automation.phrases.firstOrNull() ?: automation.name, essai = true)
    }

    private suspend fun execute(result: MatchResult, heard: String, qui: Deferred<Locuteur?>? = null, essai: Boolean = false) {
        val automation = result.automation
        val converse = automation.actions.conversent()
        val prive = Arbitrage.litDesMessages(automation, repository::getById)
        if (prive && quiParle(qui) == Locuteur.AUTRE) return repondre(heard, PAS_A_TOI)
        retenuParLeVerrou(Arbitrage.inoffensif(automation, repository::getById), qui)?.let { return repondre(heard, it) }
        // Un raccourci qui parle demande son « oui » au moment d'appeler ou d'écrire, pas avant.
        val engagement = if (converse) null else Arbitrage.engagement(automation, repository::getById)
        val question = engagement?.let { Arbitrage.question(automation, it, result.slots) }
            ?: Question("Je lance « ${automation.name} » ?").takeIf { automation.confirmBeforeRun }
        val accord = question?.let { confirm(heard, it, qui) } ?: Accord.Oui
        if (accord is Accord.Corrige) {
            comprendre(accord.quoi.first(), accord.quoi.drop(1))?.let { return agir(it, heard, qui, conversation = false) }
            ia?.takeIf { it.estPrete }?.let { brain ->
                brain.noter(heard, "${question!!.texte} Il a répondu non.", quiParle(qui))
                return askAi(brain, accord.quoi.first(), qui, suite = true)
            }
        }
        if (accord != Accord.Oui) {
            _state.value = AssistantState.Answered(heard, ANNULE, emptyList(), SUR_LE_TELEPHONE, followUp = false)
            return
        }
        if (converse) return derouler(result, heard, qui, essai)
        _state.value = AssistantState.Running(automation.name, heard = heard)
        Log.i(TAG, "Exécution de « ${automation.name} » (score ${result.score})")

        val report = executor.run(
            automation = automation,
            slots = result.slots,
            heardText = heard,
            matchScore = result.score
        )
        // La chaîne a peut-être déjà parlé (« Bonne nuit ») : un « OK » lui couperait la parole.
        // Celui livré avec l'appli annonce « Je mets… » alors que la musique joue déjà.
        report.texteADire().takeUnless { report.success && Arbitrage.estLivre(automation) && automation.actions.all { it.type.seVoit } }.orEmpty().takeIf { it.isNotBlank() }?.let(speaker::speak)
        _state.value = AssistantState.Done(report, heard)
        aReprendre = AReprendre(automation.actions.map { it.type }.toSet(), !report.success, clock()) { dit, voix -> execute(result, dit, voix) }
        ia?.takeIf { it.estPrete }?.noter(heard, if (prive) MESSAGES_LUS else report.feedbackText(), quiParle(qui))
    }

    /** Un raccourci qui pose des questions ou confie une consigne à l'IA : il se déroule en parlant. */
    private suspend fun derouler(result: MatchResult, heard: String, qui: Deferred<Locuteur?>?, essai: Boolean) {
        val automation = result.automation
        // À vide : seulement ses conditions, ses mots captés et sa ligne de journal.
        val garde = executor.run(automation.copy(actions = emptyList()), result.slots, heard, result.score, checkConditions = !essai)
        if (garde.blockedBy != null) return repondre(heard, garde.feedbackText())
        if (!essai) runCatching { repository.markRun(automation.id, clock()) }
        agir(Deroule.comprendre(automation.actions, garde.slots, automation.feedbackText), heard, qui, conversation = false)
    }

    // --- Un raccourci expliqué à la voix -----------------------------------------

    /** @return faux si ce n'était finalement pas un raccourci : la phrase suit son chemin habituel */
    private suspend fun expliquer(heard: String, qui: Deferred<Locuteur?>?): Boolean {
        if (quiParle(qui) == Locuteur.AUTRE) {
            repondre(heard, PERSONNEL)
            return true
        }
        retenuParLeVerrou(false, qui)?.let {
            repondre(heard, it)
            return true
        }
        if (Compositeur.annonce(heard)) {
            // Rien à réfléchir : il va expliquer.
            chantier = Chantier(Idee(null, emptyList()), VAS_Y, quiParle(qui), emptyList())
            repondre(heard, VAS_Y, followUp = true)
            return true
        }
        return batir(Demande(heard, vite = true), heard, quiParle(qui))
    }

    /** Talos réfléchit à l'explication, puis redit ce qu'il a compris, ou demande ce qui manque. */
    private suspend fun batir(demande: Demande, heard: String, voix: Locuteur?): Boolean {
        _state.value = AssistantState.Thinking(heard, ia?.cerveauProbable)
        val phase = MutableStateFlow(Phase.REFLEXION)
        val creation = coroutineScope {
            val attente = launch { Avancement.de(demande, phase).flux().collect { _state.value = AssistantState.Thinking(heard, ia?.cerveauProbable, it) } }
            // Rapide, il répond directement. Sinon, il fait patienter au lieu de laisser un blanc.
            val meuble = launch { meubler() }
            createur!!(demande.copy(suivi = { phase.value = it })).also {
                attente.cancel()
                meuble.cancel()
            }
        }
        val avant = demande.actuel
        val idee = when {
            avant == null || creation.remplace -> creation.idee
            else -> avant.copy(phrase = avant.phrase ?: creation.idee.phrase, actions = avant.actions + creation.idee.actions)
        }
        if (idee.actions.isEmpty() && idee.question == null) {
            // « Quand je dis ça, elle râle » : il racontait sa vie.
            if (avant == null && creation.remarque == null) return false
            if (avant != null) chantier = Chantier(avant, demande.question, voix, demande.avant)
            repondre(heard, creation.remarque ?: "Je n'ai pas compris. Redis-moi autrement ?", followUp = avant != null)
            return true
        }
        val question = idee.question ?: if (idee.phrase == null) QUELLE_PHRASE else null
        chantier = Chantier(idee.copy(question = null), question, voix, demande.avant + demande.texte)
        val limite = idee.incompris.takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = "Je ne sais pas faire : ", postfix = ". ") { "« $it »" }.orEmpty()
        repondre(heard, limite + (question ?: "${Recit.raconter(listOfNotNull(idee.phrase), idee.actions, idee.conditions)} $BIEN_CA"), followUp = true)
        return true
    }

    private suspend fun poursuivre(avant: Chantier, heard: String, qui: Deferred<Locuteur?>?) {
        val voix = heriter(qui, avant.voix)?.let { quiParle(it) }
        if (voix == Locuteur.AUTRE) return repondre(heard, PERSONNEL)
        if (Reponses.annule(heard)) return repondre(heard, "D'accord, on laisse tomber.")
        if (avant.question == QUELLE_PHRASE) {
            val idee = avant.idee.copy(phrase = heard.trim().trimEnd('.', '!').lowercase())
            chantier = Chantier(idee, null, avant.voix, avant.explications)
            return repondre(heard, "${Recit.raconter(listOfNotNull(idee.phrase), idee.actions, idee.conditions)} $BIEN_CA", followUp = true)
        }
        if (avant.question == null) when (OuiNon.accord(listOf(heard))) {
            Accord.Oui -> {
                val phrase = avant.idee.phrase.orEmpty()
                repository.save(Automation(name = phrase.replaceFirstChar { it.uppercase() }.take(40), phrases = listOf(phrase), conditions = avant.idee.conditions, actions = avant.idee.actions))
                return repondre(heard, "C'est enregistré. Dis « $phrase » quand tu veux.")
            }
            Accord.Non -> {
                chantier = avant
                return repondre(heard, "D'accord. Qu'est-ce que je change ?", followUp = true)
            }
            else -> Unit
        }
        val commence = avant.idee.takeIf { it.actions.isNotEmpty() || it.phrase != null }
        batir(Demande(heard, commence, avant.question.takeIf { it != VAS_Y }, avant.explications, vite = true), heard, avant.voix)
    }

    private fun ask(heard: String, choices: List<MatchResult>, qui: Deferred<Locuteur?>?) {
        voixDuChoix = qui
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
        ratee = Dite(heard, clock())
        journalMiss(heard, 0f, "NoMatch")
        _state.value = AssistantState.NotUnderstood(heard)
    }

    /** Une erreur que personne n'avait prévue : on le dit et on la note, l'appli continue. */
    suspend fun souci(e: Throwable, heard: String = "") {
        Log.e(TAG, "Erreur imprévue", e)
        journalMiss(heard, 0f, "Souci interne : ${Plantages.resumer(e)}")
        speaker.taire()
        speaker.speak(SOUCI)
        _state.value = AssistantState.Failed(SOUCI, heard)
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
        currentCoroutineContext().ensureActive()
    }

    /** Un échec de reconnaissance mérite une ligne de journal autant qu'une exécution ratée. */
    private fun raison(e: ErreurCerveau): String =
        e.message + e.cause?.message?.takeIf { c -> DETAILS.any(c::startsWith) }?.let { " ($it)" }.orEmpty()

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
        // Arrêté pendant l'écriture du journal : l'échange suivant est déjà à l'écran, on n'y touche plus.
        currentCoroutineContext().ensureActive()
    }

    companion object {
        private const val TAG = "NICO_MATCH"
        private const val QUI_MS = 700L

        private const val RAPPELS_MAX = 2

        /** Coupé d'une voix, puis plus rien : au-delà de ce blanc, il reprend sa phrase. */
        private const val COUPE_MS = 3_000L

        internal fun seulementSonNom(texte: String, noms: List<String>): Boolean {
            val n = Phrase.normer(texte).removePrefix("dis ").removePrefix("hey ").removePrefix("ok ")
            return n.isNotEmpty() && (noms.any { Phrase.normer(it).removePrefix("hey ") == n } || (' ' !in n && Oreille.estTalos(n)))
        }

        /** Au-delà, il parle d'autre chose. */
        private const val REDITE_MS = 45_000L
        internal const val DEMANDE_ECOUTE = "D'abord, une question : je peux t'écouter avec Google à chaque phrase ? Je te comprendrai bien mieux."
        internal const val DETAIL_ECOUTE = "Ta voix part chez Google pendant que tu me parles, avec les noms de tes contacts, jamais leurs numéros. Avec une clé gratuite, Google peut s'en servir pour améliorer ses produits. Ça se change dans les réglages."
        private const val REDIS_MOI = "Pardon. Redis-moi ?"
        internal const val DEMANDE_REECOUTE = "J'ai un doute sur ce que j'ai entendu. Dans ces cas-là, je peux faire réécouter ta phrase à Google ?"
        internal const val DETAIL_REECOUTE = "Ta voix ne part que dans ces moments-là. Avec une clé gratuite, Google peut s'en servir pour améliorer ses produits. Ça se change dans les réglages."
        private const val ANNULE = "D'accord, j'annule."
        private const val VAS_Y = "Vas-y, explique-moi. Qu'est-ce que tu me diras, et qu'est-ce que je dois faire ?"

        private const val RELAIS = "Gemini ne répond pas, je réfléchis tout seul."
        private const val RELAIS_QUOTA = "J'ai épuisé Gemini pour l'instant, je réfléchis tout seul."

        /** Il vient de finir sa phrase : l'avis est peut-être à un souffle d'arriver. */
        private const val RELECTURE_FINIE_MS = 250L

        /** Après une minute, revenir sur une vieille réponse étonnerait plus que ça n'aiderait. */
        private const val EN_RETARD_MS = 60_000L

        /** Un détail technique utile à l'historique, pas n'importe quel message d'exception. */
        private val DETAILS = listOf("code ", "muet, ", "coupure, ")
        private const val BIEN_CA = "C'est bien ça ?"
        private const val QUELLE_PHRASE = "D'accord. Et qu'est-ce que tu me diras pour le lancer ?"
        private const val SANS_CERVEAU = "Pour la suite, il me faut Gemini. Ajoute-le dans Réglages, Intelligence."
        private const val CONSIGNE = "[Je lance un réflexe que j'ai créé. Fais maintenant ce qu'il demande, avec tes outils, sans m'expliquer la consigne. Pose-moi une question seulement si elle est nécessaire.] "
        private const val TERMINE = "[On t'a interrompu par erreur. Termine ta réponse, sans rien répéter ni rien annoncer ; si elle était finie, réponds seulement « Voilà. ». Il a entendu jusqu'à :"
        private const val AU_CLAVIER = "\n[Il t'écrit au clavier : ses mots sont les bons, à part une faute de frappe.]"
        private const val A_LIRE = "\n[Ta réponse sera lue à l'écran, pas dite à voix haute : prends le temps d'être juste, et développe un peu plus si la question le mérite.]"
        private const val SE_REPETE = "\n[Il redit presque la même phrase : ta réponse d'avant n'allait pas. Comprends-la autrement, et ne redonne pas la même réponse.]"
        private const val SE_CORRIGE = "\n[Tu avais mal entendu sa phrase d'avant, il la corrige : réponds à celle-ci, sans en reparler.]"
        private const val PAS_A_TOI = "Je ne lis ces messages qu'à leur propriétaire."
        private const val MESSAGES_LUS = EnvironnementAndroid.MESSAGES_LUS

        /** Affiché à la place du nom de l'IA quand elle n'a servi à rien. */
        const val SUR_LE_TELEPHONE = "Sur le téléphone"
        private const val SOUCI = "J'ai eu un souci. Redemande-moi ?"

        /** Le temps de relire un long message à voix haute, puis d'y réfléchir. */
        private const val CONFIRM_TIMEOUT_MS = 45_000L

        /** Le temps de reconnaître la voix, quand elle seule décide. */
        private const val VERROU_MS = 3_000L

        /** Après ce délai, « non, pas ça » parle d'autre chose. */
        private const val REGRET_MS = 90_000L
        private const val PERSONNEL = "Ça, c'est personnel. Je ne le fais que pour mon propriétaire."
        private const val PILOTAGE = " Pour que je le fasse tout seul, active « Pilotage de l'écran » dans mes réglages, Autorisations."
        private val DEJA = Regex("(?:activée?s?|coupée?s?|remis)$")
        private const val JE_RETIENS = "Je retiens : la prochaine fois, ce sera direct."

        private val PAS_CA = Regex("(?:(?:non|nan|mais non|talos) )*(?:c est |c etait )?pas (?:du tout )?(?:ca|ce que je (?:voulais|veux|t ai demande|voulais dire))(?: du tout)?(?: que je (?:voulais|veux))?(?: talos)?(.*)")
        private val PAS_COMPRIS = Regex("\\b(?:pas (?:bien |tout a fait |vraiment )?(?:compris|sur d avoir compris|saisi)|reformule|que (?:veux|voulais) tu dire|tu peux repeter)\\b")

        /** Lit un oui ou un non dans ce qu'a entendu le micro ; `null` si ce n'est ni l'un ni l'autre. */
        fun readYesNo(heard: List<String>): Boolean? = OuiNon.lire(heard)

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
        fun create(context: Context, speaker: Speaker, auClavier: () -> Boolean = { false }, phraseRecue: () -> Unit = {}, voiceYesNo: (suspend ((String) -> Boolean) -> Accord?)? = null): AssistantPipeline {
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
                noms = { Vocabulaire.noms(context) },
                verrou = VerrouAndroid(context),
                reperes = Reperes.de(context),
                habitudes = Habitudes(context),
                confiance = Confiance(context),
                createur = Createur(context).let { c -> { demande -> c.creer(demande) } },
                reecoute = Reecoute { son, hypotheses ->
                    ReecouteGemini(ReglagesIa(context).cleGemini, mots = { MesMots.de(context).mots.value.map { it.ecrit } + Reentendus.de(context).mots() }).transcrire(son, hypotheses)
                },
                accordReecoute = object : AccordReecoute {
                    override val possible get() = ReglagesIa(context).geminiPossible && Vocabulaire.internet(context)
                    override var choix
                        get() = ReglagesIa(context).reecoute
                        set(value) { ReglagesIa(context).reecoute = value }
                },
                accordEcoute = object : AccordEcoute {
                    override val possible get() = Ecoutes.possible(context)
                    override var choix
                        get() = ReglagesIa(context).ecoute
                        set(value) {
                            ReglagesIa(context).ecoute = value
                            // Un oui pour tout vaut aussi pour les phrases douteuses.
                            if (value == ChoixEcoute.TOUJOURS) ReglagesIa(context).reecoute = ChoixReecoute.OUI
                        }
                },
                reentendus = Reentendus.de(context),
                passe = { ecrit -> if (ecrit || Discussion.ouverte.value) Discussion.de(context).pourIa() else emptyList() },
                auClavier = auClavier,
                phraseRecue = phraseRecue,
                revenir = { com.nico.assistant.ui.assist.AssistActivity.montrer(context.applicationContext) },
                pilotage = MusicAccessibilityService::isRunning
            )
        }
    }
}
