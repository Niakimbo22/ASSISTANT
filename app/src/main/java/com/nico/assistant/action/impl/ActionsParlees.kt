package com.nico.assistant.action.impl

import com.nico.assistant.action.Action
import com.nico.assistant.action.ActionCategory
import com.nico.assistant.action.ActionResult
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.Backend
import com.nico.assistant.action.ParamSpec
import com.nico.assistant.action.ParamType
import com.nico.assistant.core.executor.ExecutionContext

/**
 * Pose une question, puis fait ce que la réponse demande. Les réponses possibles et leurs actions
 * sont rangées dans [PARAM_CHOIX] (voir `core/recette/Choix.kt`).
 *
 * Elle a besoin d'écouter : c'est la conversation (`AssistantPipeline`) qui la déroule, pas l'executor.
 */
class AskAction : Action {
    override val type = ActionType.ASK
    override val backend = Backend.INTERNAL
    override val label = "Te poser une question"
    override val category = ActionCategory.UTILITAIRES
    override val description = "Et agir selon ta réponse"
    override val paramsSchema = listOf(ParamSpec(key = PARAM_QUESTION, label = "Question", type = ParamType.TEXT))

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult = ActionResult.Failure(A_LA_VOIX)

    companion object {
        const val PARAM_QUESTION = "question"
        const val PARAM_CHOIX = "choix"
        internal const val A_LA_VOIX = "Ce raccourci a besoin de te parler : lance-le directement, pas depuis un autre."
    }
}

/**
 * Une consigne en français, confiée à l'IA au moment où le raccourci se lance : tout ce qu'une
 * suite d'actions fixes ne sait pas dire (« s'il pleut demain, réveille-moi plus tôt »).
 */
class AiTaskAction : Action {
    override val type = ActionType.AI_TASK
    override val backend = Backend.INTERNAL
    override val label = "Laisser Talos s'en occuper"
    override val category = ActionCategory.UTILITAIRES
    override val description = "Il réfléchit et agit sur le moment"
    override val paramsSchema = listOf(ParamSpec(key = PARAM_CONSIGNE, label = "Ce que je dois faire", type = ParamType.TEXT, hint = "Regarde la météo, et dis-moi si je prends un parapluie"))

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult = ActionResult.Failure(AskAction.A_LA_VOIX)

    companion object {
        const val PARAM_CONSIGNE = "consigne"
    }
}
