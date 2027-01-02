package com.nico.assistant.core.ecoute

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArbitreTest {

    private val carnet = listOf("Maëlys Roux", "Papa", "Kenza Belkacem", "Jean-Baptiste", "Théo", "Mon garage")

    private fun noms(google: String, telephone: String) = Arbitre.reprendreLesNoms(google, telephone, carnet)

    @Test
    fun `le nom vient du carnet, tout le reste de Google`() {
        assertEquals("Appelle Maëlys.", noms("Appelle Élise.", "appelle maëlys"))
        assertEquals("Envoie un message à Kenza, je suis en retard.", noms("Envoie un message à Quenza, je suis en retard.", "envoie un message à kenza je suis en retard"))
        assertEquals("Dis à Jean-Baptiste que j'arrive", noms("Dis à Jambatiste que j'arrive", "dis à jean-baptiste que j'arrive"))
    }

    @Test
    fun `mais seulement si c est bien le meme endroit, le meme son, et un nom inconnu`() {
        assertEquals("il connaît Papa", "Appelle Papa.", noms("Appelle Papa.", "appelle maëlys"))
        assertEquals("rien ne sonne pareil", "Appelle Gérard.", noms("Appelle Gérard.", "appelle maëlys"))
        assertEquals("le téléphone a entendu une autre phrase", "Appelle Élise demain.", noms("Appelle Élise demain.", "appelle maëlys"))
        assertEquals("pas la place d'un nom", "Mets du sel", noms("Mets du sel", "mets du théo"))
        assertEquals("Appelle Élise.", Arbitre.reprendreLesNoms("Appelle Élise.", "appelle maëlys", emptyList()))
    }

    @Test
    fun `quand demander son avis au telephone`() {
        for (t in listOf("Appelle Élise.", "Talos, rappelle Quenza", "Dis à Jambatiste que j'arrive", "Envoie un SMS à Élise", "Préviens Maelis")) assertTrue(t, Arbitre.nomInconnu(t, carnet))
        for (t in listOf("Appelle Maëlys.", "Appelle papa", "Dis à Kenza que oui", "Appelle mon garage", "Appelle le 3900", "Appelle-moi un taxi", "Quel temps fait-il ?", "Rappelle-moi d'acheter du pain", "Réponds à ma mère", ""))
            assertFalse(t, Arbitre.nomInconnu(t, carnet))
        assertFalse("carnet pas encore lu", Arbitre.nomInconnu("Appelle Élise.", emptyList()))
    }

    @Test
    fun `sans Google, la meilleure lecture du telephone, puis les autres`() {
        val e = Arbitre.choisir(null, listOf("Mets la lampe", "mets la lampe.", "Met la lampe", ""))!!
        assertEquals("Mets la lampe", e.texte)
        assertEquals(listOf("Met la lampe"), e.autres)
        assertEquals(Ouie.TELEPHONE, e.oreille)
        assertNull(Arbitre.choisir("", emptyList()))
    }

    @Test
    fun `ce que l autre oreille a compris reste disponible`() {
        val e = Arbitre.choisir("Appelle Élise.", listOf("Appelle Maëlys."), carnet)!!
        assertEquals("Appelle Maëlys.", e.texte)
        assertEquals(listOf("Appelle Élise."), e.autres)
        assertEquals(Ouie.GOOGLE, e.oreille)
    }
}
