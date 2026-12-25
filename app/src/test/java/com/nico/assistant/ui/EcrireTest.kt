package com.nico.assistant.ui

import android.app.Application
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.nico.assistant.MainActivity
import com.nico.assistant.core.discussion.Discussion
import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.core.session.AssistantSession
import com.nico.assistant.core.session.MicArbiter
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.ui.assist.AssistActivity
import com.nico.assistant.ui.nouveautes.QuoiDeNeuf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Écrire à Talos dans la vraie appli : de la barre d'accueil à la discussion relue. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp")
class EcrireTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @After
    fun ranger() {
        Discussion.ouverte.value = false
        Discussion.historiqueOuvert.value = false
        AssistantSession.cancel()
        // La session vit autant que le processus : le micro est rendu avant le test suivant.
        shadowOf(Looper.getMainLooper()).idle()
        MicArbiter.giveBack()
        Discussion.de(app).vider()
    }

    private fun avancer(jusqua: () -> Boolean = { true }) {
        repeat(60) {
            shadowOf(Looper.getMainLooper()).idle()
            compose.mainClock.advanceTimeBy(200)
            if (it > 6 && jusqua()) return
            Thread.sleep(20)
        }
        assertTrue("rien n'est arrivé : ${AssistantSession.state.value}", jusqua())
    }

    private fun champ() = compose.onNodeWithContentDescription("Écrire à Talos")

    private fun etat() = AssistantSession.state.value

    @Test
    fun `de la barre d accueil a la discussion, puis Nouvelle`() {
        ReglagesIa(app).accueilVu = true
        QuoiDeNeuf.noterVu(app)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(MainActivity::class.java).use {
            avancer()
            compose.onNodeWithText("Écris à Talos…").performClick()
            avancer { etat() is AssistantState.Ecriture }
            assertTrue(AssistantSession.ecrit.value)

            champ().performTextInput("quelle heure est-il")
            avancer()
            compose.onNodeWithContentDescription("Envoyer").performClick()
            avancer { etat() is AssistantState.Answered }
            val reponse = (etat() as AssistantState.Answered).reply
            assertEquals("quelle heure est-il", Discussion.de(app).echanges.value.single().toi)

            // La carte ne se referme pas toute seule : on n'a pas fini de lire.
            avancer()
            Thread.sleep(50)
            compose.onNodeWithContentDescription("Écouter la réponse").assertExists()

            compose.onNodeWithContentDescription("Voir toute la discussion").performClick()
            avancer { Discussion.ouverte.value }
            compose.onNodeWithText("quelle heure est-il").assertIsDisplayed()
            compose.onAllNodesWithText(reponse, substring = true).onFirst().assertExists()

            compose.onNodeWithContentDescription("Nouvelle discussion").performClick()
            avancer { Discussion.de(app).echanges.value.isEmpty() }
            compose.onNodeWithText("Écris-moi comme tu me parles").assertIsDisplayed()

            compose.onNodeWithContentDescription("Fermer la discussion").performClick()
            avancer { etat() is AssistantState.Idle }
            assertFalse(AssistantSession.ecrit.value)

            // Rangée, pas effacée : on la rouvre depuis l'historique de l'accueil.
            compose.onNodeWithContentDescription("Discussions passées").performClick()
            avancer { Discussion.historiqueOuvert.value }
            compose.onNodeWithText("Quelle heure est-il").performClick()
            avancer { Discussion.de(app).echanges.value.size == 1 }
            compose.onNodeWithText("quelle heure est-il").assertIsDisplayed()
        }
    }

    @Test
    fun `l icone Ecrire ouvre la carte sans ouvrir le micro`() {
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch<AssistActivity>(Intent(app, AssistActivity::class.java).setAction(AssistActivity.ACTION_ECRIRE)).use {
            avancer { etat() is AssistantState.Ecriture }
            champ().assertIsDisplayed()
            // Une phrase que personne ne comprend, sans IA : on peut la reprendre.
            champ().performTextInput("blablabla")
            avancer()
            compose.onNodeWithContentDescription("Envoyer").performClick()
            avancer { etat() is AssistantState.NotUnderstood }
            compose.onNodeWithText("Modifier").performClick()
            avancer { etat() is AssistantState.Ecriture }
            compose.onNodeWithText("blablabla").assertExists()
        }
    }

    @Test
    fun `changer de mode sur la carte, et il s en souvient`() {
        val prefs = Prefs(app)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch<AssistActivity>(Intent(app, AssistActivity::class.java).setAction(AssistActivity.ACTION_ECRIRE)).use {
            avancer { etat() is AssistantState.Ecriture }
            compose.onNodeWithText("Texte").performClick()
            avancer { !AssistantSession.ecrit.value }
            assertFalse(prefs.speakReplies)
        }
        prefs.speakReplies = true
    }

    @Test
    fun `ouvrir le clavier pendant l ecoute ferme le micro`() {
        AssistantSession.listen(app)
        shadowOf(Looper.getMainLooper()).idle()
        AssistantSession.clavier(app)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("${etat()}", etat() is AssistantState.Ecriture)
        assertFalse(AssistantSession.isBusy)
        // Parler à nouveau reprend la voix.
        AssistantSession.listen(app)
        assertFalse(AssistantSession.ecrit.value)
    }
}
