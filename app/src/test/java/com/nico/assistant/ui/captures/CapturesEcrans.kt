package com.nico.assistant.ui.captures

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.unit.dp
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.robolectric.annotation.GraphicsMode
import androidx.test.core.app.ApplicationProvider
import com.nico.assistant.core.wake.TalosStatus
import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.core.executor.ExecutionReport
import com.nico.assistant.core.executor.ActionOutcome
import com.nico.assistant.action.ActionResult
import com.nico.assistant.ui.voice.ListeningIsland
import com.nico.assistant.data.repo.AutomationRepository
import com.nico.assistant.ui.editor.EditorScreen
import com.nico.assistant.ui.editor.EditorViewModel
import com.nico.assistant.ui.list.AutomationListScreen
import com.nico.assistant.ui.list.AutomationListViewModel
import com.nico.assistant.ui.list.AutomationTemplates
import com.nico.assistant.ui.settings.TalosSetupScreen
import com.nico.assistant.ui.theme.Appearance
import com.nico.assistant.ui.theme.NicoAssistantTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Captures d'écran des écrans principaux, rendues sur la JVM (Robolectric, rendu natif),
 * pour relire la refonte sans téléphone. Lancées seulement à la demande :
 * `./gradlew testDebugUnitTest -Pcaptures --tests '*CapturesEcrans*'` ; les PNG arrivent
 * dans `app/build/captures/`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w393dp-h852dp-xhdpi", sdk = [34])
class CapturesEcrans {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before
    fun seulementSurDemande() {
        assumeTrue(System.getProperty("captures") != null)
    }

    private fun capture(nom: String, appearance: Appearance, avant: () -> Unit = {}, plusMs: Long = 0, content: @Composable () -> Unit) {
        // Les animations infinies (orbe) empêcheraient l'interface d'être « au repos ».
        compose.mainClock.autoAdvance = false
        compose.setContent {
            NicoAssistantTheme(appearance) { Box(Modifier.fillMaxSize()) { content() } }
        }
        compose.mainClock.advanceTimeBy(500)
        compose.runOnUiThread {
            avant()
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        }
        compose.mainClock.advanceTimeBy(1_500 + plusMs)
        val vue = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(vue.width, vue.height, Bitmap.Config.ARGB_8888)
        dessinerCommeUnTelephone(vue, bitmap)
        val dossier = File("build/captures").apply { mkdirs() }
        File(dossier, "$nom.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun remplir() = runBlocking {
        val repo = AutomationRepository.from(app)
        AutomationTemplates.all().forEach { repo.save(AutomationTemplates.instantiate(it)) }
    }

    @Test
    fun accueilVide() = capture("01-accueil-vide-sombre", Appearance.DARK) {
        AutomationListScreen(
            viewModel = AutomationListViewModel(app),
            talosStatus = TalosStatus.Off,
            talosEnabled = false,
            wakeWord = "Hey Jarvis",
            isDefaultAssistant = false,
            onMakeDefault = {},
            listening = false,
            voiceLevel = 0f,
            onToggleTalos = {}, onOpenTalos = {}, onCreate = {}, onEdit = {}, onMic = {}, onOpenSettings = {}
        )
    }

    @Test
    fun accueilSombre() {
        remplir()
        capture("02-accueil-sombre", Appearance.DARK) {
            AutomationListScreen(
                viewModel = AutomationListViewModel(app),
                talosStatus = TalosStatus.Listening("Talos"),
                talosEnabled = true,
                wakeWord = "Hey Jarvis",
            isDefaultAssistant = false,
            onMakeDefault = {},
                listening = false,
                voiceLevel = 0f,
                onToggleTalos = {}, onOpenTalos = {}, onCreate = {}, onEdit = {}, onMic = {}, onOpenSettings = {}, onHistorique = {}
            )
        }
    }

    @Test
    fun accueilClair() {
        remplir()
        capture("03-accueil-clair", Appearance.LIGHT) {
            AutomationListScreen(
                viewModel = AutomationListViewModel(app),
                talosStatus = TalosStatus.Listening("Talos"),
                talosEnabled = true,
                wakeWord = "Hey Jarvis",
            isDefaultAssistant = false,
            onMakeDefault = {},
                listening = false,
                voiceLevel = 0f,
                onToggleTalos = {}, onOpenTalos = {}, onCreate = {}, onEdit = {}, onMic = {}, onOpenSettings = {}
            )
        }
    }

    @Test
    fun editeur() {
        val vm = EditorViewModel(app)
        vm.edit(AutomationTemplates.instantiate(AutomationTemplates.all().first()))
        capture("04-editeur-sombre", Appearance.DARK) {
            EditorScreen(viewModel = vm, wakeWord = "Talos", onBack = {})
        }
    }

    @Test
    fun creationSombre() {
        val vm = EditorViewModel(app).apply { load(null) }
        capture("60-creation-sombre", Appearance.DARK) { EditorScreen(viewModel = vm, wakeWord = "Talos", onBack = {}) }
    }

    @Test
    fun creationEcrite() {
        val vm = EditorViewModel(app).apply { load(null); description = "Quand je dis bonne nuit, coupe le son et mets un réveil à 7 h" }
        capture("61-creation-ecrite-clair", Appearance.LIGHT) { EditorScreen(viewModel = vm, wakeWord = "Talos", onBack = {}) }
    }

    /** Le vrai traducteur, sans IA : un exemple de l'écran d'accueil devient un raccourci. */
    @Test
    fun creationComprise() {
        val vm = EditorViewModel(app).apply { load(null) }
        val creation = runBlocking { com.nico.assistant.core.creation.Createur(app).creer("Quand je dis cinéma, active Ne pas déranger et baisse la luminosité et prépare un café") }
        vm.createur = { creation }
        vm.description = "x"
        vm.composer()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        capture("62-creation-comprise-sombre", Appearance.DARK) { EditorScreen(viewModel = vm, wakeWord = "Talos", onBack = {}) }
    }

    /** Un raccourci qui pose une question, tel que Talos le redit. */
    private fun quiParle(): EditorViewModel = EditorViewModel(app).apply {
        load(null)
        fun reveil(h: String) = com.nico.assistant.data.model.ActionSpec(type = com.nico.assistant.action.ActionType.SET_ALARM, params = mapOf("time" to h))
        val question = com.nico.assistant.core.recette.question(
            "Tu es chez ta mère ou chez ton père ?",
            listOf(com.nico.assistant.core.recette.Choix(listOf("chez ma mère", "chez maman"), listOf(reveil("07:30"))), com.nico.assistant.core.recette.Choix(listOf("chez mon père", "chez papa"), listOf(reveil("07:00"))))
        )
        createur = { com.nico.assistant.core.creation.Creation(com.nico.assistant.core.creation.Idee("demain je vais au boulot", listOf(question))) }
        description = "x"
        composer()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    @Test
    fun creationQuestionClair() {
        val vm = quiParle()
        capture("64-creation-question-clair", Appearance.LIGHT) { EditorScreen(viewModel = vm, wakeWord = "Talos", onBack = {}) }
    }

    @Test
    fun creationQuestionSombre() {
        val vm = quiParle()
        capture("65-creation-question-sombre", Appearance.DARK) { EditorScreen(viewModel = vm, wakeWord = "Talos", onBack = {}) }
    }

    private val explication = "quand je te dis que demain je vais au boulot tu dois me demander si je suis chez ma mère ou chez mon père, chez ma mère un réveil à 7h30, chez mon père à 7h"

    private fun enReflexion() = com.nico.assistant.core.creation.Avancement.lignes(com.nico.assistant.core.creation.Demande(explication)).let {
        com.nico.assistant.core.creation.Progres(it.take(4), it[4])
    }

    @Test
    fun creationReflexion() {
        val vm = EditorViewModel(app).apply { load(null); createur = { kotlinx.coroutines.awaitCancellation() }; description = explication; composer() }
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        vm.progres = enReflexion()
        capture("67-reflexion-etapes-sombre", Appearance.DARK) { EditorScreen(viewModel = vm, wakeWord = "Talos", onBack = {}) }
    }

    @Test
    fun creationReflexionCarte() = capture("68-reflexion-carte-clair", Appearance.LIGHT) {
        com.nico.assistant.ui.theme.IosBackground {}
        Box(Modifier.fillMaxSize()) {
            ListeningIsland(state = AssistantState.Thinking(explication, "Gemini", enReflexion()), onStop = {}, onRetry = {}, onChoose = { _, _ -> }, onCreateAutomation = {})
        }
    }

    @Test
    fun creationQuestionFeuille() {
        val vm = quiParle()
        capture("66-question-feuille", Appearance.LIGHT) { com.nico.assistant.ui.editor.QuestionSheet(vm.draft.value.actions.single(), emptyList(), { true }, {}, {}) }
        val vue = org.robolectric.shadows.ShadowDialog.getLatestDialog()!!.window!!.decorView
        val bitmap = Bitmap.createBitmap(vue.width, vue.height, Bitmap.Config.ARGB_8888)
        dessinerCommeUnTelephone(vue, bitmap)
        File("build/captures/66-question-feuille.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun choixAppliMusique() {
        val c = com.nico.assistant.propositions.Situation.CASQUE
        val d = demande(c)
        val applis = listOf("Deezer", "YouTube Music", "Spotify").map { com.nico.assistant.apps.AppEntry(it, app.packageName) }
        proposition("63-prop-choix-appli-sombre", Appearance.DARK, com.nico.assistant.propositions.Carte.ChoixAppli(c, applis, d, d.coches, d.details))
    }

    @Test
    fun reglagesTalos() = capture("05-talos-sombre", Appearance.DARK) {
        TalosSetupScreen(onBack = {}, onRequestPermission = {})
    }

    @Test
    fun reglages() = capture("06-reglages-sombre", Appearance.DARK) {
        com.nico.assistant.ui.settings.SystemSettingsScreen(
            viewModel = com.nico.assistant.ui.settings.SystemSettingsViewModel(app),
            appearance = Appearance.DARK,
            onAppearanceChange = {}, onBack = {}, onOpenTalos = {}, onOpenLogs = {}, onApprendreVoix = {}, onOpenIa = {}, onOpenPropositions = {}, onVoirNouveautes = {}, onOpenNcos = {}, onRejouerAccueil = {}, onRequestPermission = {}
        )
    }

    /** Tout l'écran d'un coup, jusqu'en bas. */
    @Test
    @Config(qualifiers = "w393dp-h3300dp-xhdpi", sdk = [34])
    fun reglagesPartager() = capture("69-partager-clair", Appearance.LIGHT) {
        com.nico.assistant.ui.settings.SystemSettingsScreen(
            viewModel = com.nico.assistant.ui.settings.SystemSettingsViewModel(app),
            appearance = Appearance.LIGHT,
            onAppearanceChange = {}, onBack = {}, onOpenTalos = {}, onOpenLogs = {}, onApprendreVoix = {}, onOpenIa = {}, onOpenPropositions = {}, onVoirNouveautes = {}, onOpenNcos = {}, onRejouerAccueil = {}, onRequestPermission = {}
        )
    }

    @Test
    fun ecouteEnCours() = capture("07-ecoute-sombre", Appearance.DARK) {
        com.nico.assistant.ui.theme.IosBackground {
            ListeningIsland(
                state = AssistantState.Listening(partial = "allume la lampe", level = 6f),
                onStop = {}, onRetry = {}, onChoose = { _, _ -> }, onCreateAutomation = {}
            )
        }
    }

    /** Du repos à l'écoute, comme sur le téléphone : le liseré doit apparaître à ce moment-là. */
    @Test
    fun ecouteDepuisLeRepos() {
        var etat by androidx.compose.runtime.mutableStateOf<AssistantState>(AssistantState.Idle)
        capture("14-repos-puis-ecoute", Appearance.DARK, avant = { etat = AssistantState.Listening(level = 2f) }) {
            com.nico.assistant.ui.theme.IosBackground {}
            Box(Modifier.fillMaxSize()) {
                ListeningIsland(
                    state = etat,
                    onStop = {}, onRetry = {}, onChoose = { _, _ -> }, onCreateAutomation = {}
                )
            }
        }
    }

    @Test
    fun reflexion() = capture("15-reflexion-clair", Appearance.LIGHT) {
        com.nico.assistant.ui.theme.IosBackground {}
        Box(Modifier.fillMaxSize()) {
            ListeningIsland(
                state = AssistantState.Thinking("il fera beau demain ?", "Gemini"),
                onStop = {}, onRetry = {}, onChoose = { _, _ -> }, onCreateAutomation = {}
            )
        }
    }

    @Test
    fun recherche() = capture("15b-recherche-sombre", Appearance.DARK) {
        com.nico.assistant.ui.theme.IosBackground {}
        Box(Modifier.fillMaxSize()) {
            ListeningIsland(
                state = AssistantState.Running("Je cherche sur Internet", surPlace = true, heard = "quel est le meilleur téléphone à moins de trois cents euros en ce moment"),
                onStop = {}, onRetry = {}, onChoose = { _, _ -> }, onCreateAutomation = {}
            )
        }
    }

    @Test
    fun appelToujours() = capture("11b-appel-toujours-sombre", Appearance.DARK) {
        com.nico.assistant.ui.theme.IosBackground {}
        Box(Modifier.fillMaxSize()) {
            ListeningIsland(
                state = AssistantState.Confirming("appelle papa en haut-parleur", "J'appelle Papa en haut-parleur ?", "06 11 11 11 11", toujours = true),
                onStop = {}, onRetry = {}, onChoose = { _, _ -> }, onCreateAutomation = {}
            )
        }
    }

    @Test
    fun ecouteTerminee() {
        val bonneNuit = AutomationTemplates.instantiate(AutomationTemplates.all().first())
        val rapport = ExecutionReport(bonneNuit, bonneNuit.actions.map { ActionOutcome(it, ActionResult.Success()) })
        capture("08-resultat-clair", Appearance.LIGHT) {
            com.nico.assistant.ui.theme.IosBackground {
                ListeningIsland(
                    state = AssistantState.Done(rapport),
                    onStop = {}, onRetry = {}, onChoose = { _, _ -> }, onCreateAutomation = {}
                )
            }
        }
    }

    @Test
    fun iaReponse() = capture("10-ia-reponse-sombre", Appearance.DARK) {
        com.nico.assistant.ui.theme.IosBackground {
            ListeningIsland(
                state = AssistantState.Answered(
                    heard = "mets un minuteur de 10 minutes et lance ma playlist chill",
                    reply = "C'est fait, Nico. Minuteur de dix minutes lancé, et ta playlist chill démarre.",
                    steps = listOf(
                        com.nico.assistant.ia.LigneAction("Minuteur", com.nico.assistant.action.ActionType.SET_TIMER, true, "Minuteur de 10 minutes"),
                        com.nico.assistant.ia.LigneAction("Lancer une recherche musicale", com.nico.assistant.action.ActionType.PLAY_MUSIC_SEARCH, true, "fait")
                    ),
                    brain = "Gemini",
                    followUp = true
                ),
                onStop = {}, onRetry = {}, onChoose = { _, _ -> }, onCreateAutomation = {}
            )
        }
    }

    private fun reponse(nom: String, appearance: Appearance, demande: String, riche: String, vararg cartes: com.nico.assistant.ia.savoir.Carte) {
        com.nico.assistant.ia.savoir.Cartes.vider()
        cartes.forEach(com.nico.assistant.ia.savoir.Cartes::montrer)
        capture(nom, appearance) {
            com.nico.assistant.ui.theme.IosBackground {}
            Box(Modifier.fillMaxSize()) {
                ListeningIsland(
                    state = AssistantState.Answered(demande, com.nico.assistant.ia.TalosIa.nettoyer(riche), emptyList(), "Gemini", followUp = true, riche = riche),
                    onStop = {}, onRetry = {}, onChoose = { _, _ -> }, onCreateAutomation = {}
                )
            }
        }
        com.nico.assistant.ia.savoir.Cartes.vider()
    }

    private val meteo = com.nico.assistant.ia.savoir.DonneesMeteo(
        "Meylan", 7, 4, 2, true,
        listOf(0, 2, 3, 61, 63, 80, 1, 0).mapIndexed { i, c -> com.nico.assistant.ia.savoir.HeureMeteo(if (i == 0) "Maint." else "${11 + i} h", 7 + i % 4, c, i < 6, i * 12) },
        listOf("Auj." to 2, "mer." to 61, "jeu." to 73, "ven." to 0, "sam." to 95, "dim." to 45).mapIndexed { i, (n, c) -> com.nico.assistant.ia.savoir.JourMeteo(n, c, i - 2, 6 + i * 2, i * 15) }
    )

    @Test
    fun reponseMeteo() = reponse("41-reponse-meteo", Appearance.DARK, "quel temps fait-il", "Il fait **7 degrés**, avec des éclaircies. Pluie possible vers **14 h**.", com.nico.assistant.ia.savoir.Carte.Meteo(meteo))

    @Test
    fun reponseMeteoDemain() = reponse("42-reponse-meteo-jeudi", Appearance.LIGHT, "et jeudi", "Jeudi, **neige** toute la journée.", com.nico.assistant.ia.savoir.Carte.Meteo(meteo.copy(choisi = 2)))

    @Test
    fun reponseMeteoSimple() = reponse(
        "46-meteo-brume-ancienne", Appearance.LIGHT, "quel temps il fait", "Il fait 6 degrés. Pluie jusqu'à 14 h, puis ciel couvert.",
        com.nico.assistant.ia.savoir.Carte.Meteo(com.nico.assistant.ia.savoir.DonneesMeteo.dePhrase("Il fait 6 degrés. Pluie jusqu'à 14 h, puis ciel couvert.", 11)!!)
    )

    @Test
    fun meteoEnGrand() {
        com.nico.assistant.ia.savoir.Cartes.agrandie.value = com.nico.assistant.ia.savoir.Carte.Meteo(meteo.copy(deBrume = true))
        capture("47-meteo-en-grand", Appearance.DARK) { com.nico.assistant.ui.reponse.PleinEcran() }
        com.nico.assistant.ia.savoir.Cartes.agrandie.value = null
    }

    @Test
    fun reponseRecherche() = reponse(
        "43-reponse-recherche", Appearance.DARK, "est-ce que la PS Portal prend en compte le Bluetooth",
        "Texte d'exemple avec un **mot important** surligné.\n- Première puce, avec son **chiffre clé**\n- Deuxième puce un peu plus longue pour voir le retour à la ligne\n- Troisième puce",
        com.nico.assistant.ia.savoir.Carte.Images(listOf("Photo principale", "Autre photo").map { com.nico.assistant.ia.savoir.ImageWeb("https://exemple.invalid/$it", it, "Auteur · CC BY-SA 4.0", "https://exemple.invalid") }),
        com.nico.assistant.ia.savoir.Carte.Sources(listOf("playstation.com", "exemple.fr").map { com.nico.assistant.ia.savoir.Source(it, "https://$it") })
    )

    @Test
    fun reponseSchema() = reponse(
        "44-reponse-schema", Appearance.LIGHT, "explique-moi le théorème de Pythagore",
        "1. Prends un **triangle rectangle**.\n2. Additionne les carrés des deux petits côtés.\n3. Tu obtiens le carré du grand : **a² + b² = c²**.",
        com.nico.assistant.ia.savoir.Carte.Schema(1, "Théorème de Pythagore")
    )

    @Test
    fun reponseHorloge() = reponse("45-reponse-minuteur", Appearance.DARK, "minuteur de dix minutes", "C'est parti pour **dix minutes**.", com.nico.assistant.ia.savoir.Carte.Horloge("10:00", "Minuteur"))

    @Test
    fun reponseHorlogeLongue() = reponse("47-reponse-minuteur-long", Appearance.DARK, "minuteur de vingt et une heures quinze", "Minuteur, 21 heures 15.", com.nico.assistant.ia.savoir.Carte.Horloge("21:15:00", "Minuteur"))

    private fun discussion() = com.nico.assistant.core.discussion.Discussion.de(app).apply {
        vider()
        ajouter("salut, tu fais quoi de beau ?", "Je t'attendais, Nico. Une question, une idée ?")
        ajouter("mets un réveil à 7 h demain", "Réveil demain, 7 heures.", cartes = listOf(com.nico.assistant.ia.savoir.Carte.Horloge("07:00", "Réveil")))
        ajouter(
            "c'est quoi un bouc émissaire ? donne-moi un exemple et explique d'où ça vient",
            "Un bouc émissaire est quelqu'un qu'on accuse à la place des vrais responsables.",
            "Un **bouc émissaire** est quelqu'un qu'on accuse **à la place** des vrais responsables.\n- Exemple : une équipe perd, et tout le monde s'en prend au gardien\n- Origine : un **rite ancien** où un bouc emportait les fautes du groupe"
        )
    }

    private fun parEcrit(nom: String, appearance: Appearance, etat: AssistantState, pleine: Boolean = false, demande: String = "", garder: Boolean = true, actif: Boolean = etat !is AssistantState.Listening, voix: Boolean = true, texteVisible: Boolean = true, remplir: (() -> Unit)? = null) {
        if (remplir != null) remplir() else if (garder) discussion() else com.nico.assistant.core.discussion.Discussion.de(app).vider()
        com.nico.assistant.core.discussion.Discussion.ouverte.value = pleine
        capture(nom, appearance) {
            com.nico.assistant.ui.theme.IosBackground {}
            Box(Modifier.fillMaxSize()) {
                ListeningIsland(
                    state = etat, onStop = {}, onRetry = {}, onChoose = { _, _ -> }, onCreateAutomation = {},
                    ecrit = com.nico.assistant.ui.ecrire.Ecrit(actif = actif, demande = demande, voix = voix, texteVisible = texteVisible)
                )
            }
        }
        com.nico.assistant.core.discussion.Discussion.ouverte.value = false
        com.nico.assistant.core.discussion.Discussion.historiqueOuvert.value = false
    }

    private fun anciennes() = com.nico.assistant.core.discussion.Discussion.de(app).apply {
        discussion()
        nouvelle()
        ajouter("une idée de repas pour ce soir avec des pâtes", "Des pâtes au citron et parmesan : dix minutes, et presque rien à acheter.")
        nouvelle()
        ajouter("comment on calcule un pourcentage", "Tu divises la partie par le total, puis tu multiplies par 100.")
    }

    @Test
    fun ecrireHistorique() {
        com.nico.assistant.core.discussion.Discussion.historiqueOuvert.value = true
        parEcrit("99a-historique-sombre", Appearance.DARK, AssistantState.Ecriture(), pleine = true, remplir = ::anciennes)
    }

    @Test
    fun ecrirePageBlanche() = parEcrit("99b-page-blanche-clair", Appearance.LIGHT, AssistantState.Ecriture(), pleine = true, remplir = { anciennes().nouvelle() })

    private val ecrite = AssistantState.Answered(
        "c'est quoi un bouc émissaire", "Un bouc émissaire est quelqu'un qu'on accuse à la place des vrais responsables.", emptyList(), "Gemini", followUp = true,
        riche = "Un **bouc émissaire** est quelqu'un qu'on accuse **à la place** des vrais responsables."
    )

    @Test fun ecrireCarte() = parEcrit("80-ecrire-carte-sombre", Appearance.DARK, AssistantState.Ecriture())
    @Test fun ecrireCorriger() = parEcrit("81-ecrire-corriger-clair", Appearance.LIGHT, AssistantState.Ecriture("c'est quoi un bouquet misère", malEntendu = true))
    @Test fun ecrireReponse() = parEcrit("82-ecrire-reponse-sombre", Appearance.DARK, ecrite)
    @Test fun ecrireReponseClair() = parEcrit("83-ecrire-reponse-clair", Appearance.LIGHT, ecrite)
    @Test fun ecrireEcoute() = parEcrit("84-ecrire-depuis-ecoute", Appearance.DARK, AssistantState.Listening("mets un", 3f))
    @Test fun ecrirePleine() = parEcrit("85-ecrire-discussion-sombre", Appearance.DARK, ecrite, pleine = true)
    @Test fun ecrirePleineClair() = parEcrit("86-ecrire-discussion-clair", Appearance.LIGHT, AssistantState.Thinking("et le lien avec Pythagore ?", "Gemini"), pleine = true)
    @Test fun ecrirePleineVide() = parEcrit("87-ecrire-discussion-vide", Appearance.DARK, AssistantState.Ecriture(), pleine = true, garder = false)
    @Test fun ecrireQuestion() = parEcrit("88-ecrire-question", Appearance.LIGHT, AssistantState.Confirming("appelle papa", "J'appelle Papa ?", "06 11 11 11 11"))
    @Test fun ecrireQuestionPleine() = parEcrit("89-ecrire-question-pleine", Appearance.DARK, AssistantState.Confirming("appelle papa", "J'appelle Papa ?", "06 11 11 11 11"), pleine = true)

    private val dite = ecrite.copy(enCours = true, followUp = false)

    @Test fun modeVoix() = parEcrit("92-mode-voix-sombre", Appearance.DARK, AssistantState.Listening("", 3f))
    @Test fun modeTexte() = parEcrit("93-mode-texte-clair", Appearance.LIGHT, AssistantState.Listening("", 3f), voix = false)
    @Test fun modeEcrire() = parEcrit("94-mode-ecrire-clair", Appearance.LIGHT, AssistantState.Ecriture())
    @Test fun voixAvecTexte() = parEcrit("95-voix-avec-texte", Appearance.DARK, dite, actif = false)
    @Test fun voixSansTexte() = parEcrit("96-voix-sans-texte", Appearance.DARK, dite, actif = false, texteVisible = false)
    @Test fun voixSansTexteClair() = parEcrit("97-voix-sans-texte-clair", Appearance.LIGHT, dite, actif = false, texteVisible = false)

    @Test
    fun reglagesModes() = capture("98-reglages-modes", Appearance.LIGHT) {
        com.nico.assistant.ui.theme.IosBackground { androidx.compose.foundation.layout.Column(Modifier.padding(top = 60.dp)) { com.nico.assistant.ui.ia.SectionModes() } }
    }

    private fun widgets(nom: String, appearance: Appearance) = capture(nom, appearance) {
        @Composable
        fun Poser(dessin: Int, x: Int, y: Int, l: Int, h: Int) = androidx.compose.ui.viewinterop.AndroidView(
            { android.view.LayoutInflater.from(it).inflate(dessin, null) }, Modifier.padding(start = x.dp, top = y.dp).size(l.dp, h.dp)
        )
        Box(Modifier.fillMaxSize().background(if (appearance == Appearance.DARK) Color(0xFF101418) else Color(0xFFD5D9DC))) {
            Poser(com.nico.assistant.R.layout.widget_ecrire, 20, 40, 350, 74)
            Poser(com.nico.assistant.R.layout.widget_parler, 20, 140, 168, 73)
            Poser(com.nico.assistant.R.layout.widget_parler, 205, 140, 142, 60)
            Poser(com.nico.assistant.R.layout.widget_parler_grand, 20, 240, 168, 168)
            Poser(com.nico.assistant.R.layout.widget_parler_orbe, 220, 260, 72, 72)
        }
    }

    @Test
    @Config(qualifiers = "+notnight")
    fun widgetsClair() = widgets("90-widgets-clair", Appearance.LIGHT)

    @Test
    @Config(qualifiers = "+night")
    fun widgetsSombre() = widgets("91-widgets-sombre", Appearance.DARK)

    @Test
    fun iaConfirmation() = capture("11-ia-confirmation-clair", Appearance.LIGHT) {
        com.nico.assistant.ui.theme.IosBackground {
            ListeningIsland(
                state = AssistantState.Confirming("vide le cache", "Je lance « Commande shell » : pm trim-caches 1G ?"),
                onStop = {}, onRetry = {}, onChoose = { _, _ -> }, onCreateAutomation = {}
            )
        }
    }

    @Test
    fun accordReecoute() = capture("46-accord-reecoute", Appearance.DARK) {
        com.nico.assistant.ui.theme.IosBackground {
            ListeningIsland(
                state = AssistantState.Confirming("bouquet misère", com.nico.assistant.core.pipeline.AssistantPipeline.DEMANDE_REECOUTE, com.nico.assistant.core.pipeline.AssistantPipeline.DETAIL_REECOUTE),
                onStop = {}, onRetry = {}, onChoose = { _, _ -> }, onCreateAutomation = {}
            )
        }
    }

    /** Un tableau de la présentation, à plusieurs instants : un film se relit image par image. */
    private fun tableau(tableau: com.nico.assistant.ui.accueil.Tableau, vararg instants: Int, clair: Boolean = false) {
        val instant = androidx.compose.runtime.mutableFloatStateOf(instants.first().toFloat())
        compose.mainClock.autoAdvance = false
        compose.setContent {
            NicoAssistantTheme(if (clair) Appearance.LIGHT else Appearance.DARK) {
                androidx.compose.runtime.CompositionLocalProvider(com.nico.assistant.ui.accueil.LocalInstantFige provides instant.floatValue) {
                    com.nico.assistant.ui.theme.IosBackground {
                        Box(Modifier.padding(top = 70.dp)) { com.nico.assistant.ui.accueil.PagePresentation(tableau, "Talos") }
                    }
                }
            }
        }
        for (ms in instants) {
            compose.runOnUiThread {
                instant.floatValue = ms.toFloat()
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            }
            compose.mainClock.advanceTimeBy(1_000)
            val vue = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(vue.width, vue.height, Bitmap.Config.ARGB_8888)
            dessinerCommeUnTelephone(vue, bitmap)
            val dossier = File("build/captures/film").apply { mkdirs() }
            File(dossier, "${tableau.ordinal + 1}-${tableau.name.lowercase()}-${if (clair) "clair-" else ""}${"%05d".format(ms)}.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun film1() = tableau(com.nico.assistant.ui.accueil.Tableau.NAISSANCE, 600, 1_120, 1_500, 2_300, 5_000)
    @Test fun film2() = tableau(com.nico.assistant.ui.accueil.Tableau.PARLER, 700, 1_500, 2_350, 3_400, 7_600)
    @Test fun film3() = tableau(com.nico.assistant.ui.accueil.Tableau.APPELER, 800, 2_200, 4_150, 4_300, 5_400, 7_600)
    @Test fun film4() = tableau(com.nico.assistant.ui.accueil.Tableau.RACCOURCI, 900, 2_100, 3_100, 3_900, 5_200)
    @Test fun film5() = tableau(com.nico.assistant.ui.accueil.Tableau.IDEE, 500, 1_400, 2_900, 3_900, 5_000)
    @Test fun film6() = tableau(com.nico.assistant.ui.accueil.Tableau.CHEZ_TOI, 600, 1_200, 1_900, 2_300, 4_500)
    @Test fun filmClair1() = tableau(com.nico.assistant.ui.accueil.Tableau.NAISSANCE, 5_000, clair = true)
    @Test fun filmClair3() = tableau(com.nico.assistant.ui.accueil.Tableau.APPELER, 2_200, clair = true)
    @Test fun filmClair4() = tableau(com.nico.assistant.ui.accueil.Tableau.RACCOURCI, 5_200, clair = true)
    @Test fun filmClair5() = tableau(com.nico.assistant.ui.accueil.Tableau.IDEE, 2_900, clair = true)

    private fun etapeAccueil(nom: String, etape: Int, appearance: Appearance = Appearance.DARK) = capture(nom, appearance) {
        com.nico.assistant.ui.ia.AccueilIaScreen(onTerminer = {}, onEssayer = {}, onRequestPermission = {}, depart = etape)
    }

    @Test fun accueil6() = etapeAccueil("70-accueil-autorisations", 6)
    @Test fun accueil7() = etapeAccueil("71-accueil-appel", 7)
    @Test fun accueil9() = etapeAccueil("72-accueil-intelligence", 9, Appearance.LIGHT)
    @Test fun accueil10() = etapeAccueil("73-accueil-cle", 10)
    @Test fun accueil11() = etapeAccueil("74-accueil-pret", 11)

    @Test
    fun iaAccueil() = capture("12-ia-accueil-sombre", Appearance.DARK) {
        com.nico.assistant.ui.ia.AccueilIaScreen(onTerminer = {}, onEssayer = {}, onRequestPermission = {})
    }

    @Test
    fun iaReglages() = capture("13-ia-reglages-clair", Appearance.LIGHT) {
        com.nico.assistant.ui.ia.ReglagesIaScreen(onBack = {}, onDiscuter = {})
    }

    @Test
    fun iaRythme() = capture("16-ia-rythme-sombre", Appearance.DARK) {
        com.nico.assistant.ui.theme.IosBackground {
            androidx.compose.foundation.layout.Column(Modifier.padding(top = 60.dp)) {
                com.nico.assistant.ui.ia.SectionRythme(com.nico.assistant.ia.ReglagesIa(app))
            }
        }
    }

    @Test
    fun iaReponseEnCours() = capture("17-ia-reponse-en-cours", Appearance.LIGHT) {
        com.nico.assistant.ui.theme.IosBackground {}
        Box(Modifier.fillMaxSize()) {
            ListeningIsland(
                state = AssistantState.Answered("la tour eiffel", "La tour Eiffel mesure trois cent trente mètres.", emptyList(), "Gemini", followUp = false, enCours = true),
                onStop = {}, onRetry = {}, onChoose = { _, _ -> }, onCreateAutomation = {}
            )
        }
    }

    @Test
    fun reglagesTalosVoixApprise() {
        java.io.File(app.noBackupFilesDir, "voix").mkdirs()
        listOf("moi.bin", "HEY_JARVIS.bin").forEach { java.io.File(app.noBackupFilesDir, "voix/$it").writeText("x") }
        com.nico.assistant.prefs.Prefs(app).partageMicro = "MOTEUR"
        capture("21-talos-voix-apprise", Appearance.DARK) { TalosSetupScreen(onBack = {}, onRequestPermission = {}) }
    }

    @Test
    fun voixFin() = apprentissage(
        "22-voix-fin-clair", Appearance.LIGHT,
        com.nico.assistant.ui.settings.EtapeVoix.Fin(true, com.nico.assistant.ui.settings.MESSAGE_CONNU), 0f
    )

    @Test
    fun voixPhrase() = apprentissage("18-voix-phrase-sombre", Appearance.DARK, com.nico.assistant.ui.settings.EtapeVoix.Phrase(1), 0.5f)

    @Test
    fun voixAccueil() = apprentissage("19-voix-accueil-clair", Appearance.LIGHT, com.nico.assistant.ui.settings.EtapeVoix.Presentation, 0f)

    @Test
    fun voixARedire() = apprentissage(
        "20-voix-a-redire-sombre", Appearance.DARK,
        com.nico.assistant.ui.settings.EtapeVoix.Phrase(7, "Je n'ai rien entendu. Vas-y quand tu veux.", ecoute = false), 0f
    )

    private fun apprentissage(nom: String, appearance: Appearance, etape: com.nico.assistant.ui.settings.EtapeVoix, niveau: Float) =
        capture(nom, appearance) {
            com.nico.assistant.ui.settings.ContenuApprendreVoix(
                etape, niveau, "Talos", com.nico.assistant.core.wake.ApprentissageVoix.phrases("Talos"), onCommencer = {}, onBack = {}
            )
        }

    @Test
    fun icone() = capture("09-icone", Appearance.DARK) {
        androidx.compose.foundation.layout.Row(Modifier.padding(24.dp)) {
            for (taille in listOf(180, 96, 48)) {
                Box(
                    Modifier.size(taille.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape((taille * 0.23f).dp))
                ) {
                    androidx.compose.foundation.Image(
                        androidx.compose.ui.res.painterResource(com.nico.assistant.R.drawable.ic_launcher_background), null,
                        Modifier.matchParentSize().scale(1.5f)
                    )
                    androidx.compose.foundation.Image(
                        androidx.compose.ui.res.painterResource(com.nico.assistant.R.drawable.ic_launcher_foreground), null,
                        Modifier.matchParentSize().scale(1.5f)
                    )
                }
                androidx.compose.foundation.layout.Spacer(Modifier.size(24.dp))
            }
        }
    }

    // --- Propositions ----------------------------------------------------------

    private fun proposition(
        nom: String, appearance: Appearance, carte: com.nico.assistant.propositions.Carte,
        agrandie: Boolean = false, ecoute: Boolean = false
    ) = capture(nom, appearance) {
        com.nico.assistant.ui.theme.IosBackground {
            com.nico.assistant.ui.propositions.CarteProposition(
                carte, agrandie, ecoute, enCours = false, onAgrandir = {}, onRepondre = { _, _, _ -> },
                modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 40.dp)
            )
        }
    }

    private fun demande(s: com.nico.assistant.propositions.Situation, details: com.nico.assistant.propositions.Details = com.nico.assistant.propositions.Details()) =
        com.nico.assistant.propositions.Carte.Demande(s, s.possibles.sorted(), s.parDefaut, details)

    @Test
    fun propositionAvion() = proposition("23-prop-avion-clair", Appearance.LIGHT, demande(com.nico.assistant.propositions.Situation.AVION))

    @Test
    fun propositionEcoute() = proposition("24-prop-ecoute-sombre", Appearance.DARK, demande(com.nico.assistant.propositions.Situation.CASQUE), ecoute = true)

    @Test
    fun propositionNuit() = proposition(
        "25-prop-nuit-agrandie-sombre", Appearance.DARK,
        demande(com.nico.assistant.propositions.Situation.NUIT, com.nico.assistant.propositions.Details(heure = 6, minute = 45, jours = (1..5).toSet())), agrandie = true
    )

    @Test
    fun propositionNuitClaire() = proposition("26-prop-nuit-agrandie-clair", Appearance.LIGHT, demande(com.nico.assistant.propositions.Situation.NUIT), agrandie = true)

    @Test
    fun propositionFaite() = proposition(
        "27-prop-fait-sombre", Appearance.DARK,
        com.nico.assistant.propositions.Carte.Fait(com.nico.assistant.propositions.Situation.AVION, "C'est fait", "Silencieux · Ne pas déranger", annulable = true)
    )

    @Test
    fun reglagesPropositions() = capture("28-prop-reglages-sombre", Appearance.DARK) {
        com.nico.assistant.ui.propositions.PropositionsScreen(onBack = {}, onOuvrirEcoute = {}, onRequestPermission = {})
    }

    @Test
    fun reglagesSituation() = capture("29-prop-situation-clair", Appearance.LIGHT) {
        com.nico.assistant.ui.theme.IosBackground {
            androidx.compose.foundation.layout.Column(Modifier.padding(top = 50.dp)) {
                com.nico.assistant.ui.propositions.ContenuSituation(
                    com.nico.assistant.propositions.Situation.NUIT, com.nico.assistant.propositions.ReglagesPropositions(app), onEssayer = {}
                )
            }
        }
    }

    @Test
    fun accueilPropositions() = capture("30-prop-accueil-sombre", Appearance.DARK) {
        com.nico.assistant.ui.theme.IosBackground {
            androidx.compose.foundation.layout.Column(Modifier.padding(top = 60.dp)) { com.nico.assistant.ui.propositions.SectionPropositions() }
        }
    }

    @Test
    fun quoiDeNeufSombre() = capture("31-neuf-sombre", Appearance.DARK) { com.nico.assistant.ui.nouveautes.QuoiDeNeufScreen(onFermer = {}) }

    @Test
    fun quoiDeNeufClair() = capture("32-neuf-clair", Appearance.LIGHT) { com.nico.assistant.ui.nouveautes.QuoiDeNeufScreen(onFermer = {}) }

    @Test
    fun quoiDeNeufMilieu() = capture("33-neuf-milieu", Appearance.DARK, plusMs = 3_000) { com.nico.assistant.ui.nouveautes.QuoiDeNeufScreen(onFermer = {}) }

    /** Un téléphone qui a une clé Gemini et assez de mémoire : tout ce qui se propose se voit. */
    private fun bienEquipe() {
        com.nico.assistant.ia.ReglagesIa(app).cleGemini = "CLE"
        org.robolectric.Shadows.shadowOf(app.getSystemService(android.app.ActivityManager::class.java)).setMemoryInfo(android.app.ActivityManager.MemoryInfo().apply { totalMem = 12_000_000_000; availMem = 5_000_000_000 })
    }

    @Test
    fun quoiDeNeufFini() {
        bienEquipe()
        capture("34-neuf-fini", Appearance.DARK, plusMs = 9_000) { com.nico.assistant.ui.nouveautes.QuoiDeNeufScreen(onFermer = {}) }
    }

    @Test
    fun comprehension() {
        bienEquipe()
        com.nico.assistant.ia.ReglagesIa(app).reecoute = com.nico.assistant.ia.ChoixReecoute.OUI
        capture("36-comprehension-sombre", Appearance.DARK) {
            com.nico.assistant.ui.theme.IosBackground {
                androidx.compose.foundation.layout.Column(Modifier.padding(top = 40.dp)) {
                    com.nico.assistant.ui.ia.SectionEcoute()
                    com.nico.assistant.ui.ia.SectionRythme(com.nico.assistant.ia.ReglagesIa(app))
                }
            }
        }
    }

    @Test
    fun comprehensionGoogle() {
        bienEquipe()
        com.nico.assistant.ia.ReglagesIa(app).ecoute = com.nico.assistant.ia.ChoixEcoute.TOUJOURS
        com.nico.assistant.core.noms.Reentendus.de(app).retenir("bouquet misère", "Bouc émissaire")
        capture("36-comprehension-google", Appearance.LIGHT) {
            com.nico.assistant.ui.theme.IosBackground {
                androidx.compose.foundation.layout.Column(Modifier.padding(top = 40.dp)) { com.nico.assistant.ui.ia.SectionEcoute() }
            }
        }
    }

    @Test
    fun ncos() = capture("35-ncos-sombre", Appearance.DARK) {
        com.nico.assistant.ui.theme.IosBackground {
            androidx.compose.foundation.layout.Column(Modifier.padding(top = 60.dp)) {
                com.nico.assistant.ui.ncos.ListeNcos(
                    mapOf(
                        com.nico.assistant.ncos.AppNcos.DIAL to com.nico.assistant.ncos.EtatNcos.PRETE,
                        com.nico.assistant.ncos.AppNcos.PING to com.nico.assistant.ncos.EtatNcos.A_AUTORISER,
                        com.nico.assistant.ncos.AppNcos.BRUME to com.nico.assistant.ncos.EtatNcos.A_METTRE_A_JOUR,
                        com.nico.assistant.ncos.AppNcos.CLOCK to com.nico.assistant.ncos.EtatNcos.ABSENTE
                    )
                ) { _, _ -> }
            }
        }
    }

    @Test
    fun maVoix() = capture("36-ma-voix-sombre", Appearance.DARK) {
        com.nico.assistant.ia.ReglagesIa(app).prenom = "Nico"
        com.nico.assistant.ia.ReglagesIa(app).reecoute = com.nico.assistant.ia.ChoixReecoute.OUI
        com.nico.assistant.core.noms.Reentendus.de(app).retenir("bouquet misère", "Bouc émissaire")
        com.nico.assistant.ui.theme.IosBackground {
            androidx.compose.foundation.layout.Column(Modifier.padding(top = 40.dp)) {
                com.nico.assistant.ui.ia.SectionMaVoix(apprise = false) {}
                com.nico.assistant.ui.ia.SectionEcoute()
                com.nico.assistant.ui.ia.SectionToi(com.nico.assistant.ia.ReglagesIa(app))
            }
        }
    }

    private fun connaissance(nom: String, etape: com.nico.assistant.ui.connaissance.EtapeConnaissance) = capture(nom, Appearance.DARK) {
        com.nico.assistant.ui.connaissance.ContenuConnaissance(etape, 5f, {}, {}, {}, {}, {}, {})
    }

    @Test
    fun connaissanceQuestion() = connaissance("37-connaissance", com.nico.assistant.ui.connaissance.EtapeConnaissance.Discussion(2, "Pas mal ! Et tes amis, ils s'appellent comment ?", "mon meilleur pote c'est Deklan", ecoute = true))

    @Test
    fun connaissanceBilan() = connaissance("38-connaissance-bilan", com.nico.assistant.ui.connaissance.EtapeConnaissance.Bilan(listOf("Nico est en terminale CIEL", "Le meilleur ami de Nico s'appelle des clans et ils jouent souvent ensemble le soir", "Nico aime les montres").map { it to it }))

    @Test
    fun confiance() = capture("39-confiance", Appearance.DARK) {
        com.nico.assistant.ui.theme.IosBackground {
            androidx.compose.foundation.layout.Column(Modifier.padding(top = 60.dp)) {
                com.nico.assistant.ui.settings.SectionConfiance(
                    0.85f,
                    listOf(
                        com.nico.assistant.core.wake.JournalReveils.Ligne(1_800_000_000_000, 0.94f, com.nico.assistant.core.wake.JournalReveils.Suite.REVEIL),
                        com.nico.assistant.core.wake.JournalReveils.Ligne(1_800_000_600_000, 0.87f, com.nico.assistant.core.wake.JournalReveils.Suite.RIEN),
                        com.nico.assistant.core.wake.JournalReveils.Ligne(1_800_001_600_000, 0.74f, com.nico.assistant.core.wake.JournalReveils.Suite.REFUS)
                    ), {}, {}
                )
            }
        }
    }

    @Test
    fun autorisations() = capture("40-autorisations", Appearance.DARK) {
        com.nico.assistant.ui.theme.IosBackground {
            androidx.compose.foundation.layout.Column(Modifier.padding(top = 50.dp)) {
                com.nico.assistant.ui.settings.ListeAutorisations(
                    setOf(com.nico.assistant.ui.settings.Permission.MICRO, com.nico.assistant.ui.settings.Permission.NOTIFICATIONS), {}, {}, {}
                )
            }
        }
    }

    @Test
    fun copieKeep() {
        capture("copie-keep", Appearance.DARK) { com.nico.assistant.ui.ncos.EcranCopieKeep(com.nico.assistant.ui.ncos.EtapeKeep.PRET, {}, {}, {}) }
    }

    @Test
    fun copieKeepRatee() = capture("copie-keep-ratee", Appearance.LIGHT) {
        com.nico.assistant.ui.ncos.EcranCopieKeep(com.nico.assistant.ui.ncos.EtapeKeep.RATE, {}, {}, {})
    }

    @Test
    fun lectureNote() = capture("lecture-note", Appearance.DARK) {
        com.nico.assistant.ui.ncos.CarteLecture("Pare-feux", "Les règles se lisent de haut en bas. La première qui correspond gagne.", null) {}
    }
}
