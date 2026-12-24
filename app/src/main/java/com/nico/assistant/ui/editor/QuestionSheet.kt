package com.nico.assistant.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.Backend
import com.nico.assistant.action.impl.AskAction
import com.nico.assistant.core.recette.Choix
import com.nico.assistant.core.recette.avecChoix
import com.nico.assistant.core.recette.choix
import com.nico.assistant.data.model.ActionSpec
import com.nico.assistant.ui.actionpicker.ActionPickerSheet
import com.nico.assistant.ui.actionpicker.appLabelOf
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosAlert
import com.nico.assistant.ui.theme.IosAlertButton
import com.nico.assistant.ui.theme.IosButtonRow
import com.nico.assistant.ui.theme.IosPressableRow
import com.nico.assistant.ui.theme.IosSection
import com.nico.assistant.ui.theme.IosSectionGap
import com.nico.assistant.ui.theme.IosSheet
import com.nico.assistant.ui.theme.IosTextField
import com.nico.assistant.ui.theme.Symbols

/**
 * Une question du raccourci : ce que Talos demande, et ce qu'il fait pour chaque réponse. La
 * plupart du temps, c'est lui qui la remplit ; cet écran sert à retoucher.
 */
@Composable
internal fun QuestionSheet(
    initial: ActionSpec?,
    availableSlots: List<String>,
    isBackendAvailable: (Backend) -> Boolean,
    onConfirm: (ActionSpec) -> Unit,
    onDismiss: () -> Unit
) {
    var texte by remember { mutableStateOf(initial?.params?.get(AskAction.PARAM_QUESTION).orEmpty()) }
    var choix by remember { mutableStateOf(initial?.choix?.ifEmpty { null } ?: listOf(Choix(listOf("oui")), Choix(listOf("non")))) }
    // Les réponses se tapent séparées par des virgules : le texte brut est gardé tel que tapé.
    var ecrites by remember { mutableStateOf(choix.map { it.si.joinToString(", ") }) }
    /** Réponse et action en cours de réglage ; `null` en second : une action à ajouter. */
    var ouverte by remember { mutableStateOf<Pair<Int, Int?>?>(null) }
    var menu by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val context = LocalContext.current

    fun changer(i: Int, f: (List<ActionSpec>) -> List<ActionSpec>) {
        choix = choix.mapIndexed { n, c -> if (n == i) c.copy(actions = f(c.actions)) else c }
    }

    fun lire() = choix.mapIndexed { i, c -> c.copy(si = ecrites[i].split(',').map { it.trim() }.filter { it.isNotEmpty() }) }

    IosSheet(
        title = "Question",
        onDismiss = onDismiss,
        fullHeight = true,
        confirmEnabled = texte.isNotBlank() && ecrites.any { it.isNotBlank() },
        onConfirm = {
            onConfirm((initial ?: ActionSpec(type = ActionType.ASK)).let { it.copy(params = it.params + (AskAction.PARAM_QUESTION to texte.trim())) }.avecChoix(lire()))
        }
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 24.dp)) {
            IosSection(header = "Je te demande") {
                row {
                    IosPressableRow(onClick = null) {
                        IosTextField(texte, { texte = it }, "Tu es où ce soir ?", singleLine = false, modifier = Modifier.weight(1f))
                    }
                }
            }
            IosSectionGap(24.dp)
            choix.forEachIndexed { i, c ->
                IosSection(
                    header = "Si tu réponds",
                    footer = if (ecrites[i].isBlank()) "Vide : pour toutes les autres réponses." else if (i == 0) "Plusieurs façons de le dire ? Sépare-les par des virgules." else null,
                    separatorInset = 60.dp
                ) {
                    row {
                        IosPressableRow(onClick = null) {
                            IosTextField(
                                ecrites[i], { v -> ecrites = ecrites.mapIndexed { n, e -> if (n == i) v else e } }, "Toute autre réponse",
                                singleLine = false, modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    c.actions.forEachIndexed { j, spec ->
                        row { ActionRow(spec, { appLabelOf(context, it) }, onClick = { ouverte = i to j }, onLongClick = { menu = i to j }) }
                    }
                    row { IosButtonRow("Ajouter une action", icon = Symbols.Add, onClick = { ouverte = i to null }) }
                    if (choix.size > 1) row {
                        IosButtonRow("Retirer cette réponse", color = Ios.colors.red, onClick = {
                            choix = choix.filterIndexed { n, _ -> n != i }
                            ecrites = ecrites.filterIndexed { n, _ -> n != i }
                        })
                    }
                }
                IosSectionGap(24.dp)
            }
            IosSection {
                row {
                    IosButtonRow("Ajouter une réponse", icon = Symbols.Add, onClick = {
                        choix = choix + Choix(emptyList())
                        ecrites = ecrites + ""
                    })
                }
            }
        }
    }

    ouverte?.let { (i, j) ->
        val spec = j?.let { choix.getOrNull(i)?.actions?.getOrNull(it) }
        val poser: (ActionSpec) -> Unit = { nouvelle ->
            changer(i) { l -> if (j == null) l + nouvelle else l.mapIndexed { n, a -> if (n == j) nouvelle else a } }
            ouverte = null
        }
        if (spec?.type == ActionType.ASK) QuestionSheet(spec, availableSlots, isBackendAvailable, poser) { ouverte = null }
        else ActionPickerSheet(spec, availableSlots, isBackendAvailable, onConfirm = poser, onDismiss = { ouverte = null })
    }

    menu?.let { (i, j) ->
        IosAlert(
            title = "Supprimer cette action ?", message = null,
            buttons = listOf(
                IosAlertButton("Annuler", bold = true) { menu = null },
                IosAlertButton("Supprimer", destructive = true) {
                    changer(i) { l -> l.filterIndexed { n, _ -> n != j } }
                    menu = null
                }
            ),
            onDismiss = { menu = null }
        )
    }
}
