package com.nico.assistant.ui.settings

import kotlin.math.roundToInt
import com.nico.assistant.core.wake.WakeEngine
import com.nico.assistant.core.wake.JournalReveils
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nico.assistant.core.wake.TalosService
import com.nico.assistant.core.wake.TalosStatus
import com.nico.assistant.core.wake.VoixApprise
import com.nico.assistant.core.wake.WakeWord
import com.nico.assistant.core.ecoute.Ecoutes
import com.nico.assistant.core.voix.PartageMicro
import com.nico.assistant.core.voix.QuiParle
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosAccessory
import com.nico.assistant.ui.theme.IosBackButton
import com.nico.assistant.ui.theme.IosIconTile
import com.nico.assistant.ui.theme.IosRow
import com.nico.assistant.ui.theme.IosScreen
import com.nico.assistant.ui.theme.IosSection
import com.nico.assistant.ui.theme.IosSectionGap
import com.nico.assistant.ui.theme.IosSlider
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.Symbols
import com.nico.assistant.ui.theme.TalosOrb

/**
 * Tout ce qu'il faut pour que Talos écoute en permanence, sur un seul écran : l'interrupteur,
 * le mot, la sensibilité et les autorisations. Rien à créer ni à importer : les mots sont
 * livrés avec l'app.
 */
@Composable
fun TalosSetupScreen(
    onBack: () -> Unit,
    onRequestPermission: (Permission) -> Unit,
    onApprendreVoix: () -> Unit = {},
    /** Le même interrupteur que l'accueil : c'est lui qui demande le micro s'il manque. */
    onToggle: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val status by TalosService.status.collectAsState()
    val resume = rememberResumeCount()
    val colors = Ios.colors

    var word by remember { mutableStateOf(WakeWord.from(prefs.wakeWord)) }
    var enabled by remember { mutableStateOf(prefs.wakeEnabled) }
    // La notification, l'accueil ou la demande d'autorisation ont pu le changer.
    LaunchedEffect(status, resume) { enabled = prefs.wakeEnabled }

    IosScreen(
        title = "Écoute permanente",
        largeTitle = false,
        leading = { IosBackButton("Retour", onBack) }
    ) {
        item(key = "intro") {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 32.dp).padding(top = 8.dp, bottom = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                TalosOrb(
                    size = 96.dp,
                    active = status is TalosStatus.Awake,
                    idle = status !is TalosStatus.Listening && status !is TalosStatus.Awake
                )
                Spacer(Modifier.height(16.dp))
                Text(word.label, style = IosType.title1, color = colors.label)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Dis « ${word.label} », attends le petit son, puis ta demande. Ça marche appli fermée et écran éteint. Tout reste sur ton téléphone.",
                    style = IosType.subheadline,
                    color = colors.secondaryLabel,
                    textAlign = TextAlign.Center
                )
            }
        }

        item(key = "interrupteur") {
            val line = when (val s = status) {
                is TalosStatus.Problem -> s.problem.message
                is TalosStatus.Pause -> s.raison.texte
                is TalosStatus.Listening -> "En écoute"
                is TalosStatus.Awake -> "Je t'écoute…"
                TalosStatus.Starting -> "Démarrage…"
                TalosStatus.Off -> if (enabled) "En pause" else null
            }
            IosSection(footer = line) {
                row {
                    IosRow(
                        title = "Écoute permanente",
                        icon = { IosIconTile(Symbols.HearingFilled, colors.purple) },
                        accessory = IosAccessory.Switch(enabled) { on ->
                            onToggle(on)
                            enabled = prefs.wakeEnabled
                        }
                    )
                }
            }
            IosSectionGap()
        }

        item(key = "mot") {
            IosSection(header = "Mot d'activation", separatorInset = 60.dp) {
                WakeWord.entries.forEach { option ->
                    row {
                        IosRow(
                            title = option.label,
                            subtitle = option.hint,
                            icon = {
                                IosIconTile(
                                    if (option == WakeWord.TALOS) Symbols.RecordVoiceOverFilled else Symbols.GraphicEq,
                                    if (option == WakeWord.TALOS) colors.pink else colors.indigo
                                )
                            },
                            accessory = if (option == word) IosAccessory.Check else IosAccessory.None,
                            onClick = {
                                if (option != word) {
                                    word = option
                                    prefs.wakeWord = option.name
                                    TalosService.restart(context)
                                }
                            }
                        )
                    }
                }
            }
            IosSectionGap()
        }

        item(key = "voix") {
            val apprise = remember(word, resume) { VoixApprise.existe(context, word) }
            val connu = remember(resume) { QuiParle.existe(context) }
            val partage = remember(resume) { PartageMicro.de(prefs.partageMicro).possible || Ecoutes.aLesSiennes(context) }
            var moi by remember { mutableStateOf(prefs.knowMe) }
            var maVoix by remember { mutableStateOf(prefs.wakeMyVoice) }
            IosSection(
                header = "Ta voix",
                footer = if (apprise) "Il compare chaque appel à ta façon de dire son nom. Quelqu'un d'autre peut encore le réveiller. S'il te rate, recommence."
                else "En 11 phrases, il apprend comment tu dis son nom et à quoi ressemble ta voix normale. Tout reste sur ton téléphone.",
                separatorInset = 60.dp
            ) {
                if (apprise) row {
                    IosRow(
                        title = "S'aider de ma voix",
                        icon = { IosIconTile(Symbols.RecordVoiceOverFilled, colors.green) },
                        accessory = IosAccessory.Switch(maVoix) {
                            maVoix = it
                            prefs.wakeMyVoice = it
                            TalosService.restart(context)
                        }
                    )
                }
                if (connu) row {
                    IosRow(
                        title = "Savoir que c'est moi",
                        subtitle = if (partage) "Aux autres, il répond sans rien dire de personnel" else "Impossible avec le moteur vocal de ce téléphone",
                        icon = { IosIconTile(Symbols.AutoAwesomeFilled, colors.indigo) },
                        accessory = if (partage) IosAccessory.Switch(moi) { moi = it; prefs.knowMe = it } else IosAccessory.None
                    )
                }
                row {
                    IosRow(
                        title = if (apprise) "Réapprendre ma voix" else "Apprendre ma voix",
                        subtitle = if (apprise) null else "Moins de réveils pour rien",
                        icon = { IosIconTile(Symbols.MicFilled, colors.purple) },
                        accessory = IosAccessory.Chevron,
                        onClick = { if (Permission.MICRO.isGranted(context)) onApprendreVoix() else onRequestPermission(Permission.MICRO) }
                    )
                }
            }
            IosSectionGap()
        }

        item(key = "verrou") {
            val connu = remember(resume) { QuiParle.estActif(context) }
            var maVoix by remember { mutableStateOf(prefs.verrouMaVoix) }
            IosSection(
                header = "Téléphone verrouillé",
                footer = "Lampe, musique, minuteurs, météo : pour tout le monde. Appels, messages et applis : ta voix, ou ton code. " +
                    "Un enregistrement de ta voix pourrait le tromper : dans le doute, coupe ce réglage.",
                separatorInset = 60.dp
            ) {
                row {
                    IosRow(
                        title = "Tout faire avec ma voix",
                        subtitle = if (connu) null else "Il doit d'abord connaître ta voix",
                        icon = { IosIconTile(Symbols.LockFilled, colors.gray) },
                        accessory = if (connu) IosAccessory.Switch(maVoix) { maVoix = it; prefs.verrouMaVoix = it } else IosAccessory.None
                    )
                }
            }
            IosSectionGap()
        }

        item(key = "ecouteurs") {
            var ecouteurs by remember { mutableStateOf(prefs.wakeEcouteurs) }
            val parDefaut = remember(resume) { DefaultAssistant.isHeld(context) }
            IosSection(
                header = "Avec des écouteurs",
                footer = "Sans ça, Talos écoute avec le micro du téléphone : dans une poche, il ne t'entend pas. " +
                    "Le geste n'use pas la batterie : règle-le sur « Assistant vocal » dans l'appli de tes écouteurs.",
                separatorInset = 60.dp
            ) {
                row {
                    IosRow(
                        title = "L'appeler d'un geste",
                        subtitle = if (parDefaut) "Prêt, il reste à régler le geste" else "Choisis d'abord Talos comme assistant du téléphone",
                        icon = { IosIconTile(Symbols.TouchAppFilled, if (parDefaut) colors.green else colors.orange) },
                        accessory = if (parDefaut) IosAccessory.Check else IosAccessory.Chevron,
                        onClick = if (parDefaut) null else ({ DefaultAssistant.openSettings(context) })
                    )
                }
                row {
                    IosRow(
                        title = "Dire son nom aux écouteurs",
                        subtitle = "Quand rien ne se joue. Vide leur batterie plus vite.",
                        icon = { IosIconTile(Symbols.HeadphonesFilled, colors.blue) },
                        accessory = IosAccessory.Switch(ecouteurs) {
                            ecouteurs = it
                            prefs.wakeEcouteurs = it
                            TalosService.restart(context)
                        }
                    )
                }
            }
            IosSectionGap()
        }

        item(key = "musique") {
            var sansEcho by remember { mutableStateOf(prefs.wakeSansEcho) }
            IosSection(
                header = "Dans la musique",
                footer = "Quand la musique sort du téléphone, Talos la retire de ce qu'il entend. Si c'est pire chez toi, coupe ce réglage.",
                separatorInset = 60.dp
            ) {
                row {
                    IosRow(
                        title = "M'entendre par-dessus",
                        icon = { IosIconTile(Symbols.MusicNoteFilled, colors.purple) },
                        accessory = IosAccessory.Switch(sansEcho) {
                            sansEcho = it
                            prefs.wakeSansEcho = it
                            TalosService.restart(context)
                        }
                    )
                }
            }
            IosSectionGap()
        }

        item(key = "confiance") {
            var confiance by remember { mutableStateOf(prefs.wakeConfiance) }
            val journal = remember(resume) { JournalReveils.lire(prefs) }
            SectionConfiance(confiance, journal, { confiance = it }) {
                confiance = it
                prefs.wakeConfiance = it
                TalosService.restart(context)
            }
            IosSectionGap()
        }

        item(key = "autorisations") {
            // Relu à chaque retour des réglages Android.
            val states = remember(resume) { Permission.forTalos.associateWith { it.isGranted(context) } }
            IosSection(
                header = "Autorisations",
                footer = "Touche une ligne pour l'accorder.",
                separatorInset = 60.dp
            ) {
                Permission.forTalos.forEach { permission ->
                    row {
                        val ok = states[permission] == true
                        IosRow(
                            title = permission.title,
                            subtitle = permission.why,
                            subtitleMaxLines = 3,
                            icon = {
                                IosIconTile(if (ok) Symbols.Check else Symbols.WarningFilled, if (ok) colors.green else colors.orange)
                            },
                            value = if (ok) "OK" else null,
                            accessory = if (ok) IosAccessory.None else IosAccessory.Chevron,
                            onClick = if (ok) null else ({ onRequestPermission(permission) })
                        )
                    }
                }
            }
        }
    }
}

/** Le taux de confiance, et les derniers réveils mesurés à la même échelle. */
@Composable
internal fun SectionConfiance(
    confiance: Float,
    journal: List<JournalReveils.Ligne>,
    onBouger: (Float) -> Unit,
    onChoisir: (Float) -> Unit
) {
    val colors = Ios.colors
    // Un toucher bouge et relâche d'un coup, avant que l'écran soit recomposé avec la nouvelle valeur.
    var visee by remember(confiance) { mutableFloatStateOf(confiance) }
    IosSection(
        header = "Confiance pour se réveiller",
        footer = "Plus haut : il se réveille moins pour rien, mais il faut l'appeler clairement. S'il ne t'entend plus, baisse un peu."
    ) {
        row {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    Text("Sûr à au moins", style = IosType.body, color = colors.label, modifier = Modifier.weight(1f))
                    Text(pourcent(confiance), style = IosType.body, color = colors.accent)
                }
                IosSlider(
                    value = confiance,
                    onValueChange = { visee = it; onBouger(it) },
                    range = WakeEngine.CONFIANCE_MIN..WakeEngine.CONFIANCE_MAX,
                    onValueChangeFinished = { onChoisir(visee) }
                )
                Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    Text("Facile à réveiller", style = IosType.footnote, color = colors.secondaryLabel, modifier = Modifier.weight(1f))
                    Text("Très exigeant", style = IosType.footnote, color = colors.secondaryLabel)
                }
            }
        }
    }
    if (journal.isEmpty()) return
    IosSectionGap()
    IosSection(header = "Derniers appels entendus", footer = "Réveillé pour rien ? Touche la ligne : il demandera un peu plus que ça la prochaine fois.") {
        val heure = java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.FRANCE)
        journal.forEach { l ->
            val refus = l.suite == JournalReveils.Suite.REFUS
            row {
                IosRow(
                    title = when (l.suite) {
                        JournalReveils.Suite.REVEIL -> "Réveillé"
                        JournalReveils.Suite.RIEN -> "Réveillé, personne n'a parlé"
                        JournalReveils.Suite.REFUS -> "Ignoré"
                    },
                    titleColor = if (refus) colors.secondaryLabel else colors.label,
                    subtitle = heure.format(java.util.Date(l.quand)),
                    trailing = { Text(pourcent(l.confiance), style = IosType.body, color = colors.secondaryLabel) },
                    onClick = if (refus || l.confiance < confiance) null else ({ onChoisir((l.confiance + 0.02f).coerceAtMost(WakeEngine.CONFIANCE_MAX)) })
                )
            }
        }
    }
}

private fun pourcent(x: Float) = "${(x * 100).roundToInt()} %"
