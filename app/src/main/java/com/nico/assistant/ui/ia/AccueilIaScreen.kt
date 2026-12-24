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
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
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
import com.nico.assistant.core.wake.TalosService
import com.nico.assistant.ncos.AppNcos
import com.nico.assistant.ncos.ClientNcos
import com.nico.assistant.ia.MemoireTalos
import com.nico.assistant.ui.accueil.Bouquet
import com.nico.assistant.ui.accueil.PagePresentation
import com.nico.assistant.ui.accueil.Tableau
import com.nico.assistant.ui.accueil.part
import com.nico.assistant.ui.accueil.rebond
import com.nico.assistant.ui.accueil.rememberTemps
import com.nico.assistant.ui.connaissance.ConnaissanceScreen
import com.nico.assistant.ui.ncos.SectionNcos
import com.nico.assistant.ui.propositions.SectionPropositions
import com.nico.assistant.ui.settings.ApprendreVoixScreen
import com.nico.assistant.ui.settings.DefaultAssistant
import com.nico.assistant.ui.settings.Permission
import com.nico.assistant.ui.settings.SectionAutorisations
import com.nico.assistant.ui.settings.rememberResumeCount
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosAccessory
import com.nico.assistant.ui.theme.IosBackground
import com.nico.assistant.ui.theme.IosBarButton
import com.nico.assistant.ui.theme.IosFilledButton
import com.nico.assistant.ui.theme.IosIconTile
import com.nico.assistant.ui.theme.IosMotion
import com.nico.assistant.ui.theme.IosRow
import com.nico.assistant.ui.theme.IosSection
import com.nico.assistant.ui.theme.IosSectionGap
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.Symbols
import com.nico.assistant.ui.theme.TalosOrb
import com.nico.assistant.ui.theme.rememberHaptics
import kotlinx.coroutines.delay

/**
 * Les étapes de l'accueil : la présentation animée, l'indispensable, puis le reste.
 *
 * @param tableau l'image de la présentation, `null` pour un réglage
 * @param plus pas indispensable : montré à qui touche « Régler le reste », et à qui rejoue l'accueil
 */
private enum class Etape(val tableau: Tableau? = null, val plus: Boolean = false) {
    NAISSANCE(Tableau.NAISSANCE), PARLER(Tableau.PARLER), APPELER(Tableau.APPELER),
    RACCOURCI(Tableau.RACCOURCI), IDEE(Tableau.IDEE), CHEZ_TOI(Tableau.CHEZ_TOI),
    AUTORISATIONS, APPEL, TOI, CERVEAU, GEMINI, LOCAL,
    VOIX(plus = true), CONNAISSANCE(plus = true), CAPACITES(plus = true), PROPOSITIONS(plus = true), NCOS(plus = true), PERSONNALITE(plus = true),
    PRET
}

/**
 * Le premier lancement. D'abord on montre ce que Talos fait, sans rien demander ; ensuite quatre
 * ou cinq réglages, un par écran, tous déjà bons si on passe.
 *
 * Rejouable depuis Réglages : le même parcours, avec les réglages du moment. Seul ce qu'on y
 * change est changé, passer une étape ne touche à rien.
 *
 * @param onEssayer termine l'accueil et ouvre directement l'écoute.
 */
@Composable
fun AccueilIaScreen(
    onTerminer: () -> Unit,
    onEssayer: () -> Unit,
    onRequestPermission: (Permission) -> Unit,
    ecouteActive: Boolean = false,
    onToggleEcoute: (Boolean) -> Unit = {},
    /** Étape de départ, pour les captures. */
    depart: Int = 0
) {
    val context = LocalContext.current
    val reglages = remember { ReglagesIa(context) }
    val haptics = rememberHaptics()
    val rejoue = rememberSaveable { reglages.accueilVu }
    var cerveau by rememberSaveable {
        mutableStateOf(reglages.cerveau.takeIf { rejoue || it != ChoixCerveau.AUCUN } ?: ChoixCerveau.LES_DEUX)
    }
    var cleValide by remember { mutableStateOf(reglages.modeleGemini.isNotBlank()) }
    val modele by ModeleLocal.etat.collectAsState()

    val motReveil = remember { TalosService.wordLabel(context) }

    // Sans aucune appli de la suite, l'étape n'aurait rien à montrer.
    val ncos = remember { AppNcos.entries.any { ClientNcos.installee(context, it) } }
    var complet by rememberSaveable { mutableStateOf(rejoue) }
    fun etapes(complet: Boolean) = Etape.entries.filter {
        when (it) {
            Etape.GEMINI -> cerveau == ChoixCerveau.GEMINI || cerveau == ChoixCerveau.LES_DEUX
            // 2,5 Go : proposé d'emblée seulement à qui ne veut que ça.
            Etape.LOCAL -> cerveau == ChoixCerveau.LOCAL || complet && cerveau == ChoixCerveau.LES_DEUX
            Etape.NCOS -> complet && ncos
            else -> complet || !it.plus
        }
    }
    val etapes = etapes(complet)
    var index by rememberSaveable { mutableIntStateOf(depart) }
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
    /** « Passer » saute la présentation, puis les réglages : jamais les deux d'un coup. */
    fun passer() {
        if (etape.tableau == null) return finir(essai = false)
        haptics.tick()
        sens = 1
        index = etapes.indexOf(Etape.AUTORISATIONS)
    }
    BackHandler(enabled = index > 0) { precedent() }

    // La séance s'ouvre par-dessus : au retour, l'accueil reprend où il en était.
    var seance by rememberSaveable { mutableStateOf(false) }
    var voixApprise by remember { mutableStateOf(QuiParle.existe(context)) }

    var discussion by rememberSaveable { mutableStateOf(false) }
    val souvenirs by remember { MemoireTalos.de(context) }.souvenirs.collectAsState()

    // Le bouton principal dit ce qui va se passer, et devient « Plus tard » quand l'étape n'est pas faite.
    val (libelle, pret) = when (etape) {
        Etape.NAISSANCE -> "Montre-moi" to true
        Etape.CHEZ_TOI -> "On y va" to true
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
                // Deux parties, deux séries de points : six images, puis quelques réglages.
                val partie = etapes.filter { (it.tableau == null) == (etape.tableau == null) }
                Points(partie.size, partie.indexOf(etape), Modifier.align(Alignment.Center))
                if (etape != Etape.PRET) {
                    IosBarButton(text = "Passer", onClick = ::passer, modifier = Modifier.align(Alignment.CenterEnd))
                }
            }

            AnimatedContent(
                targetState = etape,
                transitionSpec = {
                    (slideInHorizontally(IosMotion.standard()) { it * sens / 3 } + fadeIn()) togetherWith
                        (slideOutHorizontally(IosMotion.standard()) { -it * sens / 3 } + fadeOut())
                },
                label = "accueil IA",
                modifier = Modifier.weight(1f).pointerInput(etape) {
                    // La présentation se feuillette aussi au doigt.
                    if (etape.tableau == null) return@pointerInput
                    var tire = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { tire = 0f },
                        onDragEnd = { if (tire < -48.dp.toPx()) suivant() else if (tire > 48.dp.toPx()) precedent() }
                    ) { _, d -> tire += d }
                }
            ) { courante ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 16.dp)
                ) {
                    courante.tableau?.let { PagePresentation(it, motReveil) }
                    when (courante) {
                        Etape.NAISSANCE -> Presentations(telechargerVoix = !rejoue || reglages.voix != ReglagesIa.VOIX_SYSTEME)
                        Etape.PARLER, Etape.APPELER, Etape.RACCOURCI, Etape.IDEE, Etape.CHEZ_TOI -> Unit
                        Etape.AUTORISATIONS -> {
                            Entete(Symbols.ShieldFilled, Ios.colors.blue, "J'ai besoin de ton accord", "Pour t'entendre et agir à ta place. Touche « Tout autoriser » : Android te pose les questions une par une.")
                            SectionAutorisations(onRequestPermission)
                        }
                        Etape.APPEL -> {
                            Entete(Symbols.PowerSettings, Ios.colors.indigo, "Comment tu m'appelles ?", "Choisis ce qui te plaît, ou les deux. Le micro dans l'appli marche toujours.")
                            SectionAppel(motReveil, ecouteActive, onToggleEcoute)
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
                            Entete(Symbols.AutoAwesomeFilled, Ios.colors.purple, "Pour répondre à tout", "Les appels, les réveils, la musique, je sais déjà faire. Pour tes vraies questions, il me faut une intelligence en plus.")
                            SectionCerveau(reglages, avecDesactivee = rejoue) { cerveau = it }
                        }
                        Etape.GEMINI -> {
                            Entete(Symbols.KeyFilled, Ios.colors.orange, "Brancher Gemini", "Il me faut une clé : un long code que Google te donne gratuitement.")
                            ModeEmploiCle()
                            SectionGemini(reglages) { cleValide = it }
                        }
                        Etape.LOCAL -> {
                            Entete(Symbols.LockFilled, Ios.colors.green, "Une intelligence sans Internet", "Elle s'installe dans ton téléphone. Tes questions n'en sortent pas.")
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
                        Etape.PRET -> Pret(reglages, cleValide, modele, complet)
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
                    Row(Modifier.align(Alignment.CenterHorizontally), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        if (!complet) IosBarButton(text = "Régler le reste", onClick = {
                            sens = 1
                            complet = true
                            index = etapes(true).indexOf(Etape.VOIX)
                        })
                        IosBarButton(text = "Terminer", onClick = { finir(essai = false) })
                    }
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

/** Pendant que l'orbe éclôt : Talos se présente à voix haute, et sa voix naturelle se télécharge. */
@Composable
private fun Presentations(telechargerVoix: Boolean) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        // Son nom s'affiche à cet instant.
        delay(1_400)
        // Pas de voix robotique : Talos ne se présente que si sa voix naturelle est là. Sinon,
        // elle se télécharge dès maintenant (en Wi-Fi) et sera prête à la fin de l'accueil.
        runCatching {
            if (VoixNaturelle.estDisponible(context)) {
                TtsManager.shared(context).speak("Bonjour. Je suis Talos. Tu me parles, je m'occupe du reste.")
            } else if (telechargerVoix) {
                ModeleVoix.telecharger(context, wifiSeulement = true)
            }
        }
    }
}

/** Le bouton d'allumage et son nom, à activer ici plutôt qu'à chercher dans les réglages. */
@Composable
private fun SectionAppel(motReveil: String, ecoute: Boolean, onToggleEcoute: (Boolean) -> Unit) {
    val context = LocalContext.current
    val colors = Ios.colors
    val retour = rememberResumeCount()
    val surLeBouton = remember(retour) { DefaultAssistant.isHeld(context) }
    IosSection(
        header = "Le bouton d'allumage",
        footer = if (surLeBouton) "C'est bon : appuie longtemps dessus, et je t'écoute."
        else "Touche la ligne, puis « Assistant numérique », et choisis Talos. Je remplacerai l'assistant actuel.",
        separatorInset = 60.dp
    ) {
        row {
            IosRow(
                title = if (surLeBouton) "Talos est sur le bouton" else "Mettre Talos sur le bouton",
                icon = { IosIconTile(if (surLeBouton) Symbols.Check else Symbols.PowerSettings, if (surLeBouton) colors.green else colors.indigo) },
                accessory = IosAccessory.Chevron,
                onClick = { DefaultAssistant.openSettings(context) }
            )
        }
    }
    IosSectionGap()
    IosSection(
        header = "À la voix",
        footer = "Je guette mon nom, même écran éteint. Android affiche alors une petite notification, et ça use un peu plus la batterie.",
        separatorInset = 60.dp
    ) {
        row {
            IosRow(
                title = "Quand tu dis «\u00A0$motReveil\u00A0»",
                icon = { IosIconTile(Symbols.RecordVoiceOverFilled, colors.pink) },
                accessory = IosAccessory.Switch(ecoute, onToggleEcoute)
            )
        }
    }
}

/** Obtenir la clé, geste par geste. */
@Composable
private fun ModeEmploiCle() {
    val colors = Ios.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp).padding(bottom = 22.dp)) {
        listOf(
            "Touche « Obtenir une clé gratuite » juste en dessous.",
            "Connecte-toi avec ton compte Google, puis touche « Créer une clé API ».",
            "Copie le long code qui s'affiche.",
            "Reviens ici et touche « Coller ». C'est fini."
        ).forEachIndexed { i, geste ->
            Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(26.dp).background(colors.orange, CircleShape), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", style = IosType.footnote, color = Color.White)
                }
                Spacer(Modifier.width(12.dp))
                Text(geste, style = IosType.callout, color = colors.label, modifier = Modifier.weight(1f))
            }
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
private fun Pret(reglages: ReglagesIa, cleValide: Boolean, modele: ModeleLocal.Etat, complet: Boolean) {
    val colors = Ios.colors
    val gemini = reglages.cerveau == ChoixCerveau.GEMINI || reglages.cerveau == ChoixCerveau.LES_DEUX
    val local = reglages.cerveau == ChoixCerveau.LOCAL || complet && reglages.cerveau == ChoixCerveau.LES_DEUX
    val haptics = rememberHaptics()
    val t = rememberTemps(repos = 3_000f, reperes = listOf(260f to haptics::confirm))
    val nom = reglages.appellation.ifBlank { null }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 28.dp).padding(top = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(contentAlignment = Alignment.Center) {
            // La lumière déborde sur le texte, sans prendre de place.
            Bouquet(t, 380.dp, Modifier.matchParentSize())
            TalosOrb(
                size = 104.dp, active = true,
                modifier = Modifier.graphicsLayer {
                    scaleX = 0.5f + 0.5f * rebond(part(t(), 0f, 620f), 2.2f)
                    scaleY = scaleX
                }
            )
        }
        Spacer(Modifier.height(22.dp))
        Text(if (nom != null) "À ton service, $nom" else "C'est prêt", style = IosType.title1, color = colors.label, textAlign = TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        if (gemini) {
            Recap(
                ok = cleValide,
                texte = if (cleValide) "Gemini est branché" else "Gemini : à brancher quand tu veux, dans Réglages, Intelligence"
            )
        }
        if (local) {
            Recap(
                ok = modele is ModeleLocal.Etat.Pret,
                texte = when (modele) {
                    is ModeleLocal.Etat.Pret -> "L'intelligence sans Internet est prête"
                    is ModeleLocal.Etat.EnCours -> "L'intelligence sans Internet se télécharge (${(modele.progression * 100).toInt()} %)"
                    else -> "Intelligence sans Internet : à télécharger dans Réglages, Intelligence"
                }
            )
        }
        Recap(ok = true, texte = "Pour m'apprendre un réflexe : le grand bouton en haut, et dis-moi ce que tu veux")
        Spacer(Modifier.height(18.dp))
        Text(
            "Touche « Essayer maintenant », et dis par exemple : « Mets un minuteur de 5 minutes ».",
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
