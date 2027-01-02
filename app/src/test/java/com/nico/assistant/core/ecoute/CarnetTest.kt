package com.nico.assistant.core.ecoute

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarnetTest {

    @Test
    fun `ceux qu il appelle le plus d abord, ses favoris avant tout le monde`() {
        assertEquals(
            listOf("Maman", "Kenza", "Zoé", "Abel"),
            Carnet.ordonner(listOf("Abel", "Kenza", "Maman", "Zoé", "Zoé"), setOf("Maman"), mapOf("Kenza" to 12, "Zoé" to 3))
        )
    }

    @Test
    fun `un nom sans ses emojis ni ses numeros`() {
        assertEquals("Maman", Carnet.propre("Maman ❤️"))
        assertEquals("Enzo foot", Carnet.propre("Enzo (foot) 06"))
        assertEquals("Jean-Baptiste O'Neil", Carnet.propre("Jean-Baptiste O'Neil"))
        assertEquals("", Carnet.propre("3900"))
    }

    @Test
    fun `a Google, seulement ce qu il ecrirait mal, et jamais un numero`() {
        val mots = Carnet.pourGoogle(listOf("Talos"), listOf("Maman ❤️", "Kenza Belkacem", "Lucas", "Thomas Ngo 0612345678", "Lucas Wojcik"), listOf("Photos", "Deezer", "Google Maps"))
        assertEquals("Talos", mots.first())
        assertTrue(mots.containsAll(listOf("Kenza", "Kenza Belkacem", "Ngo", "Wojcik", "Deezer")))
        for (m in listOf("Maman", "Lucas", "Thomas", "Photos", "Google Maps")) assertFalse(m, m in mots)
        assertFalse(mots.any { it.any(Char::isDigit) })
    }

    @Test
    fun `la liste reste courte, meme avec un enorme carnet`() {
        fun nom(i: Int) = "Xa" + ('a' + i / 676) + ('a' + i / 26 % 26) + ('a' + i % 26)
        val mots = Carnet.pourGoogle(listOf("Talos"), List(3_000, ::nom), List(300) { "Appli${nom(it)}" })
        assertTrue("${mots.size}", mots.size <= 200)
    }

    @Test
    fun `le telephone, lui, recoit tout, avec les mots de ses ordres`() {
        val mots = Carnet.pourTelephone(listOf("Wheelie"), listOf("Maman ❤️", "Lucas Wojcik"), listOf("Spotify")).associate { it.mot to it.poids }
        assertEquals(setOf("Maman", "Lucas", "Lucas Wojcik", "Wojcik"), mots.filterValues { it == Ecoutes.POIDS_NOM }.keys)
        assertEquals(Ecoutes.POIDS_APPRIS, mots["Wheelie"])
        assertEquals(Ecoutes.POIDS_APPLI, mots["Spotify"])
        assertEquals(Ecoutes.POIDS_ORDRE, mots["Appelle"])
        assertEquals(Ecoutes.POIDS_DEBUT, mots["Mets le"])
    }
}
