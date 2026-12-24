package com.nico.assistant.ui.editor

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.nico.assistant.core.creation.Progres
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosMotion
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.Symbols

/** Ce que Talos fait pendant qu'il réfléchit : les étapes passées se cochent, la suivante arrive dessous. */
@Composable
fun EtapesReflexion(progres: Progres, modifier: Modifier = Modifier) {
    val colors = Ios.colors
    Column(modifier.animateContentSize(IosMotion.standard()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        (progres.faites + progres.enCours).forEachIndexed { i, texte ->
            key(texte) {
                val arrivee = remember { Animatable(0f) }
                LaunchedEffect(Unit) { arrivee.animateTo(1f, IosMotion.standard()) }
                val faite = i < progres.faites.size
                Row(
                    Modifier.graphicsLayer {
                        alpha = arrivee.value
                        translationY = (1f - arrivee.value) * 14.dp.toPx()
                    },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                        AnimatedContent(faite, label = "étape cochée") { ok ->
                            if (ok) Icon(Symbols.CheckCircleFilled, null, tint = colors.green, modifier = Modifier.size(22.dp))
                            else CircularProgressIndicator(Modifier.size(18.dp), color = colors.accent, trackColor = colors.fill, strokeWidth = 2.5.dp)
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    if (faite) Text(insecable(texte), style = IosType.callout, color = colors.secondaryLabel)
                    else EnCours(texte, IosType.callout)
                }
            }
        }
    }
}

/** Une seule ligne, pour les endroits étroits : l'étape en cours remplace la précédente. */
@Composable
fun EtapeEnCours(progres: Progres?, modifier: Modifier = Modifier, style: TextStyle = IosType.body) {
    AnimatedContent(
        progres?.enCours ?: "Je réfléchis",
        transitionSpec = { (slideInVertically(IosMotion.standard()) { it / 2 } + fadeIn(tween(220))) togetherWith (slideOutVertically(IosMotion.standard()) { -it / 2 } + fadeOut(tween(160))) },
        label = "étape en cours", modifier = modifier
    ) { EnCours(it, style) }
}

/** Le texte respire doucement : on voit que ça travaille. */
@Composable
private fun EnCours(texte: String, style: TextStyle) {
    val souffle by rememberInfiniteTransition(label = "réflexion").animateFloat(1f, 0.55f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse), label = "souffle")
    Text(insecable("$texte…"), style = style, color = Ios.colors.label, modifier = Modifier.graphicsLayer { alpha = souffle }.semantics { liveRegion = LiveRegionMode.Polite })
}
