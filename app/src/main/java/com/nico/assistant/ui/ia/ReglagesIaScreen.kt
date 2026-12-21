package com.nico.assistant.ui.ia

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nico.assistant.core.session.AssistantSession
import com.nico.assistant.ia.ChoixCerveau
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosAccessory
import com.nico.assistant.ui.theme.IosBackButton
import com.nico.assistant.ui.theme.IosIconTile
import com.nico.assistant.ui.theme.IosRow
import com.nico.assistant.ui.theme.IosScreen
import com.nico.assistant.ui.theme.IosSection
import com.nico.assistant.ui.theme.IosSectionGap
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.Symbols
import com.nico.assistant.ui.theme.TalosOrb

/** Réglages › Intelligence : tout ce que l'accueil propose, sur un seul écran. */
@Composable
fun ReglagesIaScreen(onBack: () -> Unit, onRevoirAccueil: () -> Unit) {
    val context = LocalContext.current
    val reglages = remember { ReglagesIa(context) }
    val colors = Ios.colors
    var cerveau by remember { mutableStateOf(reglages.cerveau) }
    var conversationOubliee by remember { mutableStateOf(false) }

    IosScreen(
        title = "Intelligence",
        largeTitle = false,
        leading = { IosBackButton("Réglages", onBack) }
    ) {
        item(key = "intro") {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 32.dp).padding(top = 8.dp, bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                TalosOrb(size = 84.dp, idle = cerveau == ChoixCerveau.AUCUN)
                Spacer(Modifier.height(14.dp))
                Text(
                    if (cerveau == ChoixCerveau.AUCUN) "L'IA est coupée : Talos ne connaît que tes raccourcis."
                    else "Quand aucun raccourci ne correspond, Talos réfléchit, agit et te répond.",
                    style = IosType.subheadline,
                    color = colors.secondaryLabel,
                    textAlign = TextAlign.Center
                )
            }
        }
        item(key = "cerveau") {
            SectionCerveau(reglages, avecDesactivee = true) { cerveau = it }
            IosSectionGap()
        }
        if (cerveau == ChoixCerveau.GEMINI || cerveau == ChoixCerveau.LES_DEUX) {
            item(key = "gemini") {
                SectionGemini(reglages)
                IosSectionGap()
            }
        }
        if (cerveau == ChoixCerveau.LOCAL || cerveau == ChoixCerveau.LES_DEUX) {
            item(key = "local") {
                SectionModeleLocal()
                IosSectionGap()
            }
        }
        if (cerveau != ChoixCerveau.AUCUN) {
            item(key = "toi") {
                SectionToi(reglages)
                IosSectionGap()
            }
            item(key = "capacites") {
                SectionCapacites(reglages)
                IosSectionGap()
            }
            item(key = "rythme") {
                SectionRythme(reglages)
                IosSectionGap()
            }
            item(key = "personnalite") {
                SectionPersonnalite(reglages)
                IosSectionGap()
            }
            item(key = "voix") {
                SectionVoix(reglages)
                IosSectionGap()
            }
            item(key = "memoire") {
                SectionMemoire()
                IosSectionGap()
            }
        }
        item(key = "outils") {
            IosSection(separatorInset = 60.dp) {
                row {
                    IosRow(
                        title = if (conversationOubliee) "C'est reparti de zéro" else "Nouvelle conversation",
                        subtitle = "Talos perd le fil de la discussion en cours (pas ce qu'il a retenu)",
                        icon = { IosIconTile(Symbols.RestartAlt, colors.teal) },
                        onClick = {
                            AssistantSession.newConversation()
                            conversationOubliee = true
                        }
                    )
                }
                row {
                    IosRow(
                        title = "Revoir l'accueil",
                        icon = { IosIconTile(Symbols.AutoAwesomeFilled, colors.purple) },
                        accessory = IosAccessory.Chevron,
                        onClick = onRevoirAccueil
                    )
                }
            }
        }
    }
}
