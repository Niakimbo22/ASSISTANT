package com.nico.assistant.ui.actionpicker

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.nico.assistant.action.Action
import com.nico.assistant.action.ActionCategory
import com.nico.assistant.action.ActionRegistry
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.Backend
import com.nico.assistant.core.matching.TextNormalizer
import com.nico.assistant.data.model.ActionSpec
import com.nico.assistant.ui.theme.ActionIconTile
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosAccessory
import com.nico.assistant.ui.theme.IosMotion
import com.nico.assistant.ui.theme.IosRow
import com.nico.assistant.ui.theme.IosSearchField
import com.nico.assistant.ui.theme.IosSection
import com.nico.assistant.ui.theme.IosSectionGap
import com.nico.assistant.ui.theme.IosSheet
import com.nico.assistant.ui.theme.IosTextField
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.IosPressableRow

/**
 * Sélecteur d'action en deux temps (spec §7.4), façon app Raccourcis : la liste des actions
 * rangées par catégorie (avec recherche), puis le formulaire de l'action, **généré** depuis
 * son `paramsSchema`.
 */
@Composable
fun ActionPickerSheet(
    initial: ActionSpec?,
    availableSlots: List<String>,
    isBackendAvailable: (Backend) -> Boolean,
    onConfirm: (ActionSpec) -> Unit,
    onDismiss: () -> Unit,
    /** « Te poser une question » a son propre écran. `null` : elle n'est pas proposée ici. */
    onQuestion: (() -> Unit)? = null
) {
    var chosen by remember { mutableStateOf(initial?.let { ActionRegistry.find(it.type) }) }
    var draft by remember { mutableStateOf(initial) }
    val editing = initial != null
    val action = chosen
    val spec = action?.let { a -> draft?.takeIf { it.type == a.type } ?: ActionSpec(type = a.type) }

    IosSheet(
        title = action?.label ?: "Ajouter une action",
        onDismiss = onDismiss,
        fullHeight = true,
        onBack = if (action != null && !editing) ({ chosen = null }) else null,
        backLabel = "Actions",
        confirmLabel = if (editing) "OK" else "Ajouter",
        confirmEnabled = action != null && spec != null && isComplete(action, spec),
        onConfirm = if (action != null && spec != null) ({ onConfirm(requiredFilled(action, spec)) }) else null
    ) {
        AnimatedContent(
            targetState = action,
            transitionSpec = {
                val forward = targetState != null
                (slideInHorizontally(IosMotion.standard()) { if (forward) it else -it / 3 } + fadeIn()) togetherWith
                    (slideOutHorizontally(IosMotion.standard()) { if (forward) -it / 3 else it } + fadeOut())
            },
            label = "étape du sélecteur",
            modifier = Modifier.fillMaxSize()
        ) { current ->
            if (current == null) {
                TypeStep(
                    isBackendAvailable = isBackendAvailable,
                    avecQuestion = onQuestion != null,
                    onPick = pick@{ picked ->
                        if (picked.type == ActionType.ASK) {
                            onQuestion?.invoke()
                            return@pick
                        }
                        val prete = ActionSpec(
                            type = picked.type,
                            params = picked.paramsSchema.mapNotNull { p -> p.default?.let { p.key to it } }.toMap()
                        )
                        // Rien à régler : inutile de montrer un écran vide.
                        if (picked.paramsSchema.isEmpty()) onConfirm(prete) else {
                            chosen = picked
                            draft = prete
                        }
                    }
                )
            } else {
                ParamsStep(
                    action = current,
                    spec = draft?.takeIf { it.type == current.type } ?: ActionSpec(type = current.type),
                    availableSlots = availableSlots,
                    onChange = { draft = it }
                )
            }
        }
    }
}

/** Ce que l'app peut faire d'une action ici et maintenant. */
private enum class Availability { READY, FALLBACK, BLOCKED }

private fun availabilityOf(action: Action, isBackendAvailable: (Backend) -> Boolean): Availability = when {
    isBackendAvailable(action.backend) -> Availability.READY
    action.hasFallback -> Availability.FALLBACK
    else -> Availability.BLOCKED
}

/** Ce qu'il faut activer, dit simplement. */
private fun requirementOf(backend: Backend): String = when (backend) {
    Backend.SHIZUKU -> "Nécessite Shizuku (Réglages › Pour les curieux)"
    Backend.ACCESSIBILITY -> "Active l'accessibilité dans Réglages › Autorisations"
    Backend.INTENT, Backend.INTERNAL -> ""
}

@Composable
private fun TypeStep(isBackendAvailable: (Backend) -> Boolean, avecQuestion: Boolean, onPick: (Action) -> Unit) {
    var search by remember { mutableStateOf("") }
    var toutes by remember { mutableStateOf(false) }
    val courtes = !toutes && search.isBlank()
    val grouped: Map<ActionCategory, List<Action>> = remember(search) {
        val needle = TextNormalizer.normalize(search)
        ActionRegistry.byCategory()
            .mapValues { (_, actions) ->
                actions.filter { a ->
                    (avecQuestion || a.type != ActionType.ASK) && (needle.isEmpty() ||
                        TextNormalizer.normalize(a.label).contains(needle) ||
                        TextNormalizer.normalize(a.description).contains(needle))
                }
            }
            .filterValues { it.isNotEmpty() }
    }

    Column(Modifier.fillMaxSize()) {
        IosSearchField(
            query = search,
            onQueryChange = { search = it },
            placeholder = "Rechercher une action",
            modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 14.dp)
        )
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            if (courtes) {
                item(key = "utiles") {
                    IosSection(header = "Les plus utiles", separatorInset = 60.dp) {
                        ESSENTIELLES.filter { avecQuestion || it != ActionType.ASK }.mapNotNull(ActionRegistry::find).forEach { action -> row { LigneAction(action, isBackendAvailable, onPick) } }
                    }
                    IosSectionGap(24.dp)
                    IosSection {
                        row { IosRow(title = "Toutes les actions", value = "${ActionRegistry.all.size}", accessory = IosAccessory.Chevron, onClick = { toutes = true }) }
                    }
                    IosSectionGap(24.dp)
                }
            } else grouped.forEach { (category, actions) ->
                item(key = category.name) {
                    IosSection(header = category.label, separatorInset = 60.dp) {
                        actions.forEach { action -> row { LigneAction(action, isBackendAvailable, onPick) } }
                    }
                    IosSectionGap(24.dp)
                }
            }
            if (grouped.isEmpty()) {
                item {
                    Text(
                        "Aucune action ne correspond à « $search ».",
                        style = IosType.subheadline,
                        color = Ios.colors.secondaryLabel,
                        modifier = Modifier.padding(24.dp)
                    )
                }
            }
        }
    }
}

/** Ce qu'on met le plus souvent dans un raccourci. Le reste est derrière « Toutes les actions » et la recherche. */
private val ESSENTIELLES = listOf(
    ActionType.LAUNCH_APP, ActionType.MEDIA_CONTROL, ActionType.SET_VOLUME, ActionType.SET_ALARM, ActionType.SET_TIMER,
    ActionType.TOGGLE_DND, ActionType.TOGGLE_TORCH, ActionType.SET_BRIGHTNESS, ActionType.CALL_NUMBER, ActionType.SEND_SMS, ActionType.SPEAK,
    ActionType.ASK, ActionType.AI_TASK
)

@Composable
private fun LigneAction(action: Action, isBackendAvailable: (Backend) -> Boolean, onPick: (Action) -> Unit) {
    val availability = availabilityOf(action, isBackendAvailable)
    IosRow(
        title = action.label,
        subtitle = when (availability) {
            Availability.BLOCKED -> requirementOf(action.backend)
            else -> action.description.ifBlank { null }
        },
        icon = { ActionIconTile(action.type, dimmed = availability == Availability.BLOCKED) },
        enabled = availability != Availability.BLOCKED,
        accessory = IosAccessory.Chevron,
        onClick = { onPick(action) }
    )
}

@Composable
private fun ParamsStep(
    action: Action,
    spec: ActionSpec,
    availableSlots: List<String>,
    onChange: (ActionSpec) -> Unit
) {
    var advanced by remember { 
        // Déjà réglé : on le montre.
        mutableStateOf(
            spec.critical || spec.delayMsBefore > 0 ||
                action.paramsSchema.any { p -> !p.required && spec.params[p.key].orEmpty().let { it.isNotBlank() && it != p.default } }
        )
     }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 24.dp)
    ) {
        Row(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionIconTile(action.type, size = 44.dp)
            Spacer(Modifier.width(14.dp))
            Text(
                action.description.ifBlank { action.label },
                style = IosType.subheadline,
                color = Ios.colors.secondaryLabel
            )
        }

        // L'indispensable d'abord. Une action qui n'a que du facultatif (un appel : contact ou numéro) montre tout.
        val indispensables = action.paramsSchema.filter { it.required }.ifEmpty { action.paramsSchema }
        val visibles = if (advanced) action.paramsSchema else indispensables
        visibles.forEach { param ->
            ParamField(
                spec = param,
                value = spec.params[param.key] ?: param.default.orEmpty(),
                availableSlots = availableSlots,
                onValueChange = { value -> onChange(spec.copy(params = spec.params + (param.key to value))) }
            )
            IosSectionGap(24.dp)
        }

        IosSection {
            row {
                IosRow(
                    title = "Plus d'options",
                    accessory = IosAccessory.Switch(advanced) { advanced = it }
                )
            }
            if (advanced) {
                row {
                    IosRow(
                        title = "Tout arrêter si elle échoue",
                        accessory = IosAccessory.Switch(spec.critical) { onChange(spec.copy(critical = it)) }
                    )
                }
                row {
                    IosPressableRow(onClick = null) {
                        Text("Attendre avant", style = IosType.body, color = Ios.colors.label, modifier = Modifier.weight(1f))
                        IosTextField(
                            value = if (spec.delayMsBefore > 0) (spec.delayMsBefore / 1000).toString() else "",
                            onValueChange = { text ->
                                val seconds = text.filter(Char::isDigit).take(4).toLongOrNull() ?: 0L
                                onChange(spec.copy(delayMsBefore = seconds * 1000))
                            },
                            placeholder = "0",
                            keyboardType = KeyboardType.Number,
                            modifier = Modifier.width(60.dp)
                        )
                        Text("s", style = IosType.body, color = Ios.colors.secondaryLabel)
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** Les valeurs par défaut non saisies sont écrites explicitement à la validation. */
private fun requiredFilled(action: Action, spec: ActionSpec): ActionSpec {
    val withDefaults = action.paramsSchema
        .mapNotNull { param -> (spec.params[param.key] ?: param.default)?.let { param.key to it } }
        .toMap()
    return spec.copy(params = withDefaults)
}

private fun isComplete(action: Action, spec: ActionSpec): Boolean =
    action.paramsSchema
        .filter { it.required }
        .all { param -> (spec.params[param.key] ?: param.default).orEmpty().isNotBlank() }
