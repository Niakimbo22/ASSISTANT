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
    fun `retire le mot mal ecrit par la dictee`() {
        for (t in listOf("Thalos allume la lampe", "Tallos, allume la lampe", "Talosse allume la lampe", "ok Thalos allume la lampe"))
            assertEquals(t, "allume la lampe", AssistantPipeline.stripWakeWord(t, mots))
        for (t in listOf("tableau de conjugaison", "talon aiguille", "Thomas allume la lampe", "taxi pour la gare", "Thalos"))
            assertEquals(t, AssistantPipeline.stripWakeWord(t, mots))
    }

    @Test
    fun `ne touche pas au reste`() {
        assertEquals("bonne nuit", AssistantPipeline.stripWakeWord("bonne nuit", mots))
        assertEquals("talosien", AssistantPipeline.stripWakeWord("talosien", mots))
        // Le mot seul : on le garde plutôt que de rendre une phrase vide.
        assertEquals("Talos", AssistantPipeline.stripWakeWord("Talos", mots))
    }
}
