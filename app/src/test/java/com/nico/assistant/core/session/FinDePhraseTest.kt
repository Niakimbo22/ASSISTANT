package com.nico.assistant.core.session

import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.tts.naturelle.VoixNaturelle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FinDePhraseTest {

    private fun reponse(texte: String) = AssistantState.Answered("", texte, emptyList(), "Téléphone", followUp = true)

    @Test
    fun `une reponse courte ne se coupe pas a la voix, une longue oui`() {
        assertTrue(AssistantSession.tropCourte(reponse("On est mercredi 23 septembre.")))
        assertTrue(AssistantSession.tropCourte(reponse("Il est quatorze heures trente.")))
        assertFalse(AssistantSession.tropCourte(reponse("La tour Eiffel mesure trois cent trente mètres, antennes comprises, et se repeint tous les sept ans.")))
    }

    @Test
    fun `le son ne peut pas etre fini avant sa propre duree`() {
        // Une seconde et demie à 44,1 kHz.
        assertEquals(1_500_000_000L + 7, VoixNaturelle.finAuPlusTot(7, 66_150, 44_100))
    }

    /** Vu sur un téléphone simulé : la position restait sous la fin, et Talos ignorait son nom pendant des minutes. */
    @Test
    fun `une position qui n arrive jamais au bout ne le fait pas parler sans fin`() {
        assertTrue(VoixNaturelle.finEnAttente(maintenant = 50, joues = 90, ecrits = 100, fin = 40, limite = 200))
        assertTrue(VoixNaturelle.finEnAttente(maintenant = 30, joues = 100, ecrits = 100, fin = 40, limite = 200))
        assertFalse(VoixNaturelle.finEnAttente(maintenant = 50, joues = 100, ecrits = 100, fin = 40, limite = 200))
        assertFalse(VoixNaturelle.finEnAttente(maintenant = 200, joues = 90, ecrits = 100, fin = 40, limite = 200))
    }
}
