package com.nico.assistant.ia

import org.junit.Assert.assertEquals
import org.junit.Test

class DecoupeurPhrasesTest {

    private val dites = mutableListOf<String>()
    private val d = DecoupeurPhrases { dites += it }

    /** Comme le réseau : des bouts de longueur quelconque. */
    private fun recevoir(texte: String, taille: Int = 7) = texte.chunked(taille).forEach(d::ajouter)

    @Test
    fun `la premiere phrase sort avant la fin de la reponse`() {
        d.ajouter("Il fait beau. Dem")
        assertEquals(listOf("Il fait beau."), dites)
        d.ajouter("ain aussi")
        d.terminer()
        assertEquals(listOf("Il fait beau.", "Demain aussi"), dites)
    }

    @Test
    fun `les nombres et les abreviations ne coupent pas`() {
        recevoir("Le train de M. Dupont part à 14 h 30 et coûte 3.50 euros. Bon voyage !")
        d.terminer()
        assertEquals(listOf("Le train de M. Dupont part à 14 h 30 et coûte 3.50 euros.", "Bon voyage !"), dites)
    }

    @Test
    fun `une longue premiere phrase part a la premiere virgule utile`() {
        recevoir("La tour Eiffel a été construite pour l'exposition de 1889, et elle devait être démontée ensuite, mais elle est restée. Fin.")
        d.terminer()
        assertEquals("La tour Eiffel a été construite pour l'exposition de 1889,", dites.first())
        // Ensuite, plus de coupure à la virgule : l'intonation compte davantage.
        assertEquals("et elle devait être démontée ensuite, mais elle est restée.", dites[1])
    }

    @Test
    fun `le numero d une etape reste avec elle`() {
        recevoir("Les étapes :\n1. Épluche les pommes de terre.\n2. Fais-les cuire 20 minutes.\n")
        d.terminer()
        assertEquals(listOf("Les étapes :", "1. Épluche les pommes de terre.", "2. Fais-les cuire 20 minutes."), dites)
    }

    @Test
    fun `rien d imprononcable ne part a la voix`() {
        d.ajouter("😀\n\n**")
        d.terminer()
        assertEquals(emptyList<String>(), dites)
    }
}
