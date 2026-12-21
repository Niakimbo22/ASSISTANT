package com.nico.assistant.action.impl

import android.os.Bundle
import com.nico.assistant.action.Action
import com.nico.assistant.action.ActionCategory
import com.nico.assistant.action.ActionResult
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.Backend
import com.nico.assistant.action.ParamSpec
import com.nico.assistant.action.ParamType
import com.nico.assistant.core.executor.ExecutionContext
import com.nico.assistant.core.moteur.Phrase
import com.nico.assistant.core.moteur.Quantites
import com.nico.assistant.ncos.AppNcos
import com.nico.assistant.ncos.ClientNcos
import com.nico.assistant.ncos.RetourNcos

/** Base des actions NC.OS : une appli, une commande. Le message du résultat est ce que Talos dit. */
abstract class NcosAction(val app: AppNcos) : Action {

    override val backend = Backend.INTENT

    /** Une appli qui démarre et va chercher la météo prend plus que les 10 s habituelles. */
    override fun timeoutMs(params: Map<String, String>): Long = 20_000L

    protected suspend fun demander(ctx: ExecutionContext, demande: String, parametres: Bundle = Bundle()): ActionResult =
        when (val r = ClientNcos.demander(ctx.context, app, demande, parametres)) {
            is RetourNcos.Reponse -> if (r.ok) ActionResult.Success(r.texte) else ActionResult.Failure(r.texte)
            is RetourNcos.Impossible -> ActionResult.Failure(r.raison)
            RetourNcos.SansReponse -> ActionResult.Failure("${app.titre} ne répond pas.")
        }

    companion object {
        const val PARAM_COMMAND = "command"
    }
}

/** Décrocher, refuser, haut-parleur… par Dial. */
class NcosAppelsAction : NcosAction(AppNcos.DIAL) {

    override val type = ActionType.NCOS_APPELS
    override val label = "Appel en cours (Dial)"
    override val category = ActionCategory.COMMUNICATION
    override val description = "Décrocher, refuser, raccrocher, voir les appels manqués"

    override val paramsSchema = listOf(
        ParamSpec(
            key = PARAM_COMMAND, label = "Commande", type = ParamType.ENUM, default = DECROCHER,
            options = listOf(
                DECROCHER to "Décrocher", DECROCHER_HP to "Décrocher en haut-parleur", REFUSER to "Refuser", RACCROCHER to "Raccrocher",
                HP_ON to "Activer le haut-parleur", HP_OFF to "Couper le haut-parleur", MUET_ON to "Couper mon micro", MUET_OFF to "Rouvrir mon micro",
                ATTENTE to "Mettre en attente", REPRENDRE to "Reprendre l'appel", QUI to "Qui appelle", MANQUES to "Appels manqués"
            )
        ),
        ParamSpec(key = PARAM_MESSAGE, label = "Message envoyé en refusant", type = ParamType.TEXT, required = false)
    )

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        fun actif(oui: Boolean) = Bundle().apply { putBoolean(ClientNcos.ACTIF, oui) }
        return when (params[PARAM_COMMAND]) {
            DECROCHER -> demander(ctx, "decrocher")
            DECROCHER_HP -> demander(ctx, "decrocher", actif(true))
            REFUSER -> demander(ctx, "refuser", Bundle().apply { params.required(PARAM_MESSAGE)?.let { putString(ClientNcos.MESSAGE, it) } })
            RACCROCHER -> demander(ctx, "raccrocher")
            HP_ON, HP_OFF -> demander(ctx, "hautParleur", actif(params[PARAM_COMMAND] == HP_ON))
            MUET_ON, MUET_OFF -> demander(ctx, "muet", actif(params[PARAM_COMMAND] == MUET_ON))
            ATTENTE, REPRENDRE -> demander(ctx, "attente", actif(params[PARAM_COMMAND] == ATTENTE))
            QUI -> demander(ctx, "qui")
            MANQUES -> demander(ctx, "manques")
            else -> ActionResult.Failure("Commande d'appel inconnue")
        }
    }

    companion object {
        const val PARAM_COMMAND = NcosAction.PARAM_COMMAND
        const val PARAM_MESSAGE = "message"
        const val DECROCHER = "decrocher"
        const val DECROCHER_HP = "decrocher_haut_parleur"
        const val REFUSER = "refuser"
        const val RACCROCHER = "raccrocher"
        const val HP_ON = "haut_parleur_on"
        const val HP_OFF = "haut_parleur_off"
        const val MUET_ON = "micro_off"
        const val MUET_OFF = "micro_on"
        const val ATTENTE = "attente"
        const val REPRENDRE = "reprendre"
        const val QUI = "qui_appelle"
        const val MANQUES = "appels_manques"
    }
}

/** Lire les messages, appeler en vidéo, par Ping. */
class NcosMessagesAction : NcosAction(AppNcos.PING) {

    override val type = ActionType.NCOS_MESSAGES
    override val label = "Messages (Ping)"
    override val category = ActionCategory.COMMUNICATION
    override val description = "Lire les messages à voix haute, appeler en vidéo"

    override val paramsSchema = listOf(
        ParamSpec(
            key = PARAM_COMMAND, label = "Commande", type = ParamType.ENUM, default = NON_LUS,
            options = listOf(NON_LUS to "Lire les nouveaux messages", DERNIERS to "Lire le dernier message d'un contact", MARQUER_LUS to "Tout marquer comme lu", VIDEO to "Appeler en vidéo")
        ),
        ParamSpec(key = CallNumberAction.PARAM_CONTACT, label = "Contact", type = ParamType.CONTACT_PICKER, required = false),
        ParamSpec(key = CallNumberAction.PARAM_NUMBER, label = "Numéro", type = ParamType.TEXT, required = false)
    )

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        val commande = params[PARAM_COMMAND]
        if (commande == NON_LUS) return demander(ctx, "nonLus")
        if (commande == MARQUER_LUS) return demander(ctx, "marquerLus")
        if (commande != DERNIERS && commande != VIDEO) return ActionResult.Failure("Commande de messages inconnue")
        val numero = CallNumberAction.resolveNumber(ctx, params) ?: return CallNumberAction.numberFailure(ctx, params)
        val qui = Bundle().apply {
            putString(ClientNcos.NUMERO, numero)
            params.required(CallNumberAction.PARAM_CONTACT)?.let { putString(ClientNcos.NOM, it) }
        }
        return demander(ctx, if (commande == VIDEO) "visio" else "derniers", qui)
    }

    companion object {
        const val PARAM_COMMAND = NcosAction.PARAM_COMMAND
        const val NON_LUS = "lire_nouveaux"
        const val DERNIERS = "lire_contact"
        const val MARQUER_LUS = "marquer_lus"
        const val VIDEO = "appel_video"

        /** Ces commandes disent le contenu de messages privés. */
        val LISENT = setOf(NON_LUS, DERNIERS)
    }
}

/** La météo de Brume. */
class NcosMeteoAction : NcosAction(AppNcos.BRUME) {

    override val type = ActionType.NCOS_METEO
    override val label = "Météo (Brume)"
    override val category = ActionCategory.UTILITAIRES
    override val description = "Prévisions du moment ou d'un jour, ici ou dans une ville"

    override val paramsSchema = listOf(
        ParamSpec(
            key = PARAM_COMMAND, label = "Quoi", type = ParamType.ENUM, default = PREVISIONS,
            options = listOf(PREVISIONS to "Le temps qu'il fait", PLUIE to "La pluie dans l'heure")
        ),
        ParamSpec(key = PARAM_QUAND, label = "Jour (vide : maintenant)", type = ParamType.TEXT, required = false, hint = "demain, samedi ou 2026-12-24"),
        ParamSpec(key = PARAM_VILLE, label = "Ville (vide : ici)", type = ParamType.TEXT, required = false)
    )

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult =
        demander(
            ctx, if (params[PARAM_COMMAND] == PLUIE) "pluie" else "previsions",
            Bundle().apply {
                params.required(PARAM_QUAND)?.let { putString(ClientNcos.QUAND, it) }
                params.required(PARAM_VILLE)?.let { putString(ClientNcos.VILLE, it) }
            }
        )

    companion object {
        const val PARAM_COMMAND = NcosAction.PARAM_COMMAND
        const val PARAM_QUAND = "quand"
        const val PARAM_VILLE = "ville"
        const val PREVISIONS = "previsions"
        const val PLUIE = "pluie"
    }
}

/** Alarmes et minuteurs existants, par Clock. En créer passe par [SetAlarmAction] et [SetTimerAction]. */
class NcosHorlogeAction : NcosAction(AppNcos.CLOCK) {

    override val type = ActionType.NCOS_HORLOGE
    override val label = "Alarmes et minuteurs (Clock)"
    override val category = ActionCategory.UTILITAIRES
    override val description = "Lister, annuler, sauter ou arrêter une alarme ou un minuteur déjà créé"

    override val paramsSchema = listOf(
        ParamSpec(
            key = PARAM_COMMAND, label = "Commande", type = ParamType.ENUM, default = ALARMES,
            options = COMMANDES.map { (cle, c) -> cle to c.second }
        ),
        ParamSpec(key = PARAM_HEURE, label = "Heure de l'alarme (vide : la prochaine)", type = ParamType.TEXT, required = false, hint = "07:30")
    )

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        val demande = COMMANDES[params[PARAM_COMMAND]]?.first ?: return ActionResult.Failure("Commande d'horloge inconnue")
        val dite = params.required(PARAM_HEURE)
        val minutes = dite?.let { Quantites.heure(Phrase.normer(it.replace(':', 'h'))) }
        // Une heure mal comprise ne doit pas annuler une autre alarme.
        if (dite != null && minutes == null) return ActionResult.Failure("Je n'ai pas compris l'heure de l'alarme.")
        return demander(ctx, demande, Bundle().apply {
            if (minutes != null) {
                putInt(ClientNcos.HEURE, minutes / 60)
                putInt(ClientNcos.MINUTE, minutes % 60)
            }
        })
    }

    companion object {
        const val PARAM_COMMAND = NcosAction.PARAM_COMMAND
        const val PARAM_HEURE = "time"
        const val ALARMES = "lister_alarmes"
        const val ANNULER = "annuler_alarme"
        const val ACTIVER = "activer_alarme"
        const val SAUTER = "sauter_alarme"
        const val ARRETER = "arreter_sonnerie"
        const val REPETER = "repeter_sonnerie"
        const val MINUTEURS = "lister_minuteurs"
        const val MINUTEUR_ANNULER = "annuler_minuteur"
        const val MINUTEUR_PAUSE = "pause_minuteur"
        const val MINUTEUR_REPRENDRE = "reprendre_minuteur"

        /** Commande → demande faite à Clock, libellé. */
        private val COMMANDES = linkedMapOf(
            ALARMES to ("alarmes" to "Dire mes alarmes"),
            ANNULER to ("supprimer" to "Annuler une alarme"),
            ACTIVER to ("activer" to "Réactiver une alarme"),
            SAUTER to ("passer" to "Sauter une alarme, une fois"),
            ARRETER to ("arreter" to "Arrêter ce qui sonne"),
            REPETER to ("rappel" to "Faire sonner plus tard"),
            MINUTEURS to ("minuteurs" to "Temps restant des minuteurs"),
            MINUTEUR_ANNULER to ("annulerMinuteur" to "Annuler le minuteur"),
            MINUTEUR_PAUSE to ("pauseMinuteur" to "Mettre le minuteur en pause"),
            MINUTEUR_REPRENDRE to ("reprendreMinuteur" to "Reprendre le minuteur")
        )
    }
}
