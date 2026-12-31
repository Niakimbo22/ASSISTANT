package com.nico.assistant.core.recette

import com.nico.assistant.action.ActionRegistry
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.impl.AiTaskAction
import com.nico.assistant.action.impl.AskAction
import com.nico.assistant.action.impl.CallNumberAction
import com.nico.assistant.action.impl.ConnectBluetoothAction
import com.nico.assistant.action.impl.LaunchAppAction
import com.nico.assistant.action.impl.MediaControlAction
import com.nico.assistant.action.impl.NavigateToAction
import com.nico.assistant.action.impl.OpenSnapChatAction
import com.nico.assistant.action.impl.PlayMusicSearchAction
import com.nico.assistant.action.impl.SendSmsAction
import com.nico.assistant.action.impl.SetAlarmAction
import com.nico.assistant.action.impl.SetTimerAction
import com.nico.assistant.action.impl.SetVolumeAction
import com.nico.assistant.action.impl.SpeakAction
import com.nico.assistant.action.impl.Reglage
import com.nico.assistant.action.impl.ToggleParam
import com.nico.assistant.action.impl.ToggleSettingAction
import com.nico.assistant.action.impl.WaitAction
import com.nico.assistant.core.appareils.Appareils
import com.nico.assistant.core.condition.Condition
import com.nico.assistant.core.condition.ConditionRules
import com.nico.assistant.core.condition.ConditionSpecs
import com.nico.assistant.core.moteur.Quantites
import com.nico.assistant.data.db.ConditionType
import com.nico.assistant.data.model.ActionSpec
import com.nico.assistant.ui.actionpicker.ParamSummary

/**
 * Ce que Talos a compris, redit simplement. Écrit à partir des vraies actions, jamais par l'IA :
 * ce qu'on relit est exactement ce qui se passera.
 */
object Recit {

    /** « Quand tu me dis « bonne nuit », je coupe le son et je mets un réveil à 7 h. » */
    fun raconter(phrases: List<String>, actions: List<ActionSpec>, conditions: List<Condition> = emptyList(), nomAppli: (String) -> String? = { null }): String {
        val quand = phrases.filter { it.isNotBlank() }.joinToString(" ou ") { "« ${sansTrous(it)} »" }
        val suite = suite(actions, nomAppli).ifEmpty { "je ne fais rien." }
        val debut = if (quand.isEmpty()) suite.replaceFirstChar { it.uppercase() } else "Quand tu me dis $quand, $suite"
        val si = conditions.joinToString(" et ") { condition(it) }
        return if (si.isEmpty()) debut else "$debut Seulement $si."
    }

    private fun suite(actions: List<ActionSpec>, nomAppli: (String) -> String?): String {
        val i = actions.indexOfFirst { it.type == ActionType.ASK }
        if (i < 0) return enumerer(actions.map { faire(it, nomAppli) }).let { if (it.isEmpty()) "" else "$it." }
        val question = actions[i]
        val debut = enumerer(actions.take(i).map { faire(it, nomAppli) } + "je te demande « ${sansTrous(question.params[AskAction.PARAM_QUESTION].orEmpty())} »").trimEnd('.')
        val reponses = question.choix.joinToString(" ") { c ->
            val fait = suite(c.actions, nomAppli).ifEmpty { "je ne fais rien de plus." }
            if (c.autrement) "Sinon, $fait" else "Si tu réponds « ${c.si.first { it.isNotBlank() }} », $fait"
        }
        val apres = enumerer(actions.drop(i + 1).map { faire(it, nomAppli) })
        return listOf("$debut.", reponses, if (apres.isEmpty()) "" else "Ensuite, $apres.").filter { it.isNotEmpty() }.joinToString(" ")
    }

    private fun enumerer(liste: List<String>): String = if (liste.size < 2) liste.firstOrNull().orEmpty() else liste.dropLast(1).joinToString(", ") + " et " + liste.last()

    /** « je mets un réveil à 7 h 30 » */
    fun faire(a: ActionSpec, nomAppli: (String) -> String? = { null }): String {
        fun p(cle: String) = a.params[cle]?.trim()?.takeIf { it.isNotEmpty() }?.let(::sansTrous)
        val dit = when (a.type) {
            ActionType.SET_ALARM -> p(SetAlarmAction.PARAM_TIME)?.let { t ->
                "je mets un réveil à ${heure(t)}${jours(a.params[SetAlarmAction.PARAM_DAYS])}${p(SetAlarmAction.PARAM_MESSAGE)?.let { " (« $it »)" }.orEmpty()}"
            }
            ActionType.SET_TIMER -> duree(a)?.let { "je lance un minuteur de $it" }
            ActionType.SET_VOLUME -> niveau(a, "le son")
            ActionType.SET_BRIGHTNESS -> niveau(a, "la luminosité")
            ActionType.TOGGLE_WIFI -> bascule(a, "le Wi-Fi")
            ActionType.TOGGLE_BLUETOOTH -> bascule(a, "le Bluetooth")
            ActionType.CONNECT_BLUETOOTH -> "je connecte ${Appareils.dire(p(ConnectBluetoothAction.PARAM_DEVICE))}"
            ActionType.TOGGLE_DND -> bascule(a, "Ne pas déranger")
            ActionType.TOGGLE_AIRPLANE -> bascule(a, "le mode avion")
            ActionType.TOGGLE_ROTATION -> bascule(a, "la rotation automatique")
            ActionType.TOGGLE_SETTING -> Reglage.de(p(ToggleSettingAction.PARAM_REGLAGE))?.let { bascule(a, it.nom) }
            ActionType.TOGGLE_TORCH -> bascule(a, "la lampe torche")
            ActionType.LAUNCH_APP -> p(LaunchAppAction.PARAM_PACKAGE)?.let { "j'ouvre ${nomAppli(it) ?: it}" }
            ActionType.SPEAK -> p(SpeakAction.PARAM_TEXT)?.let { "je dis « $it »" }
            ActionType.CALL_NUMBER -> qui(a)?.let { "j'appelle $it" }
            ActionType.SEND_SMS -> qui(a)?.let { "j'écris à $it : « ${p(SendSmsAction.PARAM_MESSAGE).orEmpty()} »" }
            ActionType.OPEN_WHATSAPP_CHAT -> qui(a)?.let { "j'écris à $it sur WhatsApp" }
            ActionType.OPEN_SNAP_CHAT -> p(OpenSnapChatAction.PARAM_NOM)?.let { "j'ouvre « $it » sur Snap" }
            ActionType.PLAY_MUSIC_SEARCH -> p(PlayMusicSearchAction.PARAM_QUERY)?.let { "je mets « $it »" }
            ActionType.MEDIA_CONTROL -> when (a.params[MediaControlAction.PARAM_COMMAND]) {
                "play" -> "je lance ta musique"
                "resume" -> "je remets ta musique"
                "pause" -> "je mets la musique en pause"
                "next" -> "je passe au titre suivant"
                "previous" -> "je reviens au titre d'avant"
                else -> null
            }
            ActionType.NAVIGATE_TO -> p(NavigateToAction.PARAM_DESTINATION)?.let { "je lance l'itinéraire vers $it" }
            ActionType.WAIT -> a.params[WaitAction.PARAM_MS]?.toLongOrNull()?.let { "j'attends ${Quantites.dire((it / 1000).toInt().coerceAtLeast(1))}" }
            ActionType.AI_TASK -> p(AiTaskAction.PARAM_CONSIGNE)?.let { "je m'occupe de ça sur le moment : ${it.trimEnd('.')}" }
            ActionType.ASK -> p(AskAction.PARAM_QUESTION)?.let { "je te demande « $it »" }
            else -> null
        } ?: ActionRegistry.find(a.type).let { action ->
            val details = action?.let { ParamSummary.of(it.paramsSchema, a.params, nomAppli) }.orEmpty().let(::sansTrous)
            "je fais « ${action?.label ?: a.type.name} »${if (details.isEmpty()) "" else " ($details)"}"
        }
        return if (a.delayMsBefore > 0) "après ${Quantites.dire((a.delayMsBefore / 1000).toInt().coerceAtLeast(1))}, $dit" else dit
    }

    /** Ce que Talos dit une fois fait, quand ça ne se voit pas ; `null` : un simple « C'est fait » suffit. */
    fun fait(a: ActionSpec): String? = when (a.type) {
        ActionType.SET_ALARM -> a.params[SetAlarmAction.PARAM_TIME]?.let { "Réveil à ${heure(it)}${jours(a.params[SetAlarmAction.PARAM_DAYS])}." }
        ActionType.SET_TIMER -> duree(a)?.let { "Minuteur, $it." }
        else -> null
    }

    fun qui(a: ActionSpec): String? = (a.params[CallNumberAction.PARAM_CONTACT] ?: a.params[CallNumberAction.PARAM_NUMBER])?.takeIf { it.isNotBlank() }?.let(::sansTrous)

    private fun heure(t: String): String = ConditionRules.parseTime(t)?.let(Quantites::direHeure) ?: t

    private fun jours(j: String?): String = when (val n = j.orEmpty().split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it in 1..7 }.sorted()) {
        emptyList<Int>() -> ""
        (1..7).toList() -> ", tous les jours"
        (1..5).toList() -> ", en semaine"
        listOf(6, 7) -> ", le week-end"
        else -> ", le " + n.joinToString(", ") { JOURS[it - 1] }
    }

    private fun duree(a: ActionSpec): String? = (a.params[SetTimerAction.PARAM_SECONDS]?.toIntOrNull() ?: a.params[SetTimerAction.PARAM_DURATION]?.toIntOrNull()?.times(60))?.let(Quantites::dire)

    private fun bascule(a: ActionSpec, quoi: String): String = when (a.params[ToggleParam.KEY]) {
        ToggleParam.ON -> "j'active $quoi"
        ToggleParam.OFF -> "je coupe $quoi"
        else -> "j'inverse $quoi"
    }

    private fun niveau(a: ActionSpec, quoi: String): String? {
        val change = a.params[SetVolumeAction.PARAM_CHANGE]
        val niveau = a.params[SetVolumeAction.PARAM_LEVEL]?.trim()
        return when {
            change == SetVolumeAction.MUTE || (change.isNullOrBlank() && niveau == "0") -> "je coupe $quoi"
            change == SetVolumeAction.UNMUTE -> "je remets $quoi"
            change?.startsWith("-") == true -> "je baisse $quoi"
            !change.isNullOrBlank() -> "je monte $quoi"
            niveau.isNullOrEmpty() -> null
            else -> "je mets $quoi à ${sansTrous(niveau)} %"
        }
    }

    private fun condition(c: Condition): String {
        val dit = when (c.type) {
            ConditionType.TIME_RANGE -> "entre ${heure(c.params["start"].orEmpty())} et ${heure(c.params["end"].orEmpty())}"
            ConditionType.DAY_OF_WEEK -> "ces jours-là : ${ConditionSpecs.resumeJours(c.params["days"]).lowercase()}"
            ConditionType.BATTERY_BELOW -> "si la batterie est sous ${c.params["level"]} %"
            ConditionType.WIFI_CONNECTED -> "si le Wi-Fi est connecté"
            ConditionType.CHARGING -> "si le téléphone charge"
            ConditionType.BLUETOOTH_CONNECTED -> "si ${c.params["device"]?.takeIf { it.isNotBlank() } ?: "un appareil Bluetooth"} est connecté"
            ConditionType.HEADPHONES_PLUGGED -> "si tes écouteurs sont branchés"
            ConditionType.APP_FOREGROUND -> "si une appli est ouverte"
        }
        return if (c.negated) "sauf $dit" else dit
    }

    /** Un mot à deviner (« {contact} ») ne se lit pas avec ses accolades. */
    private fun sansTrous(texte: String) = texte.replace(Regex("\\{([^{}]+)\\}"), "…")

    private val JOURS = listOf("lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi", "dimanche")
}
