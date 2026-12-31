package com.nico.assistant.ui.voice

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.ui.theme.NicoAssistantTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pendant une recherche, la carte passait de la question (trois lignes) à « Je cherche sur Internet »
 * (une ligne), et retour : tout sautait. Vérifié image par image.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp")
class CarteStableTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `la question ne bouge pas pendant que Talos cherche`() {
        val question = "est-ce que tu peux me dire quel est le meilleur téléphone à moins de trois cents euros en ce moment"
        var etat by mutableStateOf<AssistantState>(AssistantState.Thinking(question))
        // L'orbe tourne sans fin : l'horloge avance à la main, sinon rien n'est jamais au repos.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            NicoAssistantTheme {
                Box(Modifier.fillMaxSize()) { ListeningIsland(etat, onStop = {}, onRetry = {}, onChoose = { _, _ -> }, onCreateAutomation = {}) }
            }
        }
        repeat(90) { compose.mainClock.advanceTimeByFrame() }
        fun place(): Rect = compose.onNodeWithText("« $question »").fetchSemanticsNode().boundsInRoot
        val depart = place()
        assertTrue("$depart", depart.height > 0)
        for (suivant in listOf(
            AssistantState.Thinking(question, "Gemini"),
            AssistantState.Running("Je cherche sur Internet", surPlace = true, heard = question),
            AssistantState.Thinking(question, "Gemini"),
            AssistantState.Running("Je cherche des images", surPlace = true, heard = question),
            AssistantState.Thinking(question, "Gemini")
        )) {
            etat = suivant
            repeat(45) {
                compose.mainClock.advanceTimeByFrame()
                assertEquals("$suivant", depart, place())
            }
            if (suivant is AssistantState.Running) assertEquals(1, compose.onAllNodesWithText("${suivant.name}…").fetchSemanticsNodes().size)
        }
    }
}
