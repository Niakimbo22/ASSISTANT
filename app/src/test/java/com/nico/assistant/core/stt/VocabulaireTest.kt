package com.nico.assistant.core.stt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class VocabulaireTest {
    @Test
    fun `les contacts ne quittent pas le telephone`() {
        assertEquals(listOf("Talos", "Nico", "Clément", "Ping"), Vocabulaire.choisir(listOf("Talos", "Nico", "", "Nico"), listOf("Ping"), listOf("Clément"), enLigne = false))
        assertFalse("Clément" in Vocabulaire.choisir(listOf("Talos"), listOf("Ping"), listOf("Clément"), enLigne = true))
    }
}
