package com.nico.assistant.ui.propositions

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nico.assistant.propositions.Carte
import com.nico.assistant.propositions.Details
import com.nico.assistant.propositions.Geste
import com.nico.assistant.propositions.Phrases
import com.nico.assistant.propositions.Situation
import com.nico.assistant.ui.theme.AppIcon
import com.nico.assistant.ui.theme.Bascule
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosIconTile
import com.nico.assistant.ui.theme.IosMotion
import com.nico.assistant.ui.theme.IosPressableRow
import com.nico.assistant.ui.theme.IosSeparator
import com.nico.assistant.ui.theme.IosSlider
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.RoueHeure
import com.nico.assistant.ui.theme.Symbols
import com.nico.assistant.ui.theme.TalosOrb
import com.nico.assistant.ui.theme.icon
import com.nico.assistant.ui.theme.rememberHaptics
import com.nico.assistant.ui.theme.verreFenetre
import com.nico.assistant.ui.theme.verrePose
import com.nico.assistant.ui.theme.verreTeinte
import kotlin.math.roundToInt

val Situation.icone: ImageVector
    get() = when (this) {
        Situation.AVION -> Symbols.FlightFilled
        Situation.CASQUE -> Symbols.HeadphonesFilled
        Situation.BATTERIE -> Symbols.BoltFilled
        Situation.NUIT -> Symbols.BedtimeFilled
    }

val Situation.couleur: Color
    @Composable get() = when (this) {
        Situation.AVION -> Ios.colors.orange
        Situation.CASQUE -> Ios.colors.pink
        Situation.BATTERIE -> Ios.colors.red
        Situation.NUIT -> Ios.colors.indigo
    }

val Geste.icone: ImageVector
    get() = when (this) {
        Geste.SILENCIEUX -> Symbols.NotificationsFilled
        Geste.ECONOMISEUR -> Symbols.BatteryChargingFullFilled
        else -> type.glyph.icon
    }

val Geste.couleur: Color
    @Composable get() = when (this) {
        Geste.SILENCIEUX -> Ios.colors.red
        Geste.NE_PAS_DERANGER -> Ios.colors.indigo
        Geste.LUMINOSITE -> Ios.colors.yellow
        Geste.ECONOMISEUR -> Ios.colors.green
        Geste.BLUETOOTH, Geste.WIFI -> Ios.colors.blue
        Geste.VOLUME, Geste.MUSIQUE -> Ios.colors.pink
        Geste.REVEIL, Geste.MODE_AVION -> Ios.colors.orange
    }

/**
 * La carte de Talos quand il propose : une question et deux boutons, en haut de l'écran. On la
 * touche pour l'agrandir et choisir quoi faire, régler l'heure du réveil, ses jours…
 *
 * Ne dépend de rien d'autre que de ses paramètres : elle s'affiche pareil par-dessus une appli
 * ou dans une capture.
 */
@Composable
fun CarteProposition(
    carte: Carte,
    agrandie: Boolean,
    ecoute: Boolean,
    enCours: Boolean,
    onAgrandir: () -> Unit,
    onRepondre: (oui: Boolean, gestes: Set<Geste>?, details: Details?) -> Unit,
    modifier: Modifier = Modifier,
    onChoisirAppli: (String) -> Unit = {}
) {
    val colors = Ios.colors
    val forme = RoundedCornerShape(28.dp)
    val agrandissable = carte is Carte.Demande && !agrandie && !enCours
    Box(
        modifier
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .shadow(20.dp, forme)
            .verreFenetre(forme, floute = false, couleur = if (colors.isDark) Color(0xFF241A33) else Color.White)
            .clickable(enabled = agrandissable, interactionSource = null, indication = null, onClickLabel = "Agrandir", onClick = onAgrandir)
            .semantics { liveRegion = LiveRegionMode.Polite }
    ) {
        AnimatedContent(
            targetState = carte,
            contentKey = { it::class },
            transitionSpec = {
                (fadeIn(tween(180, delayMillis = 60)) togetherWith fadeOut(tween(110)))
                    .using(SizeTransform(clip = false) { _, _ -> IosMotion.standard() })
            },
            label = "proposition"
        ) { c ->
            when (c) {
                is Carte.Demande -> Demande(c, agrandie, ecoute, enCours, agrandissable, onRepondre)
                is Carte.Retour -> Question(c, c.situation.fin, Phrases.retour(c.gestes), ecoute, enCours) { onRepondre(it, null, null) }
                is Carte.ToutSeul -> Question(c, "Ça fait trois fois", "Je le fais tout seul la prochaine fois ?", ecoute, enCours) { onRepondre(it, null, null) }
                is Carte.ChoixAppli -> ChoixAppli(c, enCours, onChoisirAppli)
                is Carte.Fait -> Resultat(c) { onRepondre(true, null, null) }
            }
        }
    }
}

@Composable
private fun Entete(situation: Situation, surtitre: String, question: String, ecoute: Boolean, fleche: Boolean = false) {
    val colors = Ios.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        // Même place, même taille : l'orbe remplace l'icône pendant qu'il écoute.
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            if (ecoute) TalosOrb(size = 42.dp, active = true) else IosIconTile(situation.icone, situation.couleur, size = 42.dp)
        }
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(if (ecoute) "Je t'écoute, oui ou non ?" else surtitre, style = IosType.footnote, color = if (ecoute) colors.accent else colors.secondaryLabel)
            Text(question, style = IosType.headline, color = colors.label)
        }
        if (fleche) {
            Spacer(Modifier.width(8.dp))
            Icon(Symbols.ExpandMore, "Agrandir", tint = colors.tertiaryLabel, modifier = Modifier.size(24.dp))
        }
    }
}

@Composable
private fun Question(carte: Carte, surtitre: String, question: String, ecoute: Boolean, enCours: Boolean, onRepondre: (Boolean) -> Unit) {
    Column(Modifier.padding(16.dp)) {
        Entete(carte.situation, surtitre, question, ecoute)
        Spacer(Modifier.height(14.dp))
        Boutons("Non", "Oui", enCours, true, { onRepondre(false) }, { onRepondre(true) })
    }
}

@Composable
private fun Demande(
    carte: Carte.Demande,
    agrandie: Boolean,
    ecoute: Boolean,
    enCours: Boolean,
    fleche: Boolean,
    onRepondre: (Boolean, Set<Geste>?, Details?) -> Unit
) {
    var coches by remember(carte) { mutableStateOf(carte.coches) }
    var details by remember(carte) { mutableStateOf(carte.details) }
    val choisis = carte.gestes.filter { it in coches }
    Column(Modifier.animateContentSize(IosMotion.standard()).padding(16.dp)) {
        Entete(
            carte.situation, if (enCours) "Un instant, je m'en occupe…" else carte.situation.debut,
            if (choisis.isEmpty()) "Je ne fais rien, alors ?" else Phrases.question(choisis, details),
            ecoute, fleche
        )
        if (agrandie) {
            Spacer(Modifier.height(14.dp))
            Column(
                Modifier
                    .heightIn(max = 460.dp)
                    .verrePose(RoundedCornerShape(20.dp), Ios.colors.fill.copy(alpha = if (Ios.colors.isDark) 0.08f else 0.07f))
                    .verticalScroll(rememberScrollState())
            ) {
                carte.gestes.forEachIndexed { i, geste ->
                    if (i > 0) IosSeparator(60.dp)
                    LigneGeste(geste, geste in coches, details, onCocher = { coches = if (it) coches + geste else coches - geste }) { details = it }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Boutons(
            if (agrandie) "Pas maintenant" else "Non", if (agrandie) "C'est parti" else "Oui", enCours, choisis.isNotEmpty(),
            { onRepondre(false, null, null) }, { onRepondre(true, coches, details) }
        )
    }
}

/** Ses applis de musique, en grand : on en touche une et ça part. */
@Composable
private fun ChoixAppli(carte: Carte.ChoixAppli, enCours: Boolean, onChoisir: (String) -> Unit) {
    val colors = Ios.colors
    Column(Modifier.padding(16.dp)) {
        Entete(carte.situation, if (enCours) "Un instant, je m'en occupe…" else "Je m'en souviendrai", "Avec quelle appli ?", ecoute = false)
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth().alpha(if (enCours) 0.45f else 1f), horizontalArrangement = Arrangement.SpaceEvenly) {
            carte.applis.forEach { appli ->
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(enabled = !enCours, role = Role.Button) { onChoisir(appli.packageName) }
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    AppIcon(appli.packageName, size = 52.dp)
                    Spacer(Modifier.height(6.dp))
                    Text(appli.label, style = IosType.footnote, color = colors.label, textAlign = TextAlign.Center, maxLines = 2)
                }
            }
        }
    }
}

/** Un geste à cocher ; coché, il montre ce qui se règle (heure et jours, niveau). */
@Composable
fun LigneGeste(geste: Geste, coche: Boolean, details: Details, onCocher: (Boolean) -> Unit, onDetails: (Details) -> Unit) {
    val colors = Ios.colors
    val haptics = rememberHaptics()
    Column {
        IosPressableRow(onClick = null, bascule = Bascule(coche, Role.Checkbox) { haptics.tick(); onCocher(it) }) {
            IosIconTile(geste.icone, geste.couleur, dimmed = !coche)
            Spacer(Modifier.width(14.dp))
            Text(geste.titre, style = IosType.body, color = colors.label, modifier = Modifier.weight(1f))
            when (geste) {
                Geste.LUMINOSITE -> "${details.luminosite} %"
                Geste.VOLUME -> "${details.volume} %"
                Geste.REVEIL -> Phrases.heure(details.heure, details.minute)
                else -> null
            }?.let { Text(it, style = IosType.body, color = colors.secondaryLabel) }
            Spacer(Modifier.width(12.dp))
            Rond(coche)
        }
        AnimatedVisibility(coche && geste.reglable, enter = expandVertically(IosMotion.standard()) + fadeIn(), exit = shrinkVertically(IosMotion.standard()) + fadeOut()) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
                when (geste) {
                    Geste.LUMINOSITE -> IosSlider(details.luminosite.toFloat(), { onDetails(details.copy(luminosite = it.roundToInt())) }, range = 1f..60f)
                    Geste.VOLUME -> IosSlider(details.volume.toFloat(), { onDetails(details.copy(volume = it.roundToInt())) }, range = 5f..100f)
                    Geste.REVEIL -> {
                        RoueHeure(details.heure, details.minute, { h, m -> onDetails(details.copy(heure = h, minute = m)) })
                        Spacer(Modifier.height(12.dp))
                        Jours(details.jours) { onDetails(details.copy(jours = it)) }
                    }
                    else -> Unit
                }
            }
        }
    }
}

private val Geste.reglable get() = this == Geste.LUMINOSITE || this == Geste.VOLUME || this == Geste.REVEIL

@Composable
private fun Rond(coche: Boolean) {
    val colors = Ios.colors
    if (coche) Icon(Symbols.CheckCircleFilled, "Coché", tint = colors.accent, modifier = Modifier.size(24.dp))
    else Box(Modifier.size(24.dp).padding(2.dp).background(colors.tertiaryLabel, CircleShape).padding(1.5.dp).background(if (colors.isDark) Color(0xFF2D2340) else Color.White, CircleShape))
}

private val NOMS_DES_JOURS = listOf("lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi", "dimanche")

@Composable
internal fun Jours(jours: Set<Int>, legende: String = Phrases.jours(jours), onChange: (Set<Int>) -> Unit) {
    val colors = Ios.colors
    val haptics = rememberHaptics()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf("L", "M", "M", "J", "V", "S", "D").forEachIndexed { i, lettre ->
            val jour = i + 1
            val choisi = jour in jours
            Box(
                Modifier
                    .size(38.dp)
                    .verreTeinte(CircleShape, if (choisi) colors.accent else colors.fill)
                    .toggleable(value = choisi, role = Role.Checkbox) {
                        haptics.tick()
                        onChange(if (it) jours + jour else jours - jour)
                    }
                    // Une lettre seule ne dit rien à la lecture d'écran.
                    .semantics { contentDescription = NOMS_DES_JOURS[i] },
                contentAlignment = Alignment.Center
            ) {
                Text(lettre, style = IosType.subheadline, color = if (choisi) Color.White else colors.label, modifier = Modifier.clearAndSetSemantics {})
            }
        }
    }
    Text(
        legende,
        style = IosType.footnote, color = colors.secondaryLabel, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
    )
}

@Composable
private fun Resultat(carte: Carte.Fait, onAnnuler: () -> Unit) {
    val colors = Ios.colors
    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        IosIconTile(carte.situation.icone, carte.situation.couleur, size = 42.dp)
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(carte.titre, style = IosType.headline, color = colors.label)
            if (carte.texte.isNotBlank()) Text(carte.texte, style = IosType.subheadline, color = colors.secondaryLabel)
        }
        if (carte.annulable) {
            Spacer(Modifier.width(10.dp))
            Bouton("Annuler", colors.fill, colors.label, true, Modifier, onAnnuler)
        }
    }
}

@Composable
private fun Boutons(non: String, oui: String, enCours: Boolean, possible: Boolean, onNon: () -> Unit, onOui: () -> Unit) {
    val colors = Ios.colors
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Bouton(non, colors.fill, colors.label, !enCours, Modifier.weight(1f), onNon)
        Bouton(oui, colors.accent, Color.White, !enCours && possible, Modifier.weight(1f), onOui)
    }
}

@Composable
private fun Bouton(texte: String, fond: Color, encre: Color, actif: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val haptics = rememberHaptics()
    Box(
        modifier
            .heightIn(min = 44.dp)
            .alpha(if (actif) 1f else 0.45f)
            .verreTeinte(RoundedCornerShape(22.dp), fond)
            .clickable(enabled = actif, role = Role.Button) { haptics.confirm(); onClick() }
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(texte, style = IosType.headline, color = encre, maxLines = 1)
    }
}
