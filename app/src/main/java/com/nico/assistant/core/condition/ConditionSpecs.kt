package com.nico.assistant.core.condition

import com.nico.assistant.action.ParamSpec
import com.nico.assistant.action.ParamType
import com.nico.assistant.data.db.ConditionType

/**
 * Schéma de paramètres des conditions, sur le même principe que celui des actions :
 * l'UI d'ajout de condition est générée, pas écrite à la main.
 */
object ConditionSpecs {

    fun label(type: ConditionType): String =
        ConditionEvaluator.CONDITION_LABELS[type] ?: type.name

    fun paramsOf(type: ConditionType): List<ParamSpec> = when (type) {
        ConditionType.TIME_RANGE -> listOf(
            ParamSpec(key = "start", label = "De (HH:mm)", type = ParamType.TEXT, default = "22:00"),
            ParamSpec(key = "end", label = "À (HH:mm)", type = ParamType.TEXT, default = "07:00")
        )

        ConditionType.DAY_OF_WEEK -> listOf(
            ParamSpec(
                key = "days",
                label = "Jours",
                type = ParamType.TEXT,
                default = "MON,TUE,WED,THU,FRI"
            )
        )

        ConditionType.WIFI_CONNECTED -> listOf(
            ParamSpec(
                key = "ssid",
                label = "Nom du réseau",
                type = ParamType.TEXT,
                required = false,
                hint = "Vide = n'importe quel réseau"
            )
        )

        ConditionType.BATTERY_BELOW -> listOf(
            ParamSpec(key = "level", label = "Seuil (%)", type = ParamType.NUMBER, default = "20")
        )

        ConditionType.BLUETOOTH_CONNECTED -> listOf(
            ParamSpec(
                key = "device",
                label = "Appareil",
                type = ParamType.TEXT,
                required = false,
                hint = "Vide = n'importe quel appareil"
            )
        )

        ConditionType.APP_FOREGROUND -> listOf(
            ParamSpec(key = "package", label = "Application", type = ParamType.APP_PICKER)
        )

        ConditionType.CHARGING, ConditionType.HEADPHONES_PLUGGED -> emptyList()
    }

    /** Dans l'ordre affiché, du lundi (1) au dimanche (7). Le format stocké reste « MON,TUE ». */
    private val JOURS = listOf("MON" to "lun", "TUE" to "mar", "WED" to "mer", "THU" to "jeu", "FRI" to "ven", "SAT" to "sam", "SUN" to "dim")

    fun joursDe(valeur: String?): Set<Int> {
        val codes = valeur.orEmpty().split(",").map { it.trim().uppercase() }
        return JOURS.indices.filter { JOURS[it].first in codes }.map { it + 1 }.toSet()
    }

    fun codesDe(jours: Set<Int>): String = jours.sorted().mapNotNull { JOURS.getOrNull(it - 1)?.first }.joinToString(",")

    /** « Lun, mar, mer » ; rien de coché veut dire tous les jours. */
    fun resumeJours(valeur: String?): String {
        val jours = joursDe(valeur).sorted()
        if (jours.isEmpty() || jours.size == 7) return "Tous les jours"
        return jours.joinToString(", ") { JOURS[it - 1].second }.replaceFirstChar { it.uppercase() }
    }

    /** Valeurs par défaut d'une condition qu'on vient d'ajouter. */
    fun defaultsOf(type: ConditionType): Map<String, String> =
        paramsOf(type).mapNotNull { spec -> spec.default?.let { spec.key to it } }.toMap()

    /** Résumé affiché sous le nom de la condition dans l'éditeur. */
    fun summarize(condition: Condition): String {
        val details = condition.params.entries
            .filter { it.value.isNotBlank() }
            .joinToString(" · ") { "${it.key} = ${it.value}" }
        return if (condition.negated) {
            listOf("inversée", details).filter { it.isNotBlank() }.joinToString(" · ")
        } else {
            details
        }
    }
}
