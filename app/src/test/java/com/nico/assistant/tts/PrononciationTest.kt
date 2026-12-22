package com.nico.assistant.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrononciationTest {

    @Test
    fun `seul le nom entier change`() {
        assertEquals("Bonjour Niko, Nicolas et Niko.", Prononciation.appliquer("Bonjour Nico, Nicolas et nico.", "Nico", "Niko"))
        assertEquals("Bonjour Nico.", Prononciation.appliquer("Bonjour Nico.", "Nico", ""))
    }

    @Test
    fun `les variantes commencent par le vrai nom, sans doublon`() {
        assertEquals(listOf("Nico", "Niko", "Nicoh", "Nikoh", "Nikau"), Prononciation.variantes("Nico"))
        assertEquals("Camille", Prononciation.variantes("Camille").first())
        for (nom in listOf("Lucas", "Zoé", "Jean-Marc", "Monsieur", "")) {
            val v = Prononciation.variantes(nom)
            assertEquals(v.size, v.map { it.lowercase() }.toSet().size)
            assertTrue(nom.isEmpty() || v.first() == nom)
        }
    }
}
