package com.nico.assistant.core.interruption

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin

class DetecteurEchoTest {

    private val hasard = Random(2)

    /** Une « voix » : des harmoniques d'une note, qui change de force à chaque syllabe. */
    private inner class Voix(private val note: Double, private val force: Float) {
        private var t = 0
        fun trame(): FloatArray {
            val syllabe = if (t / 6 % 3 == 2) 0.15f else 0.6f + 0.4f * hasard.nextFloat()
            return FloatArray(DetecteurEcho.TRAME) { i ->
                val s = (t * DetecteurEcho.TRAME + i) / 16_000.0
                force * syllabe * (1..8).sumOf { h -> sin(2 * PI * note * h * s) / h }.toFloat()
            }.also { t++ }
        }
    }

    /** Talos parle, le micro en capte [echo] avec deux trames de retard. @return la trame où il est coupé, ou -1 */
    private fun jouer(d: DetecteurEcho, trames: Int, echo: Float, toi: Voix? = null, des: Int = 0, voix: Float = 0.95f): Int {
        val talos = Voix(110.0, 0.12f)
        val file = ArrayDeque(List(2) { FloatArray(DetecteurEcho.TRAME) })
        for (k in 0 until trames) {
            val joue = talos.trame().also { file.addLast(it) }
            val retard = file.removeFirst()
            val moi = toi?.takeIf { k >= des }?.trame()
            val micro = FloatArray(joue.size) { retard[it] * echo + (moi?.get(it) ?: 0f) + 0.0005f * hasard.nextGaussian().toFloat() }
            if (d.trame(micro, joue, voix)) return k
        }
        return -1
    }

    @Test
    fun `l echo de Talos ne le coupe jamais`() {
        for (echo in listOf(0f, 0.05f, 0.3f, 1f, 3f)) assertEquals("écho $echo", -1, jouer(DetecteurEcho(), 900, echo))
    }

    @Test
    fun `une voix aussi forte que l echo l arrete en moins d un quart de seconde`() {
        for (force in listOf(0.12f, 0.06f)) {
            val k = jouer(DetecteurEcho(), 120, echo = 0.5f, toi = Voix(190.0, force), des = 80)
            assertTrue("force $force : trame $k", k in 80..88)
        }
    }

    @Test
    fun `un bruit fort sans voix ne l arrete pas`() {
        assertEquals(-1, jouer(DetecteurEcho(), 160, echo = 0.3f, toi = Voix(190.0, 0.3f), des = 80, voix = 0.1f))
    }

    private val trame = ShortArray(DetecteurEcho.TRAME) { 1 }

    @Test
    fun `un stop dit assez fort suffit, un murmure au loin non`() {
        fun confiance(niveau: Float): Float {
            val j = JugeCoupure(listOf(trame), connue = false, depassement = 4f)
            repeat(9) { j.trame(trame, 0.9f, niveau, 8f) }
            while (!j.fini) j.trame(trame, 0.05f, 0f, 0f)
            return j.parLeVolume()
        }
        assertTrue(confiance(22f) >= ConfianceCoupure.DEFAUT)
        assertFalse(confiance(8f) >= ConfianceCoupure.DEFAUT)
    }

    @Test
    fun `sa voix se juge sans l echo de Talos, et la phrase entiere est gardee`() {
        val j = JugeCoupure(List(9) { trame }, connue = true, depassement = 6f)
        var juge = 0
        repeat(24) { if (j.trame(trame, 0.9f, 20f, 9f)) juge++ }
        assertEquals("une fois assez de voix nette", 1, juge)
        assertTrue(j.reconnaissable)
        assertEquals(20 * DetecteurEcho.TRAME, j.parole().size)
        assertEquals(33 * DetecteurEcho.TRAME, j.tout().size)
        // « En fait, … » : une pause après 0,4 s. Sa voix compte déjà, et le silence n'entre pas dans la comparaison.
        val court = JugeCoupure(List(9) { trame }, connue = true, depassement = 6f)
        repeat(16) { court.trame(trame, 0.9f, 20f, 9f) }
        assertFalse(court.reconnaissable)
        while (!court.fini) court.trame(trame, 0.05f, 0f, 0f)
        assertTrue(court.reconnaissable)
        assertEquals(12 * DetecteurEcho.TRAME, court.parole().size)
    }
}
