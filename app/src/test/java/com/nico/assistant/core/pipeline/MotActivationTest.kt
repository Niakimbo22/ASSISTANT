package com.nico.assistant.core.pipeline

import org.junit.Assert.assertEquals
import org.junit.Test

class MotActivationTest {

    private val mots = listOf("Talos", "jarvis")

    @Test
    fun `retire le mot dit d'une traite`() {
        assertEquals("bonne nuit", AssistantPipeline.stripWakeWord("Talos, bonne nuit", mots))
        assertEquals("allume la lampe", AssistantPipeline.stripWakeWord("talos allume la lampe", mots))
        assertEquals("quelle heure il est", AssistantPipeline.stripWakeWord("Dis Jarvis quelle heure il est", mots))
    }

    @Test
    fun `ne touche pas au reste`() {
        assertEquals("bonne nuit", AssistantPipeline.stripWakeWord("bonne nuit", mots))
        assertEquals("talosien", AssistantPipeline.stripWakeWord("talosien", mots))
        // Le mot seul : on le garde plutôt que de rendre une phrase vide.
        assertEquals("Talos", AssistantPipeline.stripWakeWord("Talos", mots))
    }
}
