package com.nico.assistant.core.stt

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FinDeParoleTest {

    private val fin = FinDeParole(700)

    /** Niveau du micro toutes les 50 ms entre [de] et [a]. */
    private fun niveau(de: Long, a: Long, rms: Float) = (de until a step 50).forEach { fin.niveau(rms, it) }

    @Test
    fun `tant que rien n est dit on attend`() {
        niveau(0, 10_000, -2f)
        assertFalse(fin.estFinie(10_000))
    }

    @Test
    fun `la phrase est finie 700 ms apres le dernier son`() {
        niveau(0, 300, -2f)
        niveau(300, 1_500, 7f)
        fin.partiel("allume la lampe", 1_400)
        niveau(1_500, 3_000, -2f)
        assertFalse(fin.estFinie(2_100))
        assertTrue(fin.estFinie(2_200))
    }

    @Test
    fun `une hesitation courte ne coupe pas`() {
        niveau(0, 1_000, 7f)
        fin.partiel("mets un minuteur de", 900)
        niveau(1_000, 1_500, -2f)
        assertFalse(fin.estFinie(1_500))
        niveau(1_500, 2_000, 7f)
        assertFalse(fin.estFinie(2_050))
    }

    @Test
    fun `une phrase en suspens attend plus longtemps`() {
        niveau(0, 1_000, 7f)
        fin.partiel("mets un minuteur de", 900)
        niveau(1_000, 3_000, -2f)
        assertFalse(fin.estFinie(2_600))
        // Il n'ajoute rien : on ne le fait pas attendre indéfiniment.
        assertTrue(fin.estFinie(2_750))
    }

    @Test
    fun `reconnaitre une phrase en suspens`() {
        for (t in listOf("mets un minuteur de", "appelle", "Appelle", "envoie un message à", "allume la", "Talos, appelle", "tu peux mettre", "rappelle-moi", "coupe le wifi et", "dis à maman que", "est-ce que"))
            assertTrue(t, FinDeParole.enSuspens(t))
        for (t in listOf("allume la lampe", "stop", "monte", "baisse", "pause", "appelle papa", "il est quelle heure là", "mets le son", "oui", "non", "minuteur 5 minutes", "décroche", "merci", "quel temps fait-il", "il y en a", "c'est qui", "tu es où", "t'es sûr"))
            assertFalse(t, FinDeParole.enSuspens(t))
    }

    @Test
    fun `dans le bruit les mots seuls tranchent`() {
        niveau(0, 200, -2f)
        fin.partiel("quelle heure est-il", 1_000)
        niveau(200, 4_000, 6f)
        assertFalse(fin.estFinie(2_000))
        assertTrue(fin.estFinie(2_800))
    }

    @Test
    fun `un niveau invalide est ignore`() {
        fin.niveau(Float.NaN, 100)
        fin.partiel("salut", 100)
        assertTrue(fin.estFinie(900))
    }
}
