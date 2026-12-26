package com.nico.assistant.ui.theme

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Hauteur de la barre de navigation compacte (sous la barre d'état). */
val IosNavBarHeight = 44.dp

/** Fond de l'app : dégradé violet en sombre, gris groupé en clair. Il passe derrière tous les verres. */
@Composable
fun IosBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val fond = rememberEtatVerre()
    Box(modifier.fillMaxSize()) {
        Box(Modifier.matchParentSize().sourceVerre(fond).background(Ios.colors.background))
        CompositionLocalProvider(LocalFondVerre provides fond) { content() }
    }
}

/**
 * Écran iOS : grand titre qui défile avec le contenu, barre compacte qui apparaît (titre
 * centré) dès que le grand titre passe dessous. Les boutons sont en verre ; le contenu
 * s'efface avant d'atteindre le titre, jamais deux textes l'un sur l'autre.
 *
 * @param largeTitle `false` pour les écrans de détail : titre centré d'emblée.
 * @param header contenu fixé sous le grand titre (champ de recherche, carte d'état…).
 * @param bottomInset hauteur réservée en bas pour un élément flottant (bouton micro).
 */
@Composable
fun IosScreen(
    title: String,
    modifier: Modifier = Modifier,
    largeTitle: Boolean = true,
    listState: LazyListState = rememberLazyListState(),
    leading: @Composable RowScope.() -> Unit = {},
    trailing: @Composable RowScope.() -> Unit = {},
    bottomInset: Dp = 0.dp,
    overlay: @Composable BoxScope.() -> Unit = {},
    content: LazyListScope.() -> Unit
) {
    val colors = Ios.colors
    val density = LocalDensity.current
    val largeTitleHeightPx = with(density) { 52.dp.toPx() }
    // Barre compacte : visible dès que le grand titre est sous la barre.
    val collapsed by remember(largeTitle) {
        derivedStateOf {
            if (!largeTitle) {
                listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 2
            } else {
                listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > largeTitleHeightPx * 0.8f
            }
        }
    }
    val barAlpha by animateFloatAsState(if (collapsed) 1f else 0f, label = "barre")
    val titleAlpha by animateFloatAsState(if (!largeTitle || collapsed) 1f else 0f, label = "titre")
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // Le plus large des deux côtés : le titre centré ne passe jamais par-dessus.
    var cotes by remember { mutableIntStateOf(with(density) { 88.dp.roundToPx() }) }

    val contenu = rememberEtatVerre()
    IosBackground(modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .sourceVerre(contenu)
                .fonduSousBarre(statusTop + IosNavBarHeight) { barAlpha }
                .imePadding(),
            contentPadding = PaddingValues(top = statusTop + IosNavBarHeight, bottom = navBottom + bottomInset + 24.dp)
        ) {
            if (largeTitle) {
                item(key = "grand-titre", contentType = "grand-titre") {
                    Text(
                        title,
                        style = IosType.largeTitle,
                        color = colors.label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(horizontal = 20.dp)
                            .padding(top = 2.dp, bottom = 8.dp)
                    )
                }
            }
            content()
        }

        CompositionLocalProvider(LocalVerreContenu provides contenu) {
        Box(
            Modifier
                .fillMaxWidth()
                .padding(top = statusTop)
                .height(IosNavBarHeight)
                .padding(horizontal = 8.dp)
        ) {
            Row(Modifier.align(Alignment.CenterStart).onSizeChanged { cotes = maxOf(cotes, it.width) }, verticalAlignment = Alignment.CenterVertically, content = leading)
            Text(
                title,
                style = IosType.headline,
                color = colors.label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = with(density) { cotes.toDp() } + 8.dp)
                    .graphicsLayer { alpha = titleAlpha }
            )
            Row(Modifier.align(Alignment.CenterEnd).onSizeChanged { cotes = maxOf(cotes, it.width) }, verticalAlignment = Alignment.CenterVertically, content = trailing)
        }
        overlay()
        }
    }
}

/**
 * Le contenu s'efface sous la barre compacte de hauteur [barre], au rythme de [force] (0 : le grand
 * titre est là, rien ne s'efface). Lu au dessin : le défilement ne recompose rien.
 */
internal fun Modifier.fonduSousBarre(barre: Dp, force: () -> Float): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val f = force()
        if (f <= 0f) return@drawWithContent
        val h = (barre + 18.dp).toPx()
        val cache = Color.Black.copy(alpha = 1f - 0.94f * f)
        drawRect(
            Brush.verticalGradient(0f to cache, 0.62f to cache, 1f to Color.Black, startY = 0f, endY = h),
            size = size.copy(height = h),
            blendMode = BlendMode.DstIn
        )
    }

/** Bouton retour iOS : chevron + libellé de l'écran précédent. */
@Composable
fun IosBackButton(label: String = "Retour", onClick: () -> Unit) {
    val colors = Ios.colors
    val appui = rememberAppuiVerre()
    Row(
        Modifier
            .heightIn(min = 44.dp)
            .clickable(interactionSource = appui.interactions, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 3.dp, vertical = 2.dp)
            .gonfle(appui)
            .verreFlottant(CircleShape)
            .halo(appui)
            .heightIn(min = 40.dp)
            .padding(start = 6.dp, end = 15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Symbols.ChevronLeft, contentDescription = "Retour", tint = colors.accent, modifier = Modifier.size(28.dp))
        Text(label, style = IosType.body, color = colors.accent, maxLines = 1)
    }
}

/** Petit titre de groupe hors carte, au-dessus d'une grille ou d'un bloc libre. */
@Composable
fun IosSectionTitle(text: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 8.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        Text(text, style = IosType.title3, color = Ios.colors.label, modifier = Modifier.weight(1f))
        if (action != null) {
            Text(
                action,
                style = IosType.body,
                color = Ios.colors.accent,
                modifier = Modifier.clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onAction)
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Feuilles et alertes
// ---------------------------------------------------------------------------

/**
 * Feuille modale iOS (« page sheet ») : poignée, en-tête « Annuler · Titre · OK ».
 *
 * @param onConfirm `null` : pas de bouton de droite (la feuille se ferme d'un geste).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IosSheet(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    cancelLabel: String? = "Annuler",
    confirmLabel: String = "OK",
    confirmEnabled: Boolean = true,
    onConfirm: (() -> Unit)? = null,
    fullHeight: Boolean = false,
    onBack: (() -> Unit)? = null,
    backLabel: String = "Retour",
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = Ios.colors
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        // Le verre est posé par la feuille elle-même : elle sait si l'écran derrière est flouté.
        containerColor = Color.Transparent,
        contentColor = colors.label,
        shape = RoundedCornerShape(topStart = IosMetrics.SheetRadius, topEnd = IosMetrics.SheetRadius),
        dragHandle = null,
        // Sous l'heure et la batterie : sans ça, « Annuler » et « OK » se dessinent dessus.
        modifier = modifier.statusBarsPadding()
    ) {
        val floute = flouDerriereFenetre()
        val forme = RoundedCornerShape(topStart = IosMetrics.SheetRadius, topEnd = IosMetrics.SheetRadius)
        Column((if (fullHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth()).verreFenetre(forme, floute)) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(top = 6.dp, bottom = 4.dp)
                    .size(width = 36.dp, height = 5.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(colors.tertiaryLabel)
            )
            Box(Modifier.fillMaxWidth().height(IosNavBarHeight).padding(horizontal = 8.dp)) {
                if (onBack != null) {
                    Box(Modifier.align(Alignment.CenterStart)) { IosBackButton(backLabel, onBack) }
                } else if (cancelLabel != null) {
                    IosBarButton(text = cancelLabel, onClick = onDismiss, modifier = Modifier.align(Alignment.CenterStart))
                }
                Text(
                    title,
                    style = IosType.headline,
                    color = colors.label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = if (onBack != null) 112.dp else 90.dp)
                )
                if (onConfirm != null) {
                    IosBarButton(
                        text = confirmLabel,
                        bold = true,
                        enabled = confirmEnabled,
                        onClick = onConfirm,
                        modifier = Modifier.align(Alignment.CenterEnd)
                    )
                }
            }
            content()
            Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars).height(12.dp))
        }
    }
}

/** Un bouton d'alerte. [destructive] : rouge ; [bold] : action par défaut. */
data class IosAlertButton(
    val label: String,
    val destructive: Boolean = false,
    val bold: Boolean = false,
    val onClick: () -> Unit
)

/** Alerte iOS centrée : titre, message, boutons séparés par des filets. */
@Composable
fun IosAlert(
    title: String,
    message: String?,
    buttons: List<IosAlertButton>,
    onDismiss: () -> Unit
) {
    val colors = Ios.colors
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .width(290.dp)
                .verreFenetre(RoundedCornerShape(28.dp), flouDerriereFenetre(), if (colors.isDark) Color(0xFF2C2236) else Color(0xFFF5F5F7))
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 19.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(title, style = IosType.headline, color = colors.label, textAlign = TextAlign.Center)
                if (message != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(message, style = IosType.footnote, color = colors.label, textAlign = TextAlign.Center)
                }
            }
            val horizontal = buttons.size == 2
            Box(Modifier.fillMaxWidth().height(IosMetrics.Hairline).background(colors.separator))
            if (horizontal) {
                Row(Modifier.fillMaxWidth().height(44.dp)) {
                    buttons.forEachIndexed { index, button ->
                        if (index > 0) Box(Modifier.width(IosMetrics.Hairline).fillMaxSize().weight(0.001f).background(colors.separator))
                        AlertButtonCell(button, Modifier.weight(1f))
                    }
                }
            } else {
                buttons.forEachIndexed { index, button ->
                    if (index > 0) Box(Modifier.fillMaxWidth().height(IosMetrics.Hairline).background(colors.separator))
                    AlertButtonCell(button, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun AlertButtonCell(button: IosAlertButton, modifier: Modifier) {
    val colors = Ios.colors
    Box(
        modifier
            .height(44.dp)
            .clickable(role = Role.Button, onClick = button.onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            button.label,
            style = if (button.bold) IosType.headline else IosType.body,
            color = if (button.destructive) colors.red else colors.accent
        )
    }
}

/**
 * Message éphémère flottant en bas (« Raccourci supprimé · Annuler »). Le parent décide
 * quand il disparaît ; le doigt peut le déplacer ou le chasser ([mobile]).
 */
@Composable
fun BoxScope.IosToast(
    message: String?,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
    bottomPadding: Dp = 16.dp
) {
    val colors = Ios.colors
    // Chassé du doigt : caché jusqu'au message suivant.
    var chasse by remember(message) { mutableStateOf(false) }
    AnimatedVisibility(
        visible = message != null && !chasse,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier
            .align(Alignment.BottomCenter)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(bottom = bottomPadding, start = 16.dp, end = 16.dp)
    ) {
        val text = remember(message) { message.orEmpty() }
        Row(
            Modifier
                .mobile(text) { chasse = true }
                .shadow(12.dp, RoundedCornerShape(50))
                .verreTeinte(RoundedCornerShape(50), if (colors.isDark) Color(0xF03A2E4A) else Color(0xF02C2C2E))
                .padding(start = 20.dp, end = if (actionLabel != null) 8.dp else 20.dp)
                .heightIn(min = 46.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(text, style = IosType.subheadline, color = Color.White, maxLines = 2)
            if (actionLabel != null) {
                Text(
                    actionLabel,
                    style = IosType.headline,
                    color = DarkIosColors.accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(role = Role.Button, onClick = onAction)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                )
            }
        }
    }
}
