package com.nico.assistant.core.interruption

import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.core.session.AssistantSession
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfianceCoupureTest {

    @Test
    fun `sa voix passe, celle d un autre non`() {
        // Valeurs mesurées : médianes de la même voix et 95e centile des autres, par durée.
        for ((s, moi, autre) in listOf(Triple(0.8f, 0.54f, 0.37f), Triple(1.1f, 0.60f, 0.38f), Triple(1.5f, 0.65f, 0.43f))) {
            assertTrue(ConfianceCoupure.parLaVoix(moi, s) >= ConfianceCoupure.DEFAUT)
            assertFalse(ConfianceCoupure.parLaVoix(autre, s) >= ConfianceCoupure.DEFAUT)
        }
    }

    @Test
    fun `sans voix apprise, il faut parler pres du telephone`() {
        assertFalse(ConfianceCoupure.parLeVolume(7f) >= ConfianceCoupure.DEFAUT)
        assertTrue(ConfianceCoupure.parLeVolume(15f) >= ConfianceCoupure.DEFAUT)
    }

    private fun reponse(libre: Boolean) = AssistantState.Answered("a", "b", emptyList(), "Gemini", followUp = false, coupableALaVoix = libre)

    @Test
    fun `quitter la carte le fait taire, sauf s il vient d ouvrir une appli`() {
        assertFalse(AssistantSession.agissait(reponse(true), 60_000))
        assertFalse(AssistantSession.agissait(AssistantState.Listening(), 60_000))
        assertFalse(AssistantSession.agissait(AssistantState.Thinking("a"), 60_000))
        assertTrue(AssistantSession.agissait(reponse(false), 60_000))
        assertTrue(AssistantSession.agissait(reponse(true), 1_000))
        assertTrue(AssistantSession.agissait(AssistantState.Running("Spotify"), 60_000))
    }
}
