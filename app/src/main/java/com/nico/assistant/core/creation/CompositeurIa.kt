package com.nico.assistant.core.creation

import com.nico.assistant.action.Action
import com.nico.assistant.action.ActionRegistry
import com.nico.assistant.action.ActionType
import com.nico.assistant.data.model.ActionSpec
import com.nico.assistant.ia.CatalogueOutils
import com.nico.assistant.ia.Cerveau
import com.nico.assistant.ia.TypeParam
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Ce que les règles du téléphone n'ont pas compris : le cerveau de Talos le traduit en actions du
 * catalogue. Il ne lance rien, et tout ce qu'il invente hors du catalogue est jeté.
 */
class CompositeurIa(private val cerveaux: List<Cerveau>, private val actions: List<Action>) {

    /** @return `null` si aucun cerveau n'a répondu d'utilisable */
    suspend fun composer(texte: String): Idee? {
        val permises = actions.filter { it.type !in EXCLUES }
        for (cerveau in cerveaux) {
            val reponse = try {
                withTimeout(DELAI_MS) { cerveau.ouvrir(consigne(permises), emptyList()).use { it.envoyer(texte).texte } }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                continue
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                continue
            }
            lire(reponse, permises)?.let { return it }
        }
        return null
    }

    companion object {
        private const val DELAI_MS = 25_000L

        /** Trop dangereux ou incompréhensibles dans un raccourci fait à la voix. */
        private val EXCLUES = setOf(ActionType.SEND_INTENT, ActionType.RUN_SHELL, ActionType.RUN_AUTOMATION, ActionType.PLAY_MUSIC_UI, ActionType.SHOW_TOAST)

        private fun consigne(actions: List<Action>): String = buildString {
            append("Tu transformes une phrase en raccourci vocal pour téléphone. Réponds UNIQUEMENT par un objet JSON, sans texte autour : ")
            append("""{"phrase": "ce que l'utilisateur dira pour le lancer, ou null s'il ne l'a pas précisé", "actions": [{"type": "TYPE", "params": {"cle": "valeur"}}], "incompris": ["bout de demande impossible"]}. """)
            append("Les actions s'exécutent dans l'ordre. N'utilise que les types et les clés ci-dessous. Toutes les valeurs sont du texte. ")
            append("N'invente ni action, ni nom, ni numéro : ce qui n'est pas faisable va dans « incompris ».\n\n")
            actions.forEach { a ->
                append(a.type.name).append(" : ").append(a.label)
                CatalogueOutils.depuisAction(a).parametres.forEach { p ->
                    append(" | ").append(p.cle).append(if (p.requis) " (obligatoire)" else "").append(" = ").append(p.description)
                    if (p.type == TypeParam.CHOIX) append(" [").append(p.choix.joinToString(", ")).append("]")
                }
                append('\n')
            }
        }

        internal fun lire(reponse: String, permises: List<Action> = ActionRegistry.all): Idee? {
            val debut = reponse.indexOf('{')
            val fin = reponse.lastIndexOf('}')
            if (debut < 0 || fin <= debut) return null
            val json = runCatching { Json.parseToJsonElement(reponse.substring(debut, fin + 1)) as JsonObject }.getOrNull() ?: return null
            val incompris = (json["incompris"] as? JsonArray).orEmpty().mapNotNull { texte(it) }.toMutableList()
            val actions = (json["actions"] as? JsonArray).orEmpty().mapNotNull { e ->
                val objet = e as? JsonObject ?: return@mapNotNull null
                val nom = texte(objet["type"]).orEmpty()
                val action = permises.firstOrNull { it.type.name.equals(nom, ignoreCase = true) && it.type !in EXCLUES }
                val donnes = (objet["params"] as? JsonObject).orEmpty().mapValues { texte(it.value) }
                action?.let { verifier(it, donnes) }.also { if (it == null) incompris += action?.label ?: nom }
            }
            return Idee(texte(json["phrase"])?.lowercase()?.trimEnd('.', '!'), actions, incompris.filter { it.isNotBlank() })
        }

        private fun verifier(action: Action, donnes: Map<String, String?>): ActionSpec? {
            val params = CatalogueOutils.parametresAction(action, donnes.filterKeys { cle -> action.paramsSchema.any { it.key == cle } })
            val outil = CatalogueOutils.depuisAction(action)
            val valide = outil.parametres.all { p ->
                val v = params[p.cle].orEmpty()
                if (v.isBlank()) !p.requis else p.type != TypeParam.CHOIX || v in p.choix
            }
            return if (valide) ActionSpec(type = action.type, params = params) else null
        }

        private fun texte(e: Any?): String? = (e as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
    }
}
