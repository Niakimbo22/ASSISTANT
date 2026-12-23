package com.nico.assistant.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nico.assistant.core.condition.Condition
import com.nico.assistant.core.condition.ConditionSpecs
import com.nico.assistant.data.db.ConditionType
import com.nico.assistant.ui.actionpicker.ChoiceList
import com.nico.assistant.ui.actionpicker.ParamField
import com.nico.assistant.ui.actionpicker.ParamSummary
import com.nico.assistant.ui.propositions.Jours
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosAccessory
import com.nico.assistant.ui.theme.IosIconTile
import com.nico.assistant.ui.theme.IosRow
import com.nico.assistant.ui.theme.IosRowsScope
import com.nico.assistant.ui.theme.IosSection
import com.nico.assistant.ui.theme.IosSectionGap
import com.nico.assistant.ui.theme.IosSheet
import com.nico.assistant.ui.theme.icon

/**
 * Lignes « Seulement si » de l'éditeur (spec §7.3), à poser dans une [IosSection] : une ligne
 * par condition (appui = retirer), puis « Ajouter une condition ».
 */
fun IosRowsScope.conditionRows(
    conditions: List<Condition>,
    onRemove: (Int) -> Unit,
    onAddRequest: () -> Unit
) {
    conditions.forEachIndexed { index, condition ->
        row {
            val details = if (condition.type == ConditionType.DAY_OF_WEEK) ConditionSpecs.resumeJours(condition.params["days"])
            else ParamSummary.of(ConditionSpecs.paramsOf(condition.type), condition.params)
            IosRow(
                title = (if (condition.negated) "Sauf si " else "Si ") + ConditionSpecs.label(condition.type).replaceFirstChar { it.lowercase() },
                subtitle = details.ifBlank { null },
                icon = { IosIconTile(condition.type.icon, Ios.colors.teal) },
                trailing = {
                    com.nico.assistant.ui.theme.IosBarButton(
                        text = "Retirer",
                        color = Ios.colors.red,
                        onClick = { onRemove(index) }
                    )
                }
            )
        }
    }
    row {
        com.nico.assistant.ui.theme.IosButtonRow(
            text = "Ajouter une condition",
            onClick = onAddRequest,
            icon = com.nico.assistant.ui.theme.Symbols.Add
        )
    }
}

/** Le formulaire est généré depuis [ConditionSpecs], comme celui des actions. */
@Composable
fun ConditionPickerSheet(
    onConfirm: (Condition) -> Unit,
    onDismiss: () -> Unit
) {
    var type by remember { mutableStateOf(ConditionType.TIME_RANGE) }
    var params by remember { mutableStateOf(ConditionSpecs.defaultsOf(ConditionType.TIME_RANGE)) }
    var negated by remember { mutableStateOf(false) }

    IosSheet(
        title = "Seulement si",
        onDismiss = onDismiss,
        fullHeight = true,
        confirmLabel = "Ajouter",
        onConfirm = { onConfirm(Condition(type = type, params = params, negated = negated)) }
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            ChoiceList(
                header = "Le raccourci ne se lance que si…",
                footer = null,
                options = ConditionType.entries.map { it.name to ConditionSpecs.label(it) },
                selected = type.name,
                onSelect = { picked ->
                    type = ConditionType.valueOf(picked)
                    params = ConditionSpecs.defaultsOf(type)
                }
            )
            IosSectionGap(24.dp)
            ConditionSpecs.paramsOf(type).forEach { spec ->
                if (type == ConditionType.DAY_OF_WEEK) {
                    val jours = ConditionSpecs.joursDe(params[spec.key])
                    IosSection(header = spec.label) {
                        row {
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                                Jours(jours, legende = ConditionSpecs.resumeJours(params[spec.key])) {
                                    params = params + (spec.key to ConditionSpecs.codesDe(it))
                                }
                            }
                        }
                    }
                } else ParamField(
                    spec = spec,
                    value = params[spec.key] ?: spec.default.orEmpty(),
                    availableSlots = emptyList(),
                    onValueChange = { value -> params = params + (spec.key to value) }
                )
                IosSectionGap(24.dp)
            }
            IosSection(footer = "Le raccourci se lance seulement quand ce n'est PAS le cas.") {
                row {
                    IosRow(title = "Inverser", accessory = IosAccessory.Switch(negated) { negated = it })
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
