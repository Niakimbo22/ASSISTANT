package com.nico.assistant.ui.actionpicker

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.nico.assistant.action.ParamSpec
import com.nico.assistant.action.ParamType
import com.nico.assistant.apps.AppEntry
import com.nico.assistant.apps.AppRepository
import com.nico.assistant.core.matching.TextNormalizer
import com.nico.assistant.data.repo.AutomationRepository
import com.nico.assistant.ui.theme.AppIcon
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosAccessory
import com.nico.assistant.ui.theme.IosMetrics
import com.nico.assistant.ui.theme.IosPressableRow
import com.nico.assistant.ui.theme.IosRow
import com.nico.assistant.ui.theme.IosSearchField
import com.nico.assistant.ui.theme.IosSection
import com.nico.assistant.ui.theme.IosSegmented
import com.nico.assistant.ui.theme.IosSheet
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.Symbols
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * Formulaires générés depuis un schéma (`paramsSchema` des actions, `ConditionSpecs` des
 * conditions). **Aucun formulaire n'est écrit à la main** (spec §5.2) : ajouter une action
 * rend son formulaire disponible automatiquement. Seul le rendu change : des sections de
 * liste groupée, comme dans Raccourcis sur iPhone.
 */

/** Un paramètre = une section : son nom en en-tête, le champ, l'aide en pied. */
@Composable
fun ParamField(
    spec: ParamSpec,
    value: String,
    availableSlots: List<String>,
    onValueChange: (String) -> Unit
) {
    val header = spec.label + if (spec.required) "" else " (facultatif)"
    val footer = cleanHint(spec.hint)
    when (spec.type) {
        ParamType.ENUM -> ChoiceList(header, footer, spec.options, value, onValueChange)
        ParamType.TOGGLE -> IosSection(header = header, footer = footer) {
            row {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    IosSegmented(options = ToggleOptions, selected = value, onSelect = onValueChange)
                }
            }
        }
        ParamType.APP_PICKER -> AppPickerField(header, footer, value, spokenSlotOf(availableSlots), onValueChange)
        ParamType.AUTOMATION_PICKER -> AutomationPickerField(header, value, onValueChange)
        ParamType.NUMBER, ParamType.DURATION ->
            TextParam(header, footer, spec, value, KeyboardType.Number, availableSlots, onValueChange)
        ParamType.URL -> TextParam(header, footer, spec, value, KeyboardType.Uri, availableSlots, onValueChange)
        else -> TextParam(header, footer, spec, value, KeyboardType.Text, availableSlots, onValueChange)
    }
}

/** Mots variables propres aux phrases (pas l'heure, la date…) : candidats pour « l'app que je nomme ». */
private val SYSTEM_SLOT_NAMES = setOf("heure", "date", "batterie", "texte")

private fun spokenSlotOf(slots: List<String>): String? = slots.firstOrNull { it !in SYSTEM_SLOT_NAMES }

/** Les aides écrites pour les développeurs (« Accepte les {slots} ») ne s'affichent pas. */
private fun cleanHint(hint: String?): String? =
    hint?.takeUnless { it.contains('{') || it.contains("slot", ignoreCase = true) }?.takeIf { it.isNotBlank() }

/** Un champ libre accepte les mots variables ; un menu ou une bascule, non. */
private val ParamSpec.acceptsSlots: Boolean
    get() = type in setOf(ParamType.TEXT, ParamType.URL, ParamType.NUMBER, ParamType.DURATION, ParamType.CONTACT_PICKER)

@Composable
private fun TextParam(
    header: String,
    footer: String?,
    spec: ParamSpec,
    value: String,
    keyboard: KeyboardType,
    availableSlots: List<String>,
    onValueChange: (String) -> Unit
) {
    val colors = Ios.colors
    val slots = if (spec.acceptsSlots) availableSlots else emptyList()
    IosSection(header = header, footer = footer) {
        row {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = IosMetrics.CellMinHeight)
                    .padding(horizontal = IosMetrics.CellPaddingH, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    textStyle = IosType.body.copy(color = colors.label),
                    cursorBrush = SolidColor(colors.accent),
                    visualTransformation = SlotTransformation(colors.accent),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = keyboard,
                        capitalization = if (keyboard == KeyboardType.Text) KeyboardCapitalization.Sentences else KeyboardCapitalization.None
                    ),
                    singleLine = keyboard != KeyboardType.Text,
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        if (value.isEmpty()) {
                            Text(spec.default?.takeIf { it.isNotBlank() } ?: "Écris ici", style = IosType.body, color = colors.tertiaryLabel)
                        }
                        inner()
                    }
                )
            }
        }
        if (slots.isNotEmpty()) {
            row {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Insérer", style = IosType.footnote, color = colors.secondaryLabel)
                    slots.forEach { slot ->
                        SlotPill(slotLabel(slot)) { onValueChange(value + "{$slot}") }
                    }
                }
            }
        }
    }
}

/** Nom lisible d'un mot variable : « l'heure », « ce que tu dis », « le contact ». */
fun slotLabel(slot: String): String = when (slot) {
    "heure" -> "L'heure"
    "date" -> "La date"
    "batterie" -> "La batterie"
    "texte" -> "Ce que tu dis"
    else -> slot.replaceFirstChar { it.uppercase() }
}

@Composable
private fun SlotPill(text: String, onClick: () -> Unit) {
    val colors = Ios.colors
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(colors.accent.copy(alpha = 0.16f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Symbols.Add, null, tint = colors.accent, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(3.dp))
        Text(text, style = IosType.footnote.copy(fontWeight = FontWeight.Medium), color = colors.accent)
    }
}

/**
 * Affiche « {heure} » comme une étiquette « heure » colorée, sans accolades : l'utilisateur
 * voit un mot, pas du code. Le texte stocké, lui, garde la syntaxe que le moteur comprend.
 */
class SlotTransformation(private val accent: Color) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val source = text.text
        val tokens = Regex("\\{([^{}]+)\\}").findAll(source).toList()
        if (tokens.isEmpty()) return TransformedText(text, OffsetMapping.Identity)

        // Correspondances caractère par caractère, construites en même temps que le texte.
        val toTransformed = IntArray(source.length + 1)
        val toOriginal = ArrayList<Int>()
        val out = buildAnnotatedString {
            var cursor = 0
            for (token in tokens) {
                for (i in cursor until token.range.first) {
                    toTransformed[i] = length
                    toOriginal += i
                    append(source[i])
                }
                val label = " ${slotLabel(token.groupValues[1]).lowercase()} "
                val start = length
                withStyle(SpanStyle(color = accent, background = accent.copy(alpha = 0.16f), fontWeight = FontWeight.Medium)) {
                    append(label)
                }
                for (i in token.range) toTransformed[i] = start
                repeat(label.length) { toOriginal += token.range.last + 1 }
                cursor = token.range.last + 1
            }
            for (i in cursor until source.length) {
                toTransformed[i] = length
                toOriginal += i
                append(source[i])
            }
            toTransformed[source.length] = length
            toOriginal += source.length
        }
        return TransformedText(out, object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int = toTransformed[offset.coerceIn(0, source.length)]
            override fun transformedToOriginal(offset: Int): Int = toOriginal[offset.coerceIn(0, toOriginal.lastIndex)]
        })
    }
}

/** Liste à coche iOS : une ligne par option. */
@Composable
fun ChoiceList(
    header: String?,
    footer: String?,
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit
) {
    IosSection(header = header, footer = footer) {
        options.forEach { (value, label) ->
            row {
                IosRow(
                    title = label,
                    accessory = if (value == selected) IosAccessory.Check else IosAccessory.None,
                    onClick = { onSelect(value) }
                )
            }
        }
    }
}

/** Les automatisations existantes, pour la composition (RUN_AUTOMATION). */
@Composable
private fun AutomationPickerField(header: String, value: String, onValueChange: (String) -> Unit) {
    val context = LocalContext.current
    val automations by remember { AutomationRepository.from(context).observeAll() }
        .collectAsState(initial = emptyList())
    if (automations.isEmpty()) {
        IosSection(header = header, footer = "Crée d'abord un autre raccourci.") {}
    } else {
        ChoiceList(header, null, automations.map { it.id to it.name.ifBlank { "Sans nom" } }, value, onValueChange)
    }
}

/** Choix d'app parmi celles réellement installées : jamais un paquet codé en dur. */
@Composable
private fun AppPickerField(
    header: String,
    footer: String?,
    value: String,
    spokenSlot: String?,
    onValueChange: (String) -> Unit
) {
    val context = LocalContext.current
    var showPicker by remember { mutableStateOf(false) }
    val resolved = remember(value) { appLabelOf(context, value) }
    val spoken = value.startsWith("{")

    IosSection(
        header = header,
        footer = if (spoken) "L'app sera celle que tu nommes à voix haute." else footer
    ) {
        row {
            IosPressableRow(onClick = { showPicker = true }) {
                if (resolved != null) {
                    AppIcon(value, size = 30.dp)
                    Spacer(Modifier.width(14.dp))
                }
                Text(
                    when {
                        resolved != null -> resolved
                        spoken -> "L'app que je nomme"
                        value.isNotBlank() -> value
                        else -> "Choisir une app"
                    },
                    style = IosType.body,
                    color = if (resolved == null && !spoken && value.isBlank()) Ios.colors.accent else Ios.colors.label,
                    modifier = Modifier.weight(1f)
                )
                Icon(Symbols.ChevronRight, null, tint = Ios.colors.tertiaryLabel, modifier = Modifier.size(20.dp))
            }
        }
    }

    if (showPicker) {
        AppPickerSheet(
            selected = value,
            spokenSlot = spokenSlot,
            onPick = {
                onValueChange(it)
                showPicker = false
            },
            onDismiss = { showPicker = false }
        )
    }
}

/** Nom lisible d'une app ; `null` pour un mot variable ou une app absente. */
fun appLabelOf(context: Context, pkg: String): String? {
    if (pkg.isBlank() || pkg.contains('{')) return null
    return runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrNull()
}

/** Les apps installées, recherche en haut, vraies icônes. [onPick] reçoit le paquet. */
@Composable
fun AppPickerSheet(
    selected: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
    spokenSlot: String? = null
) {
    val context = LocalContext.current
    var search by remember { mutableStateOf("") }
    val apps by produceState<List<AppEntry>?>(initialValue = null) {
        value = withContext(Dispatchers.IO) { AppRepository(context).listLaunchableApps() }
    }
    val filtered = remember(apps, search) {
        val needle = TextNormalizer.normalize(search)
        apps.orEmpty().filter { needle.isEmpty() || TextNormalizer.normalize(it.label).contains(needle) }
    }
    val colors = Ios.colors

    IosSheet(title = "Applications", onDismiss = onDismiss, fullHeight = true) {
        IosSearchField(
            query = search,
            onQueryChange = { search = it },
            placeholder = "Rechercher une app",
            modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp)
        )
        LazyColumn(Modifier.fillMaxWidth().fillMaxHeight()) {
            if (spokenSlot != null && search.isBlank()) {
                item {
                    IosSection(footer = "L'app sera le mot que tu dis à la place de « ${slotLabel(spokenSlot).lowercase()} » dans ta phrase.") {
                        row {
                            IosRow(
                                title = "L'app que je nomme",
                                icon = { com.nico.assistant.ui.theme.IosIconTile(Symbols.MicFilled, colors.purple) },
                                accessory = if (selected.startsWith("{")) IosAccessory.Check else IosAccessory.None,
                                onClick = { onPick("{$spokenSlot}") }
                            )
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
            item {
                if (apps == null) {
                    Text("Chargement…", style = IosType.subheadline, color = colors.secondaryLabel, modifier = Modifier.padding(20.dp))
                }
            }
            item {
                IosSection(separatorInset = 60.dp) {
                    filtered.forEach { app ->
                        row {
                            IosRow(
                                title = app.label,
                                icon = { AppIcon(app.packageName, size = 30.dp) },
                                accessory = if (app.packageName == selected) IosAccessory.Check else IosAccessory.None,
                                onClick = { onPick(app.packageName) }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}
