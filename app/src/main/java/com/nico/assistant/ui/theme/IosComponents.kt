package com.nico.assistant.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

// ---------------------------------------------------------------------------
// Listes groupées
// ---------------------------------------------------------------------------

/** Collecte les lignes d'une [IosSection] pour pouvoir tracer les séparateurs entre elles. */
class IosRowsScope internal constructor() {
    internal val rows = mutableListOf<@Composable () -> Unit>()

    fun row(content: @Composable () -> Unit) {
        rows += content
    }
}

/**
 * Section de liste groupée « inset » : en-tête discret, carte arrondie, pied de section.
 *
 * @param separatorInset retrait du séparateur à gauche ; 62 dp quand les lignes portent une
 * icône (le trait commence sous le texte, comme dans Réglages).
 */
@Composable
fun IosSection(
    modifier: Modifier = Modifier,
    header: String? = null,
    footer: String? = null,
    separatorInset: Dp = IosMetrics.CellPaddingH,
    content: IosRowsScope.() -> Unit
) {
    val scope = IosRowsScope().apply(content)
    val colors = Ios.colors
    Column(modifier.fillMaxWidth().padding(horizontal = IosMetrics.ScreenPadding)) {
        if (header != null) {
            Text(
                header,
                style = IosType.footnote,
                color = colors.secondaryLabel,
                modifier = Modifier.padding(start = IosMetrics.CellPaddingH, bottom = 7.dp)
            )
        }
        if (scope.rows.isNotEmpty()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(IosMetrics.CellRadius))
                    .background(colors.cell)
            ) {
                scope.rows.forEachIndexed { index, row ->
                    if (index > 0) IosSeparator(separatorInset)
                    row()
                }
            }
        }
        if (footer != null) {
            Text(
                footer,
                style = IosType.footnote,
                color = colors.secondaryLabel,
                modifier = Modifier.padding(start = IosMetrics.CellPaddingH, end = IosMetrics.CellPaddingH, top = 7.dp)
            )
        }
    }
}

@Composable
fun IosSeparator(inset: Dp = IosMetrics.CellPaddingH) {
    Box(
        Modifier
            .padding(start = inset)
            .fillMaxWidth()
            .height(IosMetrics.Hairline)
            .background(Ios.colors.separator)
    )
}

/** Espace vertical standard entre deux sections. */
@Composable
fun IosSectionGap(height: Dp = IosMetrics.SectionGap) = Spacer(Modifier.height(height))

/**
 * La même carte qu'une [IosSection], mais paresseuse : chaque ligne est un élément de la liste,
 * dessiné seulement quand il est à l'écran. Les coins arrondis vont à la première et à la dernière.
 */
fun <T> LazyListScope.lignesIos(
    lignes: List<T>,
    cle: (T) -> Any,
    separatorInset: Dp = IosMetrics.CellPaddingH,
    ligne: @Composable (T) -> Unit
) {
    itemsIndexed(lignes, key = { _, element -> cle(element) }, contentType = { _, _ -> "ligne" }) { index, element ->
        val haut = if (index == 0) IosMetrics.CellRadius else 0.dp
        val bas = if (index == lignes.lastIndex) IosMetrics.CellRadius else 0.dp
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = IosMetrics.ScreenPadding)
                .clip(RoundedCornerShape(topStart = haut, topEnd = haut, bottomStart = bas, bottomEnd = bas))
                .background(Ios.colors.cell)
        ) {
            if (index > 0) IosSeparator(separatorInset)
            ligne(element)
        }
    }
}

/** En-tête ou pied d'une carte paresseuse, au même endroit que ceux d'une [IosSection]. */
@Composable
fun IosSectionNote(texte: String, modifier: Modifier = Modifier) {
    Text(
        texte,
        style = IosType.footnote,
        color = Ios.colors.secondaryLabel,
        modifier = modifier.padding(horizontal = IosMetrics.ScreenPadding + IosMetrics.CellPaddingH, vertical = 7.dp)
    )
}

/** Ce qui s'affiche à droite d'une ligne. */
sealed interface IosAccessory {
    data object None : IosAccessory
    data object Chevron : IosAccessory
    data object Check : IosAccessory
    data class Switch(val checked: Boolean, val onChange: (Boolean) -> Unit) : IosAccessory
}

/**
 * Ligne de liste : pictogramme facultatif, titre, sous-titre, valeur à droite et accessoire.
 * Toute la ligne s'éclaire à l'appui, comme une cellule iOS.
 */
@Composable
fun IosRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    value: String? = null,
    icon: (@Composable () -> Unit)? = null,
    accessory: IosAccessory = IosAccessory.None,
    titleColor: Color = Ios.colors.label,
    titleStyle: TextStyle = IosType.body,
    subtitleMaxLines: Int = 2,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null
) {
    val colors = Ios.colors
    val haptics = rememberHaptics()
    val switch = accessory as? IosAccessory.Switch
    // Sans autre geste, c'est toute la ligne qui est l'interrupteur : une seule annonce, avec son nom et son état.
    val bascule = switch?.takeIf { onClick == null }?.let { s ->
        Bascule(s.checked, Role.Switch, enabled) { haptics.toggle(it); s.onChange(it) }
    }
    val choisi = accessory == IosAccessory.Check
    IosPressableRow(
        onClick = if (enabled) onClick else null,
        modifier = if (choisi) modifier.semantics { selected = true } else modifier,
        bascule = bascule
    ) {
        if (icon != null) {
            icon()
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f).alpha(if (enabled) 1f else 0.45f)) {
            Text(title, style = titleStyle, color = titleColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = IosType.subheadline,
                    color = colors.secondaryLabel,
                    maxLines = subtitleMaxLines,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 1.dp)
                )
            }
        }
        if (value != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                value,
                style = IosType.body,
                color = colors.secondaryLabel,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                // Mesurée avant le titre : elle ne prend que sa place, et reste collée à droite.
                modifier = Modifier.widthIn(max = 150.dp)
            )
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
        when (accessory) {
            IosAccessory.None -> Unit
            IosAccessory.Chevron -> {
                Spacer(Modifier.width(6.dp))
                Icon(Symbols.ChevronRight, null, tint = colors.tertiaryLabel, modifier = Modifier.size(20.dp))
            }
            IosAccessory.Check -> {
                Spacer(Modifier.width(8.dp))
                Icon(Symbols.Check, null, tint = colors.accent, modifier = Modifier.size(22.dp))
            }
            is IosAccessory.Switch -> {
                Spacer(Modifier.width(10.dp))
                // La ligne porte déjà le geste et l'annonce : ici, seulement le dessin.
                if (bascule != null) DessinInterrupteur(accessory.checked, enabled, Modifier)
                else IosSwitch(
                    checked = accessory.checked,
                    onCheckedChange = accessory.onChange,
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = title }
                )
            }
        }
    }
}

/** Une ligne qui est elle-même un interrupteur ou une case : son état est annoncé. */
data class Bascule(val coche: Boolean, val role: Role, val active: Boolean = true, val surChangement: (Boolean) -> Unit)

/** Base de toute cellule : hauteur minimale, marges, surbrillance à l'appui. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun IosPressableRow(
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    bascule: Bascule? = null,
    onClickLabel: String? = null,
    onLongClickLabel: String? = null,
    content: @Composable RowScope.() -> Unit
) {
    val colors = Ios.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val touchable = onClick != null || onLongClick != null || bascule?.active == true
    val background by animateColorAsState(
        if (pressed && touchable) colors.cellPressed.copy(alpha = if (colors.isDark) 0.18f else 1f) else Color.Transparent,
        label = "cellule"
    )
    val clickModifier = when {
        bascule != null -> Modifier.toggleable(
            value = bascule.coche, interactionSource = interaction, indication = null,
            enabled = bascule.active, role = bascule.role, onValueChange = bascule.surChangement
        )
        onClick == null && onLongClick == null -> Modifier
        // combinedClickable lit toujours les derniers gestes et annonce l'appui long.
        onLongClick != null -> Modifier.combinedClickable(
            interactionSource = interaction, indication = null, role = Role.Button,
            onClickLabel = onClickLabel, onLongClickLabel = onLongClickLabel,
            onLongClick = onLongClick, onClick = { onClick?.invoke() }
        )
        else -> Modifier.clickable(interactionSource = interaction, indication = null, role = Role.Button, onClickLabel = onClickLabel) { onClick?.invoke() }
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(background)
            .then(clickModifier)
            .heightIn(min = IosMetrics.CellMinHeight)
            .padding(horizontal = IosMetrics.CellPaddingH, vertical = IosMetrics.CellPaddingV),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

/**
 * Porte la zone touchable à 44 dp de haut sans rien changer au dessin : la place prise reste
 * [hauteur]. Utile quand la ligne autour est elle-même touchable et prendrait l'appui.
 */
fun Modifier.cibleHaute(hauteur: Dp): Modifier = layout { mesurable, contraintes ->
    val prevue = hauteur.roundToPx()
    val cible = maxOf(prevue, 44.dp.roundToPx())
    val place = mesurable.measure(contraintes.copy(minHeight = cible, maxHeight = cible))
    layout(place.width, prevue) { place.place(0, (prevue - cible) / 2) }
}

/** Ligne-bouton : « Ajouter un raccourci », « Supprimer ». */
@Composable
fun IosButtonRow(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = Ios.colors.accent,
    icon: ImageVector? = null,
    centered: Boolean = false,
    enabled: Boolean = true
) {
    IosPressableRow(onClick = if (enabled) onClick else null, modifier = modifier) {
        if (icon != null) {
            Icon(icon, null, tint = color, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
        }
        Text(
            text,
            style = IosType.body,
            color = color.copy(alpha = if (enabled) 1f else 0.4f),
            textAlign = if (centered) TextAlign.Center else TextAlign.Start,
            modifier = Modifier.weight(1f)
        )
    }
}

/** Carré coloré à pictogramme blanc, comme dans Réglages. */
@Composable
fun IosIconTile(
    icon: ImageVector,
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = IosMetrics.IconTile,
    dimmed: Boolean = false
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * (IosMetrics.IconTileRadius / IosMetrics.IconTile)))
            .background(if (dimmed) Ios.colors.gray.copy(alpha = 0.5f) else color),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.62f))
    }
}

// ---------------------------------------------------------------------------
// Contrôles
// ---------------------------------------------------------------------------

/** Interrupteur iOS : 51 × 31, pastille blanche qui glisse sur ressort. */
@Composable
fun IosSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val haptics = rememberHaptics()
    DessinInterrupteur(
        checked, enabled,
        modifier
            .cibleHaute(31.dp)
            .toggleable(value = checked, enabled = enabled, interactionSource = null, indication = null, role = Role.Switch) {
                haptics.toggle(it)
                onCheckedChange(it)
            }
            .wrapContentHeight()
    )
}

@Composable
private fun DessinInterrupteur(checked: Boolean, enabled: Boolean, modifier: Modifier) {
    val colors = Ios.colors
    val track by animateColorAsState(
        if (checked) colors.green else colors.fill.copy(alpha = if (colors.isDark) 0.32f else 0.16f).compositeOver(colors.gray.copy(alpha = 0.35f)),
        label = "piste"
    )
    val thumb by animateDpAsState(if (checked) 22.dp else 2.dp, IosMotion.snappy(), label = "pastille")
    Box(
        modifier = modifier
            .size(width = 51.dp, height = 31.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .background(track)
    ) {
        Box(
            Modifier
                .offset(x = thumb, y = 2.dp)
                .size(27.dp)
                .shadow(3.dp, CircleShape)
                .background(Color.White, CircleShape)
        )
    }
}

private fun Color.compositeOver(background: Color): Color {
    val a = alpha + background.alpha * (1 - alpha)
    if (a == 0f) return Color.Transparent
    return Color(
        red = (red * alpha + background.red * background.alpha * (1 - alpha)) / a,
        green = (green * alpha + background.green * background.alpha * (1 - alpha)) / a,
        blue = (blue * alpha + background.blue * background.alpha * (1 - alpha)) / a,
        alpha = a
    )
}

/** Contrôle segmenté (« Automatique | Clair | Sombre »). */
@Composable
fun <T> IosSegmented(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = Ios.colors
    val haptics = rememberHaptics()
    val index = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    // Hauteurs minimales : avec un texte agrandi, le contrôle grandit au lieu de rogner.
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = 34.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(colors.fill)
            .padding(2.dp)
    ) {
        BoxWithConstraints(Modifier.matchParentSize()) {
            val segment = maxWidth / options.size
            val offset by animateDpAsState(segment * index, IosMotion.snappy(), label = "segment")
            Box(
                Modifier
                    .offset(x = offset)
                    .width(segment)
                    .fillMaxHeight()
                    .shadow(2.dp, RoundedCornerShape(7.dp))
                    .background(if (colors.isDark) Color(0xFF636366) else Color.White, RoundedCornerShape(7.dp))
            )
        }
        Row(Modifier.fillMaxWidth()) {
            options.forEach { (value, label) ->
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 30.dp)
                        .selectable(selected = value == selected, interactionSource = null, indication = null, role = Role.Tab) {
                            if (value != selected) {
                                haptics.tick()
                                onSelect(value)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        label,
                        style = IosType.footnote.copy(fontWeight = if (value == selected) FontWeight.SemiBold else FontWeight.Medium),
                        color = colors.label,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/** Curseur iOS : piste fine, pastille blanche ombrée. Valeur dans [range]. */
@Composable
fun IosSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    onValueChangeFinished: () -> Unit = {}
) {
    val colors = Ios.colors
    val density = LocalDensity.current
    var widthPx by remember { mutableFloatStateOf(1f) }
    val fraction = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
    val thumbSize = 28.dp
    val thumbPx = with(density) { thumbSize.toPx() }
    // Les gestes durent plus qu'une composition : ils doivent toujours appeler les dernières actions.
    val changer by rememberUpdatedState(onValueChange)
    val terminer by rememberUpdatedState(onValueChangeFinished)
    fun valueAt(x: Float): Float {
        val f = ((x - thumbPx / 2) / (widthPx - thumbPx)).coerceIn(0f, 1f)
        return range.start + f * (range.endInclusive - range.start)
    }
    Box(
        modifier
            .fillMaxWidth()
            .height(thumbSize)
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(value, range)
                setProgress { visee ->
                    changer(visee.coerceIn(range.start, range.endInclusive))
                    terminer()
                    true
                }
            }
            .pointerInput(range) {
                detectTapGestures { changer(valueAt(it.x)); terminer() }
            }
            .pointerInput(range) {
                detectHorizontalDragGestures(
                    onDragEnd = { terminer() },
                    // Geste repris par le défilement : la valeur affichée est quand même gardée.
                    onDragCancel = { terminer() },
                    onHorizontalDrag = { change, _ -> changer(valueAt(change.position.x)) }
                )
            },
        contentAlignment = Alignment.CenterStart
    ) {
        // Piste et partie active dessinées d'un trait : elles s'arrêtent au centre de la pastille.
        val track = colors.fill.copy(alpha = if (colors.isDark) 0.55f else 1f)
        val active = colors.accent
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(thumbSize)) {
            val y = size.height / 2
            val stroke = 4.dp.toPx()
            val startX = thumbPx / 2
            val endX = size.width - thumbPx / 2
            val thumbX = startX + fraction * (endX - startX)
            drawLine(track, androidx.compose.ui.geometry.Offset(startX, y), androidx.compose.ui.geometry.Offset(endX, y), stroke, androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(active, androidx.compose.ui.geometry.Offset(startX, y), androidx.compose.ui.geometry.Offset(thumbX, y), stroke, androidx.compose.ui.graphics.StrokeCap.Round)
        }
        Box(
            Modifier
                .offset { IntOffset((fraction * (widthPx - thumbPx)).roundToInt(), 0) }
                .size(thumbSize)
                .shadow(4.dp, CircleShape)
                .background(Color.White, CircleShape)
        )
    }
}

/** Champ de texte nu, posé dans une cellule (nom d'un raccourci, phrase…). */
@Composable
fun IosTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    style: TextStyle = IosType.body,
    singleLine: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.Sentences,
    imeAction: ImeAction = ImeAction.Done,
    onSubmit: () -> Unit = {}
) {
    val colors = Ios.colors
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = singleLine,
        textStyle = style.copy(color = colors.label),
        cursorBrush = SolidColor(colors.accent),
        keyboardOptions = KeyboardOptions(capitalization = capitalization, keyboardType = keyboardType, imeAction = imeAction),
        keyboardActions = KeyboardActions(onAny = { onSubmit() }),
        modifier = modifier,
        decorationBox = { inner ->
            val centered = style.textAlign == TextAlign.Center
            Box(Modifier.fillMaxWidth(), contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart) {
                if (value.isEmpty()) {
                    Text(placeholder, style = style, color = colors.tertiaryLabel, maxLines = if (singleLine) 1 else 3, modifier = Modifier.fillMaxWidth())
                }
                inner()
            }
        }
    )
}

/** Cellule contenant un champ de texte. */
@Composable
fun IosTextFieldRow(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
    trailing: (@Composable RowScope.() -> Unit)? = null
) {
    IosPressableRow(onClick = null, modifier = modifier) {
        if (label != null) {
            Text(label, style = IosType.body, color = Ios.colors.label, modifier = Modifier.width(110.dp))
        }
        IosTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = placeholder,
            keyboardType = keyboardType,
            singleLine = singleLine,
            imeAction = if (singleLine) ImeAction.Done else ImeAction.Default,
            modifier = Modifier.weight(1f)
        )
        if (trailing != null) trailing()
    }
}

/** Champ de recherche arrondi gris, loupe à gauche, croix pour effacer. */
@Composable
fun IosSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Rechercher"
) {
    val colors = Ios.colors
    Row(
        modifier
            .fillMaxWidth()
            .height(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.fill)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Symbols.Search, null, tint = colors.secondaryLabel, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(6.dp))
        IosTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = placeholder,
            capitalization = KeyboardCapitalization.None,
            imeAction = ImeAction.Search,
            modifier = Modifier.weight(1f)
        )
        if (query.isNotEmpty()) {
            Icon(
                Symbols.CancelFilled,
                contentDescription = "Effacer",
                tint = colors.tertiaryLabel,
                modifier = Modifier
                    .size(20.dp)
                    .clickable(interactionSource = null, indication = null, role = Role.Button) { onQueryChange("") }
            )
        }
    }
}

/** Bouton plein en capsule (« Continuer », « Mettre à jour »). Un seul par écran. */
@Composable
fun IosFilledButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = Ios.colors.accent,
    enabled: Boolean = true,
    icon: ImageVector? = null
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) IosMotion.PressedScale else 1f, IosMotion.snappy(), label = "bouton")
    Row(
        modifier
            .scale(scale)
            .heightIn(min = 50.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (enabled) color else Ios.colors.fill)
            .clickable(enabled = enabled, interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(icon, null, tint = if (enabled) Color.White else Ios.colors.tertiaryLabel, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = IosType.headline, color = if (enabled) Color.White else Ios.colors.tertiaryLabel)
    }
}

/** Bouton texte de barre de navigation (« Annuler », « OK ») ou icône seule. */
@Composable
fun IosBarButton(
    text: String? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    bold: Boolean = false,
    enabled: Boolean = true,
    color: Color = Ios.colors.accent,
    contentDescription: String? = text
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Row(
        modifier
            .heightIn(min = 44.dp)
            .alpha(if (!enabled) 0.35f else if (pressed) 0.4f else 1f)
            .clickable(enabled = enabled, interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) Icon(icon, contentDescription = contentDescription, tint = color, modifier = Modifier.size(if (text == null) 26.dp else 24.dp))
        if (text != null) {
            Text(text, style = if (bold) IosType.headline else IosType.body, color = color)
        }
    }
}
