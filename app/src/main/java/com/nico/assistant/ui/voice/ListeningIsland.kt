package com.nico.assistant.ui.voice

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import com.nico.assistant.action.ActionType
import com.nico.assistant.core.discussion.Discussion
import com.nico.assistant.core.matching.MatchResult
import com.nico.assistant.core.moteur.Accord
import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.ia.LigneAction
import com.nico.assistant.ia.savoir.Carte
import com.nico.assistant.ia.savoir.Cartes
import com.nico.assistant.ui.ecrire.BarreEcrire
import com.nico.assistant.ui.ecrire.ChoixMode
import com.nico.assistant.ui.ecrire.DiscussionPleine
import com.nico.assistant.ui.ecrire.Ecrit
import com.nico.assistant.ui.ecrire.Outils
import com.nico.assistant.ui.ecrire.rememberBrouillon
import com.nico.assistant.ui.editor.EtapesReflexion
import com.nico.assistant.ui.reponse.CartesDuBas
import com.nico.assistant.ui.reponse.CartesDuHaut
import com.nico.assistant.ui.reponse.PleinEcran
import com.nico.assistant.ui.reponse.TexteRiche
import com.nico.assistant.ui.theme.ActionIconTile
import com.nico.assistant.ui.theme.EtatVerre
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosBarButton
import com.nico.assistant.ui.theme.IosMotion
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.Symbols
import com.nico.assistant.ui.theme.TalosOrb
import com.nico.assistant.ui.theme.rememberEtatVerre
import com.nico.assistant.ui.theme.rememberHaptics
import com.nico.assistant.ui.theme.sourceVerre
import com.nico.assistant.ui.theme.verrePose
import com.nico.assistant.ui.theme.verreReponse
import com.nico.assistant.ui.theme.verreTeinte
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
    onConfirm: (Accord) -> Unit = {},
    /** La carte a fini de servir : la refermer sans couper Talos. */
    onFini: () -> Unit = onStop,
    /** Toucher la réponse coupe Talos, qui réécoute. */
    onInterrompre: () -> Unit = {},
    /** De quoi écrire à Talos ; `null` : la carte ne sait qu'écouter. */
    ecrit: Ecrit? = null,
    /** L'écran de Talos sur lequel la carte se pose ; `null` : une autre appli. */
    ecran: EtatVerre? = null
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
            is AssistantState.Answered -> if (!state.enCours && !state.aSuivre) {
                if (state.steps.any { !it.ok }) haptics.reject() else haptics.confirm()
            }
            is AssistantState.NotUnderstood, is AssistantState.Failed -> haptics.reject()
            is AssistantState.Choosing, is AssistantState.Confirming -> haptics.tick()
            else -> Unit
        }
    }

    val cartes by Cartes.flux.collectAsState()
    // Une réponse avec des images prend plus de place, sans jamais couvrir tout l'écran.
    // Le clavier ouvert, elle tient dans ce qui reste.
    val clavier = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val hauteur = ((LocalConfiguration.current.screenHeightDp.dp - clavier) * 0.62f - if (clavier > 0.dp) 70.dp else 0.dp).coerceAtLeast(120.dp)

    val brouillon = rememberBrouillon()
    LaunchedEffect(state) {
        if (state is AssistantState.Ecriture && state.brouillon.isNotEmpty()) brouillon.mettre(state.brouillon, corrige = true)
    }
    val ouverte by Discussion.ouverte.collectAsState()
    val pleine = ouverte && ecrit?.discussionVisible == true
    val echanges by Discussion.de(LocalContext.current).echanges.collectAsState()
    val agrandir: (() -> Unit)? = if (ecrit?.discussionVisible == true && (echanges.isNotEmpty() || state is AssistantState.Ecriture)) ({ Discussion.ouverte.value = true }) else null
    // Une phrase mal entendue se corrige en la touchant.
    val corriger: ((String) -> Unit)? = ecrit?.ouvrir

    var shown by remember { mutableStateOf(state) }
    if (state !is AssistantState.Idle) shown = state

    // Au clavier, la réponse reste affichée longtemps : la lumière s'éteint une fois qu'elle est là.
    val lue = (state as? AssistantState.Answered)?.let { it.aSuivre || ecrit?.actif == true && !it.enCours } == true
    // La lumière du tour passe aussi au travers de la carte.
    val lueur = rememberEtatVerre()
    LisereLumineux(if (lue) AssistantState.Idle else state, Modifier.matchParentSize().sourceVerre(lueur))

    AnimatedVisibility(
        visible = state !is AssistantState.Idle && !pleine,
        enter = slideInVertically(IosMotion.bouncy()) { it } + fadeIn(),
        exit = slideOutVertically(IosMotion.standard()) { it } + fadeOut(),
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            .padding(start = 10.dp, end = 10.dp, bottom = 10.dp)
    ) {
        val colors = Ios.colors
        Column(
            Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .verreReponse(30.dp, lueur, ecran)
                // Un toucher sur la carte reste sur la carte (sinon il fermerait la vue d'assistant).
                // Pendant une réponse, il coupe la parole à Talos.
                .clickable(interactionSource = null, indication = null, onClick = onInterrompre)
        ) {
            AnimatedContent(
                targetState = shown,
                // Sa demande reste en place du début à la fin : seule la petite ligne du dessous change.
                contentKey = ::cleDeCarte,
                transitionSpec = {
                    (fadeIn(tween(180, delayMillis = 60)) togetherWith fadeOut(tween(120)))
                        .using(SizeTransform(clip = false) { _, _ -> IosMotion.standard() })
                },
                label = "carte d'écoute",
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { liveRegion = LiveRegionMode.Polite }
            ) { current ->
                Column(Modifier.padding(18.dp)) {
                    when (current) {
                        is AssistantState.Listening -> {
                            // Le micro se rouvre, les images restent.
                            if (cartes.isNotEmpty()) {
                                Column(Modifier.heightIn(max = hauteur).verticalScroll(rememberScrollState())) {
                                    CartesDuHaut(cartes)
                                    current.lastReply?.takeIf { ecrit?.texteCache != true }?.let { Text(it, style = IosType.subheadline, color = colors.secondaryLabel, modifier = Modifier.padding(vertical = 10.dp)) }
                                    CartesDuBas(cartes)
                                }
                                Spacer(Modifier.height(12.dp))
                            } else current.lastReply?.takeIf { ecrit?.texteCache != true }?.let { reply ->
                                Text(reply, style = IosType.subheadline, color = colors.secondaryLabel, maxLines = 3)
                                Spacer(Modifier.height(12.dp))
                            }
                            Line(
                                orb = { TalosOrb(size = 44.dp, active = true, level = current.level) },
                                text = current.partial.ifBlank { if (current.lastReply != null) "À toi…" else "Je t'écoute…" },
                                secondary = current.partial.isBlank(),
                                caption = ecrit?.mode?.detail?.takeIf { current.lastReply == null && current.partial.isBlank() },
                                lignesLegende = 2,
                                onStop = onStop,
                                autres = { if (ecrit != null && current.lastReply != null) BoutonClavier { ecrit.ouvrir("") } }
                            )
                            // En pleine conversation, la carte reste légère.
                            if (ecrit != null && current.lastReply == null) ChoixMode(ecrit, Modifier.padding(top = 14.dp))
                        }
                        is AssistantState.Ecriture -> {
                            Line(
                                orb = { TalosOrb(size = 44.dp) },
                                text = if (current.malEntendu) "J'ai mal entendu ?" else if (current.brouillon.isNotEmpty()) "Modifie ta phrase" else "Dis-moi tout",
                                caption = if (current.malEntendu) "Corrige ta phrase, je m'en souviendrai" else "Je te réponds par écrit",
                                lignesLegende = 2,
                                onStop = onStop,
                                autres = { if (agrandir != null) BoutonAgrandir(agrandir) }
                            )
                            if (ecrit != null && current.brouillon.isEmpty()) ChoixMode(ecrit, Modifier.padding(top = 14.dp))
                        }
                        is AssistantState.Thinking -> {
                            Demande(
                                current.heard, if (current.brain == null) "Talos réfléchit" else "Talos réfléchit · ${current.brain}", null,
                                // Les étapes comptent plus que la redite.
                                lignes = if (current.progres != null) 2 else 8,
                                onTexte = corriger?.takeIf { !ecrit!!.actif }, onStop = onStop
                            )
                            // Un raccourci à comprendre prend du temps : on le voit avancer.
                            current.progres?.let { EtapesReflexion(it, Modifier.fillMaxWidth().padding(top = 16.dp, start = 11.dp)) }
                        }
                        is AssistantState.Running -> if (current.heard != null) Demande(
                            current.heard, "${current.name}…", current.type, onTexte = corriger?.takeIf { !ecrit!!.actif }, onStop = onStop
                        ) else Line(
                            orb = {
                                val type = current.type
                                if (type != null) ActionIconTile(type, size = 44.dp) else TalosOrb(size = 44.dp, active = true)
                            },
                            text = current.name,
                            caption = if (current.type != null || current.surPlace) "En cours…" else null,
                            onStop = onStop
                        )
                        is AssistantState.Answered -> Answer(current, cartes, hauteur, onStop, ecrit, agrandir)
                        is AssistantState.Confirming -> {
                            Line(orb = { TalosOrb(size = 44.dp) }, text = current.question, caption = current.detail, lignesLegende = 5, onStop = onStop, autres = { if (ecrit?.actif == false) BoutonClavier { ecrit.ouvrir("") } })
                            Spacer(Modifier.height(12.dp))
                            Row {
                                Pill("Non", primary = false, onClick = { onConfirm(Accord.Non) }, modifier = Modifier.weight(1f))
                                Spacer(Modifier.width(10.dp))
                                Pill("Oui, vas-y", primary = true, onClick = { onConfirm(Accord.Oui) }, modifier = Modifier.weight(1f))
                            }
                            if (current.toujours) {
                                Spacer(Modifier.height(10.dp))
                                Pill("Oui, et ne plus me demander", primary = false, onClick = { onConfirm(Accord.Toujours) }, modifier = Modifier.fillMaxWidth())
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
                            Line(orb = { TalosOrb(size = 44.dp, idle = true) }, text = "Je n'ai pas compris « ${current.heard} ».", onStop = onStop, onTexte = corriger?.let { { it(current.heard) } })
                            Spacer(Modifier.height(12.dp))
                            Row {
                                if (ecrit?.actif == true) Pill("Modifier", primary = false, onClick = { ecrit.ouvrir(current.heard) }, modifier = Modifier.weight(1f))
                                else Pill("Réessayer", primary = false, onClick = onRetry, modifier = Modifier.weight(1f))
                                Spacer(Modifier.width(10.dp))
                                Pill("Créer ce réflexe", primary = true, onClick = { onCreateAutomation(current.heard) }, modifier = Modifier.weight(1f))
                            }
                        }
                        is AssistantState.Failed -> {
                            Line(orb = { TalosOrb(size = 44.dp, idle = true) }, text = current.message, onStop = onStop)
                            Spacer(Modifier.height(12.dp))
                            Row {
                                // La voix est en panne : le clavier, lui, marche toujours.
                                if (ecrit?.actif == false) {
                                    Pill("Écrire", primary = false, onClick = { ecrit.ouvrir("") }, modifier = Modifier.weight(1f))
                                    Spacer(Modifier.width(10.dp))
                                }
                                Pill("Réessayer", primary = true, onClick = onRetry, modifier = Modifier.weight(1f))
                            }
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
            // Hors de l'animation : le champ garde le curseur quand la réponse arrive.
            if (ecrit?.actif == true) BarreEcrire(ecrit, brouillon, state, Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp))
        }
    }

    if (ecrit != null) DiscussionPleine(
        pleine, state, ecrit, brouillon,
        onFermer = {
            Discussion.ouverte.value = false
            Discussion.historiqueOuvert.value = false
            onStop()
        },
        onConfirm = onConfirm, onChoose = onChoose, onRetry = onRetry
    )
    PleinEcran()
}

/** Réfléchir, chercher, agir pour la même demande : une seule carte. Tout le reste en change. */
private fun cleDeCarte(state: AssistantState): Any =
    if (state is AssistantState.Thinking || (state as? AssistantState.Running)?.heard != null) "demande" else state::class

/**
 * Ce qu'il a demandé, et où Talos en est. La phrase et la taille de la carte ne bougent pas quand
 * il passe de « Talos réfléchit » à « Je cherche sur Internet », et inversement.
 */
@Composable
private fun Demande(heard: String, etape: String, type: ActionType?, lignes: Int = 8, onTexte: ((String) -> Unit)?, onStop: () -> Unit) {
    Line(
        orb = { Crossfade(type, label = "étape") { if (it != null) ActionIconTile(it, size = 44.dp) else TalosOrb(size = 44.dp, active = true) } },
        text = "« $heard »",
        caption = etape,
        lignes = lignes,
        onTexte = onTexte?.let { { it(heard) } },
        onStop = onStop
    )
}

@Composable
private fun Line(
    orb: @Composable () -> Unit,
    text: String,
    onStop: () -> Unit,
    secondary: Boolean = false,
    caption: String? = null,
    lignes: Int = 8,
    lignesLegende: Int = 1,
    /** Toucher le texte (la phrase entendue) le corrige. */
    onTexte: (() -> Unit)? = null,
    autres: @Composable () -> Unit = {}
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
                overflow = TextOverflow.Ellipsis,
                modifier = if (onTexte == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = "Corriger", onClick = onTexte)
            )
            if (caption != null) {
                Crossfade(caption, Modifier.padding(top = 2.dp), animationSpec = tween(200), label = "légende") {
                    Text(it, style = IosType.footnote, color = colors.secondaryLabel, maxLines = lignesLegende, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        autres()
        IosBarButton(icon = Symbols.Close, onClick = onStop, color = colors.secondaryLabel, contentDescription = "Arrêter")
    }
}

@Composable
private fun BoutonClavier(onClick: () -> Unit) =
    IosBarButton(icon = Symbols.Keyboard, onClick = onClick, color = Ios.colors.secondaryLabel, contentDescription = "Écrire")

@Composable
private fun BoutonAgrandir(onClick: () -> Unit) =
    IosBarButton(icon = Symbols.OpenInFull, onClick = onClick, color = Ios.colors.secondaryLabel, contentDescription = "Voir toute la discussion")

/**
 * Réponse de l'IA : ce qui se regarde (photo, météo), le texte avec ses mots importants, ce qui
 * l'explique (schéma, sources), puis les actions faites, une ligne chacune. En pied, le cerveau
 * qui a répondu, et l'écoute qui reprend.
 */
@Composable
private fun Answer(answer: AssistantState.Answered, cartes: List<Carte>, hauteur: Dp, onStop: () -> Unit, ecrit: Ecrit?, agrandir: (() -> Unit)?) {
    val colors = Ios.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        TalosOrb(size = 30.dp, active = answer.followUp || answer.enCours)
        Row(
            Modifier.weight(1f).padding(horizontal = 4.dp).clip(RoundedCornerShape(10.dp))
                .then(if (ecrit == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = "Corriger") { ecrit.ouvrir(answer.heard) })
                .heightIn(min = 40.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                answer.heard.replaceFirstChar { it.uppercase() }, style = IosType.footnote, color = colors.secondaryLabel, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
            )
            if (ecrit != null) Icon(Symbols.Edit, null, tint = colors.tertiaryLabel, modifier = Modifier.padding(start = 6.dp).size(15.dp))
        }
        if (ecrit != null && !ecrit.actif && ecrit.voix) IosBarButton(
            icon = Symbols.Notes, onClick = { ecrit.montrerTexte(!ecrit.texteVisible) },
            color = if (ecrit.texteVisible) colors.accent else colors.secondaryLabel,
            contentDescription = if (ecrit.texteVisible) "Cacher le texte" else "Afficher le texte"
        )
        if (agrandir != null) BoutonAgrandir(agrandir)
        IosBarButton(icon = Symbols.Close, onClick = onStop, color = colors.secondaryLabel, contentDescription = "Fermer")
    }
    Column(
        Modifier.padding(top = 8.dp).heightIn(max = if (cartes.isEmpty()) minOf(320.dp, hauteur) else hauteur).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CartesDuHaut(cartes)
        if (ecrit?.texteCache != true) TexteRiche(answer.riche.ifBlank { answer.reply })
        // Rien à lire : l'orbe prend la place et parle.
        else if (cartes.isEmpty()) Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) { TalosOrb(size = 116.dp, active = true, level = 4f) }
        CartesDuBas(cartes)
    }
    // Ce qu'une carte montre déjà ne se répète pas en dessous.
    val etapes = answer.steps.filterNot { it.ok && it.type in montrees(cartes) }
    if (etapes.isNotEmpty()) {
        Spacer(Modifier.height(12.dp))
        etapes.take(5).forEach { StepRow(it) }
    }
    if (ecrit?.actif == true) {
        if (!answer.enCours && answer.reply.isNotBlank()) Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(answer.brain, style = IosType.caption, color = colors.tertiaryLabel, modifier = Modifier.weight(1f))
            Outils(answer.reply)
        }
        return
    }
    Spacer(Modifier.height(10.dp))
    Text(
        when {
            answer.enCours -> "${answer.brain} · coupe-moi quand tu veux"
            answer.aSuivre -> "${answer.brain} · dis « Talos » pour la suite"
            answer.followUp -> "${answer.brain} · coupe-moi quand tu veux, je t'écoute ensuite"
            else -> answer.brain
        },
        style = IosType.caption,
        color = colors.secondaryLabel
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
            .verrePose(RoundedCornerShape(16.dp), colors.fill)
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
            .verrePose(RoundedCornerShape(18.dp), colors.fill)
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
            .verreTeinte(RoundedCornerShape(50), if (primary) colors.accent else colors.fill)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text, style = IosType.headline, color = if (primary) Color.White else colors.label, maxLines = 1)
    }
}
