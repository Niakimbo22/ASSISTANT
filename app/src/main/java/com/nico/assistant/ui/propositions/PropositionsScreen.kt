package com.nico.assistant.ui.propositions

import android.app.NotificationManager
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nico.assistant.propositions.Annonce
import com.nico.assistant.propositions.Guetteur
import com.nico.assistant.propositions.Phrases
import com.nico.assistant.propositions.Propositions
import com.nico.assistant.propositions.ReglagesPropositions
import com.nico.assistant.propositions.Situation
import com.nico.assistant.shizuku.ShizukuManager
import com.nico.assistant.ui.settings.Permission
import com.nico.assistant.ui.settings.rememberResumeCount
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosAccessory
import com.nico.assistant.ui.theme.IosBackButton
import com.nico.assistant.ui.theme.IosIconTile
import com.nico.assistant.ui.theme.IosMotion
import com.nico.assistant.ui.theme.IosRow
import com.nico.assistant.ui.theme.IosScreen
import com.nico.assistant.ui.theme.IosSection
import com.nico.assistant.ui.theme.IosSectionGap
import com.nico.assistant.ui.theme.IosSegmented
import com.nico.assistant.ui.theme.IosSheet
import com.nico.assistant.ui.theme.IosSlider
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.RoueHeure
import com.nico.assistant.ui.theme.Symbols
import kotlin.math.roundToInt

/** Réglages › Propositions : ce que Talos propose de lui-même, quand, et comment il le dit. */
@Composable
fun PropositionsScreen(onBack: () -> Unit, onOuvrirEcoute: () -> Unit, onRequestPermission: (Permission) -> Unit) {
    var ouverte by remember { mutableStateOf<Situation?>(null) }
    var version by remember { mutableIntStateOf(0) }
    IosScreen(title = "Propositions", largeTitle = false, leading = { IosBackButton("Réglages", onBack) }) {
        item(key = "manques") { Manques(onOuvrirEcoute, onRequestPermission) }
        item(key = "choix") { SectionPropositions(version = version, onOuvrir = { ouverte = it }) }
    }
    ouverte?.let { FeuilleSituation(it, onFermer = { ouverte = null; version++ }) }
}

/**
 * L'essentiel, partagé avec l'accueil : tout couper, la façon de parler, et chaque situation.
 * @param onOuvrir `null` dans l'accueil : on n'y règle pas le détail
 */
@Composable
fun SectionPropositions(version: Int = 0, onOuvrir: ((Situation) -> Unit)? = null) {
    val context = LocalContext.current
    val colors = Ios.colors
    val reglages = remember { ReglagesPropositions(context) }
    var actives by remember { mutableStateOf(reglages.actives) }
    var annonce by remember { mutableStateOf(reglages.annonce) }
    val situations = remember { Situation.entries.associateWith { mutableStateOf(reglages.active(it)) } }

    IosSection(separatorInset = 60.dp) {
        row {
            IosRow(
                title = "Proposer tout seul",
                icon = { IosIconTile(Symbols.AutoAwesomeFilled, colors.purple) },
                accessory = IosAccessory.Switch(actives) { actives = it; reglages.actives = it }
            )
        }
        if (actives) {
            row {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    IosSegmented(
                        options = Annonce.entries.map { it to it.titre },
                        selected = annonce,
                        onSelect = { annonce = it; reglages.annonce = it }
                    )
                    Text(annonce.detail, style = IosType.footnote, color = colors.secondaryLabel, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
    AnimatedVisibility(actives, enter = expandVertically(IosMotion.standard()) + fadeIn(), exit = shrinkVertically(IosMotion.standard()) + fadeOut()) {
        Column {
            IosSectionGap(24.dp)
            IosSection(
                header = "Quand",
                footer = if (onOuvrir != null) "Touche une ligne pour choisir ce que je propose, ou pour essayer." else "Le détail se choisit dans Réglages, Propositions.",
                separatorInset = 60.dp
            ) {
                Situation.entries.forEach { s ->
                    row {
                        var active by situations.getValue(s)
                        val resume = remember(version) { resume(reglages, s) }
                        IosRow(
                            title = s.titre,
                            subtitle = if (onOuvrir != null) resume else s.quand,
                            icon = { IosIconTile(s.icone, s.couleur, dimmed = !active) },
                            accessory = IosAccessory.Switch(active) { active = it; reglages.activer(s, it) },
                            onClick = onOuvrir?.let { { it(s) } }
                        )
                    }
                }
            }
        }
    }
}

private fun resume(reglages: ReglagesPropositions, s: Situation): String {
    val gestes = reglages.gestes(s).sorted()
    if (gestes.isEmpty()) return "Rien à proposer"
    val liste = gestes.joinToString(" · ") { it.titre }
    return if (reglages.toutSeul(reglages.cle(s))) "Tout seul : $liste" else liste
}

/** Ce qui empêche les propositions d'arriver, avec le bouton pour y remédier. Vide si tout va bien. */
@Composable
private fun Manques(onOuvrirEcoute: () -> Unit, onRequestPermission: (Permission) -> Unit) {
    val context = LocalContext.current
    val colors = Ios.colors
    val resume = rememberResumeCount()
    val enVie by Guetteur.enVie.collectAsState()
    val shizuku by ShizukuManager.shared().state.collectAsState()
    val carte = remember(resume) { Permission.OVERLAY.isGranted(context) }
    val silence = remember(resume, shizuku) {
        shizuku.isReady || context.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted
    }
    if (enVie && carte && silence) return
    IosSection(separatorInset = 60.dp) {
        if (!enVie) row {
            IosRow(
                title = "Je ne remarque rien pour l'instant",
                subtitle = "Active l'écoute permanente, ou l'accessibilité de Talos",
                icon = { IosIconTile(Symbols.WarningFilled, colors.orange) },
                accessory = IosAccessory.Chevron, onClick = onOuvrirEcoute
            )
        }
        if (!carte) row {
            IosRow(
                title = "M'afficher par-dessus les applis",
                subtitle = "Sinon, je propose par notification",
                icon = { IosIconTile(Symbols.OpenInNew, colors.orange) },
                accessory = IosAccessory.Chevron, onClick = { onRequestPermission(Permission.OVERLAY) }
            )
        }
        if (!silence) row {
            IosRow(
                title = "Couper le son à ta place",
                subtitle = "Autorise l'accès à Ne pas déranger",
                icon = { IosIconTile(Symbols.DoNotDisturbOnFilled, colors.orange) },
                accessory = IosAccessory.Chevron,
                onClick = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
            )
        }
    }
    IosSectionGap(24.dp)
}

/** Le détail d'une situation. Tout s'enregistre au fur et à mesure. */
@Composable
private fun FeuilleSituation(s: Situation, onFermer: () -> Unit) {
    val context = LocalContext.current
    val reglages = remember { ReglagesPropositions(context) }
    IosSheet(title = s.titre, onDismiss = onFermer, cancelLabel = null, confirmLabel = "OK", onConfirm = onFermer) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            ContenuSituation(s, reglages) {
                onFermer()
                Propositions.essayer(context, s)
            }
        }
    }
}

@Composable
fun ContenuSituation(s: Situation, reglages: ReglagesPropositions, onEssayer: () -> Unit) {
    val colors = Ios.colors
    var gestes by remember { mutableStateOf(reglages.gestes(s)) }
    var details by remember { mutableStateOf(reglages.details(s)) }
    var seul by remember { mutableStateOf(reglages.toutSeul(reglages.cle(s))) }
    var retourSeul by remember { mutableStateOf(reglages.toutSeul(reglages.cle(s, retour = true))) }

    if (s == Situation.BATTERIE) {
        var seuil by remember { mutableStateOf(reglages.seuilBatterie) }
        IosSection {
            row {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                        Text("Sous", style = IosType.body, color = colors.label, modifier = Modifier.weight(1f))
                        Text("$seuil %", style = IosType.body, color = colors.secondaryLabel)
                    }
                    IosSlider(seuil.toFloat(), { seuil = it.roundToInt() }, range = 5f..50f, onValueChangeFinished = { reglages.seuilBatterie = seuil })
                }
            }
        }
        IosSectionGap(24.dp)
    }
    if (s == Situation.NUIT) {
        IosSection {
            row { LigneHeure("À partir de", reglages.debutSoir) { reglages.debutSoir = it } }
            row { LigneHeure("Jusqu'à", reglages.finSoir) { reglages.finSoir = it } }
        }
        IosSectionGap(24.dp)
    }

    IosSection(header = "Je propose", footer = if (gestes.isEmpty()) "Rien de coché : je ne dirai rien." else null, separatorInset = 60.dp) {
        s.possibles.sorted().forEach { geste ->
            row {
                LigneGeste(
                    geste, geste in gestes, details,
                    onCocher = {
                        gestes = if (it) gestes + geste else gestes - geste
                        reglages.choisir(s, gestes)
                        seul = false
                    },
                    onDetails = { details = it; reglages.regler(s, it) }
                )
            }
        }
    }
    IosSectionGap(24.dp)

    IosSection(footer = "Après trois « oui » d'affilée, je te proposerai de le faire tout seul.") {
        row {
            IosRow(
                title = "Le faire sans demander",
                accessory = IosAccessory.Switch(seul) { seul = it; reglages.faireToutSeul(reglages.cle(s), it) }
            )
        }
        if (s != Situation.CASQUE) row {
            IosRow(
                title = "Tout remettre sans demander",
                accessory = IosAccessory.Switch(retourSeul) { retourSeul = it; reglages.faireToutSeul(reglages.cle(s, retour = true), it) }
            )
        }
    }
    IosSectionGap(24.dp)

    IosSection {
        row {
            IosRow(
                title = "Essayer maintenant", titleColor = colors.accent,
                icon = { IosIconTile(Symbols.PlayArrowFilled, colors.accent) },
                enabled = gestes.isNotEmpty(), onClick = onEssayer
            )
        }
    }
    IosSectionGap(16.dp)
}

@Composable
private fun LigneHeure(titre: String, minutes: Int, onChange: (Int) -> Unit) {
    var valeur by remember { mutableIntStateOf(minutes) }
    var ouverte by remember { mutableStateOf(false) }
    Column {
        IosRow(title = titre, value = Phrases.heure(valeur / 60, valeur % 60), onClick = { ouverte = !ouverte })
        AnimatedVisibility(ouverte, enter = expandVertically(IosMotion.standard()) + fadeIn(), exit = shrinkVertically(IosMotion.standard()) + fadeOut()) {
            RoueHeure(valeur / 60, valeur % 60, { h, m -> valeur = h * 60 + m; onChange(valeur) }, Modifier.padding(bottom = 12.dp))
        }
    }
}
