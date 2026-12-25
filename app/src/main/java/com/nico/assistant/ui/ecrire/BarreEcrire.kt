package com.nico.assistant.ui.ecrire

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.core.session.AssistantSession
import com.nico.assistant.core.verrou.Verrou
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosMotion
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.OrbColors
import com.nico.assistant.ui.theme.Symbols
import com.nico.assistant.ui.theme.rememberHaptics

/** Ce que la carte sait faire au clavier, branché sur la session d'écoute. */
class Ecrit(
    /** L'échange en cours se fait au clavier. */
    val actif: Boolean,
    /** La demande que Talos traite en ce moment. */
    val demande: String = "",
    /** Relire la discussion : jamais sur l'écran verrouillé. */
    val discussionVisible: Boolean = true,
    /** Ouvre le clavier, avec une phrase à corriger si besoin. */
    val ouvrir: (String) -> Unit = {},
    /** Envoie ; vrai si la phrase corrige ce que Talos avait entendu. */
    val envoyer: (String, Boolean) -> Unit = { _, _ -> },
    val arreter: () -> Unit = {},
    val parler: () -> Unit = {},
    /** Mode Voix : il répond à voix haute. */
    val voix: Boolean = true,
    /** En mode Voix, ce qu'il dit s'affiche aussi. */
    val texteVisible: Boolean = true,
    val montrerTexte: (Boolean) -> Unit = {},
    val choisirVoix: (Boolean) -> Unit = {},
    /** Il touche le champ : Talos se tait et n'écoute plus. */
    val prendre: () -> Unit = {},
    private val auClavier: Boolean = actif
) {
    val mode: ModeTalos get() = if (auClavier) ModeTalos.ECRIRE else if (voix) ModeTalos.VOIX else ModeTalos.TEXTE

    /** La réponse se dit, sans s'afficher. */
    val texteCache: Boolean get() = !actif && voix && !texteVisible

    fun changer(vers: ModeTalos) {
        if (vers == ModeTalos.ECRIRE) return ouvrir("")
        val depuisLeClavier = mode == ModeTalos.ECRIRE
        choisirVoix(vers == ModeTalos.VOIX)
        // Il écoutait déjà : seule la façon de répondre change.
        if (depuisLeClavier) parler()
    }
}

@Composable
fun rememberEcrit(): Ecrit {
    val context = LocalContext.current
    val actif by AssistantSession.ecrit.collectAsState()
    val demande by AssistantSession.demande.collectAsState()
    val etat by AssistantSession.state.collectAsState()
    val verrouille = remember(etat::class) { Verrou.estFerme(context) }
    val prefs = remember { Prefs(context) }
    val voix by remember { prefs.suivre { speakReplies } }.collectAsState(prefs.speakReplies)
    val texteVisible by remember { prefs.suivre { texteVisible } }.collectAsState(prefs.texteVisible)
    return remember(actif, demande, verrouille, voix, texteVisible) {
        Ecrit(
            actif, demande, !verrouille,
            ouvrir = { AssistantSession.clavier(context, it) },
            envoyer = { texte, corrige -> AssistantSession.ecrire(context, texte, corrige) },
            arreter = AssistantSession::arreter,
            parler = { AssistantSession.listen(context) },
            voix = voix, texteVisible = texteVisible,
            montrerTexte = { prefs.texteVisible = it },
            choisirVoix = { prefs.speakReplies = it },
            prendre = AssistantSession::prendreLeClavier
        )
    }
}

/** Le texte en train d'être tapé, partagé par la carte et le plein écran. */
class Brouillon(depart: TextFieldValue = TextFieldValue()) {
    var champ by mutableStateOf(depart)

    /** Il corrige une phrase mal entendue. */
    var corrige by mutableStateOf(false)

    fun mettre(texte: String, corrige: Boolean) {
        champ = TextFieldValue(texte, TextRange(texte.length))
        this.corrige = corrige
    }

    companion object {
        val GARDE: Saver<Brouillon, Any> = listSaver(
            save = { listOf(it.champ.text, it.corrige) },
            restore = { l -> Brouillon().apply { mettre(l[0] as String, l[1] as Boolean) } }
        )
    }
}

@Composable
fun rememberBrouillon(): Brouillon = rememberSaveable(saver = Brouillon.GARDE) { Brouillon() }

/**
 * Le champ où l'on écrit à Talos, avec un seul bouton rond : envoyer s'il y a du texte, l'arrêter
 * s'il travaille, lui parler sinon.
 */
@Composable
internal fun BarreEcrire(ecrit: Ecrit, brouillon: Brouillon, state: AssistantState, modifier: Modifier = Modifier) {
    val colors = Ios.colors
    val haptics = rememberHaptics()
    val focus = remember { FocusRequester() }
    val foyer = LocalFocusManager.current
    val clavier = LocalSoftwareKeyboardController.current
    val occupe = AssistantSession.occupe(state)

    LaunchedEffect(state) {
        if (state is AssistantState.Ecriture && state.clavier) {
            // Le champ vient d'apparaître : il doit être posé avant de prendre le curseur.
            withFrameNanos { }
            runCatching { focus.requestFocus() }
            clavier?.show()
        }
    }

    fun envoyer() {
        val texte = brouillon.champ.text.trim()
        if (texte.isEmpty() || occupe) return
        haptics.tick()
        ecrit.envoyer(texte, brouillon.corrige)
        brouillon.mettre("", false)
        // La réponse a besoin de place.
        foyer.clearFocus()
    }

    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(colors.fill)
            .clickable(interactionSource = null, indication = null) { runCatching { focus.requestFocus() } }
            .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        BasicTextField(
            value = brouillon.champ,
            onValueChange = { brouillon.champ = it },
            maxLines = 5,
            textStyle = IosType.body.copy(color = colors.label),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onAny = { envoyer() }),
            modifier = Modifier.weight(1f).heightIn(min = 40.dp).focusRequester(focus).onFocusChanged { if (it.isFocused) ecrit.prendre() }.semantics { contentDescription = "Écrire à Talos" },
            decorationBox = { champ ->
                Box(Modifier.padding(vertical = 9.dp), contentAlignment = Alignment.CenterStart) {
                    if (brouillon.champ.text.isEmpty()) Text(
                        if (state is AssistantState.Confirming) "Oui, non, ou autre chose…" else "Écris à Talos…",
                        style = IosType.body, color = colors.secondaryLabel, maxLines = 1
                    )
                    champ()
                }
            }
        )
        Spacer(Modifier.width(8.dp))
        val geste = when {
            occupe -> Geste.ARRETER
            brouillon.champ.text.isNotBlank() -> Geste.ENVOYER
            else -> Geste.PARLER
        }
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(if (geste == Geste.PARLER) SolidColor(colors.fill) else DegradeTalos)
                .clickable(role = Role.Button) {
                    when (geste) {
                        Geste.ENVOYER -> envoyer()
                        Geste.ARRETER -> ecrit.arreter()
                        Geste.PARLER -> {
                            foyer.clearFocus()
                            ecrit.parler()
                        }
                    }
                }
                .semantics { contentDescription = geste.nom },
            contentAlignment = Alignment.Center
        ) {
            AnimatedContent(geste, transitionSpec = { (fadeIn() + scaleIn(IosMotion.snappy(), 0.6f)) togetherWith (fadeOut() + scaleOut(targetScale = 0.6f)) }, label = "bouton") { g ->
                val icone = when (g) {
                    Geste.ENVOYER -> Symbols.ArrowUpward
                    Geste.ARRETER -> Symbols.StopFilled
                    Geste.PARLER -> Symbols.MicFilled
                }
                Icon(icone, null, tint = if (g == Geste.PARLER) colors.label else Color.White, modifier = Modifier.size(22.dp))
            }
        }
    }
}

private enum class Geste(val nom: String) { ENVOYER("Envoyer"), ARRETER("Arrêter"), PARLER("Parler") }

internal val DegradeTalos = Brush.linearGradient(listOf(OrbColors.Magenta, OrbColors.Violet, OrbColors.Blue))
