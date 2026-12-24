package com.nico.assistant.core.moteur

import com.nico.assistant.core.matching.MatchEngine
import com.nico.assistant.core.matching.MatchResult
import com.nico.assistant.core.matching.SlotExtractor
import com.nico.assistant.core.matching.TextNormalizer
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.impl.CallNumberAction
import com.nico.assistant.action.impl.NcosMessagesAction
import com.nico.assistant.action.impl.PlayMusicSearchAction
import com.nico.assistant.action.impl.RunAutomationAction
import com.nico.assistant.core.executor.SlotResolver
import com.nico.assistant.core.recette.toutes
import com.nico.assistant.core.verrou.Verrou
import com.nico.assistant.data.model.ActionSpec
import com.nico.assistant.data.model.Automation
import com.nico.assistant.data.seed.SeedAutomations

/**
 * Raccourci ou moteur interne ? Ce que l'utilisateur a créé lui-même passe d'abord. Mais un
 * raccourci à trou très large (« mets {titre} ») attraperait « mets un minuteur » : dans ce cas,
 * et pour les raccourcis livrés avec l'app, le moteur comprend mieux.
 */
internal object Arbitrage {

    private val livres = SeedAutomations.all().associateBy { it.name }

    /** Livré avec l'app et jamais modifié (l'appli musique choisie ne compte pas). */
    fun estLivre(a: Automation): Boolean {
        val origine = livres[a.name] ?: return false
        fun actions(x: Automation) = x.actions.map { it.type to it.params - PlayMusicSearchAction.PARAM_APP }
        return a.phrases == origine.phrases && a.feedbackText == origine.feedbackText &&
            a.conditions.isEmpty() && actions(a) == actions(origine)
    }

    /** Toutes ses phrases à trou ne tiennent qu'à un mot : « mets {titre} », « ouvre {app} ». */
    private fun tresLarge(a: Automation) = a.phrases.map(TextNormalizer::normalize).filter(SlotExtractor::hasSlots)
        .all { TextNormalizer.tokenize(SlotExtractor.skeleton(it)).size <= 1 }

    /**
     * @param compris ce que le moteur a compris de la même phrase
     * @param suite la phrase continue une conversation
     */
    fun raccourciDabord(r: MatchResult, compris: Comprehension?, suite: Boolean, iaPrete: Boolean): Boolean {
        val capture = (r.slots.keys - MatchEngine.SLOT_TEXTE).isNotEmpty()
        val livre = estLivre(r.automation)
        if (compris != null) return when {
            livre -> false
            !capture -> r.score >= 0.95f
            else -> !tresLarge(r.automation) || (compris.question == null && compris.commandes.all { it.libre })
        }
        if (!iaPrete) return true
        // Le moteur n'a pas voulu de « appelle-moi Chef » : le raccourci « appelle {contact} » non plus.
        if (livre && capture) return false
        return !suite || (if (capture) !tresLarge(r.automation) else r.score >= 0.85f)
    }

    /** Agit auprès d'autres gens au nom de l'utilisateur. */
    val ENGAGENT = setOf(ActionType.CALL_NUMBER, ActionType.SEND_SMS, ActionType.OPEN_WHATSAPP_CHAT)

    /**
     * L'action par laquelle ce raccourci appelle ou écrit à quelqu'un, lui-même ou par un autre
     * raccourci qu'il lance.
     */
    suspend fun engagement(a: Automation, parId: suspend (String) -> Automation?): ActionSpec? =
        chercher(a, parId) { it.type in ENGAGENT || it.commandeMessages == NcosMessagesAction.VIDEO }

    /** Ce raccourci dit le contenu de messages privés, lui-même ou par un autre qu'il lance. */
    suspend fun litDesMessages(a: Automation, parId: suspend (String) -> Automation?): Boolean =
        chercher(a, parId, 0, ::litDesMessages) != null

    /** Tout ce que fait ce raccourci peut se faire téléphone verrouillé. */
    suspend fun inoffensif(a: Automation, parId: suspend (String) -> Automation?): Boolean =
        chercher(a, parId) { it.type != ActionType.RUN_AUTOMATION && !Verrou.inoffensive(it) } == null

    fun litDesMessages(action: ActionSpec): Boolean = action.commandeMessages in NcosMessagesAction.LISENT

    private val ActionSpec.commandeMessages: String?
        get() = if (type != ActionType.NCOS_MESSAGES) null else params[NcosMessagesAction.PARAM_COMMAND]?.takeIf { it.isNotBlank() } ?: NcosMessagesAction.NON_LUS

    private suspend fun chercher(a: Automation, parId: suspend (String) -> Automation?, profondeur: Int = 0, voulue: (ActionSpec) -> Boolean): ActionSpec? {
        for (action in a.actions.flatMap { it.toutes() }) {
            if (voulue(action)) return action
            if (action.type == ActionType.RUN_AUTOMATION && profondeur < 5) {
                val autre = action.params[RunAutomationAction.PARAM_AUTOMATION_ID]?.let { parId(it) } ?: continue
                chercher(autre, parId, profondeur + 1, voulue)?.let { return it }
            }
        }
        return null
    }

    /** « Je lance « Urgence » pour Papa ? » */
    fun question(a: Automation, engagement: ActionSpec, slots: Map<String, String>): Question {
        fun param(cle: String) = engagement.params[cle]?.let { SlotResolver.resolve(it, slots) }?.takeIf { it.isNotBlank() }
        val qui = param(CallNumberAction.PARAM_CONTACT) ?: param(CallNumberAction.PARAM_NUMBER)
        return Question("Je lance « ${a.name} »${qui?.let { " pour $it" }.orEmpty()} ?")
    }

    /** Appli musique d'un raccourci, quand elle n'est pas choisie dans les réglages. */
    fun musique(raccourcis: List<Automation>): String? = raccourcis.asSequence().flatMap { it.actions }
        .filter { it.type == ActionType.PLAY_MUSIC_SEARCH }
        .mapNotNull { it.params[PlayMusicSearchAction.PARAM_APP] }
        .firstOrNull { it.isNotBlank() && '{' !in it }
}
