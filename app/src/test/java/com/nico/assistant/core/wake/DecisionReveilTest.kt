package com.nico.assistant.core.wake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.Random

@RunWith(RobolectricTestRunner::class)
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
    fun `mal entendu, puis repete, il se reveille`() {
        val faible = listOf(0f, 0.3f, 0.5f, 0.45f, 0f)
        fun d() = DecisionReveil(0.85f, repetition = true)
        assertEquals("une seule fois ne suffit pas", 0, reveils(d(), faible + List(80) { 0f }))
        assertEquals(1, reveils(d(), faible + List(15) { 0f } + faible))
        assertEquals("trop tard pour être une répétition", 0, reveils(d(), faible + List(80) { 0f } + faible))
        assertEquals("un mot qui traîne n'est pas deux appels", 0, reveils(d(), listOf(0f) + List(9) { 0.5f } + 0f))
        assertEquals("sans la règle", 0, reveils(DecisionReveil(0.85f), faible + List(15) { 0f } + faible))
        // Réveillé du premier coup : sa répétition ne le réveille pas une seconde fois pendant qu'il écoute.
        assertEquals(1, reveils(d(), listOf(0.9f, 0.9f, 0.9f, 0f) + List(5) { 0f } + faible))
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
    fun `la confiance affichee et le seuil disent la meme chose`() {
        for (mot in WakeWord.entries) for (c in 50..97) {
            assertEquals(c / 100f, WakeEngine.affichee(WakeEngine.seuil(c / 100f, mot), mot), 0.001f)
        }
    }

    @Test
    fun `la voix apprise n abaisse jamais l exigence`() {
        val signature = SignatureVoix.apprendre(List(30) { voix(0.6f) }, List(300) { voix(-0.3f) })
        // 0,65 suffisait avant pour un seuil de 0,85 : c'était la source des réveils pour rien.
        val d = DecisionReveil(0.85f, signature)
        assertEquals(0, reveils(d, List(6) { 0.65f } + 0f) { voix(0.6f) })
    }

    @Test
    fun `une voix a moitie reconnue ne rend plus sourd`() {
        // Apprise au calme, elle ne se ressemble plus qu'à moitié de loin ou dans la musique.
        fun d(voix: Float) = DecisionReveil(0.85f, SignatureVoix(FloatArray(1), FloatArray(1), FloatArray(1), kotlin.math.ln(voix / (1 - voix))))
        val mot = listOf(0.9f, 0.95f, 0.95f, 0f)
        assertEquals(1, reveils(d(0.35f), mot) { FloatArray(1) })
        assertEquals(0, reveils(d(0.25f), mot) { FloatArray(1) })
        assertEquals("dans la musique, un peu plus de souplesse", 1, reveils(d(0.25f).apply { musique = true }, mot) { FloatArray(1) })
        assertEquals(0, reveils(d(0.1f).apply { musique = true }, mot) { FloatArray(1) })
    }

    @Test
    fun `deux appels faibles passent aussi par la voix apprise`() {
        fun d(voix: Float) = DecisionReveil(0.85f, SignatureVoix(FloatArray(1), FloatArray(1), FloatArray(1), kotlin.math.ln(voix / (1 - voix))), repetition = true)
        val faible = listOf(0f, 0.3f, 0.5f, 0.45f, 0f)
        val deux = faible + List(15) { 0f } + faible
        assertEquals("des gens qui discutent", 0, reveils(d(0.02f), deux) { FloatArray(1) })
        assertEquals("lui, mal entendu", 1, reveils(d(0.15f), deux) { FloatArray(1) })
        // Un son fort et long, mais pas sa voix : avant, il comptait pour deux appels et passait quand même.
        assertEquals(0, reveils(d(0.15f), listOf(0f) + List(30) { 0.9f } + 0f) { FloatArray(1) })
    }

    @Test
    fun `un mot qui faiblit puis remonte reste un seul appel`() {
        val d = DecisionReveil(0.85f, repetition = true)
        assertEquals(0, reveils(d, listOf(0f, 0.5f, 0.5f) + List(10) { 0.3f } + listOf(0.5f, 0.5f, 0f)))
    }

    @Test
    fun `les deux modeles doivent etre d accord`() {
        assertEquals(0.9f, WakePipeline.accord(0.9f, 0.9f), 0.001f)
        assertTrue("l'un des deux doute : pas de réveil", WakePipeline.accord(0.97f, 0.3f) < 0.85f)
        assertTrue("un léger doute ne rend pas sourd", WakePipeline.accord(0.99f, 0.7f) > 0.85f)
        assertTrue(WakePipeline.accord(0f, 1f) in 0.49f..0.51f && WakePipeline.accord(1f, 1f) in 0.99f..1f)
    }

    @Test
    fun `avec les nouveaux modeles, la confiance repart une fois du reglage de depart`() {
        val prefs = com.nico.assistant.prefs.Prefs(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        prefs.wakeConfiance = 0.95f
        prefs.recalerConfiance()
        assertEquals(0.85f, prefs.wakeConfiance, 0f)
        prefs.wakeConfiance = 0.7f
        prefs.recalerConfiance()
        assertEquals("ensuite, son choix reste", 0.7f, prefs.wakeConfiance, 0f)
    }

    @Test
    fun `un mot pas assez sur est signale avec sa confiance`() {
        val d = DecisionReveil(0.9f)
        assertEquals(0, reveils(d, listOf(0f, 0.84f, 0.86f, 0.85f, 0f)))
        assertTrue(d.refuse)
        assertEquals(0.85f, d.confiance, 0.001f)
        assertEquals(1, reveils(DecisionReveil(0.84f), listOf(0f, 0.84f, 0.86f, 0.85f, 0f)))
    }
}
