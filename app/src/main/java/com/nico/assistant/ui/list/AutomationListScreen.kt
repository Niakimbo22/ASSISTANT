package com.nico.assistant.ui.list

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nico.assistant.core.wake.TalosStatus
import com.nico.assistant.data.model.Automation
import com.nico.assistant.ui.theme.ActionIconTile
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosAccessory
import com.nico.assistant.ui.theme.IosAlert
import com.nico.assistant.ui.theme.IosAlertButton
import com.nico.assistant.ui.theme.IosBarButton
import com.nico.assistant.ui.theme.IosButtonRow
import com.nico.assistant.ui.theme.IosIconTile
import com.nico.assistant.ui.theme.IosMetrics
import com.nico.assistant.ui.theme.IosMotion
import com.nico.assistant.ui.theme.IosPressableRow
import com.nico.assistant.ui.theme.IosRow
import com.nico.assistant.ui.theme.IosScreen
import com.nico.assistant.ui.theme.IosSearchField
import com.nico.assistant.ui.theme.IosSection
import com.nico.assistant.ui.theme.IosSectionGap
import com.nico.assistant.ui.theme.IosSwitch
import com.nico.assistant.ui.theme.IosToast
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.OrbColors
import com.nico.assistant.ui.theme.Symbols
import com.nico.assistant.ui.theme.TalosOrb
import com.nico.assistant.ui.theme.rememberHaptics
import kotlinx.coroutines.delay

/** Au-delà, la recherche apparaît sous le titre. */
private const val SEARCH_THRESHOLD = 6

/**
 * Accueil : la carte Talos (écoute permanente) puis la liste des raccourcis vocaux, comme
 * l'écran « Raccourcis vocaux » d'iPhone. Chaque ligne se lit telle qu'on la dit :
 * « Talos, bonne nuit ».
 */
@Composable
fun AutomationListScreen(
    viewModel: AutomationListViewModel,
    talosStatus: TalosStatus,
    talosEnabled: Boolean,
    wakeWord: String,
    isDefaultAssistant: Boolean,
    onMakeDefault: () -> Unit,
    listening: Boolean,
    voiceLevel: Float,
    onToggleTalos: (Boolean) -> Unit,
    onOpenTalos: () -> Unit,
    onCreate: () -> Unit,
    onEdit: (Automation) -> Unit,
    onMic: () -> Unit,
    onOpenSettings: () -> Unit,
    onEcrire: () -> Unit = {},
    /** Ouvre les discussions passées ; `null` s'il n'y en a pas. */
    onHistorique: (() -> Unit)? = null,
    topBanner: @Composable () -> Unit = {}
) {
    val automations by viewModel.automations.collectAsState()
    val query by viewModel.query.collectAsState()
    val deleted by viewModel.recentlyDeleted.collectAsState()
    val totals by viewModel.totals.collectAsState()
    val ajoutees by viewModel.ajoutees.collectAsState()
    var menuFor by remember { mutableStateOf<Automation?>(null) }
    val haptics = rememberHaptics()

    // Le message « Supprimé · Annuler » reste 5 s.
    LaunchedEffect(deleted) {
        if (deleted != null) {
            delay(5_000)
            viewModel.clearUndo()
        }
    }

    IosScreen(
        title = "Réflexes",
        trailing = {
            IosBarButton(icon = Symbols.Settings, onClick = onOpenSettings, contentDescription = "Réglages")
        },
        bottomInset = 92.dp,
        overlay = {
            BarreParler(listening = listening, level = voiceLevel, onMic = onMic, onEcrire = onEcrire, onHistorique = onHistorique)
            IosToast(
                message = deleted?.let { "« ${it.name} » supprimé" },
                actionLabel = "Annuler",
                onAction = viewModel::undoDelete,
                bottomPadding = 100.dp
            )
        }
    ) {
        item(key = "creer") { BoutonCreer(onCreate) }

        item(key = "maj") { topBanner() }

        item(key = "talos") {
            TalosCard(
                status = talosStatus,
                enabled = talosEnabled,
                wakeWord = wakeWord,
                isDefaultAssistant = isDefaultAssistant,
                onToggle = onToggleTalos,
                onOpen = onOpenTalos,
                onMakeDefault = onMakeDefault
            )
            IosSectionGap(28.dp)
        }

        val nombre = totals?.first
        val enAjout = ajoutees.isNotEmpty()
        if (nombre != null && nombre > SEARCH_THRESHOLD && !enAjout) {
            item(key = "recherche") {
                IosSearchField(
                    query = query,
                    onQueryChange = viewModel::setQuery,
                    placeholder = "Rechercher un réflexe",
                    modifier = Modifier.padding(horizontal = IosMetrics.ScreenPadding).padding(bottom = 20.dp)
                )
            }
        }

        if (nombre == 0 || enAjout) {
            item(key = "suggestions") {
                Suggestions(
                    wakeWord = wakeWord, ajoutees = ajoutees, onAdd = viewModel::createFromTemplate,
                    onFini = viewModel::finirAjout
                )
            }
        } else if (nombre != null) {
            item(key = "liste") {
                IosSection(
                    header = if (query.isBlank()) "Mes réflexes" else "Résultats",
                    footer = if (query.isBlank()) "Touche un réflexe pour le modifier. Appui long pour le désactiver ou le supprimer." else null,
                    separatorInset = 60.dp
                ) {
                    automations.forEach { automation ->
                        row {
                            AutomationRow(
                                automation = automation,
                                wakeWord = wakeWord,
                                onClick = { onEdit(automation) },
                                onLongClick = {
                                    haptics.gestureStart()
                                    menuFor = automation
                                }
                            )
                        }
                    }
                }
                if (automations.isEmpty() && query.isNotBlank()) {
                    Text(
                        "Aucun réflexe ne correspond à « $query ».",
                        style = IosType.subheadline,
                        color = Ios.colors.secondaryLabel,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(24.dp)
                    )
                }
            }
        }
    }

    menuFor?.let { automation ->
        IosAlert(
            title = automation.name,
            message = automation.phrases.firstOrNull()?.let { "« ${wakeWord}, ${humanize(it)} »" },
            buttons = listOf(
                IosAlertButton(if (automation.enabled) "Désactiver" else "Activer") {
                    viewModel.setEnabled(automation, !automation.enabled)
                    menuFor = null
                },
                IosAlertButton("Supprimer", destructive = true) {
                    viewModel.delete(automation)
                    menuFor = null
                },
                IosAlertButton("Annuler", bold = true) { menuFor = null }
            ),
            onDismiss = { menuFor = null }
        )
    }
}

/**
 * La carte d'en-tête : Talos et comment l'appeler. D'abord le bouton power (Talos assistant
 * par défaut, sans écoute en arrière-plan), puis, en option, l'écoute permanente du mot.
 */
@Composable
private fun TalosCard(
    status: TalosStatus,
    enabled: Boolean,
    wakeWord: String,
    isDefaultAssistant: Boolean,
    onToggle: (Boolean) -> Unit,
    onOpen: () -> Unit,
    onMakeDefault: () -> Unit
) {
    val colors = Ios.colors
    val listening = enabled && (status is TalosStatus.Listening || status is TalosStatus.Awake)
    val line = when {
        isDefaultAssistant && listening -> "Appui long sur le bouton power, ou dis « $wakeWord »"
        isDefaultAssistant -> "Appui long sur le bouton power pour me parler"
        listening -> "Dis « $wakeWord » pour me parler"
        else -> "En bas : écris-moi, ou touche le micro"
    }
    val wakeLine = when (status) {
        is TalosStatus.Problem -> status.problem.message
        is TalosStatus.Pause -> status.raison.texte
        is TalosStatus.Listening, is TalosStatus.Awake -> "En écoute : « $wakeWord »"
        TalosStatus.Starting -> "Démarrage…"
        TalosStatus.Off -> if (enabled) "En pause, touche pour relancer" else "« $wakeWord » sans toucher le téléphone"
    }
    IosSection(separatorInset = 16.dp) {
        row {
            IosPressableRow(onClick = onOpen) {
                TalosOrb(size = 52.dp, active = status is TalosStatus.Awake, idle = !listening && !isDefaultAssistant)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("Talos", style = IosType.title3, color = colors.label)
                    Text(line, style = IosType.subheadline, color = colors.secondaryLabel, maxLines = 3)
                }
                Icon(Symbols.ChevronRight, null, tint = colors.tertiaryLabel, modifier = Modifier.size(20.dp))
            }
        }
        if (!isDefaultAssistant) {
            row {
                IosButtonRow(
                    text = "Mettre Talos sur le bouton power",
                    icon = Symbols.PowerSettings,
                    onClick = onMakeDefault
                )
            }
        }
        row {
            IosRow(
                title = "Écoute permanente",
                subtitle = wakeLine,
                titleStyle = IosType.body,
                accessory = IosAccessory.Switch(enabled, onToggle)
            )
        }
    }
}

/** Une ligne de raccourci : icône de la première action, nom, et la phrase à dire. */
@Composable
private fun AutomationRow(
    automation: Automation,
    wakeWord: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val colors = Ios.colors
    val first = automation.actions.firstOrNull()
    IosPressableRow(
        onClick = onClick, onLongClick = onLongClick,
        onClickLabel = "Modifier", onLongClickLabel = "Désactiver ou supprimer"
    ) {
        if (first != null) {
            ActionIconTile(first.type, dimmed = !automation.enabled)
        } else {
            IosIconTile(Symbols.AutoAwesomeFilled, colors.gray)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                automation.name.ifBlank { "Sans nom" },
                style = IosType.body,
                color = if (automation.enabled) colors.label else colors.secondaryLabel,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val phrase = automation.phrases.firstOrNull()
            Text(
                if (phrase != null) "« $wakeWord, ${humanize(phrase)} »" else "Aucune phrase",
                style = IosType.subheadline,
                color = colors.secondaryLabel,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (!automation.enabled) {
            Text("Désactivé", style = IosType.subheadline, color = colors.tertiaryLabel)
            Spacer(Modifier.width(4.dp))
        }
        Icon(Symbols.ChevronRight, null, tint = colors.tertiaryLabel, modifier = Modifier.size(20.dp))
    }
}

/**
 * Les mots variables d'une phrase (« appelle {contact} ») s'affichent comme on les dit :
 * « appelle … ». L'utilisateur ne voit jamais d'accolades.
 */
internal fun humanize(phrase: String): String =
    phrase.replace(Regex("\\{[^}]*\\}"), "…")

/** Écran vide : des raccourcis prêts à l'emploi, ajoutés d'un geste. */
@Composable
private fun Suggestions(wakeWord: String, ajoutees: Set<String>, onAdd: (Automation) -> Unit, onFini: () -> Unit) {
    val templates = remember { AutomationTemplates.all() }
    IosSection(
        header = "Suggestions",
        footer = "Touche une suggestion pour l'ajouter. Tu pourras la modifier ensuite.",
        separatorInset = 60.dp
    ) {
        templates.forEach { template ->
            row {
                val done = template.name in ajoutees
                IosRow(
                    title = template.name,
                    subtitle = "« $wakeWord, ${template.phrases.first()} »",
                    icon = { ActionIconTile(template.actions.first().type) },
                    accessory = if (done) IosAccessory.Check else IosAccessory.None,
                    trailing = if (done) null else {
                        { Icon(Symbols.Add, null, tint = Ios.colors.accent, modifier = Modifier.size(24.dp)) }
                    },
                    onClick = if (done) null else ({ onAdd(template) })
                )
            }
        }
    }
    if (ajoutees.isNotEmpty()) {
        IosSectionGap(24.dp)
        IosSection { row { IosButtonRow("Voir mes réflexes", onClick = onFini, icon = Symbols.Check) } }
    }
}

/** Ce qu'on vient faire ici : apprendre quelque chose à Talos. Le plus gros bouton de l'écran, tout en haut. */
@Composable
private fun BoutonCreer(onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) IosMotion.PressedScale else 1f, IosMotion.bouncy(), label = "créer")
    val forme = RoundedCornerShape(24.dp)
    Row(
        Modifier
            .padding(horizontal = IosMetrics.ScreenPadding)
            .padding(top = 4.dp, bottom = 22.dp)
            .fillMaxWidth()
            .scale(scale)
            .shadow(14.dp, forme, ambientColor = OrbColors.Violet, spotColor = OrbColors.Violet)
            .clip(forme)
            .background(Brush.linearGradient(listOf(OrbColors.Magenta, OrbColors.Violet, OrbColors.Blue)))
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 22.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(52.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) {
            Icon(Symbols.Add, null, tint = Color.White, modifier = Modifier.size(32.dp))
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text("Créer un réflexe", style = IosType.title2, color = Color.White)
            Text("Explique-moi, je m'occupe du reste", style = IosType.subheadline, color = Color.White.copy(alpha = 0.88f))
        }
    }
}

/** En bas de l'accueil : écrire à Talos, revoir les discussions passées, ou lui parler sans dire son nom. */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.BarreParler(
    listening: Boolean, level: Float, onMic: () -> Unit, onEcrire: () -> Unit, onHistorique: (() -> Unit)?
) {
    val colors = Ios.colors
    Row(
        Modifier
            .align(Alignment.BottomCenter)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = IosMetrics.ScreenPadding)
            .padding(bottom = 16.dp)
            .widthIn(max = 460.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            Modifier
                .weight(1f)
                .height(60.dp)
                .shadow(12.dp, CircleShape)
                .clip(CircleShape)
                .background(if (colors.isDark) Color(0xFF33264A) else Color.White)
                .border(IosMetrics.Hairline, colors.separator, CircleShape)
                .clickable(role = Role.Button, onClick = onEcrire)
                .padding(start = 22.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Écris à Talos…", style = IosType.body, color = colors.secondaryLabel, maxLines = 1, modifier = Modifier.weight(1f))
            if (onHistorique != null) Box(
                Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onHistorique).semantics { contentDescription = "Discussions passées" },
                contentAlignment = Alignment.Center
            ) { Icon(Symbols.History, null, tint = colors.secondaryLabel, modifier = Modifier.size(24.dp)) }
        }
        Spacer(Modifier.width(12.dp))
        MicButton(listening, level, onMic)
    }
}

/** Parler sans dire le mot d'activation. */
@Composable
private fun MicButton(listening: Boolean, level: Float, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.92f else 1f, IosMotion.bouncy(), label = "micro")
    Box(
        Modifier
            .scale(scale)
            .size(60.dp)
            .shadow(16.dp, CircleShape, ambientColor = OrbColors.Violet, spotColor = OrbColors.Violet)
            .clip(CircleShape)
            .background(Brush.linearGradient(listOf(OrbColors.Magenta, OrbColors.Violet, OrbColors.Blue)))
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .semantics { if (listening) contentDescription = "Arrêter d'écouter" },
        contentAlignment = Alignment.Center
    ) {
        if (listening) {
            TalosOrb(size = 54.dp, active = true, level = level)
        } else {
            Icon(Symbols.MicFilled, contentDescription = "Parler", tint = Color.White, modifier = Modifier.size(28.dp))
        }
    }
}
