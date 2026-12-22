package com.nico.assistant.core.noms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NomsConnusTest {

    private val contacts = NomsConnus(emptyList(), listOf("Deklan Martin", "Marie", "Kylian", "Clément", "Hugo H", "Maman"))

    @Test
    fun `des ecritures differentes, le meme son`() {
        val nom = Phonetique.codesDuNom("Deklan")
        for (e in listOf("Declan", "Déclan", "Deklane", "déclane")) assertTrue(e, Phonetique.code(e) in nom)
        assertTrue(listOf("des", "clans").joinToString("") { Phonetique.code(it) } in nom)
        assertNotEquals(Phonetique.code("Clément"), Phonetique.code("Clermont"))
        assertEquals(Phonetique.code("Philippe"), Phonetique.code("filip"))
    }

    @Test
    fun `un contact ecorche donne une autre lecture, sans toucher a la phrase`() {
        assertEquals("appelle des clans", contacts.corriger("appelle des clans"))
        assertEquals("appelle Deklan", contacts.variantes("appelle des clans").first())
        assertTrue("écris à Kylian" in contacts.variantes("écris à quillian") || "écris à Kylian" in contacts.variantes("écris à kilian"))
    }

    @Test
    fun `une phrase normale ne se remplit pas de prenoms`() {
        for (p in listOf("quelle heure est-il", "mets un minuteur de cinq minutes", "il va pleuvoir demain à Grenoble", "allume la lampe", "appelle Marie", "raconte-moi une blague")) {
            assertEquals(p, emptyList<String>(), contacts.variantes(p))
        }
    }

    @Test
    fun `un mot appris est remis a l endroit`() {
        val n = NomsConnus(listOf(MotAppris("Deklan", listOf("des clans"))), emptyList())
        assertEquals("Appelle Deklan et Deklan", n.corriger("Appelle des clans et Déclan"))
        assertEquals("les déclarations des clansmen", n.corriger("les déclarations des clansmen"))
    }

    @Test
    fun `corriger un souvenir apprend le nom`() {
        assertEquals(MotAppris("Deklan", listOf("des clans")), NomsConnus.apprendreDe("Le meilleur ami de Nico est des clans", "Le meilleur ami de Nico est Deklan"))
        assertNull(NomsConnus.apprendreDe("Nico habite à Clermont-Ferrand", "Nico habite à Meylan"))
        assertNull(NomsConnus.apprendreDe("Nico aime la pizza", "Nico aime la pizza"))
        assertNull(NomsConnus.apprendreDe("Nico aime le rap", "Nico aime le rock"))
    }

    @Test
    fun `les noms propres des souvenirs`() {
        assertEquals(listOf("Deklan", "Meylan"), NomsConnus.nomsPropres("Son ami Deklan habite à Meylan"))
    }
}
