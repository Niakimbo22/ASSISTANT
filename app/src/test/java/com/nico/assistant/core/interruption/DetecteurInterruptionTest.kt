package com.nico.assistant.core.interruption

import com.nico.assistant.tts.naturelle.NiveauxJoues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class DetecteurInterruptionTest {

    private val hasard = Random(1)
    private fun varie(v: Float) = v * (0.8f + 0.4f * hasard.nextFloat())

    /** Talos parle ; le micro en capte [echo], et reconnaît évidemment une voix. */
    private fun talosParle(d: DetecteurInterruption, trames: Int, echo: Float, toi: Float = 0f): Boolean =
        (1..trames).any {
            val joue = varie(0.12f)
            d.trame(varie(joue * echo) + varie(toi) + 0.001f, joue, voix = 0.95f)
        }

    @Test
    fun `l echo de Talos ne le coupe jamais`() {
        for (echo in listOf(0f, 0.02f, 0.2f, 0.8f)) assertFalse("écho $echo", talosParle(DetecteurInterruption(), 600, echo))
    }

    @Test
    fun `une vraie voix par dessus le coupe`() {
        val d = DetecteurInterruption()
        assertFalse(talosParle(d, 40, echo = 0.05f))
        assertTrue(talosParle(d, 12, echo = 0.05f, toi = 0.05f))
    }

    @Test
    fun `un bruit fort sans voix ne le coupe pas`() {
        val d = DetecteurInterruption()
        talosParle(d, 40, echo = 0.05f)
        assertFalse((1..60).any { d.trame(0.3f, 0.12f, voix = 0.1f) })
    }

    @Test
    fun `un choc bref ne le coupe pas`() {
        val d = DetecteurInterruption()
        talosParle(d, 40, echo = 0.05f)
        assertFalse((1..4).any { d.trame(0.3f, 0.12f, voix = 0.9f) })
    }

    @Test
    fun `le volume joue est retrouve a la position de lecture`() {
        val n = NiveauxJoues()
        n.vider(44_100)
        n.ajouter(FloatArray(44_100) { 0.5f }, 0, 44_100)
        n.ajouter(FloatArray(44_100), 0, 44_100)
        assertEquals(0.5f, n.maximum(22_050, 300), 0.001f)
        assertEquals(0f, n.maximum(80_000, 300), 0.001f)
        assertEquals(88_200L, n.ecrits)
    }
}
