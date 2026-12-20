package com.nico.assistant.core.session

import com.nico.assistant.core.matching.MatchResult
import com.nico.assistant.data.model.Automation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReponseVocaleTest {

    private val nuit = MatchResult(Automation(name = "Bonne nuit"), emptyMap(), 0.6f)
    private val lampe = MatchResult(Automation(name = "Lampe torche"), emptyMap(), 0.55f)
    private val choix = listOf(nuit, lampe)

    @Test
    fun `oui prend la premiere`() {
        assertEquals(nuit, AssistantSession.pickAnswer(listOf("oui"), choix))
        assertEquals(nuit, AssistantSession.pickAnswer(listOf("Ouais"), choix))
    }

    @Test
    fun `un nom prend la candidate qui le porte`() {
        assertEquals(lampe, AssistantSession.pickAnswer(listOf("la lampe torche"), choix))
    }

    @Test
    fun `le reste annule`() {
        assertNull(AssistantSession.pickAnswer(listOf("non laisse tomber"), choix))
        assertNull(AssistantSession.pickAnswer(emptyList(), choix))
    }
}
