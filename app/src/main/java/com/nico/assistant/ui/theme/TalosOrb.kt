package com.nico.assistant.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Teintes de l'orbe, reprises par l'icône de l'app. */
object OrbColors {
    val Magenta = Color(0xFFFF4FD8)
    val Violet = Color(0xFF8B5CFF)
    val Blue = Color(0xFF3EA8FF)
    val Cyan = Color(0xFF5CF2E6)
}

/**
 * L'orbe de Talos, façon Siri : trois lueurs colorées qui tournent dans une sphère.
 *
 * @param active `true` quand Talos écoute : l'orbe tourne plus vite et grossit.
 * @param level niveau sonore (RMS du STT, -2 à 10 environ) : l'orbe respire avec la voix.
 * @param idle `true` quand l'écoute permanente est coupée : orbe adouci, mais toujours en couleur.
 */
@Composable
fun TalosOrb(
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    active: Boolean = false,
    level: Float = 0f,
    idle: Boolean = false
) {
    val transition = rememberInfiniteTransition(label = "orbe")
    val turn by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(if (active) 2_400 else 9_000, easing = LinearEasing)),
        label = "rotation"
    )
    val breath by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(3_200, easing = LinearEasing)),
        label = "respiration"
    )
    val voice by animateFloatAsState(((level + 2f) / 12f).coerceIn(0f, 1f), IosMotion.snappy(), label = "voix")
    val scale by animateFloatAsState(if (active) 1f + voice * 0.12f else 0.94f + 0.03f * sin(breath * 2 * PI).toFloat(), IosMotion.bouncy(), label = "échelle")
    // Au repos, l'orbe garde ses couleurs, simplement adoucies : jamais une boule grise.
    val saturation by animateFloatAsState(if (idle) 0.75f else 1f, label = "couleur")
    val glow by animateFloatAsState(if (idle) 0.8f else 1f, label = "éclat")

    Canvas(modifier.size(size)) {
        val radius = this.size.minDimension / 2f * scale
        val center = Offset(this.size.width / 2f, this.size.height / 2f)
        val sphere = Path().apply { addOval(androidx.compose.ui.geometry.Rect(center, radius)) }
        clipPath(sphere) {
            // Fond : profondeur.
            drawCircle(
                Brush.radialGradient(
                    listOf(mix(Color(0xFF2A1450), saturation), mix(Color(0xFF0B0820), saturation)),
                    center = center,
                    radius = radius
                ),
                radius = radius,
                center = center
            )
            val lights = listOf(
                OrbColors.Magenta to 0f,
                OrbColors.Violet to 0.33f,
                OrbColors.Blue to 0.66f
            )
            for ((color, phase) in lights) {
                val angle = (turn + phase) * 2 * PI
                val orbit = radius * (0.38f + 0.1f * voice)
                val c = Offset(
                    center.x + (cos(angle) * orbit).toFloat(),
                    center.y + (sin(angle * 1.3) * orbit).toFloat()
                )
                drawCircle(
                    Brush.radialGradient(listOf(mix(color, saturation).copy(alpha = 0.95f * glow), Color.Transparent), center = c, radius = radius * 0.95f),
                    radius = radius * 0.95f,
                    center = c,
                    blendMode = BlendMode.Screen
                )
            }
            // Cœur lumineux et reflet.
            drawCircle(
                Brush.radialGradient(listOf(Color.White.copy(alpha = (0.55f + 0.3f * voice) * glow), Color.Transparent), center = center, radius = radius * 0.55f),
                radius = radius * 0.55f,
                center = center,
                blendMode = BlendMode.Screen
            )
            drawCircle(
                Brush.radialGradient(
                    listOf(Color.White.copy(alpha = 0.35f), Color.Transparent),
                    center = Offset(center.x - radius * 0.35f, center.y - radius * 0.45f),
                    radius = radius * 0.5f
                ),
                radius = radius * 0.5f,
                center = Offset(center.x - radius * 0.35f, center.y - radius * 0.45f)
            )
        }
    }
}

/** Désature [color] vers le gris quand [amount] tend vers 0. */
private fun mix(color: Color, amount: Float): Color {
    val gray = color.red * 0.3f + color.green * 0.59f + color.blue * 0.11f
    return Color(
        red = gray + (color.red - gray) * amount,
        green = gray + (color.green - gray) * amount,
        blue = gray + (color.blue - gray) * amount,
        alpha = color.alpha
    )
}
