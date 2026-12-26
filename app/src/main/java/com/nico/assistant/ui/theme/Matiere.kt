package com.nico.assistant.ui.theme

import android.graphics.BlurMaskFilter
import android.os.Build
import android.view.Window
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import java.util.function.Consumer
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest

/*
 * La matière du verre de Talos (docs/VERRE.md) : ce qui se dessine par-dessus le
 * flou, et tout ce qui se voit quand il n'y a rien à flouter. Les couleurs
 * restent celles de [IosColors] : le verre n'ajoute que de la lumière.
 */

/** Encre du verre clair : les ombres des bords. */
private val Encre = Color(0xFF1B1430)

/** Reflet, creux et liseré, sans aucune teinte. [epais] : bouton ou barre, avec des bords de goutte. */
internal fun DrawScope.dessinerMatiere(contour: Outline, clair: Boolean, epais: Boolean) {
    val h = size.height
    val l = size.width
    // La lumière vient d'en haut à gauche et s'éteint avant le milieu.
    drawOutline(contour, Brush.linearGradient(listOf(Color.White.copy(alpha = (if (clair) 0.30f else 0.10f) * DoseVerre), Color.Transparent), start = Offset.Zero, end = Offset(l * 0.35f, h * 0.9f)))
    if (epais) dessinerEpaisseur(contour, clair, DoseVerre)
    // Liseré : vif sur deux coins opposés, presque éteint entre les deux.
    val trait = (if (epais) 1.3.dp else 1.dp).toPx()
    val vif = Color.White.copy(alpha = (if (clair) 1f else if (epais) 0.55f else 0.30f) * DoseVerre)
    val eteint = if (clair) Encre.copy(alpha = 0.05f) else Color.White.copy(alpha = if (epais) 0.11f else 0.06f)
    drawOutline(contour, Brush.linearGradient(0f to vif, 0.30f to eteint, 0.68f to eteint, 1f to if (epais) vif.copy(alpha = vif.alpha * 0.8f) else eteint, start = Offset.Zero, end = Offset(l, h)), style = Stroke(trait * 2f))
    // En clair, un cheveu d'encre fait tout le tour : sans lui, un bord blanc disparaît sur un fond pâle.
    if (clair) drawOutline(contour, Encre.copy(alpha = if (epais) 0.15f else 0.10f), style = Stroke(1.2.dp.toPx()))
}

/**
 * Épaisseur du verre liquide (boutons, barres, pastille) : le bord s'assombrit
 * en s'arrondissant, une lueur remonte du bas, et la lumière s'y décompose en
 * un mince arc bleu et chaud, comme au bord d'une vraie goutte.
 */
internal fun DrawScope.dessinerEpaisseur(contour: Outline, clair: Boolean, force: Float) {
    val petit = size.minDimension
    // Une grande carte a le bord fin : large comme celui d'un bouton, il ferait un cadre.
    val grand = petit > 90.dp.toPx()
    val bord = if (grand) 3.5.dp.toPx() else (petit * 0.22f).coerceIn(3.dp.toPx(), 13.dp.toPx())
    // Des traits de plus en plus larges, presque transparents : un dégradé qui suit la forme.
    val ombre = if (clair) Encre.copy(alpha = 0.020f * force) else Color.Black.copy(alpha = 0.055f * force)
    for (i in 1..PasEpaisseur) drawOutline(contour, ombre, style = Stroke(bord * 2f * i / PasEpaisseur))
    // Lueur du bas : la lumière qui a traversé le verre.
    drawOutline(
        contour,
        Brush.radialGradient(
            listOf(Color.White.copy(alpha = (if (clair) 0.75f else 0.16f) * force), Color.Transparent),
            center = Offset(size.width * 0.62f, size.height * 1.05f),
            radius = maxOf(petit * 0.75f, size.width * 0.30f),
        ),
    )
    // Reflet net, en croissant, juste sous le bord du haut.
    drawOutline(
        contour,
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = (if (clair) 0.95f else 0.34f) * force),
            0.16f to Color.White.copy(alpha = (if (clair) 0.35f else 0.08f) * force),
            0.34f to Color.Transparent,
        ),
        style = Stroke(bord * 1.1f),
    )
    // Dispersion : bleu d'un côté, chaud de l'autre.
    drawOutline(
        contour,
        Brush.linearGradient(
            0f to IriseBleu.copy(alpha = (if (clair) 0.34f else 0.30f) * force),
            0.22f to Color.Transparent,
            0.74f to Color.Transparent,
            0.90f to IriseChaud.copy(alpha = (if (clair) 0.30f else 0.24f) * force),
            1f to IriseRose.copy(alpha = (if (clair) 0.34f else 0.28f) * force),
            start = Offset(0f, size.height),
            end = Offset(size.width, 0f),
        ),
        style = Stroke(5.dp.toPx()),
    )
}

private const val PasEpaisseur = 6
private val IriseBleu = Color(0xFF4C8DFF)
private val IriseChaud = Color(0xFFFFB457)
private val IriseRose = Color(0xFFFF6FA8)

/**
 * Ombre portée d'un verre qui flotte. Dessinée seulement autour de lui : à
 * travers le verre, on ne verrait qu'une tache grise. À placer avant la forme.
 */
internal fun Modifier.ombreVerre(forme: Shape, clair: Boolean): Modifier = drawWithCache {
    val contour = Path().apply { addOutline(forme.createOutline(size, layoutDirection, this@drawWithCache)) }
    val ombre = Paint().apply {
        color = Encre.copy(alpha = if (clair) 0.16f else 0.34f)
        asFrameworkPaint().maskFilter = BlurMaskFilter(11.dp.toPx(), BlurMaskFilter.Blur.NORMAL)
    }
    val descente = 7.dp.toPx()
    onDrawBehind {
        clipPath(contour, ClipOp.Difference) {
            translate(top = descente) { drawIntoCanvas { it.drawPath(contour, ombre) } }
        }
    }
}

/** Couleur d'une carte de verre : celle de toujours, un peu plus transparente en clair. */
private val IosColors.voileCarte: Color get() = if (isDark) cell.copy(alpha = cell.alpha * 0.75f) else cell.copy(alpha = 0.68f)

/** Verre posé sur le fond (carte, champ, bouton gris) : rien à flouter, donc presque gratuit. */
@Composable
fun Modifier.verrePose(forme: Shape, couleur: Color = Ios.colors.voileCarte, epais: Boolean = false, texteBlanc: Boolean = false): Modifier = verrePeint(forme, SolidColor(couleur), epais, texteBlanc)

/** Verre coloré : le dégradé ou la couleur de Talos, avec la lumière du verre par-dessus. [texteBlanc] : reflets doux même en clair, pour qu'il reste lisible. */
@Composable
fun Modifier.verreTeinte(forme: Shape, couleur: Color, texteBlanc: Boolean = false): Modifier = verrePeint(forme, SolidColor(couleur), epais = true, texteBlanc)

@Composable
fun Modifier.verreTeinte(forme: Shape, degrade: Brush, texteBlanc: Boolean = false): Modifier = verrePeint(forme, degrade, epais = true, texteBlanc)

@Composable
private fun Modifier.verrePeint(forme: Shape, peinture: Brush, epais: Boolean, texteBlanc: Boolean): Modifier {
    val clair = !Ios.colors.isDark && !texteBlanc
    return this.clip(forme).drawWithCache {
        val contour = forme.createOutline(size, layoutDirection, this)
        onDrawBehind {
            drawOutline(contour, peinture)
            dessinerMatiere(contour, clair, epais)
        }
    }
}

/** Verre qui flotte : flou réel du contenu qui passe dessous ([LocalVerreContenu]), sinon verre posé. */
@Composable
fun Modifier.verreFlottant(forme: Shape): Modifier {
    val colors = Ios.colors
    val etat = LocalVerreContenu.current ?: return verrePose(forme, epais = true)
    val voile = if (colors.isDark) Color(0xFF33264A).copy(alpha = 0.48f) else Color.White.copy(alpha = 0.36f)
    return verreSur(etat, forme, voile, !colors.isDark, if (colors.isDark) Color(0xFF1C1430) else colors.backgroundTop)
}

/**
 * La carte où Talos répond : [lueur] (la lumière du tour) et l'écran derrière passent au travers,
 * très floutés, sous un voile assez dense pour lire sur n'importe quoi. Dans Talos, l'écran est
 * [ecran] ; sur une autre appli, c'est Android qui la floute ([FlouCarte]). Sans l'un ni l'autre,
 * la carte est presque pleine.
 */
@Composable
fun Modifier.verreReponse(rayon: Dp, lueur: EtatVerre? = null, ecran: EtatVerre? = null): Modifier {
    val colors = Ios.colors
    val forme = RoundedCornerShape(rayon)
    val appli = LocalFlouCarte.current
    val dansTalos = LocalFondVerre.current != null
    val rayonPx = with(LocalDensity.current) { rayon.toPx() }
    DisposableEffect(appli) { onDispose { appli?.oublier() } }
    val suivi = if (appli == null || dansTalos) this else this.onGloballyPositioned { c ->
        val coin = c.positionInWindow()
        appli.suivre(coin.x.roundToInt(), coin.y.roundToInt(), c.size.width, c.size.height, rayonPx)
    }
    val voile = if (colors.isDark) Color(0xFF20162F).copy(alpha = 0.58f) else Color.White.copy(alpha = 0.44f)
    return when {
        dansTalos && lueur != null -> verreSur(lueur, forme, voile, !colors.isDark, if (colors.isDark) Color(0xFF1C1430) else colors.backgroundTop, FlouReponse, ecran)
        appli?.actif != true -> suivi.shadow(24.dp, forme).verreFenetre(forme, floute = false, couleur = if (colors.isDark) Color(0xFF241A33) else Color.White)
        lueur != null -> suivi.verreSur(lueur, forme, voile, !colors.isDark, Color.Transparent, FlouReponse)
        else -> suivi.ombreVerre(forme, !colors.isDark).verrePose(forme, voile, epais = true)
    }
}

/** La goutte qui glisse sous le choix d'un contrôle segmenté. */
@Composable
fun Modifier.goutteVerre(forme: Shape): Modifier = verrePose(forme, if (Ios.colors.isDark) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.70f), epais = true)

/**
 * Rang d'une liste dans une grande carte de verre : la matière est unie, sinon chaque ligne
 * aurait son propre reflet et la carte se verrait en tranches.
 */
@Composable
fun Modifier.verreRang(premier: Boolean, dernier: Boolean, rayon: Dp = IosMetrics.CellRadius): Modifier {
    val clair = !Ios.colors.isDark
    val voile = Ios.colors.voileCarte
    val haut = if (premier) rayon else 0.dp
    val bas = if (dernier) rayon else 0.dp
    return this
        .clip(RoundedCornerShape(topStart = haut, topEnd = haut, bottomEnd = bas, bottomStart = bas))
        .drawWithCache {
            // La carte dépasse des rangs du milieu : on n'en voit que les flancs.
            val dehors = 60.dp.toPx()
            val avant = if (premier) 0f else dehors
            val apres = if (dernier) 0f else dehors
            val contour = RoundedCornerShape(rayon).createOutline(Size(size.width, size.height + avant + apres), layoutDirection, this)
            onDrawBehind {
                inset(left = 0f, top = -avant, right = 0f, bottom = -apres) {
                    drawOutline(contour, voile)
                    if (clair) drawOutline(contour, Color.White.copy(alpha = DoseVerre), style = Stroke(2.8.dp.toPx()))
                    drawOutline(contour, if (clair) Encre.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.15f * DoseVerre), style = Stroke((if (clair) 1.2.dp else 2.dp).toPx()))
                }
            }
        }
}

/** Flou de l'écran derrière une feuille ou une alerte, en px. */
private const val FlouEcran = 40

/**
 * À appeler dans une feuille ou une alerte : l'écran derrière se floute (Android le fait lui-même,
 * d'une fenêtre à l'autre). Faux si le téléphone le refuse ou en économie d'énergie : la feuille
 * reste alors presque opaque.
 */
@Composable
fun flouDerriereFenetre(): Boolean {
    val vue = LocalView.current
    val fenetre: Window? = remember(vue) { (vue.parent as? DialogWindowProvider)?.window }
    var actif by remember { mutableStateOf(false) }
    DisposableEffect(fenetre) {
        if (fenetre == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return@DisposableEffect onDispose { }
        val gestionnaire = fenetre.windowManager
        fun appliquer(possible: Boolean) {
            actif = possible
            fenetre.attributes = fenetre.attributes.apply {
                flags = if (possible) flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND else flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
                blurBehindRadius = if (possible) FlouEcran else 0
            }
        }
        appliquer(gestionnaire.isCrossWindowBlurEnabled)
        val suivi = Consumer<Boolean> { appliquer(it) }
        gestionnaire.addCrossWindowBlurEnabledListener(suivi)
        onDispose { gestionnaire.removeCrossWindowBlurEnabledListener(suivi) }
    }
    return actif
}

/** Verre d'une feuille, d'une alerte ou d'une carte posée sur une autre appli : beaucoup de texte, donc couvert. */
@Composable
fun Modifier.verreFenetre(forme: Shape, floute: Boolean, couleur: Color = Ios.colors.sheet): Modifier =
    verrePose(forme, couleur.copy(alpha = if (floute) 0.76f else 0.97f), epais = false)

/** Une légende posée sur une photo : toujours sombre, le texte y est blanc. */
@Composable
internal fun Modifier.verreSurPhoto(forme: Shape, photo: EtatVerre): Modifier = verreSur(photo, forme, Color.Black.copy(alpha = 0.34f), clair = false, fond = Color(0xFF2A2A30))

/** Le bord du verre par-dessus une image, sans la voiler. */
internal fun Modifier.verreBord(forme: Shape): Modifier = drawWithCache {
    val contour = forme.createOutline(size, layoutDirection, this)
    onDrawBehind {
        drawOutline(contour, Brush.linearGradient(0f to Color.White.copy(alpha = 0.75f * DoseVerre), 0.3f to Color.White.copy(alpha = 0.12f), 0.7f to Color.White.copy(alpha = 0.12f), 1f to Color.White.copy(alpha = 0.55f * DoseVerre), start = Offset.Zero, end = Offset(size.width, size.height)), style = Stroke(2.6.dp.toPx()))
    }
}

/** Appui sur un verre : lumière qui naît sous le doigt, et bouton qui gonfle un peu (iOS 26). */
@Stable
class AppuiVerre internal constructor(val interactions: MutableInteractionSource) {
    internal val force = Animatable(0f)
    internal var point by mutableStateOf(Offset.Unspecified)
}

/** Suit les appuis de [interactions], à donner aussi au `clickable`. */
@Composable
fun rememberAppuiVerre(interactions: MutableInteractionSource = remember { MutableInteractionSource() }): AppuiVerre {
    val appui = remember(interactions) { AppuiVerre(interactions) }
    LaunchedEffect(appui) {
        appui.interactions.interactions.collectLatest { i ->
            when (i) {
                is PressInteraction.Press -> {
                    appui.point = i.pressPosition
                    appui.force.animateTo(1f, tween(DureeLumiereMs))
                }
                // Un appui bref s'allume quand même en entier avant de s'éteindre.
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    if (appui.force.value < 1f) appui.force.animateTo(1f, tween(DureeLumiereMs / 2))
                    appui.force.animateTo(0f, spring(dampingRatio = AmortissementGonfle, stiffness = RaideurGonfle))
                }
            }
        }
    }
    return appui
}

private const val DureeLumiereMs = 90
private const val AmortissementGonfle = 0.42f
private const val RaideurGonfle = 420f

/** Le verre gonfle sous le doigt puis revient en rebondissant. À placer avant la forme. Lu au dessin : rien ne recompose. */
fun Modifier.gonfle(appui: AppuiVerre, ampleur: Float = 0.08f): Modifier = graphicsLayer {
    val e = 1f + ampleur * appui.force.value
    scaleX = e
    scaleY = e
}

/** Halo sous le doigt. À placer après la forme (le halo ne déborde pas). */
fun Modifier.halo(appui: AppuiVerre): Modifier = drawWithContent {
    drawContent()
    val f = appui.force.value.coerceIn(0f, 1f)
    if (f <= 0f) return@drawWithContent
    val rayon = maxOf(size.minDimension * 0.9f, 60.dp.toPx())
    val centre = if (appui.point.isSpecified) appui.point else Offset(size.width / 2f, size.height / 2f)
    drawRect(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.34f * f), Color.Transparent), centre, rayon))
}

