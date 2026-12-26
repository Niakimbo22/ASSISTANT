package com.nico.assistant.ui.theme

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlin.math.abs
import kotlinx.coroutines.launch

/** Ce que devient un bandeau quand on le lâche. */
internal sealed interface SortBandeau {
    /** Lancé vers un bord : il part jusqu'à [cible]. */
    data class Chasse(val cible: Offset) : SortBandeau

    /** Posé : il reste à [cible], recentré. Zéro : sa place d'origine. */
    data class Pose(val cible: Offset) : SortBandeau
}

/**
 * [decalage] : où on l'a tiré ; [depart] : où il était avant ce geste ; [elan] : vitesse, en px par seconde ; [cadre] :
 * sa place d'origine dans un écran de taille [ecran] ; [petit] : sous cette
 * distance, le geste ne compte pas.
 */
internal fun sortDuBandeau(decalage: Offset, depart: Offset, elan: Offset, cadre: Rect, ecran: Size, petit: Float): SortBandeau {
    val vise = decalage + elan * PrevisionElan
    // Sur le côté : tiré ou lancé au-delà du tiers de sa largeur, et plus en travers qu'en hauteur.
    if (abs(vise.x) > cadre.width * PartChasse && abs(vise.x) > abs(vise.y - depart.y)) {
        return SortBandeau.Chasse(Offset(if (vise.x > 0) ecran.width - cadre.left else -cadre.right, decalage.y))
    }
    // Vers le bord dont il vient (le haut ou le bas de l'écran).
    val enHaut = cadre.center.y < ecran.height / 2f
    if (enHaut && vise.y < -cadre.height * PartSortie) return SortBandeau.Chasse(Offset(decalage.x, -cadre.bottom))
    if (!enHaut && vise.y > cadre.height * PartSortie) return SortBandeau.Chasse(Offset(decalage.x, ecran.height - cadre.top))
    if (abs(decalage.y) < petit) return SortBandeau.Pose(Offset.Zero)
    // Ailleurs : il reste où on le pose, sans dépasser sa place d'origine ni sortir de l'écran.
    val y = if (enHaut) decalage.y.coerceIn(0f, maxOf(0f, ecran.height * BordOppose - cadre.bottom)) else decalage.y.coerceIn(minOf(0f, ecran.height * (1f - BordOppose) - cadre.top), 0f)
    return SortBandeau.Pose(Offset(0f, y))
}

private const val PrevisionElan = 0.12f
private const val PartChasse = 0.38f
private const val PartSortie = 0.45f

/** Un bandeau descendu tout en bas s'arrête avant la barre d'onglets. */
private const val BordOppose = 0.84f
private const val DureeChasseMs = 180

/**
 * Bandeau (« Dans la corbeille · Annuler ») que le doigt déplace : il suit, et
 * reste là où on le pose s'il gêne ; lancé vers un côté ou vers son bord, il
 * s'en va ([surChasser]). Un nouveau message ([cle]) revient à sa place.
 *
 * À placer avant la forme et les marges du bandeau. Lu au dessin : le geste ne
 * recompose rien.
 */
@Composable
fun Modifier.mobile(cle: Any?, surChasser: () -> Unit): Modifier {
    val portee = rememberCoroutineScope()
    val haptique = rememberHaptics()
    val fixe = !ValueAnimator.areAnimatorsEnabled()
    val chasser by rememberUpdatedState(surChasser)
    val decalage = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    var cadre by remember { mutableStateOf(Rect.Zero) }
    var ecran by remember { mutableStateOf(Size.Zero) }
    var deplacee by remember { mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy()) }
    LaunchedEffect(cle) { decalage.snapTo(Offset.Zero) }
    return this
        // Avant le déplacement : la place d'origine, quel que soit le geste en cours.
        .onGloballyPositioned {
            cadre = it.boundsInRoot()
            ecran = it.findRootCoordinates().size.toSize()
        }
        .graphicsLayer {
            translationX = decalage.value.x
            translationY = decalage.value.y
            // Il s'efface en partant sur le côté.
            alpha = (1f - abs(decalage.value.x) / size.width.coerceAtLeast(1f)).coerceIn(0f, 1f)
        }
        .onGloballyPositioned { deplacee = it }
        .pointerInput(cle) {
            val vitesse = VelocityTracker()
            fun lacher(tire: Offset, depart: Offset, elan: Offset) {
                portee.launch {
                    when (val sort = sortDuBandeau(tire, depart, elan, cadre, ecran, petit = 24.dp.toPx())) {
                        is SortBandeau.Chasse -> {
                            haptique.tick()
                            if (!fixe) decalage.animateTo(sort.cible, tween(DureeChasseMs))
                            chasser()
                        }
                        is SortBandeau.Pose -> if (fixe) decalage.snapTo(sort.cible) else decalage.animateTo(sort.cible, spring(dampingRatio = 0.7f, stiffness = 380f))
                    }
                }
            }
            awaitEachGesture {
                // Le bandeau bouge sous le doigt : on suit la place du doigt à l'écran, pas dans le bandeau.
                fun aLEcran(change: PointerInputChange) = deplacee?.takeIf { it.isAttached }?.localToRoot(change.position) ?: change.position
                val appui = awaitFirstDown(requireUnconsumed = false)
                // Sous ce seuil, c'est un appui : « Annuler » le reçoit.
                val debut = awaitTouchSlopOrCancellation(appui.id) { change, _ -> change.consume() } ?: return@awaitEachGesture
                val depart = decalage.value
                val prise = aLEcran(debut) - depart
                var tire = depart
                vitesse.resetTracking()
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == appui.id }
                    if (change == null || change.isConsumed) {
                        lacher(tire, depart, Offset.Zero)
                        break
                    }
                    if (!change.pressed) {
                        lacher(tire, depart, vitesse.calculateVelocity().let { Offset(it.x, it.y) })
                        break
                    }
                    tire = aLEcran(change) - prise
                    vitesse.addPosition(change.uptimeMillis, tire)
                    change.consume()
                    val ici = tire
                    portee.launch { decalage.snapTo(ici) }
                }
            }
        }
        .semantics {
            dismiss {
                chasser()
                true
            }
        }
}
