package com.nico.assistant.core.wake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random

class DecisionReveilTest {

    private val hasard = Random(3)
    private fun voix(centre: Float) = FloatArray(96) { centre * (if (it % 2 == 0) 1f else -1f) + 0.8f * hasard.nextGaussian().toFloat() }

    private fun reveils(d: DecisionReveil, scores: List<Float>, fenetre: () -> FloatArray = { FloatArray(96) }) =
        scores.count { d.trame(it, fenetre) }

    @Test
    fun `un pic isole ne reveille pas`() {
        assertEquals(0, reveils(DecisionReveil(0.5f), listOf(0f, 0.99f, 0.1f, 0.9f, 0f)))
    }

    @Test
    fun `un mot reveille une seule fois`() {
        assertEquals(1, reveils(DecisionReveil(0.5f), listOf(0f, 0.6f, 0.9f, 0.9f, 0.8f, 0.6f, 0f)))
    }

    @Test
    fun `apres deux secondes on peut le rappeler`() {
        val mot = listOf(0.9f, 0.9f, 0.9f)
        assertEquals(2, reveils(DecisionReveil(0.5f), mot + List(30) { 0f } + mot))
    }

    @Test
    fun `la voix apprise reveille et une autre non`() {
        val signature = SignatureVoix.apprendre(List(30) { voix(0.6f) }, List(300) { voix(-0.3f) })
        val mot = listOf(0.9f, 0.9f, 0.9f, 0f)
        assertEquals(1, reveils(DecisionReveil(0.5f, signature), mot) { voix(0.6f) })
        val autre = DecisionReveil(0.5f, signature)
        assertEquals(0, reveils(autre, mot) { voix(-0.3f) })
        assertTrue(autre.refuse)
    }

    @Test
    fun `une voix apprise se relit a l identique`() {
        val signature = SignatureVoix.apprendre(List(10) { voix(0.5f) }, List(50) { voix(-0.5f) })
        val fichier = File.createTempFile("voix", ".bin")
        signature.enregistrer(fichier)
        val relue = SignatureVoix.lire(fichier)
        assertNotNull(relue)
        val x = voix(0.1f)
        assertEquals(signature.score(x), relue!!.score(x), 1e-6f)
        fichier.writeText("abîmé")
        assertEquals(null, SignatureVoix.lire(fichier))
        fichier.delete()
    }

    @Test
    fun `la seance melange mot seul, phrases longues et voix normale`() {
        val phrases = ApprentissageVoix.phrases("Talos")
        assertTrue(phrases.filter { it.avecMot }.all { "Talos" in it.texte })
        assertTrue(phrases.filterNot { it.avecMot }.none { "Talos" in it.texte })
        assertTrue(phrases.count { it.avecMot && it.texte.length > 30 } >= 4)
        assertFalse(phrases.all { it.avecMot })
    }

    @Test
    fun `la sensibilite va de strict a laxiste, sans trou`() {
        for (mot in WakeWord.entries) {
            val seuils = (10..95).map { WakeEngine.thresholdFor(it / 100f, mot) }
            assertTrue(seuils.zipWithNext().all { (a, b) -> b <= a && a - b < 0.03f })
            assertTrue(seuils.first() < 1f && seuils.last() > 0.1f)
        }
        assertEquals(0.8f, WakeEngine.thresholdFor(0.6f, WakeWord.TALOS), 0.001f)
    }
}
