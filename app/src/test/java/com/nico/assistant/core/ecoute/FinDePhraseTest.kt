package com.nico.assistant.core.ecoute

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FinDePhraseTest {

    private val fin = FinDePhrase(700)
    private var t = 1_000L

    private fun parler(ms: Long) = repeat((ms / 50).toInt()) { t += 50; fin.voix(true, 50, t) }
    private fun taire(ms: Long) = repeat((ms / 50).toInt()) { t += 50; fin.voix(false, 50, t) }

    @Test
    fun `une phrase entiere, sept dixiemes de silence, et c est fini`() {
        assertFalse("personne n'a parlé", fin.estFinie(t + 10_000))
        parler(900)
        fin.mots("quelle heure est-il", t)
        taire(300)
        assertTrue("les oreilles finissent d'écrire pendant ce temps", fin.peutPreparer(t))
        assertFalse(fin.estFinie(t))
        taire(400)
        assertTrue(fin.estFinie(t))
    }

    @Test
    fun `il cherche ses mots, ou il explique`() {
        parler(800)
        fin.mots("mets un minuteur de", t)
        taire(1_500)
        assertFalse(fin.estFinie(t))
        taire(300)
        assertTrue(fin.estFinie(t))
        fin.oublier()
        parler(800)
        fin.mots("quand je te dis bonne nuit tu coupes le son", t)
        taire(1_500)
        assertFalse(fin.estFinie(t))
    }

    @Test
    fun `la tele a cote ne tient pas le micro ouvert`() {
        parler(800)
        fin.mots("allume la lampe", t)
        parler(3_900)
        assertFalse(fin.estFinie(t))
        parler(200)
        assertTrue("plus un seul mot depuis quatre secondes", fin.estFinie(t))
    }

    @Test
    fun `un claquement ne compte pas`() {
        parler(100)
        taire(5_000)
        assertFalse(fin.estFinie(t))
        assertFalse(fin.peutPreparer(t))
    }

    @Test
    fun `une voix tres douce, entendue seulement par Google`() {
        taire(500)
        fin.mots("il fait quel temps", t)
        taire(500)
        assertFalse(fin.estFinie(t))
        taire(250)
        assertTrue(fin.estFinie(t))
    }

    @Test
    fun `un bruit s oublie, la vraie phrase repart de zero`() {
        parler(300)
        taire(700)
        assertTrue(fin.estFinie(t))
        fin.oublier()
        taire(3_000)
        assertFalse(fin.estFinie(t))
        parler(600)
        taire(700)
        assertTrue(fin.estFinie(t))
    }
}
