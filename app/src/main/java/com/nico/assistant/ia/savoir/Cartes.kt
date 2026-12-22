package com.nico.assistant.ia.savoir

import com.nico.assistant.data.model.ActionSpec
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.impl.SendSmsAction
import com.nico.assistant.action.impl.SetAlarmAction
import com.nico.assistant.action.impl.SetTimerAction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Ce que Talos montre en plus de sa phrase. */
sealed interface Carte {

    /** Des photos trouvées sur Wikipédia et Wikimedia Commons. */
    data class Images(val liste: List<ImageWeb>) : Carte

    /** Un schéma dessiné pour la question. [svg] vide : il se dessine encore. */
    data class Schema(val id: Long, val titre: String, val svg: String = "") : Carte

    /** D'où vient la réponse. [suggestions] : le bandeau de Google, à montrer tel quel. */
    data class Sources(val liste: List<Source>, val suggestions: String = "") : Carte

    data class Meteo(val meteo: DonneesMeteo) : Carte

    /** Minuteur ou réveil, dans le style de Clock. */
    data class Horloge(val chiffres: String, val legende: String) : Carte

    /** Message envoyé, dans le style de Ping. */
    data class Bulle(val texte: String, val destinataire: String) : Carte
}

data class ImageWeb(val url: String, val titre: String, val credit: String, val page: String)

data class Source(val titre: String, val url: String)

/**
 * Les cartes de la réponse en cours. À part de l'état de la conversation : un schéma arrive
 * quelques secondes après la réponse, et les cartes restent là quand le micro se rouvre.
 */
object Cartes {
    private val _flux = MutableStateFlow<List<Carte>>(emptyList())
    val flux: StateFlow<List<Carte>> = _flux.asStateFlow()

    /** La carte regardée en plein écran. Tant qu'elle l'est, rien ne se referme. */
    val agrandie = MutableStateFlow<Carte?>(null)

    /** Nouvelle demande, ou carte refermée. */
    fun vider() {
        agrandie.value = null
        _flux.value = emptyList()
    }

    /** Une seule carte de chaque sorte, la dernière ; plusieurs schémas peuvent se suivre. */
    fun montrer(carte: Carte) = _flux.update { avant ->
        if (carte is Carte.Schema) (avant + carte).takeLast(5) else avant.filter { it::class != carte::class } + carte
    }

    /** @param svg `null` : le dessin a échoué, sa place disparaît. Sans effet si on est passé à autre chose. */
    fun dessine(id: Long, svg: String?) = _flux.update { avant ->
        avant.mapNotNull { if (it is Carte.Schema && it.id == id) svg?.let { s -> it.copy(svg = s) } else it }
    }

    /** Ce qu'une action réussie donne à voir. */
    fun pourAction(spec: ActionSpec): Carte? = when (spec.type) {
        ActionType.SET_TIMER -> {
            val s = spec.params[SetTimerAction.PARAM_SECONDS]?.trim()?.toIntOrNull() ?: spec.params[SetTimerAction.PARAM_DURATION]?.trim()?.toIntOrNull()?.times(60)
            s?.takeIf { it > 0 }?.let {
                Carte.Horloge(if (it >= 3600) "%d:%02d:%02d".format(it / 3600, it / 60 % 60, it % 60) else "%02d:%02d".format(it / 60, it % 60), spec.params[SetTimerAction.PARAM_MESSAGE].orEmpty().ifBlank { "Minuteur" })
            }
        }
        ActionType.SET_ALARM -> {
            val p = spec.params[SetAlarmAction.PARAM_TIME].orEmpty().split(":", "h")
            p.firstOrNull()?.trim()?.toIntOrNull()?.let {
                Carte.Horloge("%02d:%02d".format(it, p.getOrNull(1)?.trim()?.toIntOrNull() ?: 0), spec.params[SetAlarmAction.PARAM_MESSAGE].orEmpty().ifBlank { "Réveil" })
            }
        }
        ActionType.SEND_SMS -> spec.params[SendSmsAction.PARAM_MESSAGE]?.takeIf { it.isNotBlank() && '{' !in it }
            ?.let { Carte.Bulle(it, spec.params["contact"].orEmpty()) }
        else -> null
    }
}
