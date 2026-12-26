package com.nico.assistant.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nico.assistant.R

/*
 * Design system « iOS » de NicoAssistant (refonte de décembre 2026).
 *
 * Référence : l'app Réglages et l'app Raccourcis d'iPhone. Listes groupées en cartes
 * arrondies, grands titres, pictogrammes blancs sur carrés de couleur, interrupteurs verts,
 * liens bleus. En sombre, un dégradé violet profond (la capture « Vocal Shortcuts » qui a
 * servi de modèle) ; en clair, le gris groupé d'iOS.
 *
 * Tout ce qui a une couleur, une taille ou un rayon vient d'ici : aucun écran n'écrit de
 * valeur visuelle en dur.
 */

/** Inter : la police la plus proche de SF Pro parmi celles qu'on peut embarquer (OFL). */
val InterFamily = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_display_bold, FontWeight.Bold)
)

/** Inter Display : grands titres, comme SF Pro Display au-delà de 20 pt. */
val InterDisplayFamily = FontFamily(
    Font(R.font.inter_display_semibold, FontWeight.SemiBold),
    Font(R.font.inter_display_bold, FontWeight.Bold)
)

/** Palette complète d'un mode (clair ou sombre). */
@Immutable
data class IosColors(
    val isDark: Boolean,
    /** Fond de l'écran, du haut vers le bas. */
    val backgroundTop: Color,
    val backgroundBottom: Color,
    /** Cellules des listes groupées. */
    val cell: Color,
    val cellPressed: Color,
    /** Feuilles (bottom sheets) : un cran au-dessus du fond. */
    val sheet: Color,
    /** Champs de recherche, champs de texte, pistes de curseur. */
    val fill: Color,
    val separator: Color,
    val label: Color,
    val secondaryLabel: Color,
    val tertiaryLabel: Color,
    val accent: Color,
    val green: Color,
    val red: Color,
    val orange: Color,
    val yellow: Color,
    val pink: Color,
    val purple: Color,
    val indigo: Color,
    val teal: Color,
    val blue: Color,
    val gray: Color,
    /** Barre de navigation quand le contenu défile dessous. */
    val bar: Color,
) {
    val background: Brush get() = Brush.verticalGradient(0f to backgroundTop, 0.55f to backgroundBottom)
}

val DarkIosColors = IosColors(
    isDark = true,
    backgroundTop = Color(0xFF2B1B49),
    backgroundBottom = Color(0xFF0F0A1A),
    cell = Color(0x1AFFFFFF),
    cellPressed = Color(0x2EFFFFFF),
    sheet = Color(0xFF1C1527),
    fill = Color(0x1FFFFFFF),
    separator = Color(0x24FFFFFF),
    label = Color.White,
    secondaryLabel = Color(0x99EBEBF5),
    tertiaryLabel = Color(0x4DEBEBF5),
    accent = Color(0xFF3E9BFF),
    green = Color(0xFF30D158),
    red = Color(0xFFFF453A),
    orange = Color(0xFFFF9F0A),
    yellow = Color(0xFFFFD60A),
    pink = Color(0xFFFF375F),
    purple = Color(0xFFBF5AF2),
    indigo = Color(0xFF5E5CE6),
    teal = Color(0xFF40C8E0),
    blue = Color(0xFF0A84FF),
    gray = Color(0xFF8E8E93),
    bar = Color(0xF21A1226),
)

val LightIosColors = IosColors(
    isDark = false,
    backgroundTop = Color(0xFFEAE5F6),
    backgroundBottom = Color(0xFFF2F2F7),
    cell = Color.White,
    cellPressed = Color(0xFFE5E5EA),
    sheet = Color(0xFFF2F2F7),
    fill = Color(0x1F767680),
    separator = Color(0x4A3C3C43),
    label = Color.Black,
    secondaryLabel = Color(0x993C3C43),
    tertiaryLabel = Color(0x4D3C3C43),
    accent = Color(0xFF007AFF),
    green = Color(0xFF34C759),
    red = Color(0xFFFF3B30),
    orange = Color(0xFFFF9500),
    yellow = Color(0xFFFFCC00),
    pink = Color(0xFFFF2D55),
    purple = Color(0xFFAF52DE),
    indigo = Color(0xFF5856D6),
    teal = Color(0xFF30B0C7),
    blue = Color(0xFF007AFF),
    gray = Color(0xFF8E8E93),
    bar = Color(0xF2F2F2F7),
)

/** Échelle typographique d'iOS (Dynamic Type, taille « Grand »), en Inter. */
@Immutable
object IosType {
    val largeTitle = TextStyle(fontFamily = InterDisplayFamily, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 41.sp, letterSpacing = (-0.6).sp)
    val title1 = TextStyle(fontFamily = InterDisplayFamily, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = (-0.5).sp)
    val title2 = TextStyle(fontFamily = InterDisplayFamily, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.4).sp)
    val title3 = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 25.sp, letterSpacing = (-0.4).sp)
    val headline = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.4).sp)
    val body = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Normal, fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.4).sp)
    val callout = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 21.sp, letterSpacing = (-0.3).sp)
    val subheadline = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = (-0.2).sp)
    val footnote = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = (-0.1).sp)
    val caption = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp)
}

/** Mesures communes (points iOS ≈ dp). */
object IosMetrics {
    /** Marge horizontale des listes groupées « inset ». */
    val ScreenPadding = 16.dp
    /** Rayon des cartes de liste (iOS 26). */
    val CellRadius = 22.dp
    val CellMinHeight = 48.dp
    val CellPaddingH = 16.dp
    val CellPaddingV = 11.dp
    /** Carré coloré des pictogrammes (Réglages). */
    val IconTile = 30.dp
    val IconTileRadius = 8.5.dp
    /** Espace entre deux sections. */
    val SectionGap = 34.dp
    val SheetRadius = 34.dp
    val Hairline = 0.5.dp
}

/** Ressorts partagés : iOS anime presque tout sur ressort amorti. */
object IosMotion {
    fun <T> standard(): SpringSpec<T> = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow)
    fun <T> snappy(): SpringSpec<T> = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium)
    fun <T> bouncy(): SpringSpec<T> = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow)
    const val PressedScale = 0.97f
}

val LocalIosColors = staticCompositionLocalOf { DarkIosColors }

/** Accès court aux couleurs du mode courant : `Ios.colors.accent`. */
object Ios {
    val colors: IosColors
        @Composable @ReadOnlyComposable get() = LocalIosColors.current
}

/** Préférence d'apparence de l'utilisateur. */
enum class Appearance(val label: String) { AUTO("Automatique"), LIGHT("Clair"), DARK("Sombre") }

@Composable
fun NicoAssistantTheme(
    appearance: Appearance = Appearance.AUTO,
    content: @Composable () -> Unit
) {
    val dark = when (appearance) {
        Appearance.AUTO -> isSystemInDarkTheme()
        Appearance.LIGHT -> false
        Appearance.DARK -> true
    }
    val colors = if (dark) DarkIosColors else LightIosColors
    val scheme = if (dark) {
        darkColorScheme(
            primary = colors.accent, onPrimary = Color.White,
            background = colors.backgroundBottom, onBackground = colors.label,
            surface = colors.sheet, onSurface = colors.label,
            surfaceVariant = colors.sheet, onSurfaceVariant = colors.secondaryLabel,
            surfaceContainer = colors.sheet, surfaceContainerHigh = colors.sheet,
            surfaceContainerHighest = colors.sheet, surfaceContainerLow = colors.sheet,
            outline = colors.separator, outlineVariant = colors.separator,
            error = colors.red, scrim = Color.Black
        )
    } else {
        lightColorScheme(
            primary = colors.accent, onPrimary = Color.White,
            background = colors.backgroundBottom, onBackground = colors.label,
            surface = colors.sheet, onSurface = colors.label,
            surfaceVariant = colors.sheet, onSurfaceVariant = colors.secondaryLabel,
            surfaceContainer = colors.sheet, surfaceContainerHigh = colors.sheet,
            surfaceContainerHighest = colors.sheet, surfaceContainerLow = colors.sheet,
            outline = colors.separator, outlineVariant = colors.separator,
            error = colors.red, scrim = Color.Black
        )
    }
    MaterialTheme(
        colorScheme = scheme,
        typography = Typography(
            bodyLarge = IosType.body,
            bodyMedium = IosType.subheadline,
            bodySmall = IosType.footnote,
            titleLarge = IosType.title3,
            titleMedium = IosType.headline,
            labelLarge = IosType.headline,
        )
    ) {
        CompositionLocalProvider(
            LocalIosColors provides colors,
            LocalContentColor provides colors.label,
            content = content
        )
    }
}
