package com.nico.assistant.ui.editor

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.runtime.saveable.rememberSaveable
import com.nico.assistant.ui.SuivrePresence
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nico.assistant.action.ActionRegistry
import com.nico.assistant.action.ActionResult
import com.nico.assistant.action.Backend
import com.nico.assistant.core.condition.Condition
import com.nico.assistant.core.executor.ExecutionReport
import com.nico.assistant.data.db.MatchMode
import com.nico.assistant.data.model.ActionSpec
import com.nico.assistant.ui.actionpicker.ActionPickerSheet
import com.nico.assistant.ui.actionpicker.ChoiceList
import com.nico.assistant.ui.actionpicker.ParamSummary
import com.nico.assistant.ui.actionpicker.appLabelOf
import com.nico.assistant.ui.actionpicker.slotLabel
import com.nico.assistant.ui.list.humanize
import com.nico.assistant.ui.theme.ActionIconTile
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosAccessory
import com.nico.assistant.ui.theme.IosAlert
import com.nico.assistant.ui.theme.IosAlertButton
import com.nico.assistant.ui.theme.IosBackButton
import com.nico.assistant.ui.theme.IosBarButton
import com.nico.assistant.ui.theme.IosButtonRow
import com.nico.assistant.ui.theme.IosIconTile
import com.nico.assistant.ui.theme.IosMetrics
import com.nico.assistant.ui.theme.IosPressableRow
import com.nico.assistant.ui.theme.IosRow
import com.nico.assistant.ui.theme.IosScreen
import com.nico.assistant.ui.theme.IosSection
import com.nico.assistant.ui.theme.IosSectionGap
import com.nico.assistant.ui.theme.IosSheet
import com.nico.assistant.ui.theme.IosTextField
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.Symbols
import com.nico.assistant.ui.theme.TalosOrb
import com.nico.assistant.ui.theme.rememberHaptics
import kotlinx.coroutines.launch

/**
 * Éditeur d'un raccourci, en trois blocs simples : le nom, ce qu'on dit, ce qui se passe.
 * Tout le reste (conditions, réponse vocale, confirmation…) est rangé dans « Options
 * avancées », fermé par défaut : un débutant n'a jamais à y aller.
 */
@Composable
fun EditorScreen(
    viewModel: EditorViewModel,
    wakeWord: String,
    isBackendAvailable: (Backend) -> Boolean = { it == Backend.INTENT || it == Backend.INTERNAL },
    /** La carte d'écoute est par-dessus : le retour est pour elle. */
    carteOuverte: Boolean = false,
    onBack: () -> Unit
) {
    val draft by viewModel.draft.collectAsState()
    val saved by viewModel.saved.collectAsState()
    val report by viewModel.testReport.collectAsState()
    val running by viewModel.running.collectAsState()
    val dictation by viewModel.dictation.collectAsState()
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val shake = remember { Animatable(0f) }
    val context = LocalContext.current

    var editingIndex by remember { mutableStateOf<Int?>(null) }
    var pickerOpen by remember { mutableStateOf(false) }
    var conditionPickerOpen by remember { mutableStateOf(false) }
    var actionMenu by remember { mutableStateOf<Int?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmerAbandon by remember { mutableStateOf(false) }
    val automation = draft.automation
    var showErrors by rememberSaveable(automation.id) { mutableStateOf(false) }
    var advanced by rememberSaveable(automation.id) {
        mutableStateOf(
            automation.conditions.isNotEmpty() || automation.feedbackText != null ||
                automation.confirmBeforeRun || automation.matchMode != MatchMode.FUZZY
        )
    }

    LaunchedEffect(saved) {
        if (saved) {
            viewModel.consumeSaved()
            onBack()
        }
    }

    fun trySave() {
        if (viewModel.saisie.isNotBlank()) {
            viewModel.addPhrase(viewModel.saisie)
            viewModel.saisie = ""
        }
        if (viewModel.draft.value.isValid) {
            haptics.confirm()
            viewModel.save()
        } else {
            haptics.reject()
            showErrors = true
            scope.launch {
                for (x in listOf(10f, -8f, 6f, -4f, 0f)) shake.animateTo(x, spring(stiffness = 4000f))
            }
        }
    }

    fun quitter() {
        if (viewModel.modifie) confirmerAbandon = true else onBack()
    }
    BackHandler(enabled = viewModel.modifie && !carteOuverte) { confirmerAbandon = true }
    // Appli quittée ou éditeur fermé : la dictée rend le micro.
    SuivrePresence(surArrierePlan = viewModel::stopDictation)

    IosScreen(
        title = draft.name.ifBlank { if (draft.isNew) "Nouveau raccourci" else "Raccourci" },
        largeTitle = false,
        leading = { IosBackButton("Raccourcis", ::quitter) },
        trailing = { IosBarButton(text = "OK", bold = true, onClick = ::trySave) }
    ) {
        // En-tête : l'icône du raccourci et son nom, au centre, comme dans Raccourcis.
        item(key = "entete") {
            Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val first = draft.actions.firstOrNull()
                if (first != null) ActionIconTile(first.type, size = 64.dp) else TalosOrb(size = 64.dp)
                Spacer(Modifier.height(14.dp))
                IosTextField(
                    value = draft.name,
                    onValueChange = viewModel::setName,
                    placeholder = "Nom du raccourci",
                    style = IosType.title2.copy(textAlign = TextAlign.Center),
                    modifier = Modifier
                        .padding(horizontal = 40.dp)
                        .fillMaxWidth()
                        .graphicsLayer { translationX = shake.value * density }
                )
                if (showErrors && draft.name.isBlank()) {
                    Text("Donne-lui un nom", style = IosType.footnote, color = Ios.colors.red, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }

        item(key = "phrases") {
            IosSection(
                header = "Quand je dis",
                footer = when {
                    dictation?.error != null -> dictation?.error
                    showErrors && draft.phrases.none { it.isNotBlank() } -> "Ajoute au moins une phrase."
                    else -> "Dis « $wakeWord », attends le petit son, puis l'une de ces phrases. Plusieurs façons de dire la même chose aident Talos à comprendre."
                }
            ) {
                draft.phrases.forEachIndexed { index, phrase ->
                    row {
                        IosPressableRow(onClick = null) {
                            RemoveDot { viewModel.removePhrase(index) }
                            Spacer(Modifier.width(12.dp))
                            Text(
                                "« ${humanize(phrase)} »",
                                style = IosType.body,
                                color = Ios.colors.label,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
                row {
                    IosPressableRow(onClick = null) {
                        AddDot()
                        Spacer(Modifier.width(12.dp))
                        val listening = dictation
                        if (listening != null && listening.error == null) {
                            Text(
                                listening.partial.ifBlank { "Je t'écoute…" },
                                style = IosType.body,
                                color = Ios.colors.secondaryLabel,
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            IosTextField(
                                value = viewModel.saisie,
                                onValueChange = { viewModel.saisie = it },
                                placeholder = "Ajouter une phrase",
                                imeAction = ImeAction.Done,
                                onSubmit = {
                                    viewModel.addPhrase(viewModel.saisie)
                                    viewModel.saisie = ""
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        if (listening != null && listening.error == null) {
                            Box(
                                Modifier
                                    .clickable(role = Role.Button, onClick = viewModel::toggleDictation)
                                    .semantics { contentDescription = "Arrêter la dictée" }
                            ) {
                                TalosOrb(size = 30.dp, active = true, level = listening.level)
                            }
                        } else {
                            Icon(
                                Symbols.MicFilled,
                                contentDescription = "Dicter la phrase",
                                tint = Ios.colors.accent,
                                modifier = Modifier
                                    .size(26.dp)
                                    .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = viewModel::toggleDictation)
                            )
                        }
                    }
                }
            }
            IosSectionGap()
        }

        item(key = "actions") {
            IosSection(
                header = "Alors",
                footer = if (showErrors && draft.actions.isEmpty()) "Ajoute au moins une action." else if (draft.actions.size > 1) "Les actions s'enchaînent de haut en bas. Appui long pour les déplacer." else null,
                separatorInset = 60.dp
            ) {
                draft.actions.forEachIndexed { index, spec ->
                    row {
                        ActionRow(
                            spec = spec,
                            appLabel = { appLabelOf(context, it) },
                            onClick = {
                                editingIndex = index
                                pickerOpen = true
                            },
                            onLongClick = {
                                haptics.gestureStart()
                                actionMenu = index
                            }
                        )
                    }
                }
                row {
                    IosButtonRow(
                        text = "Ajouter une action",
                        icon = Symbols.Add,
                        onClick = {
                            editingIndex = null
                            pickerOpen = true
                        }
                    )
                }
            }
            IosSectionGap()
        }

        item(key = "essai") {
            IosSection {
                row {
                    IosRow(
                        title = if (running) "Test en cours…" else "Tester maintenant",
                        titleColor = Ios.colors.accent,
                        icon = { IosIconTile(Symbols.PlayArrowFilled, Ios.colors.green) },
                        enabled = draft.actions.isNotEmpty() && !running,
                        onClick = viewModel::testNow
                    )
                }
                row {
                    IosRow(
                        title = "Activé",
                        icon = { IosIconTile(Symbols.BoltFilled, Ios.colors.orange) },
                        accessory = IosAccessory.Switch(automation.enabled, viewModel::setEnabled)
                    )
                }
                row {
                    IosRow(
                        title = "Options avancées",
                        icon = { IosIconTile(Symbols.Tune, Ios.colors.gray) },
                        accessory = IosAccessory.Switch(advanced) { advanced = it }
                    )
                }
            }
            IosSectionGap()
        }

        if (advanced) {
            item(key = "conditions") {
                IosSection(
                    header = "Seulement si",
                    footer = "Sans condition, le raccourci marche tout le temps.",
                    separatorInset = 60.dp
                ) {
                    conditionRows(
                        conditions = draft.conditions,
                        onRemove = viewModel::removeCondition,
                        onAddRequest = { conditionPickerOpen = true }
                    )
                }
                IosSectionGap()
            }
            item(key = "reponse") {
                IosSection(
                    header = "Réponse à voix haute",
                    footer = "Vide : Talos dit simplement ce qu'il a fait. Tu peux insérer " +
                        listOf("heure", "date", "batterie").joinToString(", ") { slotLabel(it).lowercase() } + "."
                ) {
                    row {
                        IosPressableRow(onClick = null) {
                            IosTextField(
                                value = automation.feedbackText.orEmpty(),
                                onValueChange = viewModel::setFeedbackText,
                                placeholder = "Ex. C'est fait, bonne nuit !",
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    row {
                        IosRow(
                            title = "Demander avant d'agir",
                            accessory = IosAccessory.Switch(automation.confirmBeforeRun, viewModel::setConfirmBeforeRun)
                        )
                    }
                }
                IosSectionGap()
            }
            item(key = "correspondance") {
                ChoiceList(
                    header = "Reconnaissance de la phrase",
                    footer = "« Souple » comprend la phrase même dite un peu autrement. C'est le meilleur choix presque toujours.",
                    options = MatchMode.entries.map { it.name to (MATCH_MODE_LABELS[it] ?: it.name) },
                    selected = automation.matchMode.name,
                    onSelect = { viewModel.setMatchMode(MatchMode.valueOf(it)) }
                )
                IosSectionGap()
            }
        }

        if (!draft.isNew) {
            item(key = "supprimer") {
                IosSection {
                    row { IosButtonRow("Supprimer le raccourci", onClick = { confirmDelete = true }, color = Ios.colors.red, centered = true) }
                }
            }
        }
    }

    if (pickerOpen) {
        val index = editingIndex
        ActionPickerSheet(
            initial = index?.let { draft.actions.getOrNull(it) },
            availableSlots = draft.availableSlots,
            isBackendAvailable = isBackendAvailable,
            onConfirm = { spec ->
                if (index == null) viewModel.addAction(spec) else viewModel.replaceAction(index, spec)
                pickerOpen = false
                editingIndex = null
            },
            onDismiss = {
                pickerOpen = false
                editingIndex = null
            }
        )
    }

    if (conditionPickerOpen) {
        ConditionPickerSheet(
            onConfirm = { condition: Condition ->
                viewModel.addCondition(condition)
                conditionPickerOpen = false
            },
            onDismiss = { conditionPickerOpen = false }
        )
    }

    actionMenu?.let { index ->
        val label = draft.actions.getOrNull(index)?.let { ActionRegistry.find(it.type)?.label } ?: "Action"
        IosAlert(
            title = label,
            message = null,
            buttons = buildList {
                if (index > 0) add(IosAlertButton("Monter") { viewModel.moveAction(index, index - 1); actionMenu = null })
                if (index < draft.actions.lastIndex) add(IosAlertButton("Descendre") { viewModel.moveAction(index, index + 1); actionMenu = null })
                add(IosAlertButton("Dupliquer") { viewModel.duplicateAction(index); actionMenu = null })
                add(IosAlertButton("Supprimer", destructive = true) { viewModel.removeAction(index); actionMenu = null })
                add(IosAlertButton("Annuler", bold = true) { actionMenu = null })
            },
            onDismiss = { actionMenu = null }
        )
    }

    if (confirmDelete) {
        IosAlert(
            title = "Supprimer « ${draft.name.ifBlank { "ce raccourci" }} » ?",
            message = "Cette action est définitive.",
            buttons = listOf(
                IosAlertButton("Annuler") { confirmDelete = false },
                IosAlertButton("Supprimer", destructive = true, bold = true) {
                    confirmDelete = false
                    viewModel.delete()
                }
            ),
            onDismiss = { confirmDelete = false }
        )
    }

    if (confirmerAbandon) {
        IosAlert(
            title = "Quitter sans enregistrer ?",
            message = "Tes modifications seront perdues.",
            buttons = listOf(
                IosAlertButton("Continuer", bold = true) { confirmerAbandon = false },
                IosAlertButton("Quitter", destructive = true) {
                    confirmerAbandon = false
                    onBack()
                }
            ),
            onDismiss = { confirmerAbandon = false }
        )
    }

    report?.let { TestReportSheet(it, viewModel::dismissTestReport) }
}

/** Une action de la chaîne : icône, nom, et le résumé lisible de ses réglages. */
@Composable
private fun ActionRow(
    spec: ActionSpec,
    appLabel: (String) -> String?,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val action = ActionRegistry.find(spec.type)
    val summary = action?.let { ParamSummary.of(it.paramsSchema, spec.params, appLabel) }.orEmpty()
    IosPressableRow(
        onClick = onClick, onLongClick = onLongClick,
        onClickLabel = "Modifier", onLongClickLabel = "Déplacer, dupliquer ou supprimer"
    ) {
        ActionIconTile(spec.type)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(action?.label ?: spec.type.name, style = IosType.body, color = Ios.colors.label)
            val details = buildList {
                if (summary.isNotBlank()) add(humanizeSlots(summary))
                if (spec.delayMsBefore > 0) add("après ${spec.delayMsBefore / 1000} s")
            }.joinToString(" · ")
            if (details.isNotBlank()) {
                Text(details, style = IosType.subheadline, color = Ios.colors.secondaryLabel, maxLines = 2)
            }
        }
        Icon(Symbols.ChevronRight, null, tint = Ios.colors.tertiaryLabel, modifier = Modifier.size(20.dp))
    }
}

/** « Il est {heure} » → « Il est l'heure » : jamais d'accolades à l'écran. */
internal fun humanizeSlots(text: String): String =
    text.replace(Regex("\\{([^{}]+)\\}")) { slotLabel(it.groupValues[1]).lowercase() }

/** Rond rouge « − » à gauche d'une ligne supprimable (iOS). */
@Composable
private fun RemoveDot(onClick: () -> Unit) {
    Box(
        Modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(Ios.colors.red)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Retirer la phrase" },
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.size(width = 10.dp, height = 2.dp).background(Color.White))
    }
}

/** Rond vert « + » à gauche de la ligne d'ajout (iOS). */
@Composable
private fun AddDot() {
    Box(
        Modifier.size(22.dp).clip(CircleShape).background(Ios.colors.green),
        contentAlignment = Alignment.Center
    ) {
        Icon(Symbols.Add, null, tint = Color.White, modifier = Modifier.size(18.dp))
    }
}

/** Résultat du test, action par action : indispensable pour comprendre ce qui coince. */
@Composable
private fun TestReportSheet(report: ExecutionReport, onDismiss: () -> Unit) {
    val haptics = rememberHaptics()
    LaunchedEffect(report) { if (report.success) haptics.confirm() else haptics.reject() }
    val colors = Ios.colors
    IosSheet(title = "Résultat du test", onDismiss = onDismiss, cancelLabel = null, confirmLabel = "OK", onConfirm = onDismiss) {
        Column(Modifier.padding(bottom = 16.dp)) {
            Row(Modifier.padding(horizontal = 20.dp).padding(bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (report.success) Symbols.CheckCircleFilled else Symbols.WarningFilled,
                    null,
                    tint = if (report.success) colors.green else colors.orange,
                    modifier = Modifier.size(30.dp)
                )
                Spacer(Modifier.width(12.dp))
                Text(report.feedbackText(), style = IosType.body, color = colors.label)
            }
            IosSection(
                footer = when {
                    report.stoppedEarly -> "Arrêté : une action indispensable a échoué."
                    report.blockedBy != null -> "Condition non remplie : ${report.blockedBy}"
                    else -> null
                },
                separatorInset = 60.dp
            ) {
                report.outcomes.forEach { outcome ->
                    row {
                        val action = ActionRegistry.find(outcome.spec.type)
                        IosRow(
                            title = action?.label ?: outcome.spec.type.name,
                            subtitle = (outcome.result as? ActionResult.Failure)?.reason,
                            icon = { ActionIconTile(outcome.spec.type) },
                            trailing = {
                                Icon(
                                    if (outcome.succeeded) Symbols.CheckCircleFilled else Symbols.ErrorFilled,
                                    contentDescription = if (outcome.succeeded) "Réussie" else "Échouée",
                                    tint = if (outcome.succeeded) colors.green else colors.red,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        )
                    }
                }
            }
        }
    }
}

private val MATCH_MODE_LABELS = mapOf(
    MatchMode.FUZZY to "Souple (recommandé)",
    MatchMode.EXACT to "Exactement cette phrase",
    MatchMode.CONTAINS to "La phrase contient ces mots",
    MatchMode.REGEX to "Expression régulière (expert)"
)
