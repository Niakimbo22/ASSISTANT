package com.nico.assistant.core.recette

import com.nico.assistant.action.ActionRegistry
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.impl.AskAction
import com.nico.assistant.action.impl.CallNumberAction
import com.nico.assistant.action.impl.NcosMessagesAction
import com.nico.assistant.action.impl.SendSmsAction
import com.nico.assistant.action.impl.SpeakAction
import com.nico.assistant.core.executor.SlotResolver
import com.nico.assistant.core.moteur.Arbitrage
import com.nico.assistant.core.moteur.Commande
import com.nico.assistant.core.moteur.Comprehension
import com.nico.assistant.core.moteur.ContactTel
import com.nico.assistant.core.moteur.Precision
import com.nico.assistant.core.moteur.Proche
import com.nico.assistant.core.moteur.Question
import com.nico.assistant.core.verrou.Verrou
import com.nico.assistant.data.model.ActionSpec

/**
 * Un raccourci qui parle, traduit pour la conversation : ce qui se fait tout de suite, puis la
 * question à poser, dont chaque réponse mène à la suite.
 */
internal object Deroule {

    /**
     * @param slots les mots captés dans la phrase, l'heure, la batterie…
     * @param finale ce que Talos doit dire à la fin, si l'utilisateur l'a choisi
     */
    fun comprendre(actions: List<ActionSpec>, slots: Map<String, String> = emptyMap(), finale: String? = null): Comprehension {
        val i = actions.indexOfFirst { it.type == ActionType.ASK }
        if (i < 0) return Comprehension(commandes(actions, slots, finale?.takeIf { it.isNotBlank() }, suit = false))
        // Ce qui est confié à l'IA attend la réponse : on ne lui parle pas de deux choses à la fois.
        val (confiees, avant) = actions.take(i).partition { it.type == ActionType.AI_TASK }
        val apres = confiees + actions.drop(i + 1)
        return Comprehension(commandes(avant, slots, null, suit = true), poser(actions[i], apres, slots, finale))
    }

    private fun poser(question: ActionSpec, apres: List<ActionSpec>, slots: Map<String, String>, finale: String?): Precision {
        val choix = question.choix
        val texte = SlotResolver.resolve(question.params[AskAction.PARAM_QUESTION].orEmpty(), slots)
        val inoffensive = (choix.flatMap { it.actions } + apres).flatMap { it.toutes() }.all(Verrou::inoffensive)
        fun suivre(c: Choix): Comprehension = comprendre(c.actions + apres, slots, finale)
            .let { if (it.commandes.isEmpty() && it.question == null) it.copy(commandes = listOf(Commande("Réponse", reponse = "D'accord."))) else it }

        fun precision(dit: String, encore: Boolean): Precision = Precision(
            dit, inoffensive = inoffensive,
            sinon = { reponse ->
                val autrement = choix.firstOrNull { it.autrement }
                when {
                    Reponses.annule(reponse) -> Comprehension(Commande("Annulé", reponse = "D'accord, j'annule."))
                    autrement != null -> suivre(autrement)
                    encore -> Comprehension(precision("Je n'ai pas saisi. ${proposer(choix)} ?", encore = false))
                    else -> Comprehension(Commande("Annulé", reponse = "Je n'ai pas compris ta réponse, donc je n'ai rien fait."))
                }
            }
        ) { reponse -> Reponses.choisir(choix, reponse)?.let(::suivre) }
        return precision(texte, encore = true)
    }

    private fun proposer(choix: List<Choix>): String =
        choix.filterNot { it.autrement }.joinToString(" ou ") { c -> c.si.first { it.isNotBlank() } }.replaceFirstChar { it.uppercase() }

    /** @param suit une question arrive juste après : inutile de conclure par « C'est fait » */
    private fun commandes(actions: List<ActionSpec>, slots: Map<String, String>, finale: String?, suit: Boolean): List<Commande> {
        val liste = actions.map { a ->
            val action = a.copy(params = SlotResolver.resolveAll(a.params, slots))
            val nom = ActionRegistry.find(a.type)?.label ?: a.type.name
            val dit = Recit.fait(action)
            when {
                action.type == ActionType.SPEAK && action.delayMsBefore == 0L -> Commande(nom, reponse = action.params[SpeakAction.PARAM_TEXT].orEmpty())
                action.type == ActionType.CALL_NUMBER ->
                    Commande(nom, listOf(action), "J'appelle ${Recit.qui(action).orEmpty()}.", confirmation = verification(action), direAvant = true, bloquante = action.critical)
                else -> Commande(nom, listOf(action), dit.orEmpty(), muette = dit == null || finale != null, confirmation = verification(action), bloquante = action.critical)
            }
        }
        if (finale != null) return liste + Commande("Réponse", reponse = SlotResolver.resolve(finale, slots))
        val derniere = liste.lastOrNull() ?: return liste
        val parle = liste.all { it.actions.isNotEmpty() && it.sansMots && it.type?.seVoit == true } || liste.any { !it.muette || it.type == ActionType.AI_TASK || it.type?.repond == true }
        return if (suit || parle) liste else liste.dropLast(1) + derniere.copy(reponse = "C'est fait.", muette = false)
    }

    /** Rien ne part vers quelqu'un sans un « oui », même demandé par un raccourci. */
    private fun verification(a: ActionSpec): Question? {
        val video = a.type == ActionType.NCOS_MESSAGES && a.params[NcosMessagesAction.PARAM_COMMAND] == NcosMessagesAction.VIDEO
        if (a.type !in Arbitrage.ENGAGENT && !video) return null
        val qui = Recit.qui(a).orEmpty()
        val numero = a.params[CallNumberAction.PARAM_NUMBER]
        return Question(
            when (a.type) {
                ActionType.CALL_NUMBER -> "J'appelle $qui ?"
                ActionType.SEND_SMS -> "J'envoie à $qui : « ${a.params[SendSmsAction.PARAM_MESSAGE].orEmpty()} » ?"
                ActionType.OPEN_WHATSAPP_CHAT -> "J'écris à $qui sur WhatsApp ?"
                else -> "J'appelle $qui en vidéo ?"
            },
            numero?.takeIf { it != qui && it.isNotBlank() },
            Proche(qui, ContactTel(qui, numero.orEmpty()).cle).takeIf { a.type == ActionType.CALL_NUMBER }
        )
    }
}
