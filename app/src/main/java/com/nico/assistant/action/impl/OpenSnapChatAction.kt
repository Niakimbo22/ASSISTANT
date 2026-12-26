package com.nico.assistant.action.impl

import com.nico.assistant.a11y.EcranAppli
import com.nico.assistant.a11y.MusicAccessibilityService
import com.nico.assistant.a11y.PiloteSnap
import com.nico.assistant.action.Action
import com.nico.assistant.action.ActionCategory
import com.nico.assistant.action.ActionResult
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.Backend
import com.nico.assistant.action.ParamSpec
import com.nico.assistant.action.ParamType
import com.nico.assistant.apps.AppRepository
import com.nico.assistant.core.executor.ExecutionContext

/** Ouvre une conversation Snapchat, groupe ou ami, par son nom. N'envoie rien et n'appelle personne. */
class OpenSnapChatAction : Action {

    override val type = ActionType.OPEN_SNAP_CHAT
    override val backend = Backend.INTENT
    override val label = "Ouvrir une conversation Snap"
    override val category = ActionCategory.COMMUNICATION
    override val description = "Un groupe ou un ami, par son nom sur Snapchat. N'envoie rien"

    override val paramsSchema = listOf(ParamSpec(key = PARAM_NOM, label = "Nom du groupe ou de l'ami sur Snap", type = ParamType.TEXT))

    // Snapchat démarre lentement, puis il faut chercher la conversation.
    override fun timeoutMs(params: Map<String, String>): Long = 35_000L

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        val nom = params.required(PARAM_NOM) ?: return ActionResult.Failure("Il me faut le nom du groupe sur Snap.")
        val ouvrir = AppRepository(ctx.context).launchIntentFor(SNAP) ?: return ActionResult.Failure("Snapchat n'est pas installé.")
        val ouvert = ctx.launch(ouvrir)
        if (ouvert is ActionResult.Failure) return ouvert
        if (!MusicAccessibilityService.isRunning()) {
            return ActionResult.Failure("Snap est ouvert. Pour que j'aille jusqu'à « $nom », active le pilotage de l'écran dans mes réglages.")
        }
        return when (PiloteSnap(EcranAppli(SNAP)).ouvrir(nom)) {
            PiloteSnap.Issue.OUVERTE -> ActionResult.Success("Conversation « $nom » ouverte")
            PiloteSnap.Issue.INTROUVABLE -> ActionResult.Failure("Snap est ouvert, mais je n'y vois pas « $nom ».${params.required(PARAM_AIDE)?.let { " $it" }.orEmpty()}")
            PiloteSnap.Issue.PAS_DEVANT -> ActionResult.Failure("Snap ne s'est pas ouvert.")
        }
    }

    companion object {
        const val PARAM_NOM = "name"

        /** Dit en plus quand la conversation est introuvable. Réservé au moteur interne. */
        const val PARAM_AIDE = "aide"
        const val SNAP = "com.snapchat.android"
    }
}
