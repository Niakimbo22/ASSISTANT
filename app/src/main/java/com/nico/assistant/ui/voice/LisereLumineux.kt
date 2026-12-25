package com.nico.assistant.ui.voice

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.ComposeShader
import android.graphics.Matrix
import android.graphics.PorterDuff
import android.graphics.Shader
import android.os.Build
import android.view.RoundedCorner
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.SweepGradientShader
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.ui.theme.OrbColors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Ce que raconte le liseré : chaque phase a son allure, reconnaissable du coin de l'œil. */
enum class PhaseLisere(val tour: Float, val base: Float) {
    /** Talos écoute : vif, il gonfle avec la voix. */
    ECOUTE(tour = 4.5f, base = 0.55f),

    /** Il réfléchit ou agit : les couleurs tournent vite. */
    TRAVAIL(tour = 1.6f, base = 0.35f),

    /** Il parle, ou attend un choix : respiration lente. */
    PAROLE(tour = 6f, base = 0.40f);

    companion object {
        /** `null` : rien en cours (repos, ou résultat simplement affiché). */
        fun de(state: AssistantState): PhaseLisere? = when (state) {
            is AssistantState.Listening -> ECOUTE
            is AssistantState.Thinking, is AssistantState.Running -> TRAVAIL
            is AssistantState.Answered, is AssistantState.Choosing, is AssistantState.Confirming -> PAROLE
            is AssistantState.Done, is AssistantState.NotUnderstood, is AssistantState.Failed, is AssistantState.Ecriture, AssistantState.Idle -> null
        }
    }
}

/** Niveau du micro (dB du STT, −2 à 10) → 0..1. Certains moteurs renvoient NaN : le liseré doit rester visible. */
internal fun ampleur(rms: Float): Float = if (rms.isFinite()) ((rms + 2f) / 12f).coerceIn(0f, 1f) else 0f

/**
 * La lumière qui fait le tour de l'écran pendant que Talos est en action : un trait net au ras
 * du bord, et un halo qui déborde vers l'intérieur.
 */
@Composable
internal fun LisereLumineux(state: AssistantState, modifier: Modifier = Modifier) {
    val phase = PhaseLisere.de(state)
    // La dernière phase reste dessinée pendant le fondu de sortie.
    var derniere by remember { mutableFloatStateOf(PhaseLisere.ECOUTE.base) }
    var vitesse by remember { mutableFloatStateOf(PhaseLisere.ECOUTE.tour) }
    if (phase != null) {
        derniere = phase.base
        vitesse = phase.tour
    }

    val presence by animateFloatAsState(if (phase != null) 1f else 0f, tween(if (phase != null) 180 else 420, easing = LinearEasing), label = "présence")
    val voix by animateFloatAsState(
        (state as? AssistantState.Listening)?.let { ampleur(it.level) } ?: 0f,
        spring(stiffness = Spring.StiffnessMediumLow), label = "voix"
    )
    val base by animateFloatAsState(derniere, tween(350), label = "intensité")
    val tour by rememberUpdatedState(vitesse)

    var angle by remember { mutableFloatStateOf(0f) }
    var souffle by remember { mutableFloatStateOf(0f) }
    val visible = presence > 0f
    LaunchedEffect(visible) {
        if (!visible) return@LaunchedEffect
        var avant = withFrameNanos { it }
        while (true) {
            withFrameNanos { t ->
                val dt = (t - avant) / 1e9f
                avant = t
                // La vitesse change en cours de route sans saut de couleur.
                angle = (angle + dt / tour) % 1f
                souffle = (souffle + dt / 2.6f) % 1f
            }
        }
    }
    if (!visible) return

    val coins = rememberRayonEcran()
    val halo = remember { Halo() }
    Canvas(modifier) {
        val pouls = 0.5f + 0.5f * sin(souffle * 2 * PI.toFloat())
        val force = (base + 0.15f * pouls + 0.4f * voix).coerceAtMost(1f)
        val rayon = coins ?: 42.dp.toPx()
        val centre = Offset(size.width / 2, size.height / 2)
        val teintes = couleurs(angle)

        halo.preparer(size, rayon, 15.dp.toPx())
        // Un halo serré toujours là, un large qui s'ouvre avec la voix.
        drawRect(halo.pinceau(teintes, centre, large = false), alpha = presence * (0.45f + 0.4f * force))
        drawRect(halo.pinceau(teintes, centre, large = true), alpha = presence * force * 0.75f)

        fun trait(epaisseur: Float, alpha: Float, pinceau: Brush) = drawRoundRect(
            brush = pinceau,
            size = size,
            cornerRadius = CornerRadius(rayon),
            // Centré sur le bord : la moitié extérieure tombe hors de l'écran.
            style = Stroke(width = epaisseur * 2),
            alpha = alpha.coerceIn(0f, 1f)
        )
        trait((3.5f + 3.5f * voix).dp.toPx(), presence * 0.95f, Brush.sweepGradient(teintes, centre))
        trait((1.4f + 1.2f * voix).dp.toPx(), presence * (0.45f + 0.35f * voix), SolidColor(Color.White))
    }
}

/**
 * Le halo : deux masques de transparence (serré et large), calculés une fois en petit d'après la
 * distance au bord arrondi de l'écran, puis colorés à chaque image. Lisse, léger, et identique
 * sur tous les téléphones.
 */
private class Halo {
    private var taille = Size.Zero
    private var serre: BitmapShader? = null
    private var ouvert: BitmapShader? = null

    fun preparer(nouvelle: Size, rayon: Float, portee: Float) {
        if (nouvelle == taille || nouvelle.minDimension <= 0f) return
        taille = nouvelle
        serre = masque(rayon, portee)
        ouvert = masque(rayon, portee * 2.4f)
    }

    private fun masque(rayon: Float, portee: Float): BitmapShader {
        val l = ceil(taille.width / REDUCTION).toInt()
        val h = ceil(taille.height / REDUCTION).toInt()
        val pixels = IntArray(l * h)
        // Le halo s'arrondit davantage que l'écran : pas d'angle droit vers l'intérieur.
        val r = rayon + portee * 2f
        for (y in 0 until h) for (x in 0 until l) {
            val qx = abs((x + 0.5f) * REDUCTION - taille.width / 2) - taille.width / 2 + r
            val qy = abs((y + 0.5f) * REDUCTION - taille.height / 2) - taille.height / 2 + r
            val bord = r - hypot(max(qx, 0f), max(qy, 0f)) - min(max(qx, qy), 0f)
            val a = exp(-max(bord, 0f) / portee)
            // Sous 2 %, le dégradé s'éteint pour de bon : le centre de l'écran reste intact.
            pixels[y * l + x] = (((a - 0.02f).coerceAtLeast(0f) / 0.98f) * 255).toInt() shl 24
        }
        val image = Bitmap.createBitmap(pixels, l, h, Bitmap.Config.ARGB_8888)
        return BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setScale(taille.width / l, taille.height / h) })
        }
    }

    fun pinceau(teintes: List<Color>, centre: Offset, large: Boolean): Brush {
        val masque = (if (large) ouvert else serre) ?: return SolidColor(Color.Transparent)
        return ShaderBrush(ComposeShader(masque, SweepGradientShader(centre, teintes), PorterDuff.Mode.SRC_IN))
    }

    private companion object {
        const val REDUCTION = 5f
    }
}

private const val PAS = 32
private val TEINTES = listOf(OrbColors.Magenta, OrbColors.Violet, OrbColors.Blue, OrbColors.Cyan, OrbColors.Blue, OrbColors.Violet)

/** Le cercle de couleurs, tourné de [angle] tours ; la première et la dernière se rejoignent. */
private fun couleurs(angle: Float): List<Color> = List(PAS + 1) { i ->
    val p = ((i % PAS) / PAS.toFloat() + angle) % 1f * TEINTES.size
    val n = p.toInt() % TEINTES.size
    lerp(TEINTES[n], TEINTES[(n + 1) % TEINTES.size], p - p.toInt())
}

/** Rayon réel des coins de l'écran (Android 12 et plus), pour que la lumière épouse le bord. */
@Composable
private fun rememberRayonEcran(): Float? {
    val vue = LocalView.current
    return remember(vue) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) null
        else vue.rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.takeIf { it > 0 }?.toFloat()
    }
}
