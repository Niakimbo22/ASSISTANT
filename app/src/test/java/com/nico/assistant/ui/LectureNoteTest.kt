package com.nico.assistant.ui

import com.nico.assistant.ui.ncos.LectureNoteActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LectureNoteTest {
    @Test
    fun `un long paragraphe est coupé entre deux phrases, sans rien perdre`() {
        val texte = (1..60).joinToString(" ") { "Voici la phrase numéro $it." }
        val lignes = LectureNoteActivity.phrases(texte)
        assertTrue(lignes.size > 2 && lignes.all { it.length <= 400 && it.endsWith(".") })
        assertEquals(texte, lignes.joinToString(" "))
        assertEquals(listOf("Lait"), LectureNoteActivity.phrases("Lait"))
        assertEquals("x".repeat(2_000), LectureNoteActivity.phrases("x".repeat(2_000)).joinToString(""))
    }
}
