package com.nico.assistant.ui.ia

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nico.assistant.ia.ChoixCerveau
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.ia.local.ModeleLocal
import com.nico.assistant.tts.TtsManager
import com.nico.assistant.tts.naturelle.ModeleVoix
import com.nico.assistant.tts.naturelle.VoixNaturelle
import com.nico.assistant.core.voix.QuiParle
import com.nico.assistant.ncos.AppNcos
import com.nico.assistant.ncos.ClientNcos
import com.nico.assistant.ia.MemoireTalos
import com.nico.assistant.ui.connaissance.ConnaissanceScreen
import com.nico.assistant.ui.ncos.SectionNcos
import com.nico.assistant.ui.propositions.SectionPropositions
import com.nico.assistant.ui.settings.ApprendreVoixScreen
import com.nico.assistant.ui.settings.Permission
import com.nico.assistant.ui.settings.SectionAutorisations
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosBackground
import com.nico.assistant.ui.theme.IosBarButton
import com.nico.assistant.ui.theme.IosFilledButton
import com.nico.assistant.ui.theme.IosIconTile
import com.nico.assistant.ui.theme.IosMotion
import com.nico.assistant.ui.theme.IosSectionGap
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.Symbols
import com.nico.assistant.ui.theme.TalosOrb
import com.nico.assistant.ui.theme.rememberHaptics
import kotlinx.coroutines.delay

/** Les étapes de l'accueil. Gemini et l'IA locale n'apparaissent que si le cerveau choisi en a besoin. */
private enum class Etape { BIENVENUE, AUTORISATIONS, TOI, VOIX, CERVEAU, GEMINI, LOCAL, CONNAISSANCE, CAPACITES, PROPOSITIONS, NCOS, PERSONNALITE, PRET }

/**
 * Accueil de l'IA de Talos, façon Clock : un écran par sujet, un seul bouton pour avancer,
 * et tout est déjà réglé sur des valeurs sensées si on passe.
 *
 * Rejouable depuis Réglages : le même parcours, avec les réglages du moment. Seul ce qu'on y
 * change est changé, passer une étape ne touche à rien.
 *
 * @param onEssayer termine l'accueil et ouvre directement l'écoute.
 */
@Composable
fun AccueilIaScreen(onTerminer: () -> Unit, onEssayer: () -> Unit, onRequestPermission: (Permission) -> Unit) {
    val context = LocalContext.current
    val reglages = remember { ReglagesIa(context) }
    val haptics = rememberHaptics()
    val rejoue = rememberSaveable { reglages.accueilVu }
    var cerveau by rememberSaveable {
        mutableStateOf(reglages.cerveau.takeIf { rejoue || it != ChoixCerveau.AUCUN } ?: ChoixCerveau.LES_DEUX)
    }
    var cleValide by remember { mutableStateOf(reglages.modeleGemini.isNotBlank()) }
    val modele by ModeleLocal.etat.collectAsState()

    // Sans aucune appli de la suite, l'étape n'aurait rien à montrer.
    val ncos = remember { AppNcos.entries.any { ClientNcos.installee(context, it) } }
    val etapes = remember(cerveau) {
        Etape.entries.filter {
            when (it) {
                Etape.GEMINI -> cerveau == ChoixCerveau.GEMINI || cerveau == ChoixCerveau.LES_DEUX
                Etape.LOCAL -> cerveau == ChoixCerveau.LOCAL || cerveau == ChoixCerveau.LES_DEUX
                Etape.NCOS -> ncos
                else -> true
            }
        }
    }
    var index by rememberSaveable { mutableIntStateOf(0) }
    var sens by rememberSaveable { mutableIntStateOf(1) }
    val etape = etapes[index.coerceIn(0, etapes.lastIndex)]

    fun finir(essai: Boolean) {
        if (!rejoue && reglages.cerveau == ChoixCerveau.AUCUN) reglages.cerveau = cerveau
        reglages.accueilVu = true
        if (essai) onEssayer() else onTerminer()
    }
    fun suivant() {
        haptics.tick()
        if (index < etapes.lastIndex) {
            sens = 1
            index++
        } else {
            finir(essai = false)
        }
    }
    fun precedent() {
        if (index > 0) {
            sens = -1
            index--
        }
    }
    BackHandler(enabled = index > 0) { precedent() }

    // La séance s'ouvre par-dessus : au retour, l'accueil reprend où il en était.
    var seance by rememberSaveable { mutableStateOf(false) }
    var voixApprise by remember { mutableStateOf(QuiParle.existe(context)) }

    var discussion by rememberSaveable { mutableStateOf(false) }
    val souvenirs by remember { MemoireTalos.de(context) }.souvenirs.collectAsState()

    // Le bouton principal dit ce qui va se passer, et devient « Plus tard » quand l'étape n'est pas faite.
    val (libelle, pret) = when (etape) {
        Etape.BIENVENUE -> "Commencer" to true
        Etape.GEMINI -> (if (cleValide) "Continuer" else "Plus tard") to cleValide
        Etape.LOCAL -> (if (modele is ModeleLocal.Etat.Absent || modele is ModeleLocal.Etat.Erreur) "Plus tard" else "Continuer") to true
        Etape.VOIX -> (if (voixApprise) "Continuer" else "Plus tard") to voixApprise
        Etape.CONNAISSANCE -> (if (souvenirs.isEmpty()) "Plus tard" else "Continuer") to souvenirs.isNotEmpty()
        Etape.PRET -> "Terminer" to true
        else -> "Continuer" to true
    }

    if (seance) {
        val fermer = { seance = false; voixApprise = QuiParle.existe(context) }
        BackHandler(onBack = fermer)
        ApprendreVoixScreen(onBack = fermer)
        return
    }

    if (discussion) {
        BackHandler { discussion = false }
        ConnaissanceScreen(onBack = { discussion = false })
        return
    }

    IosBackground {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .imePadding()
        ) {
            // Barre du haut : retour, points de progression, « Passer ».
            Box(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 8.dp)) {
                if (index > 0) {
                    IosBarButton(icon = Symbols.ChevronLeft, onClick = ::precedent, contentDescription = "Retour", modifier = Modifier.align(Alignment.CenterStart))
                }
                Points(etapes.size, index, Modifier.align(Alignment.Center))
                if (etape != Etape.PRET) {
                    IosBarButton(text = "Passer", onClick = { finir(essai = false) }, modifier = Modifier.align(Alignment.CenterEnd))
                }
            }

            AnimatedContent(
                targetState = etape,
                transitionSpec = {
                    (slideInHorizontally(IosMotion.standard()) { it * sens / 3 } + fadeIn()) togetherWith
                        (slideOutHorizontally(IosMotion.standard()) { -it * sens / 3 } + fadeOut())
                },
                label = "accueil IA",
                modifier = Modifier.weight(1f)
            ) { courante ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 16.dp)
                ) {
                    when (courante) {
                        Etape.BIENVENUE -> Bienvenue(telechargerVoix = !rejoue || reglages.voix != ReglagesIa.VOIX_SYSTEME)
                        Etape.AUTORISATIONS -> {
                            Entete(Symbols.ShieldFilled, Ios.colors.blue, "Deux minutes de réglages", "Touche « Tout autoriser » et laisse-toi guider.")
                            SectionAutorisations(onRequestPermission)
                        }
                        Etape.TOI -> {
                            Entete(Symbols.RecordVoiceOverFilled, Ios.colors.pink, "Faisons connaissance", "Je m'adresse à toi comment ?")
                            SectionToi(reglages)
                        }
                        Etape.VOIX -> {
                            Entete(Symbols.MicFilled, Ios.colors.purple, "Ta voix", "Apprends-moi à te reconnaître : 11 phrases à lire, deux minutes au calme.")
                            SectionMaVoix(voixApprise) {
                                if (Permission.MICRO.isGranted(context)) seance = true else onRequestPermission(Permission.MICRO)
                            }
                            IosSectionGap()
                            SectionEcoute()
                        }
                        Etape.CERVEAU -> {
                            Entete(Symbols.AutoAwesomeFilled, Ios.colors.purple, "Mon cerveau", "Où je réfléchis. Tu pourras changer quand tu veux.")
                            SectionCerveau(reglages, avecDesactivee = rejoue) { cerveau = it }
                        }
                        Etape.GEMINI -> {
                            Entete(Symbols.KeyFilled, Ios.colors.orange, "Brancher Gemini", "Une clé gratuite, une minute : ouvre le lien, crée la clé, copie-la, reviens et touche « Coller ».")
                            SectionGemini(reglages) { cleValide = it }
                        }
                        Etape.LOCAL -> {
                            Entete(Symbols.LockFilled, Ios.colors.green, "L'IA dans ton téléphone", "Pour répondre sans Internet, rien ne sort du téléphone.")
                            SectionModeleLocal()
                        }
                        Etape.CONNAISSANCE -> {
                            Entete(Symbols.ForumFilled, Ios.colors.pink, "Et toi, alors ?", "Plus je te connais, mieux je t'aide. On discute deux minutes ?")
                            SectionConnaissance(reglages) {
                                if (!rejoue && reglages.cerveau == ChoixCerveau.AUCUN) reglages.cerveau = cerveau
                                if (Permission.MICRO.isGranted(context)) discussion = true else onRequestPermission(Permission.MICRO)
                            }
                        }
                        Etape.CAPACITES -> {
                            Entete(Symbols.TouchAppFilled, Ios.colors.indigo, "Ce que je peux faire", if (rejoue) "Coupe ce que tu ne veux pas." else "Tout est activé. Coupe ce que tu ne veux pas.")
                            SectionCapacites(reglages)
                        }
                        Etape.PROPOSITIONS -> {
                            Entete(Symbols.NotificationsActiveFilled, Ios.colors.orange, "Je peux proposer", "Tu passes en mode avion ? Je te propose de couper le son. Et je remets tout après.")
                            SectionPropositions()
                        }
                        Etape.NCOS -> {
                            Entete(Symbols.AppsFilled, Ios.colors.teal, "Tes applis NC.OS", "Raccorde-moi pour que je décroche, lise tes messages ou te dise la météo.")
                            SectionNcos()
                        }
                        Etape.PERSONNALITE -> {
                            Entete(Symbols.Tune, Ios.colors.teal, "Ma personnalité", "Mon caractère et ma voix. Touche « Écouter » pour entendre.")
                            SectionPersonnalite(reglages)
                            IosSectionGap()
                            SectionVoix(reglages)
                        }
                        Etape.PRET -> Pret(reglages, cleValide, modele)
                    }
                }
            }

            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
                if (etape == Etape.PRET) {
                    IosFilledButton(
                        text = "Essayer maintenant",
                        icon = Symbols.MicFilled,
                        onClick = { finir(essai = true) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    IosBarButton(text = "Terminer", onClick = { finir(essai = false) }, modifier = Modifier.align(Alignment.CenterHorizontally))
                } else {
                    IosFilledButton(
                        text = libelle,
                        onClick = ::suivant,
                        color = if (pret) Ios.colors.accent else Ios.colors.gray,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun Bienvenue(telechargerVoix: Boolean) {
    val context = LocalContext.current
    val colors = Ios.colors
    // L'orbe s'anime, puis Talos se présente à voix haute.
    var actif by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(350)
        actif = true
        // Pas de voix robotique : Talos ne se présente que si sa voix naturelle est là. Sinon,
        // elle se télécharge dès maintenant (en Wi-Fi) et sera prête à la fin de l'accueil.
        runCatching {
            if (VoixNaturelle.estDisponible(context)) {
                TtsManager.shared(context).speak("Bonjour. Je suis Talos. À partir de maintenant, parle-moi normalement.")
            } else if (telechargerVoix) {
                ModeleVoix.telecharger(context, wifiSeulement = true)
            }
        }
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 28.dp).padding(top = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TalosOrb(size = 132.dp, active = actif)
        Spacer(Modifier.height(26.dp))
        Text("Je suis Talos", style = IosType.largeTitle, color = colors.label, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            "Plus besoin de phrases toutes faites : parle-moi normalement. Je comprends, j'agis sur ton téléphone et je te réponds.",
            style = IosType.body,
            color = colors.secondaryLabel,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(30.dp))
        Atout(Symbols.TouchAppFilled, colors.indigo, "Je pilote ton téléphone", "« Mets un minuteur de 10 minutes et lance ma playlist »")
        Atout(Symbols.AutoAwesomeFilled, colors.purple, "Je réponds à tout", "« Combien de temps pour cuire des pâtes ? »")
        Atout(Symbols.ForumFilled, colors.teal, "On discute", "Je garde le fil, tu enchaînes sans me rappeler")
        Atout(Symbols.BoltFilled, colors.yellow, "Je retiens ce qui compte", "« Retiens que ma copine s'appelle… »")
        Spacer(Modifier.height(10.dp))
        Text(
            "Tes raccourcis restent la voie express : quand une phrase correspond, ils partent tout de suite.",
            style = IosType.footnote,
            color = colors.tertiaryLabel,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun Atout(icone: ImageVector, couleur: Color, titre: String, exemple: String) {
    val colors = Ios.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IosIconTile(icone, couleur, size = 38.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(titre, style = IosType.headline, color = colors.label)
            Text(exemple, style = IosType.subheadline, color = colors.secondaryLabel)
        }
    }
}

@Composable
private fun Entete(icone: ImageVector, couleur: Color, titre: String, sousTitre: String) {
    val colors = Ios.colors
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 28.dp).padding(top = 20.dp, bottom = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        IosIconTile(icone, couleur, size = 64.dp)
        Spacer(Modifier.height(16.dp))
        Text(titre, style = IosType.title1, color = colors.label, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(sousTitre, style = IosType.subheadline, color = colors.secondaryLabel, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Pret(reglages: ReglagesIa, cleValide: Boolean, modele: ModeleLocal.Etat) {
    val colors = Ios.colors
    val gemini = reglages.cerveau == ChoixCerveau.GEMINI || reglages.cerveau == ChoixCerveau.LES_DEUX
    val local = reglages.cerveau == ChoixCerveau.LOCAL || reglages.cerveau == ChoixCerveau.LES_DEUX
    val nom = reglages.appellation.ifBlank { null }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 28.dp).padding(top = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TalosOrb(size = 104.dp, active = true)
        Spacer(Modifier.height(22.dp))
        Text(if (nom != null) "À ton service, $nom" else "C'est prêt", style = IosType.title1, color = colors.label, textAlign = TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        if (gemini) {
            Recap(
                ok = cleValide,
                texte = if (cleValide) "Gemini est branché" else "Gemini : clé à ajouter dans Réglages › Intelligence"
            )
        }
        if (local) {
            Recap(
                ok = modele is ModeleLocal.Etat.Pret,
                texte = when (modele) {
                    is ModeleLocal.Etat.Pret -> "L'IA du téléphone est prête"
                    is ModeleLocal.Etat.EnCours -> "L'IA du téléphone se télécharge (${(modele.progression * 100).toInt()} %)"
                    else -> "IA du téléphone : à télécharger dans Réglages › Intelligence"
                }
            )
        }
        Recap(ok = true, texte = "Appui long sur le bouton power, ou son nom, puis parle")
        Spacer(Modifier.height(18.dp))
        Text(
            "Essaie : « Mets un minuteur de 5 minutes et dis-moi une blague ».",
            style = IosType.subheadline,
            color = colors.secondaryLabel,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun Recap(ok: Boolean, texte: String) {
    val colors = Ios.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (ok) Symbols.CheckCircleFilled else Symbols.Info,
            null,
            tint = if (ok) colors.green else colors.orange,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(12.dp))
        Text(texte, style = IosType.body, color = colors.label, modifier = Modifier.weight(1f))
    }
}

/** Points de progression ; le point courant s'allonge, comme une page iOS. */
@Composable
private fun Points(total: Int, courant: Int, modifier: Modifier = Modifier) {
    val colors = Ios.colors
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(total) { i ->
            val largeur by animateDpAsState(if (i == courant) 18.dp else 7.dp, IosMotion.snappy(), label = "point")
            Box(
                Modifier
                    .size(width = largeur, height = 7.dp)
                    .background(if (i <= courant) colors.accent else colors.fill, CircleShape)
            )
        }
    }
}
