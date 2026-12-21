package com.nico.assistant.ui.voice

import com.nico.assistant.core.pipeline.AssistantState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LisereLumineuxTest {

    @Test
    fun `le lisere est present a chaque etape en action`() {
        assertEquals(PhaseLisere.ECOUTE, PhaseLisere.de(AssistantState.Listening()))
        assertEquals(PhaseLisere.ECOUTE, PhaseLisere.de(AssistantState.Listening(lastReply = "Il fait beau.")))
        assertEquals(PhaseLisere.TRAVAIL, PhaseLisere.de(AssistantState.Thinking("météo", "Gemini")))
        assertEquals(PhaseLisere.TRAVAIL, PhaseLisere.de(AssistantState.Running("Minuteur")))
        assertEquals(PhaseLisere.PAROLE, PhaseLisere.de(AssistantState.Answered("a", "b", emptyList(), "Gemini", true)))
        assertEquals(PhaseLisere.PAROLE, PhaseLisere.de(AssistantState.Confirming("a", "b")))
        assertNull(PhaseLisere.de(AssistantState.Idle))
        assertNull(PhaseLisere.de(AssistantState.Failed("raté")))
    }

    @Test
    fun `un niveau invalide ne fait pas disparaitre le lisere`() {
        assertEquals(0f, ampleur(Float.NaN), 0f)
        assertEquals(0f, ampleur(Float.NEGATIVE_INFINITY), 0f)
        assertEquals(0f, ampleur(-40f), 0f)
        assertEquals(1f, ampleur(10f), 0f)
    }
}
