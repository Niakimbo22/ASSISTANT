package com.nico.assistant.core.voix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

class QuiParleTest {

    /** Valeurs calculées par kaldi-native-fbank (Python), la référence du modèle. */
    @Test
    fun `le spectrogramme est celui de Kaldi`() {
        val audio = ShortArray(8000) {
            val t = it / 16000.0
            ((0.3 * sin(2 * PI * (200 + 900 * t) * t) + 0.1 * sin(2 * PI * 3000 * t)) * 32767).roundToInt().toShort()
        }
        val f = Fbank.calculer(audio)
        assertEquals(48 * 80, f.size)
        for ((t, b, v) in listOf(Triple(0, 0, 1.8843f), Triple(0, 10, 1.8115f), Triple(10, 40, -0.6508f), Triple(25, 60, 0.1713f), Triple(47, 79, 0.6117f))) {
            assertEquals("trame $t bande $b", v, f[t * 80 + b], 0.02f)
        }
        assertEquals(0, Fbank.calculer(ShortArray(100)).size)
    }

    @Test
    fun `une phrase longue tranche, une courte ne conclut jamais a quelqu un d autre`() {
        assertEquals(Locuteur.TOI, Locuteur.decider(0.7f, 3f))
        assertEquals(Locuteur.INCERTAIN, Locuteur.decider(0.38f, 3f))
        assertEquals(Locuteur.AUTRE, Locuteur.decider(0.15f, 3f))
        assertEquals(Locuteur.INCERTAIN, Locuteur.decider(0.1f, 0.8f))
        assertEquals(Locuteur.TOI, Locuteur.decider(0.5f, 0.8f))
        assertEquals(Locuteur.INCERTAIN, Locuteur.decider(0.9f, 0.2f))
    }

    @Test
    fun `une phrase ratee ne gache pas l empreinte`() {
        fun e(vararg v: Float) = QuiParle.normer(v)
        val bonnes = listOf(e(1f, 0.1f, 0f), e(1f, 0f, 0.1f), e(1f, -0.1f, 0f), e(1f, 0f, 0f))
        val moi = QuiParle.resumer(bonnes + e(0f, 0f, -1f))
        assertNotNull(moi)
        assertTrue(QuiParle.ressemblance(moi!!, e(1f, 0f, 0f)) > 0.99f)
        assertNull(QuiParle.resumer(bonnes.take(2)))
    }

    @Test
    fun `le test du son partage tolere quelques fautes`() {
        val phrase = "« Talos, mets un minuteur de dix minutes et lance ma playlist. »"
        assertTrue(MoteurPartage.correspond("salut mets un minuteur de 10 minutes et lance ma playlist", phrase))
        assertFalse(MoteurPartage.correspond("", phrase))
        assertFalse(MoteurPartage.correspond("il fait beau aujourd'hui", phrase))
    }

    @Test
    fun `le niveau suit l echelle du moteur d Android`() {
        assertEquals(-2f, MicroPartage.niveau(ShortArray(800)), 0.01f)
        assertTrue(MicroPartage.niveau(ShortArray(800) { 8000 }) > 6f)
    }
}
