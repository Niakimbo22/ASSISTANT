package com.nico.assistant.ui.accueil

import android.provider.Settings
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import kotlin.math.pow

/*
 * Le motion design de la présentation. Chaque scène est une fonction du temps, comme un film :
 * à la milliseconde donnée, l'image est toujours la même. Rien ne se désynchronise, et une
 * capture peut montrer n'importe quel instant.
 */

/** Pour les captures : l'instant à montrer, à la place du temps qui passe. */
val LocalInstantFige = compositionLocalOf<Float?> { null }

/** Le temps d'une scène, en millisecondes. À lire dans un dessin ou un `graphicsLayer`, pas plus haut. */
typealias Temps = () -> Float

/**
 * @param repos l'instant à montrer, immobile, à qui a coupé les animations de son téléphone
 * @param reperes instants où le téléphone vibre, une seule fois
 */
@Composable
fun rememberTemps(repos: Float, reperes: List<Pair<Float, () -> Unit>> = emptyList()): Temps {
    val fige = LocalInstantFige.current
    val context = LocalContext.current
    val etat = remember { mutableFloatStateOf(fige ?: 0f) }
    LaunchedEffect(fige) {
        if (fige != null) {
            etat.floatValue = fige
            return@LaunchedEffect
        }
        if (Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f) {
            etat.floatValue = repos
            return@LaunchedEffect
        }
        val debut = withInfiniteAnimationFrameMillis { it }
        val restants = reperes.sortedBy { it.first }.toMutableList()
        while (true) withInfiniteAnimationFrameMillis {
            etat.floatValue = (it - debut).toFloat()
            while (restants.isNotEmpty() && etat.floatValue >= restants.first().first) restants.removeAt(0).second()
        }
    }
    return remember { { etat.floatValue } }
}

/** Où en est un geste qui commence à [debut] et dure [duree] : de 0 à 1. */
internal fun part(t: Float, debut: Float, duree: Float): Float = ((t - debut) / duree).coerceIn(0f, 1f)

/** Part vite, se pose en douceur. */
internal fun pose(p: Float): Float = 1f - (1f - p).pow(4)

/** Dépasse un peu, puis revient : les choses ont un poids. */
internal fun rebond(p: Float, force: Float = 1.7f): Float = 1f + (force + 1f) * (p - 1f).pow(3) + force * (p - 1f).pow(2)

/** Lent, vite, lent : un déplacement. */
internal fun glisse(p: Float): Float = if (p < 0.5f) 4f * p * p * p else 1f - (-2f * p + 2f).pow(3) / 2f

/** Apparaît en montant, et en se posant. */
internal fun GraphicsLayerScope.monter(p: Float, hauteur: Float = 26f) {
    compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
    alpha = part(p, 0f, 0.6f)
    translationY = (1f - pose(p)) * hauteur * density
}

internal fun Modifier.monte(t: Temps, debut: Float, duree: Float = 620f, hauteur: Float = 26f): Modifier =
    graphicsLayer { monter(part(t(), debut, duree), hauteur) }
