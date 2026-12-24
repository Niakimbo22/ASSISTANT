package com.nico.assistant.maj

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CleAccepteeTest {
    @Test
    fun `la meme cle, ou celle qui prouve lui succeder`() {
        assertTrue(cleAcceptee(setOf("a"), setOf("a"), emptySet()))
        assertTrue(cleAcceptee(setOf("a"), setOf("b"), setOf("a", "b")))
    }

    @Test
    fun `ni une inconnue, ni un retour en arriere`() {
        assertFalse(cleAcceptee(setOf("a"), setOf("x"), emptySet()))
        assertFalse(cleAcceptee(setOf("b"), setOf("a"), emptySet()))
        assertFalse(cleAcceptee(setOf("b"), setOf("x"), setOf("a", "x")))
        assertFalse(cleAcceptee(emptySet<String>(), setOf("a"), setOf("a")))
    }
}
