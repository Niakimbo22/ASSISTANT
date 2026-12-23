package com.nico.assistant.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FuzzyScoreTest {

    @Test
    fun `une lettre au milieu d un mot ne designe pas une appli`() {
        assertEquals(0f, TextUtils.fuzzyScore("Netflix", "X"), 0f)
        assertEquals(0f, TextUtils.fuzzyScore("le x", "X"), 0f)
        assertEquals(0f, TextUtils.fuzzyScore("tube", "YouTube"), 0f)
        assertEquals(0f, TextUtils.fuzzyScore("snapchat", "Chat"), 0f)
        assertEquals(0f, TextUtils.fuzzyScore("go", "Google Maps"), 0f)
    }

    @Test
    fun `les mots entiers et les debuts de mot comptent toujours`() {
        assertEquals(1f, TextUtils.fuzzyScore("x", "X"), 0f)
        assertEquals(0.6f, TextUtils.fuzzyScore("youtube music", "Music"), 0f)
        assertTrue(TextUtils.fuzzyScore("maps", "Google Maps") >= 0.8f)
        assertTrue(TextUtils.fuzzyScore("insta", "Instagram") >= 0.8f)
    }
}
