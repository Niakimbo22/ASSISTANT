package com.nico.assistant.core.recette

import com.nico.assistant.action.ActionType
import com.nico.assistant.action.impl.AskAction
import com.nico.assistant.data.model.ActionSpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Une réponse possible à la question d'un raccourci, et ce qu'elle déclenche.
 *
 * @param si façons de répondre, la plus claire d'abord ; vide : toutes les autres réponses
 */
data class Choix(val si: List<String>, val actions: List<ActionSpec> = emptyList()) {
    val autrement: Boolean get() = si.none { it.isNotBlank() }
}

@Serializable
private data class ChoixEcrit(val si: List<String> = emptyList(), val actions: List<ActionEcrite> = emptyList())

@Serializable
private data class ActionEcrite(val type: String, val params: Map<String, String> = emptyMap(), val critique: Boolean = false, val attendre: Long = 0)

private val json = Json { ignoreUnknownKeys = true }
private val format = ListSerializer(ChoixEcrit.serializer())

/** Les réponses prévues par une question. Vide pour toute autre action, ou si le texte est illisible. */
val ActionSpec.choix: List<Choix>
    get() {
        val texte = params[AskAction.PARAM_CHOIX]?.takeIf { type == ActionType.ASK && it.isNotBlank() } ?: return emptyList()
        return runCatching { json.decodeFromString(format, texte) }.getOrDefault(emptyList()).map { c ->
            Choix(c.si, c.actions.mapNotNull { a ->
                val type = ActionType.entries.firstOrNull { it.name == a.type } ?: return@mapNotNull null
                ActionSpec(type = type, params = a.params, critical = a.critique, delayMsBefore = a.attendre)
            })
        }
    }

fun ActionSpec.avecChoix(choix: List<Choix>): ActionSpec = copy(params = params + (AskAction.PARAM_CHOIX to json.encodeToString(format, choix.map { c ->
    ChoixEcrit(c.si, c.actions.map { ActionEcrite(it.type.name, it.params, it.critical, it.delayMsBefore) })
})))

fun question(texte: String, choix: List<Choix>): ActionSpec =
    ActionSpec(type = ActionType.ASK, params = mapOf(AskAction.PARAM_QUESTION to texte)).avecChoix(choix)

/** L'action, et toutes celles que ses réponses peuvent déclencher. */
fun ActionSpec.toutes(): List<ActionSpec> = listOf(this) + choix.flatMap { c -> c.actions.flatMap { it.toutes() } }

/** Applique [f] partout, jusque dans les réponses. */
fun ActionSpec.partout(f: (ActionSpec) -> ActionSpec): ActionSpec =
    f(if (type != ActionType.ASK) this else avecChoix(choix.map { c -> c.copy(actions = c.actions.map { it.partout(f) }) }))

/** Ces actions ont besoin de la conversation : l'executor seul ne sait ni écouter ni réfléchir. */
fun List<ActionSpec>.conversent(): Boolean = any { it.type == ActionType.ASK || it.type == ActionType.AI_TASK }
