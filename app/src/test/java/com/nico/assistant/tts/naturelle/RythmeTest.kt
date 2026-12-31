package com.nico.assistant.tts.naturelle

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RythmeTest {

    private val f = 44_100
    private fun silence(ms: Int) = FloatArray(f * ms / 1000)
    private fun son(ms: Int) = FloatArray(f * ms / 1000) { if (it % 2 == 0) 0.5f else -0.5f }

    @Test
    fun `les silences de bord s en vont, pas ceux du milieu`() {
        val onde = silence(400) + son(300) + silence(500) + son(200) + silence(700)
        val ms = Rythme.rogner(onde, f).size * 1000 / f
        assertTrue("$ms ms", ms in 1_040..1_080)
    }

    @Test
    fun `une onde muette ou minuscule ne bouge pas`() {
        for (onde in listOf(silence(300), FloatArray(0), FloatArray(10) { 1f })) assertArrayEquals(onde, Rythme.rogner(onde, f), 0f)
    }

    @Test
    fun `une virgule respire moins qu un point`() {
        assertTrue(Rythme.pauseApres("Oui,") < Rythme.pauseApres("Voilà :"))
        assertTrue(Rythme.pauseApres("Voilà :") < Rythme.pauseApres("C'est fait."))
        assertEquals(Rythme.pauseApres("Ça va ?"), Rythme.pauseApres("« Ça va ? »"))
    }
}
