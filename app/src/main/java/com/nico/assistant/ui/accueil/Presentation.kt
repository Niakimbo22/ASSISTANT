package com.nico.assistant.ui.accueil

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.Symbols
import com.nico.assistant.ui.theme.rememberHaptics
import com.nico.assistant.ui.theme.verreTeinte

/**
 * Les six tableaux qui présentent Talos à quelqu'un qui ne l'a jamais vu : une image qui bouge,
 * une idée, une phrase. Aucun réglage, aucun mot technique.
 */
enum class Tableau { NAISSANCE, PARLER, APPELER, RACCOURCI, IDEE, CHEZ_TOI }

@Composable
fun PagePresentation(tableau: Tableau, motReveil: String) {
    val haptics = rememberHaptics()
    when (tableau) {
        Tableau.NAISSANCE -> {
            val t = rememberTemps(repos = 6_000f, reperes = listOf(ECLOSION to haptics::confirm))
            Page({ Naissance(t) }) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    // « Bonjour » laisse sa place à son nom.
                    Text(
                        "Bonjour", style = IosType.largeTitle, color = Ios.colors.label,
                        modifier = Modifier.clearAndSetSemantics {}.graphicsLayer {
                            monter(part(t(), 1_350f, 600f))
                            val sortie = part(t(), 2_550f, 380f)
                            alpha *= 1f - sortie
                            translationY -= glisse(sortie) * 24.dp.toPx()
                        }
                    )
                    Titre("Je suis Talos", Modifier.monte(t, 2_800f))
                }
                Texte("Tu me parles, je m'occupe du reste.", Modifier.monte(t, 3_150f))
            }
        }
        Tableau.PARLER -> {
            val t = rememberTemps(repos = 3_000f, reperes = listOf(2_520f to haptics::tick))
            Page({ ParlerNormalement(t) }) {
                Titre("Parle-moi normalement", Modifier.monte(t, 80f))
                Texte("Comme à quelqu'un. Il n'y a aucune phrase à apprendre.", Modifier.monte(t, 180f))
            }
        }
        Tableau.APPELER -> {
            val t = rememberTemps(repos = 2_200f, reperes = listOf(700f to haptics::tick))
            val facon by remember { derivedStateOf { (t() / FACON_MS).toInt() % 3 } }
            Page({ TroisFacons(t, motReveil) }, hauteur = 0.46f) {
                Titre("Trois façons de m'appeler", Modifier.monte(t, 80f))
                Spacer(Modifier.height(12.dp))
                Facon(Symbols.PowerSettings, "Appuie longtemps sur le bouton d'allumage", facon == 0, Modifier.monte(t, 180f))
                Facon(Symbols.RecordVoiceOverFilled, "Dis «\u00A0$motReveil\u00A0», même de loin", facon == 1, Modifier.monte(t, 260f))
                Facon(Symbols.MicFilled, "Ouvre l'appli et touche le micro", facon == 2, Modifier.monte(t, 340f))
            }
        }
        Tableau.RACCOURCI -> {
            val t = rememberTemps(repos = 5_200f, reperes = listOf(4_300f to haptics::confirm))
            Page({ UnePhrase(t) }) {
                Titre("Une phrase, et c'est prêt", Modifier.monte(t, 80f))
                Texte("Choisis tes propres mots et ce qu'ils déclenchent. Dis-le-moi, je prépare tout.", Modifier.monte(t, 180f))
            }
        }
        Tableau.IDEE -> {
            val t = rememberTemps(repos = 2_200f, reperes = listOf(1_400f to haptics::tick, 2_900f to haptics::confirm))
            Page({ BonneIdee(t) }) {
                Titre("J'ai de bonnes idées", Modifier.monte(t, 80f))
                Texte("Tu mets ton casque ? Je te propose ta musique. Tu réponds oui ou non, c'est toi qui décides.", Modifier.monte(t, 180f))
            }
        }
        Tableau.CHEZ_TOI -> {
            val t = rememberTemps(repos = 4_000f, reperes = listOf(CADENAS to haptics::confirm))
            Page({ ChezToi(t) }) {
                Titre("Tu gardes la main", Modifier.monte(t, 80f))
                Texte("Avant d'appeler ou d'écrire à quelqu'un, je te demande toujours.", Modifier.monte(t, 180f))
                Texte(
                    "Pour les grandes questions, je peux demander à Gemini, l'intelligence de Google. Seulement si tu le veux : il lit alors ta question et ce que je sais de toi.",
                    Modifier.monte(t, 280f)
                )
            }
        }
    }
}

/** @param hauteur part de l'écran donnée à l'image */
@Composable
private fun Page(image: @Composable BoxScope.() -> Unit, hauteur: Float = 0.5f, texte: @Composable () -> Unit) {
    val ecran = LocalConfiguration.current.screenHeightDp
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // L'image raconte la même chose que le texte : la lecture d'écran s'en passe.
        Box(Modifier.fillMaxWidth().height((ecran * hauteur).dp.coerceIn(270.dp, 520.dp)).clearAndSetSemantics {}, content = image)
        Spacer(Modifier.height(20.dp))
        texte()
    }
}

@Composable
private fun Titre(texte: String, modifier: Modifier) = Text(
    texte, style = IosType.title1, color = Ios.colors.label, textAlign = TextAlign.Center,
    modifier = modifier.fillMaxWidth().semantics { heading() }
)

@Composable
private fun Texte(texte: String, modifier: Modifier) = Text(
    texte, style = IosType.body, color = Ios.colors.secondaryLabel, textAlign = TextAlign.Center,
    modifier = modifier.fillMaxWidth().padding(top = 10.dp, start = 4.dp, end = 4.dp)
)

/** Une des trois façons ; celle que le petit téléphone montre s'allume. */
@Composable
private fun Facon(icone: ImageVector, texte: String, active: Boolean, modifier: Modifier) {
    val colors = Ios.colors
    val fond by animateColorAsState(if (active) colors.accent.copy(alpha = 0.18f) else Color.Transparent, label = "façon")
    val encre by animateColorAsState(if (active) colors.label else colors.secondaryLabel, label = "façon")
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(fond).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(32.dp).verreTeinte(CircleShape, if (active) colors.accent else colors.fill), contentAlignment = Alignment.Center) {
            Icon(icone, null, tint = if (active) Color.White else colors.secondaryLabel, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(texte, style = IosType.callout, color = encre)
    }
}
