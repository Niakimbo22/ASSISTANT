package com.nico.assistant.ui.voice

import com.nico.assistant.ui.reponse.TexteRiche
import com.nico.assistant.ui.reponse.CartesDuHaut
import com.nico.assistant.ui.reponse.CartesDuBas
import com.nico.assistant.ia.savoir.Cartes
import com.nico.assistant.ia.savoir.Carte
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nico.assistant.action.ActionType
import com.nico.assistant.core.matching.MatchResult
import com.nico.assistant.ui.editor.EtapesReflexion
import com.nico.assistant.ui.reponse.PleinEcran
import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.ia.LigneAction
import com.nico.assistant.ui.theme.ActionIconTile
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosBarButton
import com.nico.assistant.ui.theme.IosMotion
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.Symbols
import com.nico.assistant.ui.theme.TalosOrb
import com.nico.assistant.ui.theme.rememberHaptics
import kotlinx.coroutines.delay

/**
 * L'écoute, façon Siri : un liseré lumineux ([LisereLumineux]) qui fait le tour de l'écran tant
 * que Talos est en action, et une carte en bas qui montre ce qu'il entend, puis ce qu'il a fait. Tout vient de
 * [AssistantState] : elle ne sait rien des raccourcis eux-mêmes.
 */
@Composable
fun BoxScope.ListeningIsland(
    state: AssistantState,
    onStop: () -> Unit,
    onRetry: () -> Unit,
    onChoose: (MatchResult, String) -> Unit,
    onCreateAutomation: (String) -> Unit,
    onConfirm: (Boolean) -> Unit = {},
    /** La carte a fini de servir : la refermer sans couper Talos. */
    onFini: () -> Unit = onStop,
    /** Toucher la réponse coupe Talos, qui réécoute. */
    onInterrompre: () -> Unit = {}
) {
    val haptics = rememberHaptics()

    // Un résultat réussi se range tout seul ; un échec attend qu'on le lise.
    LaunchedEffect(state) {
        when (state) {
            is AssistantState.Done -> {
                if (state.report.success) haptics.confirm() else haptics.reject()
                delay(if (state.report.success) 2_400 else 5_000)
                onFini()
            }
            // Tant que la réponse arrive phrase par phrase, on ne vibre pas à chacune.
            is AssistantState.Answered -> if (!state.enCours) {
                if (state.steps.any { !it.ok }) haptics.reject() else haptics.confirm()
            }
            is AssistantState.NotUnderstood, is AssistantState.Failed -> haptics.reject()
            is AssistantState.Choosing, is AssistantState.Confirming -> haptics.tick()
            else -> Unit
        }
    }

    val cartes by Cartes.flux.collectAsState()
    // Une réponse avec des images prend plus de place, sans jamais couvrir tout l'écran.
    val hauteur = (LocalConfiguration.current.screenHeightDp * 0.62f).dp

    var shown by remember { mutableStateOf(state) }
    if (state !is AssistantState.Idle) shown = state

    LisereLumineux(state, Modifier.matchParentSize())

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
                .background(if (colors.isDark) Color(0xFF241A33) else Color.White)
                // Un toucher sur la carte reste sur la carte (sinon il fermerait la vue d'assistant).
                // Pendant une réponse, il coupe la parole à Talos.
                .clickable(interactionSource = null, indication = null, onClick = onInterrompre)
                .semantics { liveRegion = LiveRegionMode.Polite }
        ) { current ->
            Column(Modifier.padding(18.dp)) {
                when (current) {
                    is AssistantState.Listening -> {
                        // Le micro se rouvre, les images restent.
                        if (cartes.isNotEmpty()) {
                            Column(Modifier.heightIn(max = hauteur).verticalScroll(rememberScrollState())) {
                                CartesDuHaut(cartes)
                                current.lastReply?.let { Text(it, style = IosType.subheadline, color = colors.secondaryLabel, modifier = Modifier.padding(vertical = 10.dp)) }
                                CartesDuBas(cartes)
                            }
                            Spacer(Modifier.height(12.dp))
                        } else current.lastReply?.let { reply ->
                            Text(reply, style = IosType.subheadline, color = colors.secondaryLabel, maxLines = 3)
                            Spacer(Modifier.height(12.dp))
                        }
                        Line(
                            orb = { TalosOrb(size = 44.dp, active = true, level = current.level) },
                            text = current.partial.ifBlank { if (current.lastReply != null) "À toi…" else "Je t'écoute…" },
                            secondary = current.partial.isBlank(),
                            onStop = onStop
                        )
                    }
                    is AssistantState.Thinking -> {
                        Line(
                            orb = { TalosOrb(size = 44.dp, active = true) },
                            text = "« ${current.heard} »",
                            caption = current.brain?.let { "Talos réfléchit · $it" },
                            // Les étapes comptent plus que la redite.
                            lignes = if (current.progres != null) 2 else 8,
                            onStop = onStop
                        )
                        // Un raccourci à comprendre prend du temps : on le voit avancer.
                        current.progres?.let { EtapesReflexion(it, Modifier.fillMaxWidth().padding(top = 16.dp, start = 11.dp)) }
                    }
                    is AssistantState.Running -> Line(
                        orb = {
                            val type = current.type
                            if (type != null) ActionIconTile(type, size = 44.dp) else TalosOrb(size = 44.dp, active = true)
                        },
                        text = current.name,
                        caption = if (current.type != null || current.surPlace) "En cours…" else null,
                        onStop = onStop
                    )
                    is AssistantState.Answered -> Answer(current, cartes, hauteur, onStop)
                    is AssistantState.Confirming -> {
                        Line(orb = { TalosOrb(size = 44.dp) }, text = current.question, caption = current.detail, lignesLegende = 5, onStop = onStop)
                        Spacer(Modifier.height(12.dp))
                        Row {
                            Pill("Non", primary = false, onClick = { onConfirm(false) }, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(10.dp))
                            Pill("Oui, vas-y", primary = true, onClick = { onConfirm(true) }, modifier = Modifier.weight(1f))
                        }
                    }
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
                            Pill("Créer ce réflexe", primary = true, onClick = { onCreateAutomation(current.heard) }, modifier = Modifier.weight(1f))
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

    PleinEcran()
}

@Composable
private fun Line(
    orb: @Composable () -> Unit,
    text: String,
    onStop: () -> Unit,
    secondary: Boolean = false,
    caption: String? = null,
    lignes: Int = 8,
    lignesLegende: Int = 1
) {
    val colors = Ios.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        orb()
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text,
                style = IosType.title3,
                color = if (secondary) colors.secondaryLabel else colors.label,
                maxLines = lignes,
                overflow = TextOverflow.Ellipsis
            )
            if (caption != null) {
                Text(caption, style = IosType.footnote, color = colors.secondaryLabel, maxLines = lignesLegende, modifier = Modifier.padding(top = 2.dp))
            }
        }
        IosBarButton(icon = Symbols.Close, onClick = onStop, color = colors.secondaryLabel, contentDescription = "Arrêter")
    }
}

/**
 * Réponse de l'IA : ce qui se regarde (photo, météo), le texte avec ses mots importants, ce qui
 * l'explique (schéma, sources), puis les actions faites, une ligne chacune. En pied, le cerveau
 * qui a répondu, et l'écoute qui reprend.
 */
@Composable
private fun Answer(answer: AssistantState.Answered, cartes: List<Carte>, hauteur: Dp, onStop: () -> Unit) {
    val colors = Ios.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        TalosOrb(size = 30.dp, active = answer.followUp || answer.enCours)
        Text(
            answer.heard.replaceFirstChar { it.uppercase() }, style = IosType.footnote, color = colors.secondaryLabel, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 10.dp)
        )
        IosBarButton(icon = Symbols.Close, onClick = onStop, color = colors.secondaryLabel, contentDescription = "Fermer")
    }
    Column(
        Modifier.padding(top = 8.dp).heightIn(max = if (cartes.isEmpty()) 320.dp else hauteur).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CartesDuHaut(cartes)
        TexteRiche(answer.riche.ifBlank { answer.reply })
        CartesDuBas(cartes)
    }
    // Ce qu'une carte montre déjà ne se répète pas en dessous.
    val etapes = answer.steps.filterNot { it.ok && it.type in montrees(cartes) }
    if (etapes.isNotEmpty()) {
        Spacer(Modifier.height(12.dp))
        etapes.take(5).forEach { StepRow(it) }
    }
    Spacer(Modifier.height(10.dp))
    Text(
        when {
            answer.enCours -> "${answer.brain} · touche pour me couper"
            answer.followUp -> "${answer.brain} · je t'écoute ensuite, touche pour me couper"
            else -> answer.brain
        },
        style = IosType.caption,
        color = colors.tertiaryLabel
    )
}

private fun montrees(cartes: List<Carte>): Set<ActionType> = cartes.flatMap {
    when (it) {
        is Carte.Meteo -> listOf(ActionType.NCOS_METEO)
        is Carte.Horloge -> listOf(ActionType.SET_TIMER, ActionType.SET_ALARM)
        is Carte.Bulle -> listOf(ActionType.SEND_SMS)
        else -> emptyList()
    }
}.toSet()

@Composable
private fun StepRow(step: LigneAction) {
    val colors = Ios.colors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.fill)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val type = step.type
        if (type != null) ActionIconTile(type, size = 26.dp) else TalosOrb(size = 26.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(step.libelle, style = IosType.subheadline, color = colors.label, maxLines = 1)
            if (!step.ok) Text(step.detail, style = IosType.footnote, color = colors.red, maxLines = 2)
        }
        Icon(
            if (step.ok) Symbols.CheckCircleFilled else Symbols.WarningFilled,
            null,
            tint = if (step.ok) colors.green else colors.orange,
            modifier = Modifier.size(20.dp)
        )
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
            .clickable(role = Role.Button, onClick = onClick)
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
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(50))
            .background(if (primary) colors.accent else colors.fill)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text, style = IosType.headline, color = if (primary) Color.White else colors.label, maxLines = 1)
    }
}
