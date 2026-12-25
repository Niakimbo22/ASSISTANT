package com.nico.assistant.core.appareils

import org.junit.Assert.assertEquals
import org.junit.Test

/** Retrouver le bon appareil Bluetooth, et avouer quand on hésite. */
class AppareilsTest {

    private val ear = Appareil("Nothing Ear", Genre.ECOUTEURS)
    private val flip = Appareil("JBL Flip 5", Genre.ENCEINTE)
    private val clio = Appareil("MEDIA-NAV", Genre.VOITURE)
    private val montre = Appareil("CMF Watch Pro", null)
    private val tous = listOf(ear, flip, clio, montre)

    private fun choisir(dit: String, dans: List<Appareil> = tous) = Appareils.choisir(dit, dans).map { it.nom }

    @Test
    fun `par son nom, meme mal entendu`() {
        for (dit in listOf("Nothing Ear", "écouteurs Nothing Ear", "mes écouteurs nothing ear", "nothing", "nothing hear", "Nothing-Ear")) assertEquals(dit, listOf("Nothing Ear"), choisir(dit))
        assertEquals(listOf("JBL Flip 5"), choisir("enceinte JBL"))
        assertEquals(listOf("CMF Watch Pro"), choisir("CMF Watch"))
    }

    @Test
    fun `par ce qu il est`() {
        assertEquals(listOf("Nothing Ear"), choisir("mes écouteurs"))
        assertEquals("rien de précisé : les écouteurs", listOf("Nothing Ear"), choisir(""))
        assertEquals(listOf("JBL Flip 5"), choisir("l'enceinte"))
        assertEquals(listOf("MEDIA-NAV"), choisir("la voiture"))
        assertEquals("un nom introuvable, mais un seul possible", listOf("Nothing Ear"), choisir("écouteurs Sony"))
        assertEquals("beaucoup se disent seulement « audio »", listOf("Truc"), choisir("mon casque", listOf(Appareil("Truc", Genre.SON), montre)))
    }

    @Test
    fun `dans le doute, tous ou aucun`() {
        assertEquals(listOf("Nothing Ear", "Nothing Ear (a)"), choisir("mes écouteurs", listOf(ear, Appareil("Nothing Ear (a)", Genre.ECOUTEURS))))
        assertEquals("le nom exact départage", listOf("Nothing Ear"), choisir("nothing ear", listOf(Appareil("Nothing Ear (a)", Genre.ECOUTEURS), ear)))
        assertEquals(emptyList<String>(), choisir("Bose"))
        assertEquals(emptyList<String>(), choisir("la voiture", listOf(ear)))
    }

    @Test
    fun `il en parle normalement`() {
        assertEquals("tes écouteurs Nothing Ear", Appareils.dire("écouteurs Nothing Ear"))
        assertEquals("tes écouteurs", Appareils.dire(null))
        assertEquals("ton enceinte", Appareils.dire("enceinte"))
        assertEquals("Nothing Ear", Appareils.dire("Nothing Ear"))
    }

    @Test
    fun `le nom corrige ce que l appareil annonce`() {
        assertEquals(Genre.ECOUTEURS, Appareils.genre("Nothing Ear", Genre.SON))
        assertEquals(Genre.ENCEINTE, Appareils.genre("JBL Flip 5", Genre.ENCEINTE))
        assertEquals(null, Appareils.genre("Manette", null))
    }
}
