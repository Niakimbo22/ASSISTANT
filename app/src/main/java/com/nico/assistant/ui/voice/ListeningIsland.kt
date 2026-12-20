package com.nico.assistant.ui.voice

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nico.assistant.core.matching.MatchResult
import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.ui.theme.ActionIconTile
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosBarButton
import com.nico.assistant.ui.theme.IosMotion
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.OrbColors
import com.nico.assistant.ui.theme.Symbols
import com.nico.assistant.ui.theme.TalosOrb
import com.nico.assistant.ui.theme.rememberHaptics
import kotlinx.coroutines.delay

/**
 * L'écoute, façon Siri : un liseré lumineux qui fait le tour de l'écran pendant que Talos
 * écoute, et une carte en bas qui montre ce qu'il entend, puis ce qu'il a fait. Tout vient de
 * [AssistantState] : elle ne sait rien des raccourcis eux-mêmes.
 */
@Composable
fun BoxScope.ListeningIsland(
    state: AssistantState,
    onStop: () -> Unit,
    onRetry: () -> Unit,
    onChoose: (MatchResult, String) -> Unit,
    onCreateAutomation: (String) -> Unit
) {
    val haptics = rememberHaptics()

    // Un résultat réussi se range tout seul ; un échec attend qu'on le lise.
    LaunchedEffect(state) {
        when (state) {
            is AssistantState.Done -> {
                if (state.report.success) haptics.confirm() else haptics.reject()
                delay(if (state.report.success) 2_400 else 5_000)
                onStop()
            }
            is AssistantState.NotUnderstood, is AssistantState.Failed -> haptics.reject()
            is AssistantState.Choosing -> haptics.tick()
            else -> Unit
        }
    }

    var shown by remember { mutableStateOf(state) }
    if (state !is AssistantState.Idle) shown = state

    val glowing = state is AssistantState.Listening || state is AssistantState.Thinking || state is AssistantState.Running
    AnimatedVisibility(visible = glowing, enter = fadeIn(tween(250)), exit = fadeOut(tween(400)), modifier = Modifier.matchParentSize()) {
        EdgeGlow((state as? AssistantState.Listening)?.level ?: 0f)
    }

    AnimatedVisibility(
        visible = state !is AssistantState.Idle,
        enter = slideInVertically(IosMotion.bouncy()) { it } + fadeIn(),
        exit = slideOutVertically(IosMotion.standard()) { it } + fadeOut(),
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(start = 10.dp, end = 10.dp, bottom = 10.dp)
    ) {
        val colors = Ios.colors
        val shape = RoundedCornerShape(30.dp)
        AnimatedContent(
            targetState = shown,
            contentKey = { it::class },
            transitionSpec = {
                (fadeIn(tween(180, delayMillis = 60)) togetherWith fadeOut(tween(120)))
                    .using(SizeTransform(clip = false) { _, _ -> IosMotion.bouncy() })
            },
            label = "carte d'écoute",
            modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .shadow(24.dp, shape)
                .clip(shape)
                .background(if (colors.isDark) Color(0xF2241A33) else Color(0xF7FFFFFF))
                // Un toucher sur la carte reste sur la carte (sinon il fermerait la vue d'assistant).
                .clickable(interactionSource = null, indication = null) {}
                .semantics { liveRegion = LiveRegionMode.Polite }
        ) { current ->
            Column(Modifier.padding(18.dp)) {
                when (current) {
                    is AssistantState.Listening -> Line(
                        orb = { TalosOrb(size = 44.dp, active = true, level = current.level) },
                        text = current.partial.ifBlank { "Je t'écoute…" },
                        secondary = current.partial.isBlank(),
                        onStop = onStop
                    )
                    is AssistantState.Thinking -> Line(
                        orb = { TalosOrb(size = 44.dp, active = true) },
                        text = "« ${current.heard} »",
                        onStop = onStop
                    )
                    is AssistantState.Running -> Line(
                        orb = { TalosOrb(size = 44.dp, active = true) },
                        text = current.name,
                        onStop = onStop
                    )
                    is AssistantState.Choosing -> {
                        Line(orb = { TalosOrb(size = 44.dp) }, text = "Tu voulais dire…", onStop = onStop)
                        Spacer(Modifier.height(10.dp))
                        current.choices.forEach { choice ->
                            ChoiceButton(choice) { onChoose(choice, current.heard) }
                        }
                    }
                    is AssistantState.NotUnderstood -> {
                        Line(orb = { TalosOrb(size = 44.dp, idle = true) }, text = "Je n'ai pas compris « ${current.heard} ».", onStop = onStop)
                        Spacer(Modifier.height(12.dp))
                        Row {
                            Pill("Réessayer", primary = false, onClick = onRetry, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(10.dp))
                            Pill("Créer ce raccourci", primary = true, onClick = { onCreateAutomation(current.heard) }, modifier = Modifier.weight(1f))
                        }
                    }
                    is AssistantState.Failed -> {
                        Line(orb = { TalosOrb(size = 44.dp, idle = true) }, text = current.message, onStop = onStop)
                        Spacer(Modifier.height(12.dp))
                        Pill("Réessayer", primary = true, onClick = onRetry, modifier = Modifier.fillMaxWidth())
                    }
                    is AssistantState.Done -> {
                        val report = current.report
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(contentAlignment = Alignment.Center) {
                                val first = report.automation.actions.firstOrNull()
                                if (first != null) ActionIconTile(first.type, size = 44.dp) else TalosOrb(size = 44.dp)
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(report.automation.name, style = IosType.headline, color = colors.label)
                                Text(
                                    report.feedbackText(),
                                    style = IosType.subheadline,
                                    color = if (report.success) colors.secondaryLabel else colors.red,
                                    maxLines = 3
                                )
                            }
                            Icon(
                                if (report.success) Symbols.CheckCircleFilled else Symbols.WarningFilled,
                                null,
                                tint = if (report.success) colors.green else colors.orange,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                    AssistantState.Idle -> Unit
                }
            }
        }
    }
}

@Composable
private fun Line(orb: @Composable () -> Unit, text: String, onStop: () -> Unit, secondary: Boolean = false) {
    val colors = Ios.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        orb()
        Spacer(Modifier.width(14.dp))
        Text(
            text,
            style = IosType.title3,
            color = if (secondary) colors.secondaryLabel else colors.label,
            maxLines = 4,
            modifier = Modifier.weight(1f)
        )
        IosBarButton(icon = Symbols.Close, onClick = onStop, color = colors.secondaryLabel, contentDescription = "Arrêter")
    }
}

@Composable
private fun ChoiceButton(choice: MatchResult, onClick: () -> Unit) {
    val colors = Ios.colors
    val first = choice.automation.actions.firstOrNull()
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.fill)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (first != null) ActionIconTile(first.type)
        Spacer(Modifier.width(12.dp))
        Text(choice.automation.name, style = IosType.body, color = colors.label, modifier = Modifier.weight(1f))
        Icon(Symbols.ChevronRight, null, tint = colors.tertiaryLabel, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun Pill(text: String, primary: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Ios.colors
    Box(
        modifier
            .height(44.dp)
            .clip(RoundedCornerShape(50))
            .background(if (primary) colors.accent else colors.fill)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text, style = IosType.headline, color = if (primary) Color.White else colors.label, maxLines = 1)
    }
}

/** Liseré lumineux tout autour de l'écran (Siri d'iOS 18), qui pulse avec la voix. */
@Composable
private fun EdgeGlow(level: Float) {
    val transition = rememberInfiniteTransition(label = "liseré")
    val turn by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(3_000, easing = LinearEasing)), label = "tour")
    val boost = ((level + 2f) / 12f).coerceIn(0f, 1f)
    Canvas(Modifier.fillMaxSize()) {
        val stroke = (8f + 10f * boost).dp.toPx()
        val shift = size.width * 2 * turn
        val brush = Brush.linearGradient(
            listOf(OrbColors.Magenta, OrbColors.Violet, OrbColors.Blue, OrbColors.Cyan, OrbColors.Magenta),
            start = Offset(shift - size.width * 2, 0f),
            end = Offset(shift, size.height)
        )
        drawRoundRect(
            brush = brush,
            topLeft = Offset(stroke / 2, stroke / 2),
            size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
            cornerRadius = CornerRadius(42.dp.toPx()),
            style = Stroke(width = stroke),
            alpha = 0.55f + 0.35f * boost
        )
    }
}
