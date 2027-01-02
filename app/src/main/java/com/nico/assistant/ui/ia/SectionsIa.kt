package com.nico.assistant.ui.ia

import kotlin.math.roundToInt
import com.nico.assistant.core.voix.QuiParle
import com.nico.assistant.core.interruption.JournalCoupures
import com.nico.assistant.core.interruption.ConfianceCoupure
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.nico.assistant.core.apprentissage.Reperes
import com.nico.assistant.core.apprentissage.Sorte
import com.nico.assistant.core.ecoute.Ecoutes
import com.nico.assistant.core.ecoute.ModeleOreille
import com.nico.assistant.core.ecoute.OreilleGoogle
import com.nico.assistant.core.ecoute.OreilleTelephone
import com.nico.assistant.core.noms.MesMots
import com.nico.assistant.core.pipeline.Chrono
import com.nico.assistant.core.stt.Reactivite
import com.nico.assistant.core.voix.PartageMicro
import com.nico.assistant.core.noms.Reentendus
import com.nico.assistant.ia.ChoixCerveau
import com.nico.assistant.ia.ChoixEcoute
import com.nico.assistant.ia.ChoixReecoute
import com.nico.assistant.ia.ErreurCerveau
import com.nico.assistant.ia.Longueur
import com.nico.assistant.ia.MemoireTalos
import com.nico.assistant.ia.ModeGemini
import com.nico.assistant.ia.ModeInterruption
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.ia.Ton
import com.nico.assistant.ia.gemini.CerveauGemini
import com.nico.assistant.ia.local.ModeleLocal
import com.nico.assistant.modeles.Paquet
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.tts.Prononciation
import com.nico.assistant.tts.TtsManager
import com.nico.assistant.tts.naturelle.ModeleVoix
import com.nico.assistant.tts.naturelle.VoixNaturelle
import com.nico.assistant.tts.naturelle.VoixSupertonic
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosAccessory
import com.nico.assistant.ui.theme.IosBarButton
import com.nico.assistant.ui.theme.IosIconTile
import com.nico.assistant.ui.theme.IosRow
import com.nico.assistant.ui.theme.IosSection
import com.nico.assistant.ui.theme.IosSectionGap
import com.nico.assistant.ui.theme.IosSegmented
import com.nico.assistant.ui.theme.IosSlider
import com.nico.assistant.ui.theme.IosTextFieldRow
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.Symbols
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

/*
 * Les réglages de l'IA, en sections réutilisables : l'accueil les montre une par une,
 * l'écran Réglages › Intelligence les montre toutes. Chaque section lit et écrit
 * directement [ReglagesIa] : pas d'état à synchroniser entre les deux écrans.
 */

const val URL_CLE_GEMINI = "https://aistudio.google.com/apikey"

@Composable
fun SectionCerveau(reglages: ReglagesIa, avecDesactivee: Boolean, onChange: (ChoixCerveau) -> Unit = {}) {
    val colors = Ios.colors
    var choix by remember { mutableStateOf(reglages.cerveau) }
    IosSection(header = "Intelligence", separatorInset = 60.dp) {
        ChoixCerveau.entries.filter { avecDesactivee || it != ChoixCerveau.AUCUN }.forEach { option ->
            row {
                IosRow(
                    title = if (option == ChoixCerveau.LES_DEUX) "${option.titre} (conseillé)" else option.titre,
                    subtitle = option.detail,
                    icon = {
                        when (option) {
                            ChoixCerveau.LES_DEUX -> IosIconTile(Symbols.AutoAwesomeFilled, colors.purple)
                            ChoixCerveau.GEMINI -> IosIconTile(Symbols.TravelExplore, colors.blue)
                            ChoixCerveau.LOCAL -> IosIconTile(Symbols.LockFilled, colors.green)
                            ChoixCerveau.AUCUN -> IosIconTile(Symbols.CancelFilled, colors.gray)
                        }
                    },
                    accessory = if (option == choix) IosAccessory.Check else IosAccessory.None,
                    onClick = {
                        choix = option
                        reglages.cerveau = option
                        onChange(option)
                    }
                )
            }
        }
    }
}

private sealed interface EtatCle {
    data object Inconnu : EtatCle
    data object Verification : EtatCle
    data class Ok(val modele: String) : EtatCle
    data class Refusee(val message: String) : EtatCle
}

/** Clé Gemini : où la trouver, la coller, la vérifier, et le modèle (rapide ou malin). */
@Composable
fun SectionGemini(reglages: ReglagesIa, onValide: (Boolean) -> Unit = {}) {
    val context = LocalContext.current
    val colors = Ios.colors
    val scope = rememberCoroutineScope()
    var cle by remember { mutableStateOf(reglages.cleGemini) }
    var mode by remember { mutableStateOf(reglages.modeGemini) }
    var etat by remember {
        mutableStateOf<EtatCle>(if (reglages.modeleGemini.isNotBlank()) EtatCle.Ok(reglages.modeleGemini) else EtatCle.Inconnu)
    }

    // Gardée dès la saisie : quitter l'écran ne la perd plus. Champ vidé : clé effacée.
    fun garder(saisie: String) {
        cle = saisie.trim()
        if (cle == reglages.cleGemini) return
        reglages.cleGemini = cle
        etat = EtatCle.Inconnu
        onValide(false)
    }

    fun verifier() {
        val saisie = cle.trim()
        if (saisie.isBlank()) return
        reglages.cleGemini = saisie
        etat = EtatCle.Verification
        scope.launch {
            val resultat = try {
                val modele = CerveauGemini.essayer(saisie, mode)
                // Une clé changée entre-temps ne prend pas le modèle de l'ancienne.
                if (reglages.cleGemini != saisie) return@launch
                reglages.modeleGemini = modele
                EtatCle.Ok(modele)
            } catch (e: ErreurCerveau) {
                // Quota ou surcharge : la clé est bonne, c'est Google qui ne suit pas.
                val bonne = e.type == ErreurCerveau.Type.QUOTA || (e.type == ErreurCerveau.Type.RESEAU && e.cause !is java.io.IOException)
                EtatCle.Refusee(if (bonne) "Clé valide, mais : ${e.message}" else e.message ?: "Clé refusée")
            }
            if (reglages.cleGemini != saisie) return@launch
            etat = resultat
            onValide(etat is EtatCle.Ok)
        }
    }

    IosSection(
        header = "Gemini",
        footer = "Gratuit avec un compte Google (18 ans et plus). En gratuit, Google peut se servir de tes échanges pour améliorer ses services : ne dis rien de secret à Talos quand il passe par Gemini.",
        separatorInset = 60.dp
    ) {
        row {
            IosRow(
                title = "Obtenir une clé gratuite",
                subtitle = "Crée-la sur Google AI Studio, puis copie-la",
                icon = { IosIconTile(Symbols.KeyFilled, colors.orange) },
                accessory = IosAccessory.Chevron,
                onClick = { ouvrir(context, URL_CLE_GEMINI) }
            )
        }
        row {
            IosTextFieldRow(
                value = cle,
                onValueChange = ::garder,
                placeholder = "Colle ta clé ici (AIza…)",
                keyboardType = KeyboardType.Password,
                trailing = {
                    IosBarButton(
                        text = if (cle.isBlank()) "Coller" else "Vérifier",
                        bold = cle.isNotBlank(),
                        onClick = {
                            if (cle.isBlank()) {
                                presseCitron(context)?.let {
                                    garder(it)
                                    verifier()
                                }
                            } else {
                                verifier()
                            }
                        }
                    )
                }
            )
        }
        row {
            val (titre, couleur) = when (val e = etat) {
                EtatCle.Inconnu -> (if (cle.isBlank()) "Pas encore de clé" else "Clé à vérifier") to colors.secondaryLabel
                EtatCle.Verification -> "Vérification…" to colors.secondaryLabel
                is EtatCle.Ok -> "Gemini répond · ${e.modele}" to colors.green
                is EtatCle.Refusee -> e.message to colors.red
            }
            IosRow(
                title = titre,
                titleColor = couleur,
                icon = {
                    IosIconTile(
                        if (etat is EtatCle.Ok) Symbols.Check else if (etat is EtatCle.Refusee) Symbols.WarningFilled else Symbols.Info,
                        if (etat is EtatCle.Ok) colors.green else if (etat is EtatCle.Refusee) colors.red else colors.gray
                    )
                }
            )
        }
        row {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                IosSegmented(
                    options = ModeGemini.entries.map { it to it.titre },
                    selected = mode,
                    onSelect = {
                        mode = it
                        reglages.modeGemini = it
                        if (cle.isNotBlank()) verifier()
                    }
                )
                Text("À voix haute : ${mode.detail.replaceFirstChar { it.lowercase() }}", style = IosType.footnote, color = colors.secondaryLabel, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

/** Le cerveau local : téléchargement, progression, suppression. */
@Composable
fun SectionModeleLocal() {
    val context = LocalContext.current
    val colors = Ios.colors
    val etat by ModeleLocal.etat.collectAsState()
    var wifiSeulement by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { ModeleLocal.rafraichir(context) }

    IosSection(
        header = "IA du téléphone",
        footer = "Gemma 4 de Google, ${ModeleLocal.TAILLE_ANNONCEE} téléchargés une seule fois. Ensuite tout se passe sur le téléphone, même en mode avion. Tu peux continuer pendant le téléchargement.",
        separatorInset = 60.dp
    ) {
        row {
            when (val e = etat) {
                ModeleLocal.Etat.Absent -> IosRow(
                    title = "Télécharger l'IA du téléphone",
                    subtitle = ModeleLocal.TAILLE_ANNONCEE,
                    icon = { IosIconTile(Symbols.Download, colors.green) },
                    accessory = IosAccessory.Chevron,
                    onClick = { ModeleLocal.telecharger(context, wifiSeulement) }
                )
                is ModeleLocal.Etat.EnCours -> Column {
                    IosRow(
                        title = if (e.enPause) "En pause (réseau ?)" else "Téléchargement…",
                        subtitle = if (e.total > 0) "${go(e.octets)} sur ${go(e.total)}" else "Démarrage",
                        icon = { IosIconTile(Symbols.Download, colors.green) },
                        trailing = { IosBarButton(text = "Annuler", onClick = { ModeleLocal.annuler(context) }, color = colors.red) }
                    )
                    Barre(e.progression, Modifier.padding(start = 60.dp, end = 16.dp, bottom = 12.dp))
                }
                is ModeleLocal.Etat.Pret -> IosRow(
                    title = "Prête",
                    subtitle = "${go(e.taille)} sur le téléphone",
                    icon = { IosIconTile(Symbols.Check, colors.green) },
                    trailing = { IosBarButton(text = "Supprimer", onClick = { ModeleLocal.supprimer(context) }, color = colors.red) }
                )
                is ModeleLocal.Etat.Erreur -> IosRow(
                    title = e.message,
                    titleColor = colors.red,
                    icon = { IosIconTile(Symbols.WarningFilled, colors.red) },
                    trailing = { IosBarButton(text = "Réessayer", onClick = { ModeleLocal.telecharger(context, wifiSeulement) }) }
                )
            }
        }
        if (etat is ModeleLocal.Etat.Absent || etat is ModeleLocal.Etat.Erreur) {
            row {
                IosRow(
                    title = "Wi-Fi seulement",
                    icon = { IosIconTile(Symbols.Wifi, colors.blue) },
                    accessory = IosAccessory.Switch(wifiSeulement) { wifiSeulement = it }
                )
            }
        }
    }
}

/** Ce que Talos a le droit de faire. */
@Composable
fun SectionCapacites(reglages: ReglagesIa) {
    val colors = Ios.colors
    var piloter by remember { mutableStateOf(reglages.piloter) }
    var conversation by remember { mutableStateOf(reglages.conversation) }
    var memoire by remember { mutableStateOf(reglages.memoire) }
    IosSection(header = "Ce que Talos sait faire", separatorInset = 60.dp) {
        row {
            IosRow(
                title = "Piloter le téléphone",
                subtitle = "Applis, musique, appels, SMS, réglages, écran",
                icon = { IosIconTile(Symbols.TouchAppFilled, colors.indigo) },
                accessory = IosAccessory.Switch(piloter) { piloter = it; reglages.piloter = it }
            )
        }
        row {
            IosRow(
                title = "Conversation suivie",
                subtitle = "Le micro se rouvre quand la discussion continue",
                icon = { IosIconTile(Symbols.ForumFilled, colors.teal) },
                accessory = IosAccessory.Switch(conversation) { conversation = it; reglages.conversation = it }
            )
        }
        row {
            IosRow(
                title = "Se souvenir de toi",
                subtitle = "Gardé sur ce téléphone, effaçable",
                icon = { IosIconTile(Symbols.BoltFilled, colors.yellow) },
                accessory = IosAccessory.Switch(memoire) { memoire = it; reglages.memoire = it }
            )
        }
    }
}

/** Voix ou Texte : comment Talos répond quand on lui parle. Le même choix que sur la carte. */
@Composable
fun SectionModes() {
    val context = LocalContext.current
    val colors = Ios.colors
    val prefs = remember { Prefs(context) }
    val reglages = remember { ReglagesIa(context) }
    val voix by remember { prefs.suivre { speakReplies } }.collectAsState(prefs.speakReplies)
    val texte by remember { prefs.suivre { texteVisible } }.collectAsState(prefs.texteVisible)
    var reflechir by remember { mutableStateOf(reglages.reflechirALEcrit) }
    IosSection(header = "Quand tu lui parles", footer = "Se change aussi sur la carte, quand il t'écoute. Si tu lui écris, il répond toujours par écrit.") {
        row {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                IosSegmented(options = listOf(true to "Voix", false to "Texte"), selected = voix, onSelect = { prefs.speakReplies = it })
                Text(
                    if (voix) "Il répond à voix haute, le plus vite possible." else "Il se tait, prend son temps et écrit sa réponse.",
                    style = IosType.footnote, color = colors.secondaryLabel, modifier = Modifier.padding(top = 8.dp)
                )
            }
        }
        if (voix) row {
            IosRow(title = "Afficher aussi le texte", accessory = IosAccessory.Switch(texte) { prefs.texteVisible = it })
        }
        if (reglages.geminiPossible) row {
            IosRow(
                title = "Réfléchir plus à l'écrit",
                subtitle = "Gemini répond mieux, en quelques secondes de plus",
                accessory = IosAccessory.Switch(reflechir) { reflechir = it; reglages.reflechirALEcrit = it }
            )
        }
    }
}

/** Le rythme de la conversation : quand il répond, et comment on le coupe. */
@Composable
fun SectionRythme(reglages: ReglagesIa) {
    val context = LocalContext.current
    val colors = Ios.colors
    var reactivite by remember { mutableStateOf(Reactivite.de(reglages.reactivite)) }
    var interruption by remember { mutableStateOf(reglages.interruption) }
    val temps by Chrono.dernier.collectAsState()
    IosSection(
        header = "Rythme",
        footer = temps?.let {
            "Dernière réponse en ${secondes(it.total)} : écoute (${it.oreille}) ${secondes(it.ecoute)}, ${it.nomCerveau} ${secondes(it.cerveau)}, voix ${secondes(it.voix)}."
        } ?: "Après ta prochaine question à Talos, son temps de réponse s'affichera ici."
    ) {
        row {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text("Vitesse de réponse", style = IosType.body, color = colors.label, modifier = Modifier.padding(bottom = 8.dp))
                IosSegmented(
                    options = Reactivite.entries.map { it to it.titre },
                    selected = reactivite,
                    onSelect = { reactivite = it; reglages.reactivite = it.name }
                )
                Text(
                    when (reactivite) {
                        Reactivite.RAPIDE -> "Il répond après 0,7 s de silence."
                        Reactivite.NORMALE -> "Il répond après 1,1 s : tu peux chercher tes mots."
                        Reactivite.PATIENTE -> if (remember { Ecoutes.aLesSiennes(context) }) "Il répond après 1,6 s de silence. Le plus lent." else "Android décide quand tu as fini. Le plus lent."
                    },
                    style = IosType.footnote, color = colors.secondaryLabel, modifier = Modifier.padding(top = 8.dp)
                )
            }
        }
        row {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text("Lui couper la parole", style = IosType.body, color = colors.label, modifier = Modifier.padding(bottom = 8.dp))
                IosSegmented(
                    options = ModeInterruption.entries.map { it to it.titre },
                    selected = interruption,
                    onSelect = { interruption = it; reglages.interruption = it }
                )
                Text(interruption.detail, style = IosType.footnote, color = colors.secondaryLabel, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
    if (interruption == ModeInterruption.VOIX) {
        IosSectionGap()
        SectionCoupure(reglages)
    }
}

/** À quel point il doit être sûr que c'est toi, et ses dernières mesures à la même échelle. */
@Composable
fun SectionCoupure(reglages: ReglagesIa) {
    val colors = Ios.colors
    val context = LocalContext.current
    val connue = remember { QuiParle.existe(context) && Prefs(context).knowMe }
    var taux by remember { mutableStateOf(reglages.confianceCoupure) }
    val journal = remember { JournalCoupures.lire(reglages) }
    fun choisir(v: Float) {
        taux = v.coerceIn(ConfianceCoupure.MIN, ConfianceCoupure.MAX)
        reglages.confianceCoupure = taux
    }
    IosSection(
        header = "Sûr que c'est toi qui le coupes",
        footer = if (connue) "Il compare avec ta voix : les gens autour ne le coupent pas. S'il ne s'arrête pas quand tu parles, baisse un peu."
        else "Apprends-lui ta voix (Réglages, Talos) : pour l'instant, il se fie seulement à qui parle le plus fort."
    ) {
        row {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    Text("Reconnaissance", style = IosType.body, color = colors.label, modifier = Modifier.weight(1f))
                    Text("${(taux * 100).roundToInt()} %", style = IosType.body, color = colors.accent)
                }
                IosSlider(value = taux, onValueChange = { taux = it }, range = ConfianceCoupure.MIN..ConfianceCoupure.MAX, onValueChangeFinished = { choisir(taux) })
                Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    Text("Facile à couper", style = IosType.footnote, color = colors.secondaryLabel, modifier = Modifier.weight(1f))
                    Text("Seulement moi", style = IosType.footnote, color = colors.secondaryLabel)
                }
            }
        }
        val heure = SimpleDateFormat("EEE HH:mm", Locale.FRANCE)
        journal.forEach { l ->
            row {
                IosRow(
                    title = if (l.coupe) "Coupé" else "Pas toi, il a continué",
                    titleColor = if (l.coupe) colors.label else colors.secondaryLabel,
                    subtitle = heure.format(Date(l.quand)) + if (l.coupe) " · touche si ce n'était pas toi" else " · touche si c'était toi",
                    trailing = { Text("${(l.confiance * 100).roundToInt()} %", style = IosType.body, color = colors.secondaryLabel) },
                    onClick = { choisir(if (l.coupe) maxOf(taux, l.confiance + 0.02f) else minOf(taux, l.confiance - 0.02f)) }
                )
            }
        }
    }
}

private fun secondes(ms: Long): String = String.format(Locale.FRANCE, "%.1f s", ms / 1000.0)

/** Comment Talos t'appelle. */
@Composable
fun SectionToi(reglages: ReglagesIa) {
    var prenom by remember { mutableStateOf(reglages.prenom) }
    var appellation by remember { mutableStateOf(reglages.appellation.takeIf { it != reglages.prenom }.orEmpty()) }
    IosSection(header = "Toi", footer = "Laisse « M'appeler » vide pour qu'il utilise ton prénom. « Monsieur » le fait passer au vouvoiement.") {
        row {
            IosTextFieldRow(
                value = prenom,
                onValueChange = { prenom = it; reglages.prenom = it },
                placeholder = "Ton prénom",
                label = "Prénom"
            )
        }
        row {
            IosTextFieldRow(
                value = appellation,
                onValueChange = { appellation = it; reglages.appellation = it },
                placeholder = prenom.ifBlank { "Monsieur, Chef, un surnom…" },
                label = "M'appeler"
            )
        }
    }
    val nom = appellation.trim().ifBlank { prenom.trim() }
    if (nom.length > 1) {
        IosSectionGap()
        SectionPrononciation(reglages, nom)
    }
}

/** Reconnaître l'utilisateur à sa voix : où on en est, et le bouton pour l'apprendre. */
@Composable
fun SectionMaVoix(apprise: Boolean, onApprendre: () -> Unit) {
    val context = LocalContext.current
    val colors = Ios.colors
    val partage = remember(apprise) { PartageMicro.de(Prefs(context).partageMicro) }
    IosSection(
        header = "Ta voix",
        footer = when {
            !apprise -> "Je saurai que c'est toi. Aux autres, je réponds sans rien dire de personnel. Aucun son n'est gardé ni envoyé."
            partage.possible -> "Je te reconnais quand tu me parles."
            Prefs(context).souciPartage.isNotEmpty() -> "Ta voix est apprise, mais j'ai coupé la reconnaissance tout seul pour continuer à t'entendre : ${Prefs(context).souciPartage}. Tu peux réessayer ici."
            else -> "Ta voix est apprise, mais le moteur vocal de ton téléphone ne me laisse pas l'écouter : je ne peux pas encore te reconnaître. Recommence après une mise à jour de l'appli Google."
        },
        separatorInset = 60.dp
    ) {
        row {
            IosRow(
                title = if (apprise) "Réapprendre ma voix" else "Apprendre ma voix",
                icon = { IosIconTile(if (apprise && partage.possible) Symbols.Check else Symbols.MicFilled, if (apprise && partage.possible) colors.green else colors.purple) },
                accessory = IosAccessory.Chevron,
                onClick = onApprendre
            )
        }
    }
}

/** Écoute sur le téléphone, ou plus juste avec Internet. */
@Composable
fun SectionEcoute() {
    val context = LocalContext.current
    val colors = Ios.colors
    val prefs = remember { Prefs(context) }
    val reglages = remember { ReglagesIa(context) }
    var google by remember { mutableStateOf(reglages.ecoute == ChoixEcoute.TOUJOURS) }
    var precise by remember { mutableStateOf(prefs.ecoutePrecise) }
    var reecoute by remember { mutableStateOf(reglages.reecoute == ChoixReecoute.OUI) }
    val souci by OreilleGoogle.souci.collectAsState()
    val oreille by ModeleOreille.etat.collectAsState()
    var enPanne by remember { mutableStateOf(OreilleTelephone.enPanne(context)) }
    val memoire = remember { Reentendus.de(context) }
    val appris by memoire.tous.collectAsState()
    LaunchedEffect(Unit) { ModeleOreille.rafraichir(context) }
    val surPlace = oreille is Paquet.Etat.Pret && !enPanne
    val supportee = remember { OreilleTelephone.supportee(context) }
    IosSection(
        header = "Compréhension",
        footer = when {
            google -> "Ta voix part chez Google pendant que tu me parles, avec les noms de tes contacts, jamais leurs numéros. Avec une clé gratuite, il peut s'en servir pour améliorer ses produits."
            surPlace -> "J'écoute sur ton téléphone : rien ne sort d'ici" + if (reecoute) ", sauf une phrase douteuse, que Gemini réécoute." else "."
            precise -> "Avec l'écoute précise, le son de toutes tes demandes passe par Internet (Google le plus souvent)."
            else -> "J'écoute sur ton téléphone quand son moteur vocal le permet." + if (reecoute) " Quand je ne suis pas sûr d'un mot, Gemini réécoute ta phrase." else ""
        },
        separatorInset = 60.dp
    ) {
        row {
            IosRow(
                title = "M'écouter avec Google",
                subtitle = if (reglages.cleGemini.isBlank()) "Il me faut d'abord ta clé Gemini" else souci?.takeIf { google }?.let { "La dernière fois : $it" } ?: "À chaque phrase, avec Internet",
                icon = { IosIconTile(Symbols.TravelExplore, colors.blue) },
                accessory = IosAccessory.Switch(google) { google = it; reglages.ecoute = if (it) ChoixEcoute.TOUJOURS else ChoixEcoute.NON }
            )
        }
        if (surPlace || supportee) row {
            when {
                surPlace -> IosRow(
                    title = "Oreille du téléphone",
                    subtitle = "Prête, même sans Internet · Parakeet, de NVIDIA",
                    icon = { IosIconTile(Symbols.HearingFilled, colors.green) },
                    trailing = { IosBarButton(text = "Supprimer", onClick = { ModeleOreille.supprimer(context) }, color = colors.red) }
                )
                enPanne && oreille is Paquet.Etat.Pret -> IosRow(
                    title = "L'oreille du téléphone n'a pas démarré",
                    subtitle = "Sans doute trop peu de mémoire",
                    titleColor = colors.red,
                    icon = { IosIconTile(Symbols.WarningFilled, colors.red) },
                    trailing = { IosBarButton(text = "Réessayer", onClick = { OreilleTelephone.reessayer(context); enPanne = false }) }
                )
                else -> LignePaquet(ModeleOreille, oreille, "Oreille du téléphone", "Oreille du téléphone", "Sans Internet · ${ModeleOreille.TAILLE_ANNONCEE} en Wi-Fi", colors.green)
            }
        }
        // Google écoute déjà tout : le reste ne servirait qu'en son absence.
        if (!google) row {
            IosRow(
                title = "Réécouter en cas de doute",
                subtitle = "Pour les mots rares, avec Gemini",
                icon = { IosIconTile(Symbols.MicFilled, colors.purple) },
                accessory = IosAccessory.Switch(reecoute) { reecoute = it; reglages.reecoute = if (it) ChoixReecoute.OUI else ChoixReecoute.NON }
            )
        }
        if (!google && !surPlace) row {
            IosRow(
                title = "Écoute précise",
                subtitle = "Par Android, avec Internet",
                icon = { IosIconTile(Symbols.GraphicEq, colors.teal) },
                accessory = IosAccessory.Switch(precise) { precise = it; prefs.ecoutePrecise = it }
            )
        }
        if (appris.isNotEmpty()) row {
            IosRow(
                title = "Oublier mes corrections",
                subtitle = if (appris.size == 1) "1 phrase mieux entendue" else "${appris.size} phrases mieux entendues",
                icon = { IosIconTile(Symbols.Check, colors.green) },
                onClick = { memoire.toutOublier() }
            )
        }
    }
}

/** Un modèle à télécharger une fois : proposé, en route, ou raté. */
@Composable
private fun LignePaquet(paquet: Paquet, etat: Paquet.Etat, nom: String, proposer: String, detail: String, couleur: Color, wifiSeulement: Boolean = true) {
    val context = LocalContext.current
    val colors = Ios.colors
    when (etat) {
        is Paquet.Etat.EnCours -> Column {
            IosRow(
                title = if (etat.enPause) "$nom : en attente du Wi-Fi" else "$nom : téléchargement…",
                subtitle = if (etat.total > 0) "${(etat.progression * 100).toInt()} %" else "Démarrage",
                icon = { IosIconTile(Symbols.Download, couleur) },
                trailing = { IosBarButton(text = "Annuler", onClick = { paquet.annuler(context) }, color = colors.red) }
            )
            Barre(etat.progression, Modifier.padding(start = 60.dp, end = 16.dp, bottom = 12.dp))
        }
        is Paquet.Etat.Erreur -> IosRow(
            title = etat.message,
            titleColor = colors.red,
            icon = { IosIconTile(Symbols.WarningFilled, colors.red) },
            trailing = { IosBarButton(text = "Réessayer", onClick = { paquet.telecharger(context, wifiSeulement) }) }
        )
        else -> IosRow(
            title = proposer,
            subtitle = detail,
            icon = { IosIconTile(Symbols.Download, couleur) },
            accessory = IosAccessory.Chevron,
            onClick = { paquet.telecharger(context, wifiSeulement) }
        )
    }
}

/** Le prénom sonne mal ? On écoute plusieurs écritures et on garde la bonne. */
@Composable
private fun SectionPrononciation(reglages: ReglagesIa, nom: String) {
    val context = LocalContext.current
    var choix by remember(nom) { mutableStateOf(reglages.prononciation) }
    val variantes = remember(nom) { Prononciation.variantes(nom) }
    fun choisir(ecriture: String, ecouter: Boolean) {
        choix = if (ecriture == nom) "" else ecriture
        reglages.prononciation = choix
        if (ecouter) TtsManager.shared(context).speak("Bonjour $nom. C'est fait, $nom.")
    }
    IosSection(
        header = "Comment dire « $nom »",
        footer = "Touche une écriture pour l'entendre, et garde celle qui sonne juste. Ou écris la tienne. À l'écran, ton nom ne change pas."
    ) {
        variantes.forEach { v ->
            row {
                IosRow(
                    title = v,
                    accessory = if (v == choix.ifBlank { nom }) IosAccessory.Check else IosAccessory.None,
                    onClick = { choisir(v, ecouter = true) }
                )
            }
        }
        row {
            IosTextFieldRow(
                value = choix.takeIf { it !in variantes }.orEmpty(),
                onValueChange = { choisir(it, ecouter = false) },
                placeholder = "Comme ça s'entend",
                label = "Autre",
                trailing = { IosBarButton(icon = Symbols.PlayArrowFilled, onClick = { choisir(choix.ifBlank { nom }, ecouter = true) }, contentDescription = "Écouter") }
            )
        }
    }
}

@Composable
fun SectionPersonnalite(reglages: ReglagesIa) {
    val colors = Ios.colors
    var ton by remember { mutableStateOf(reglages.ton) }
    var longueur by remember { mutableStateOf(reglages.longueur) }
    var humour by remember { mutableStateOf(reglages.humour) }
    IosSection(header = "Personnalité", separatorInset = 60.dp) {
        Ton.entries.forEach { option ->
            row {
                IosRow(
                    title = option.titre,
                    subtitle = option.exemple,
                    icon = {
                        when (option) {
                            Ton.JARVIS -> IosIconTile(Symbols.AutoAwesomeFilled, colors.indigo)
                            Ton.POTE -> IosIconTile(Symbols.ForumFilled, colors.orange)
                            Ton.NEUTRE -> IosIconTile(Symbols.Tune, colors.gray)
                        }
                    },
                    accessory = if (option == ton) IosAccessory.Check else IosAccessory.None,
                    onClick = { ton = option; reglages.ton = option }
                )
            }
        }
        row {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text("Longueur des réponses", style = IosType.subheadline, color = colors.secondaryLabel, modifier = Modifier.padding(bottom = 8.dp))
                IosSegmented(
                    options = Longueur.entries.map { it to it.titre },
                    selected = longueur,
                    onSelect = { longueur = it; reglages.longueur = it }
                )
            }
        }
        row {
            IosRow(
                title = "Pointe d'humour",
                icon = { IosIconTile(Symbols.WbSunnyFilled, colors.yellow) },
                accessory = IosAccessory.Switch(humour) { humour = it; reglages.humour = it }
            )
        }
    }
}

/**
 * La voix : naturelle (Supertonic, ~400 Mo une fois) ou celle d'Android en secours. Toucher
 * une voix la choisit et la fait parler. Vitesse pour toutes ; hauteur pour celle d'Android.
 */
@Composable
fun SectionVoix(reglages: ReglagesIa) {
    val context = LocalContext.current
    val colors = Ios.colors
    val modele by ModeleVoix.etat.collectAsState()
    var choix by remember { mutableStateOf(reglages.voix) }
    var vitesse by remember { mutableFloatStateOf(reglages.vitesseVoix) }
    var hauteur by remember { mutableFloatStateOf(reglages.hauteurVoix) }
    var wifiSeulement by remember { mutableStateOf(true) }
    val erreurVoix by VoixNaturelle.erreur.collectAsState()
    LaunchedEffect(Unit) { ModeleVoix.rafraichir(context) }
    val naturellePrete = modele is Paquet.Etat.Pret

    fun essayer() {
        val tts = TtsManager.shared(context)
        tts.applyVoice()
        tts.speak(phraseEssai(reglages))
    }

    IosSection(
        header = "Voix",
        footer = if (naturellePrete) "Voix naturelles calculées sur le téléphone : gratuites, illimitées, hors ligne."
        else "La voix naturelle (${ModeleVoix.TAILLE_ANNONCEE}, une fois) remplace la voix robotique d'Android. En attendant, Talos utilise celle d'Android.",
        separatorInset = 60.dp
    ) {
        if (!naturellePrete) {
            row {
                LignePaquet(ModeleVoix, modele, "Voix naturelle", "Télécharger la voix naturelle", ModeleVoix.TAILLE_ANNONCEE, colors.pink, wifiSeulement)
            }
            if (modele !is Paquet.Etat.EnCours) {
                row {
                    IosRow(
                        title = "Wi-Fi seulement",
                        icon = { IosIconTile(Symbols.Wifi, colors.blue) },
                        accessory = IosAccessory.Switch(wifiSeulement) { wifiSeulement = it }
                    )
                }
            }
        } else {
            erreurVoix?.let { message ->
                row {
                    IosRow(
                        title = "La voix naturelle a échoué, voix d'Android utilisée",
                        subtitle = message,
                        titleColor = colors.red,
                        icon = { IosIconTile(Symbols.WarningFilled, colors.red) }
                    )
                }
            }
            VoixSupertonic.entries.forEach { voix ->
                row {
                    IosRow(
                        title = voix.titre,
                        subtitle = if (voix == VoixSupertonic.M5) "Par défaut" else null,
                        icon = { IosIconTile(Symbols.RecordVoiceOverFilled, if (voix.homme) colors.indigo else colors.pink) },
                        accessory = if (choix == voix.name) IosAccessory.Check else IosAccessory.None,
                        onClick = {
                            choix = voix.name
                            reglages.voix = voix.name
                            essayer()
                        }
                    )
                }
            }
        }
        row {
            IosRow(
                title = "Voix d'Android",
                subtitle = "Robotique, mais toujours disponible",
                icon = { IosIconTile(Symbols.GraphicEq, colors.gray) },
                accessory = if (choix == ReglagesIa.VOIX_SYSTEME || !naturellePrete) IosAccessory.Check else IosAccessory.None,
                onClick = {
                    choix = ReglagesIa.VOIX_SYSTEME
                    reglages.voix = ReglagesIa.VOIX_SYSTEME
                    essayer()
                }
            )
        }
        row {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Libelles("Vitesse", "Lente", "Rapide")
                IosSlider(vitesse, { vitesse = it }, range = 0.7f..1.5f, onValueChangeFinished = { reglages.vitesseVoix = vitesse; essayer() })
                if (choix == ReglagesIa.VOIX_SYSTEME || !naturellePrete) {
                    Spacer(Modifier.height(14.dp))
                    Libelles("Hauteur", "Grave", "Aiguë")
                    IosSlider(hauteur, { hauteur = it }, range = 0.6f..1.4f, onValueChangeFinished = { reglages.hauteurVoix = hauteur; essayer() })
                }
            }
        }
        row {
            IosRow(
                title = "Écouter un exemple",
                titleColor = colors.accent,
                icon = { IosIconTile(Symbols.PlayArrowFilled, colors.accent) },
                onClick = ::essayer
            )
        }
    }
}

/** Ce que Talos a retenu, fait par fait. */
/** Discuter pour faire connaissance, maintenant ou petit à petit. */
@Composable
fun SectionConnaissance(reglages: ReglagesIa, onDiscuter: () -> Unit) {
    var curieux by remember { mutableStateOf(reglages.curieux) }
    IosSection(footer = "Rien n'est noté sans ton accord.", separatorInset = 60.dp) {
        row {
            IosRow(
                title = "Parle-moi de toi",
                subtitle = "Une petite discussion à la voix",
                icon = { IosIconTile(Symbols.ForumFilled, Ios.colors.pink) },
                accessory = IosAccessory.Chevron,
                onClick = onDiscuter
            )
        }
        row {
            IosRow(
                title = "Une petite question parfois",
                subtitle = "Une par jour au plus, en fin de discussion",
                icon = { IosIconTile(Symbols.AutoAwesomeFilled, Ios.colors.purple) },
                accessory = IosAccessory.Switch(curieux) { curieux = it; reglages.curieux = it }
            )
        }
    }
}

/** Les mots appris en le corrigeant. */
@Composable
fun SectionMots() {
    val context = LocalContext.current
    val mesMots = remember { MesMots.de(context) }
    val mots by mesMots.mots.collectAsState()
    if (mots.isEmpty()) return
    IosSectionGap()
    IosSection(header = "Mots que j'ai appris", footer = "Pour en ajouter un, corrige-moi : « Non, c'est Deklan, D, E, K, L, A, N ».") {
        mots.asReversed().forEach { m ->
            row {
                IosRow(
                    title = m.ecrit,
                    subtitle = m.entendus.takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = "Quand j'entends : "),
                    trailing = { IosBarButton(icon = Symbols.Delete, onClick = { mesMots.oublier(m) }, color = Ios.colors.red, contentDescription = "Oublier") }
                )
            }
        }
    }
}

/** Ses proches, ses lieux et ses tournures, appris en parlant. */
@Composable
fun SectionReperes() {
    val context = LocalContext.current
    val reperes = remember { Reperes.de(context) }
    val tous by reperes.tous.collectAsState()
    IosSection(
        header = "Ce que tu lui as appris",
        footer = if (tous.isEmpty()) "Rien pour l'instant. Dis « Appelle ma copine » ou « Emmène-moi à la maison » : il te demande une fois, puis il sait."
        else "Il s'est trompé ? Touche la corbeille, ou redis-lui : « Ma copine, c'est… »."
    ) {
        if (tous.isEmpty()) row { IosRow(title = "Il apprend en te parlant", subtitle = "Tes proches, tes adresses, tes façons de dire", icon = { IosIconTile(Symbols.AutoAwesomeFilled, Ios.colors.indigo) }) }
        tous.asReversed().forEach { r ->
            row {
                IosRow(
                    title = r.titre,
                    subtitle = if (r.sorte == Sorte.APPEL) "Sans te demander avant" else r.vaut,
                    trailing = { IosBarButton(icon = Symbols.Delete, onClick = { reperes.oublier(r) }, color = Ios.colors.red, contentDescription = "Oublier") }
                )
            }
        }
    }
}

@Composable
fun SectionMemoire() {
    val context = LocalContext.current
    val colors = Ios.colors
    val memoire = remember { MemoireTalos.de(context) }
    val souvenirs by memoire.souvenirs.collectAsState()
    var confirmerEffacement by remember { mutableStateOf(false) }
    val format = remember { SimpleDateFormat("d MMM", Locale.FRANCE) }
    IosSection(
        header = "Ce que Talos sait de toi",
        footer = if (souvenirs.isEmpty()) "Rien pour l'instant. Dis par exemple : « Retiens que je me lève à 7 h en semaine »." else "Touche la corbeille pour qu'il oublie. Tu peux aussi lui dire « oublie que… »."
    ) {
        souvenirs.asReversed().forEach { s ->
            row {
                IosRow(
                    title = s.texte,
                    subtitle = format.format(Date(s.date)),
                    trailing = { IosBarButton(icon = Symbols.Delete, onClick = { memoire.supprimer(s) }, color = colors.red, contentDescription = "Oublier") }
                )
            }
        }
        if (souvenirs.isNotEmpty()) {
            row {
                IosRow(
                    title = if (confirmerEffacement) "Touche encore pour tout effacer" else "Tout oublier",
                    titleColor = colors.red,
                    onClick = {
                        if (confirmerEffacement) memoire.toutEffacer()
                        confirmerEffacement = !confirmerEffacement
                    }
                )
            }
        }
    }
}

@Composable
private fun Libelles(titre: String, gauche: String, droite: String) {
    val colors = Ios.colors
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        Text(titre, style = IosType.subheadline, color = colors.label, modifier = Modifier.weight(1f))
        Text("$gauche · $droite", style = IosType.footnote, color = colors.secondaryLabel)
    }
}

/** Barre de progression fine, à l'iOS. */
@Composable
fun Barre(progression: Float, modifier: Modifier = Modifier) {
    val colors = Ios.colors
    val anime by animateFloatAsState(progression, label = "progression")
    Box(modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(colors.fill)) {
        Box(Modifier.fillMaxWidth(anime).height(5.dp).clip(RoundedCornerShape(3.dp)).background(colors.green))
    }
}

/** Une phrase dans le ton choisi, pour essayer la voix. */
fun phraseEssai(reglages: ReglagesIa): String {
    val nom = reglages.appellation.ifBlank { null }
    return when (reglages.ton) {
        Ton.JARVIS -> "Bonjour${nom?.let { " $it" } ?: ""}. Tous les systèmes sont opérationnels. Que puis-je faire pour toi ?"
        Ton.POTE -> "Salut${nom?.let { " $it" } ?: ""} ! Je suis là, dis-moi ce que tu veux."
        Ton.NEUTRE -> "Talos est prêt."
    }
}

private fun go(octets: Long): String = String.format(Locale.FRANCE, "%.1f Go", octets / 1_000_000_000.0)

private fun ouvrir(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** Le texte du presse-papiers, s'il ressemble à une clé. */
private fun presseCitron(context: Context): String? {
    val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    return clip.getItemAt(0).coerceToText(context)?.toString()?.trim()?.takeIf { it.length in 20..80 && ' ' !in it }
}
