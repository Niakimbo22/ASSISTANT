package com.nico.assistant.ui

import android.app.Application
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.test.core.app.ApplicationProvider
import com.nico.assistant.action.ActionType
import com.nico.assistant.apps.AppEntry
import com.nico.assistant.core.condition.ConditionSpecs
import com.nico.assistant.core.creation.Creation
import com.nico.assistant.core.creation.Idee
import com.nico.assistant.core.moteur.ContactTel
import com.nico.assistant.core.moteur.Instant
import com.nico.assistant.core.moteur.MoteurInterne
import com.nico.assistant.core.moteur.Repertoire
import com.nico.assistant.core.session.MicArbiter
import com.nico.assistant.core.wake.WakeEngine
import com.nico.assistant.data.db.ExecutionLogEntity
import com.nico.assistant.data.model.ActionSpec
import com.nico.assistant.ia.Cerveau
import com.nico.assistant.ia.OutilIa
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.ia.Reponse
import com.nico.assistant.ia.ResultatOutil
import com.nico.assistant.ia.SessionCerveau
import com.nico.assistant.ui.accueil.DEMOS
import androidx.compose.ui.test.performTextReplacement
import com.nico.assistant.core.recette.choix
import com.nico.assistant.ui.actionpicker.ActionPickerSheet
import com.nico.assistant.ui.assist.AssistActivity
import com.nico.assistant.ui.connaissance.ConnaissanceViewModel
import com.nico.assistant.ui.connaissance.EtapeConnaissance
import com.nico.assistant.ui.editor.EditorScreen
import com.nico.assistant.ui.editor.EditorViewModel
import com.nico.assistant.ui.ia.AccueilIaScreen
import com.nico.assistant.ui.ia.SectionGemini
import com.nico.assistant.ui.list.AutomationListViewModel
import com.nico.assistant.ui.list.AutomationTemplates
import com.nico.assistant.ui.logs.LogRow
import com.nico.assistant.ui.settings.SectionConfiance
import com.nico.assistant.ui.theme.IosAccessory
import com.nico.assistant.ui.theme.IosRow
import com.nico.assistant.ui.theme.IosSlider
import com.nico.assistant.ui.theme.NicoAssistantTheme
import kotlinx.coroutines.channels.Channel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp")
class InterfaceTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private val curseur = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)

    @Test
    fun `glisser puis relacher enregistre la nouvelle confiance`() {
        var enregistree: Float? = null
        compose.setContent {
            var confiance by remember { mutableStateOf(WakeEngine.CONFIANCE_MIN) }
            NicoAssistantTheme {
                Column { SectionConfiance(confiance, emptyList(), { confiance = it }) { enregistree = it } }
            }
        }
        compose.onNode(curseur).performTouchInput { swipeRight(startX = 0f, endX = right) }
        compose.runOnIdle { assertEquals(WakeEngine.CONFIANCE_MAX, enregistree!!, 0.001f) }
    }

    @Test
    fun `un simple toucher enregistre la valeur touchee`() {
        var enregistree: Float? = null
        compose.setContent {
            var confiance by remember { mutableStateOf(WakeEngine.CONFIANCE_MIN) }
            NicoAssistantTheme {
                Column { SectionConfiance(confiance, emptyList(), { confiance = it }) { enregistree = it } }
            }
        }
        compose.onNode(curseur).performTouchInput { click(centerRight) }
        compose.runOnIdle { assertEquals(WakeEngine.CONFIANCE_MAX, enregistree!!, 0.001f) }
    }

    @Test
    fun `le curseur appelle les dernieres actions et se regle par la lecture d ecran`() {
        var version by mutableStateOf("ancienne")
        var recue = ""
        compose.setContent {
            val v = version
            NicoAssistantTheme { IosSlider(0.5f, {}, onValueChangeFinished = { recue = v }) }
        }
        version = "nouvelle"
        compose.waitForIdle()
        compose.onNode(curseur).performTouchInput { swipeRight() }
        compose.runOnIdle { assertEquals("nouvelle", recue) }
        recue = ""
        compose.onNode(curseur).performSemanticsAction(SemanticsActions.SetProgress) { it(0.8f) }
        compose.runOnIdle { assertEquals("nouvelle", recue) }
    }

    @Test
    fun `une ligne a interrupteur est annoncee avec son nom et son etat`() {
        compose.setContent {
            var coche by remember { mutableStateOf(false) }
            NicoAssistantTheme { IosRow("Son au réveil", accessory = IosAccessory.Switch(coche) { coche = it }) }
        }
        val ligne = compose.onNodeWithText("Son au réveil")
        ligne.assertIsOff()
        assertEquals(Role.Switch, ligne.fetchSemanticsNode().config[SemanticsProperties.Role])
        ligne.performClick()
        ligne.assertIsOn()
    }

    @Test
    fun `l historique ne montre jamais de code interne`() {
        fun ligne(reussi: Boolean, raison: String?) =
            LogRow(ExecutionLogEntity(heardText = "x", matchScore = 0f, success = reussi, errorMessage = raison), null, "")

        assertEquals("Sur le téléphone", ligne(true, null).title)
        assertEquals("Pas compris", ligne(false, "NoMatch").title)
        assertNull(ligne(false, "NoMatch").raison)
        assertEquals("Raté", ligne(false, "Micro indisponible").title)
        assertEquals("Micro indisponible", ligne(false, "Micro indisponible").raison)
    }

    @Test
    fun `les jours se lisent en francais et se stockent comme avant`() {
        assertEquals(setOf(1, 2, 3), ConditionSpecs.joursDe("MON, tue,WED"))
        assertEquals("MON,TUE,SUN", ConditionSpecs.codesDe(setOf(7, 2, 1)))
        assertEquals("Lun, mar, mer", ConditionSpecs.resumeJours("MON,TUE,WED"))
        assertEquals("Tous les jours", ConditionSpecs.resumeJours(""))
    }

    @Test
    fun `l editeur sait qu un brouillon a ete modifie`() {
        val editeur = EditorViewModel(app)
        editeur.load(null, initialPhrase = "bonne nuit")
        assertFalse(editeur.modifie)
        editeur.saisie = "dors"
        assertTrue(editeur.modifie)
        editeur.load(null)
        assertFalse(editeur.modifie)
        editeur.setName("Nuit")
        assertTrue(editeur.modifie)
    }

    @Test
    fun `une phrase suffit a remplir le raccourci`() {
        val editeur = EditorViewModel(app)
        editeur.load(null)
        editeur.createur = { Creation(Idee("bonne nuit", listOf(ActionSpec(type = ActionType.SET_VOLUME))), "Je n'ai pas compris « le café ».") }
        compose.setContent { NicoAssistantTheme { EditorScreen(viewModel = editeur, wakeWord = "Talos", onBack = {}) } }
        // L'orbe tourne sans fin : l'horloge avance à la main.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Dis-moi ce que tu veux").assertExists()
        compose.runOnUiThread {
            editeur.description = "quand je dis bonne nuit coupe le son et le café"
            editeur.composer()
        }
        shadowOf(android.os.Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(listOf("bonne nuit"), editeur.draft.value.phrases)
        assertEquals("", editeur.description)
        compose.onNodeWithText("« bonne nuit »").assertExists()
        compose.onNodeWithText("Je n'ai pas compris « le café ».").assertExists()
        compose.onNodeWithText("Créer").assertExists()
    }

    @Test
    fun `une question se retouche a la main`() {
        val reveil = ActionSpec(type = ActionType.SET_ALARM, params = mapOf("time" to "07:30"))
        var rendue: ActionSpec? = null
        val depart = com.nico.assistant.core.recette.question("Où ?", listOf(com.nico.assistant.core.recette.Choix(listOf("ici"), listOf(reveil)), com.nico.assistant.core.recette.Choix(listOf("là"))))
        compose.setContent { NicoAssistantTheme { com.nico.assistant.ui.editor.QuestionSheet(depart, emptyList(), { true }, { rendue = it }, {}) } }
        compose.onNodeWithText("Réveil").assertExists()
        compose.onNodeWithText("là").performTextReplacement("là-bas, loin")
        compose.onNodeWithText("OK").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        val choix = rendue!!.choix
        assertEquals(listOf("là-bas", "loin"), choix[1].si)
        assertEquals("07:30", choix[0].actions.single().params["time"])
    }

    @Test
    fun `premier lancement, la presentation puis l indispensable`() {
        val reglages = ReglagesIa(app)
        var fini = false
        compose.mainClock.autoAdvance = false
        compose.setContent { NicoAssistantTheme { AccueilIaScreen(onTerminer = { fini = true }, onEssayer = {}, onRequestPermission = {}) } }
        fun toucher(texte: String) {
            compose.onNodeWithText(texte).performClick()
            compose.mainClock.advanceTimeBy(1_500)
        }
        compose.mainClock.advanceTimeBy(4_000)
        compose.onNodeWithText("Je suis Talos").assertExists()
        toucher("Montre-moi")
        compose.onNodeWithText("Parle-moi normalement").assertExists()
        // « Passer » saute les images, pas les autorisations.
        toucher("Passer")
        compose.onNodeWithText("J'ai besoin de ton accord").assertExists()
        assertFalse(reglages.accueilVu)
        toucher("Continuer")
        compose.onNodeWithText("Comment tu m'appelles ?").assertExists()
        toucher("Continuer")
        toucher("Continuer")
        compose.onNodeWithText("Pour répondre à tout").assertExists()
        toucher("Continuer")
        toucher("Plus tard")
        compose.onNodeWithText("Régler le reste").assertExists()
        toucher("Régler le reste")
        compose.onNodeWithText("Apprendre ma voix").assertExists()
        toucher("Passer")
        assertTrue(fini)
        assertTrue(reglages.accueilVu)
    }

    @Test
    fun `les phrases montrees sont vraiment comprises`() {
        val moteur = MoteurInterne(object : Repertoire {
            override fun contacts() = listOf(ContactTel("Maman", "0622222222"))
            override fun applis() = emptyList<AppEntry>()
            override fun musique(): String? = null
        })
        val types = DEMOS.map { d -> moteur.comprendre(d.dit, emptyList(), Instant(1_766_000_000_000, 50))?.commandes?.singleOrNull()?.type }
        assertEquals(listOf(ActionType.SET_ALARM, ActionType.SEND_SMS, ActionType.TOGGLE_TORCH), types)
    }

    @Test
    fun `la liste montre l utile d abord, le reste sur demande`() {
        compose.setContent { NicoAssistantTheme { ActionPickerSheet(null, emptyList(), { true }, {}, {}) } }
        compose.onNodeWithText("Les plus utiles").assertExists()
        compose.onNodeWithText("Applications").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performTextInput("capture")
        compose.onNodeWithText("Les plus utiles").assertDoesNotExist()
        compose.onNodeWithText("Pilotage de l'écran", substring = true, ignoreCase = true).assertExists()
    }

    @Test
    fun `la dictee emprunte le micro puis le rend`() {
        var pauses = 0
        var reprises = 0
        val ecoute = object : MicArbiter.Holder {
            override fun pause() { pauses++ }
            override fun resume() { reprises++ }
        }
        MicArbiter.register(ecoute)
        try {
            val editeur = EditorViewModel(app)
            editeur.toggleDictation()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            editeur.stopDictation()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals(1, pauses)
            assertEquals(1, reprises)
        } finally {
            MicArbiter.unregister(ecoute)
        }
    }

    /** Pose toujours la même sorte de question, numérotée. */
    private class Questionneur : Cerveau {
        override val nom = "Essai"
        private var n = 1
        override suspend fun ouvrir(systeme: String, outils: List<OutilIa>) = object : SessionCerveau {
            override suspend fun envoyer(texte: String) = Reponse(texte = "Question ${++n}")
            override suspend fun rendre(resultats: List<ResultatOutil>) = Reponse(texte = "")
            override fun close() = Unit
        }
    }

    @Test
    fun `parle-moi de toi reprend a la meme question apres une pause`() {
        val modele = ConnaissanceViewModel(app)
        val reponses = Channel<String>()
        var ecoutes = 0
        modele.cerveaux = { listOf(Questionneur()) }
        modele.ecouter = { ecoutes++; reponses.receive() }
        fun avancer() = shadowOf(android.os.Looper.getMainLooper()).idle()
        fun discussion() = modele.etape as EtapeConnaissance.Discussion

        modele.commencer()
        avancer()
        reponses.trySend("Je suis étudiant")
        avancer()
        assertEquals(2, discussion().numero)

        modele.pause()
        avancer()
        val avant = ecoutes
        assertEquals("Question 2", discussion().question)
        assertFalse(discussion().ecoute)

        modele.reprendre()
        avancer()
        assertEquals(avant + 1, ecoutes)
        assertEquals("Question 2", discussion().question)
        assertEquals(2, discussion().numero)
        modele.quitter()
        avancer()
    }

    @Test
    fun `sur l ecran verrouille, le bouton power ne montre pas la carte`() {
        val carte = Robolectric.buildActivity(AssistActivity::class.java).get()
        assertTrue("le bouton power aussi, le verrou trie ensuite", carte.surVerrouillage(Intent(Intent.ACTION_ASSIST)))
        assertFalse(carte.surVerrouillage(Intent(Intent.ACTION_MAIN)))
    }

    @Test
    fun `la cle Gemini est gardee sans verifier, et vider le champ l efface`() {
        val reglages = ReglagesIa(app)
        compose.setContent { NicoAssistantTheme { Column { SectionGemini(reglages) } } }
        val champ = compose.onNode(hasSetTextAction())
        champ.performTextInput("AIzaUneCleDEssai")
        compose.runOnIdle { assertEquals("AIzaUneCleDEssai", reglages.cleGemini) }
        champ.performTextClearance()
        compose.runOnIdle { assertEquals("", reglages.cleGemini) }
        compose.onNodeWithText("Pas encore de clé").assertExists()
    }

    @Test
    fun `le bloc des suggestions reste apres un ajout, jusqu a ce qu on ait fini`() {
        val liste = AutomationListViewModel(app)
        assertNull(liste.totals.value)
        liste.createFromTemplate(AutomationTemplates.all().first())
        assertEquals(setOf(AutomationTemplates.all().first().name), liste.ajoutees.value)
        liste.finirAjout()
        assertTrue(liste.ajoutees.value.isEmpty())
    }
}
