package com.nico.assistant.ui.theme

import android.content.Context
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.os.PowerManager
import android.util.Log
import android.view.View
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.TraversableNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.node.traverseAncestors
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

/*
 * Verre liquide de Talos (docs/VERRE.md) : le moteur des apps NC.OS, dosé à
 * 80 % ([DoseVerre]) pour garder le violet de Talos. Ce qui porte [sourceVerre]
 * est enregistré dans un calque ; chaque élément [verreFlottant] en redessine le
 * morceau qui passe derrière lui, flouté, puis courbé vers les bords comme par
 * une lentille. Le texte posé dessus reste net.
 *
 * Android 13+ : flou et lentille. Android 12, économie d'énergie : flou seul.
 * Avant : verre teinté, presque plein.
 */

/** Force du verre par rapport aux apps NC.OS (choix de Nico, 26/12/2026). */
internal const val DoseVerre = 0.8f

/** Ce qui passe derrière le verre : le contenu [sourceVerre], partagé avec les éléments flottants. */
@Stable
class EtatVerre internal constructor(internal val deforme: Boolean) {
    internal var calque: GraphicsLayer? by mutableStateOf(null)
    internal var place: Offset by mutableStateOf(Offset.Zero)

    /** Fenêtre du calque : un calque ne se redessine jamais dans une autre (feuille, alerte). */
    internal var vue: View? = null
}

/** Le fond de l'écran ([IosBackground]), dessiné sous le contenu dans tous les verres. */
val LocalFondVerre = staticCompositionLocalOf<EtatVerre?> { null }

/** Le contenu qui défile sous les barres et boutons d'un écran ; null quand rien ne passe dessous. */
val LocalVerreContenu = staticCompositionLocalOf<EtatVerre?> { null }

@Composable
fun rememberEtatVerre(): EtatVerre {
    val context = LocalContext.current
    return remember(context) {
        val economie = (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
        EtatVerre(deforme = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !economie)
    }
}

/** Marque le contenu qui passe sous le verre. */
fun Modifier.sourceVerre(etat: EtatVerre): Modifier = this then ElementSource(etat)

private val FlouVerre = 6.dp

/** Derrière une réponse, il y a du texte à lire : ce qui passe dessous ne garde que ses couleurs. */
internal val FlouReponse = 18.dp

/** Verre qui flotte au-dessus de [etat] : flou, bords courbes, teinte [voile] et matière. */
internal fun Modifier.verreSur(etat: EtatVerre, forme: Shape, voile: Color, clair: Boolean, fond: Color, flou: Dp = FlouVerre, milieu: EtatVerre? = null): Modifier = this
    .ombreVerre(forme, clair)
    .clip(forme)
    .then(ElementVerre(etat, forme, voile, clair, fond, flou, milieu))

private data class ElementSource(val etat: EtatVerre) : ModifierNodeElement<NoeudSource>() {
    override fun create() = NoeudSource(etat)
    override fun update(node: NoeudSource) = node.changer(etat)
    override fun InspectorInfo.inspectableProperties() {
        name = "sourceVerre"
    }
}

private const val CleSource = "sourceVerre"

private class NoeudSource(var etat: EtatVerre) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode, TraversableNode, CompositionLocalConsumerModifierNode {
    override val traverseKey: Any get() = CleSource
    private var calque: GraphicsLayer? = null

    override fun onAttach() {
        // Avant Android 12, pas de flou possible : rien à enregistrer.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        // Rendu une fois par image dans sa propre texture : dix verres dessus ne le redessinent pas dix fois.
        calque = requireGraphicsContext().createGraphicsLayer().apply { compositingStrategy = CompositingStrategy.Offscreen }
        etat.calque = calque
        etat.vue = currentValueOf(LocalView)
    }

    override fun onDetach() {
        if (etat.calque === calque) etat.calque = null
        calque?.let { requireGraphicsContext().releaseGraphicsLayer(it) }
        calque = null
    }

    fun changer(nouveau: EtatVerre) {
        if (nouveau === etat) return
        if (etat.calque === calque) etat.calque = null
        etat = nouveau
        etat.calque = calque
        etat.vue = currentValueOf(LocalView)
        invalidateDraw()
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        etat.place = coordinates.positionInWindow()
    }

    override fun ContentDrawScope.draw() {
        val c = calque
        if (c == null || size.isEmpty()) {
            drawContent()
            return
        }
        c.record { this@draw.drawContent() }
        drawLayer(c)
    }
}

private data class ElementVerre(
    val etat: EtatVerre,
    val forme: Shape,
    val voile: Color,
    val clair: Boolean,
    val fond: Color,
    val flou: Dp,
    val milieu: EtatVerre?,
) : ModifierNodeElement<NoeudVerre>() {
    override fun create() = NoeudVerre(etat, forme, voile, clair, fond, flou, milieu)
    override fun update(node: NoeudVerre) {
        node.etat = etat
        node.forme = forme
        node.voile = voile
        node.clair = clair
        node.fond = fond
        node.flou = flou
        node.milieu = milieu
        node.oublier()
        node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "verre"
    }
}

private class NoeudVerre(
    var etat: EtatVerre,
    var forme: Shape,
    var voile: Color,
    var clair: Boolean,
    var fond: Color,
    var flou: Dp,
    /** Entre le fond et [etat] : l'écran sur lequel une carte se pose. */
    var milieu: EtatVerre?,
) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode, CompositionLocalConsumerModifierNode {
    private var calque: GraphicsLayer? = null
    private var place by mutableStateOf(Offset.Zero)

    // Contour et effet refaits seulement quand la taille ou le style changent.
    private var taille = Size.Unspecified
    private var contour: Outline? = null
    private var dansLaSource = false

    override fun onAttach() {
        calque = requireGraphicsContext().createGraphicsLayer()
        oublier()
    }

    override fun onDetach() {
        calque?.let { requireGraphicsContext().releaseGraphicsLayer(it) }
        calque = null
    }

    fun oublier() {
        contour = null
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        place = coordinates.positionInWindow()
    }

    override fun ContentDrawScope.draw() {
        val c = calque
        val source = etat.calque
        if (c != null && !size.isEmpty()) {
            if (contour == null || taille != size) preparer(c)
            val trace = checkNotNull(contour)
            // Un verre posé par erreur dans sa propre source se redessinerait sans fin : matière seule.
            if (source != null && !source.isReleased && !dansLaSource) {
                val dessous = currentValueOf(LocalFondVerre).takeIf { it !== etat }
                c.record(size = IntSize(ceil(size.width).toInt(), ceil(size.height).toInt())) {
                    drawRect(fond)
                    dessous?.let { poser(it) }
                    milieu?.let { poser(it) }
                    poser(etat)
                }
                drawLayer(c)
            } else {
                // Rien à flouter : presque plein, le texte qui passe dessous ne gêne pas.
                drawOutline(trace, fond.copy(alpha = 0.93f))
            }
            drawOutline(trace, voile)
            dessinerMatiere(trace, clair, epais = true)
        }
        drawContent()
    }

    /** Redessine un arrière-plan à sa place, vu d'ici. */
    private fun DrawScope.poser(derriere: EtatVerre) {
        val image = derriere.calque?.takeIf { !it.isReleased && derriere.vue === currentValueOf(LocalView) } ?: return
        translate(derriere.place.x - place.x, derriere.place.y - place.y) { drawLayer(image) }
    }

    private fun ContentDrawScope.preparer(c: GraphicsLayer) {
        val trace = forme.createOutline(size, layoutDirection, this)
        contour = trace
        taille = size
        dansLaSource = false
        traverseAncestors(CleSource) { source ->
            dansLaSource = (source as? NoeudSource)?.etat === etat
            !dansLaSource
        }
        c.clip = true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val rayon = flou.toPx()
        val petit = size.minDimension
        val coins = coinsDe(trace)
        val effet = if (etat.deforme && coins != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            lentille(
                size, coins,
                bord = (petit * 0.42f).coerceIn(8.dp.toPx(), 30.dp.toPx()),
                force = (petit * 0.62f).coerceIn(10.dp.toPx(), 46.dp.toPx()) * DoseVerre,
                saturation = 1f + (if (clair) 0.6f else 0.7f) * DoseVerre, flou = rayon
            )
        } else {
            null
        }
        c.renderEffect = (effet ?: RenderEffect.createBlurEffect(rayon, rayon, Shader.TileMode.CLAMP)).asComposeRenderEffect()
    }
}

/** Rayons des coins (haut gauche, haut droit, bas droit, bas gauche), ou null : bord droit, rien à courber. */
private fun coinsDe(contour: Outline): FloatArray? {
    val r = (contour as? Outline.Rounded)?.roundRect ?: return null
    fun CornerRadius.rayon() = minOf(x, y)
    return floatArrayOf(r.topLeftCornerRadius.rayon(), r.topRightCornerRadius.rayon(), r.bottomRightCornerRadius.rayon(), r.bottomLeftCornerRadius.rayon())
        .takeIf { it.any { v -> v > 1f } }
}

/**
 * Le programme de la lentille, compilé une seule fois pour toute l'app :
 * chaque effet en copie les réglages à sa création. Un téléphone qui le
 * refuserait garde le flou seul, jamais un plantage.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object Lentille {
    val programme: RuntimeShader? by lazy(LazyThreadSafetyMode.NONE) {
        try {
            RuntimeShader(CodeLentille)
        } catch (erreur: RuntimeException) {
            Log.w("Verre", "Lentille refusée, flou seul", erreur)
            null
        }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun lentille(taille: Size, coins: FloatArray, bord: Float, force: Float, saturation: Float, flou: Float): RenderEffect? {
    val shader = Lentille.programme ?: return null
    return try {
        shader.setFloatUniform("taille", taille.width, taille.height)
        shader.setFloatUniform("coins", coins)
        shader.setFloatUniform("bord", bord)
        shader.setFloatUniform("force", force)
        shader.setFloatUniform("saturation", saturation)
        val deformation = RenderEffect.createRuntimeShaderEffect(shader, "fond")
        // Le flou d'abord, la déformation ensuite : les bords restent vifs.
        if (flou <= 0f) deformation else RenderEffect.createChainEffect(deformation, RenderEffect.createBlurEffect(flou, flou, Shader.TileMode.CLAMP))
    } catch (erreur: RuntimeException) {
        Log.w("Verre", "Lentille refusée, flou seul", erreur)
        null
    }
}

/**
 * Lentille : au milieu, l'image passe telle quelle ; près du bord, chaque
 * point va chercher l'image vers l'intérieur, de plus en plus loin. Rouge et
 * bleu partent un peu de travers sur le tout dernier bord, comme dans du vrai
 * verre épais.
 */
private const val CodeLentille = """
uniform shader fond;
uniform float2 taille;
uniform float4 coins;
uniform float bord;
uniform float force;
uniform float saturation;

half4 main(float2 xy) {
    float2 demi = taille * 0.5;
    float2 p = xy - demi;
    float r = p.x < 0.0 ? (p.y < 0.0 ? coins.x : coins.w) : (p.y < 0.0 ? coins.y : coins.z);
    float2 q = abs(p) - demi + r;
    float dehors = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
    float t = clamp(1.0 + dehors / bord, 0.0, 1.0);
    float m = 1.0 - sqrt(max(0.0, 1.0 - t * t));
    float2 n = (q.x > 0.0 && q.y > 0.0) ? normalize(q) : (q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
    n *= sign(p + 0.0001);
    float2 d = n * m * force;
    float2 haut = taille - 1.0;
    half4 c = fond.eval(clamp(xy - d, float2(1.0), haut));
    if (t > 0.0) {
        c.r = fond.eval(clamp(xy - d * 1.16, float2(1.0), haut)).r;
        c.b = fond.eval(clamp(xy - d * 0.84, float2(1.0), haut)).b;
    }
    half gris = dot(c.rgb, half3(0.2126, 0.7152, 0.0722));
    c.rgb = clamp(mix(half3(gris), c.rgb, half(saturation)), half3(0.0), half3(c.a));
    return c;
}
"""
