package com.nico.assistant.core.executor

import com.nico.assistant.action.ActionResult
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.impl.ConnectBluetoothAction
import com.nico.assistant.data.db.ExecutionLogEntity
import com.nico.assistant.data.model.ActionSpec
import com.nico.assistant.data.model.Automation

/** Résultat d'une action dans la chaîne, conservé pour l'écran Logs et le bouton « Tester ». */
data class ActionOutcome(val spec: ActionSpec, val result: ActionResult) {
    val succeeded: Boolean get() = result is ActionResult.Success
}

/**
 * Compte rendu d'une chaîne exécutée. Alimente le feedback TTS, le rapport action par action
 * de l'éditeur et le journal d'exécution.
 */
data class ExecutionReport(
    val automation: Automation,
    val outcomes: List<ActionOutcome>,
    /** Vrai si une action critique a échoué et a interrompu la chaîne. */
    val stoppedEarly: Boolean = false,
    val slots: Map<String, String> = emptyMap(),
    /** Renseigné quand une condition a empêché la chaîne de démarrer (spec §3). */
    val blockedBy: String? = null
) {
    val total: Int get() = automation.actions.size
    val succeeded: Int get() = outcomes.count { it.succeeded }
    val failures: List<ActionOutcome> get() = outcomes.filterNot { it.succeeded }
    val success: Boolean get() = blockedBy == null && !stoppedEarly && failures.isEmpty()

    /** Première raison d'échec, celle qu'on montre à l'utilisateur. */
    val errorMessage: String?
        get() = blockedBy?.let { "Condition non remplie : $it" }
            ?: failures.firstOrNull()?.result?.let { (it as? ActionResult.Failure)?.reason }

    /**
     * Texte prononcé après l'exécution (spec §8.4) : le feedback personnalisé s'il existe,
     * sinon un message généré qui dit franchement ce qui a échoué.
     */
    fun feedbackText(): String {
        blockedBy?.let { return "${automation.name} : $it non remplie" }
        // Il reste un geste à faire : « OK » laisserait croire que tout est réglé.
        if (failures.isEmpty()) outcomes.firstNotNullOfOrNull { (it.result as? ActionResult.Success)?.message?.takeIf { m -> m.startsWith("${ConnectBluetoothAction.A_TOUCHER} ") } }?.let { return "$it." }
        // La phrase choisie annonce une réussite : jamais quand rien n'a marché ou que l'essentiel a raté.
        val reussi = !stoppedEarly && failures.none { it.spec.critical } && (succeeded > 0 || total == 0)
        automation.feedbackText?.takeIf { it.isNotBlank() && reussi }?.let {
            return SlotResolver.resolve(it, slots)
        }
        if (total == 0) return "${automation.name} n'a aucune action"
        // Météo, messages… : la réponse est le résultat lui-même.
        val dit = outcomes.filter { it.spec.type.repond }.mapNotNull {
            when (val r = it.result) {
                is ActionResult.Success -> r.message
                is ActionResult.Failure -> r.reason
            }
        }.joinToString(" ")
        if (dit.isNotBlank()) return dit
        return when {
            success -> "OK, ${automation.name}"
            // Une raison qui est déjà une phrase se dit telle quelle.
            errorMessage?.endsWith('.') == true -> errorMessage!!
            succeeded == 0 -> "${automation.name} a échoué" + errorMessage?.let { " : $it" }.orEmpty()
            else -> "${automation.name}, $succeeded action${plural(succeeded)} sur $total"
        }
    }

    /**
     * Comme [feedbackText], mais muet quand « OK » n'apprendrait rien : la chaîne a déjà parlé, ou tout
     * ce qu'elle a fait se voit. La phrase choisie par l'utilisateur et les échecs se disent toujours.
     */
    fun texteADire(): String {
        val inutile = success && total > 0 && automation.feedbackText.isNullOrBlank() && outcomes.none { it.spec.type.repond } &&
            (outcomes.any { it.spec.type == ActionType.SPEAK && it.succeeded } || outcomes.all { it.spec.type.seVoit }) &&
            // « Touche… dans la liste » : il lui reste un geste à faire.
            feedbackText() == "OK, ${automation.name}"
        return if (inutile) "" else feedbackText()
    }

    fun toLog(heardText: String, matchScore: Float, timestamp: Long): ExecutionLogEntity =
        ExecutionLogEntity(
            automationId = automation.id,
            heardText = heardText,
            matchScore = matchScore,
            success = success,
            errorMessage = errorMessage,
            timestamp = timestamp
        )

    private fun plural(count: Int) = if (count > 1) "s" else ""
}
