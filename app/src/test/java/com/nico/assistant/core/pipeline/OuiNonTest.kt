package com.nico.assistant.core.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OuiNonTest {

    @Test
    fun `oui est compris comme un oui`() {
        assertEquals(true, AssistantPipeline.readYesNo(listOf("oui")))
        assertEquals(true, AssistantPipeline.readYesNo(listOf("Oui vas-y")))
        assertEquals(true, AssistantPipeline.readYesNo(listOf("d'accord")))
        assertEquals(true, AssistantPipeline.readYesNo(listOf("Oui !")))
    }

    @Test
    fun `non est compris comme un non`() {
        assertEquals(false, AssistantPipeline.readYesNo(listOf("non")))
        assertEquals(false, AssistantPipeline.readYesNo(listOf("annule")))
        assertEquals(false, AssistantPipeline.readYesNo(listOf("non merci")))
    }

    @Test
    fun `des oui et des non de tous les jours`() {
        for (t in listOf("ouais carrément", "euh oui", "ah oui", "c'est bon", "c'est ça", "ok", "bien sûr", "pourquoi pas", "pas de souci", "oui oui", "vas-y envoie", "envoie-le", "appelle", "je confirme", "ça marche", "D’accord"))
            assertEquals(t, true, AssistantPipeline.readYesNo(listOf(t)))
        for (t in listOf("euh non", "ah non", "mais non", "non non", "oui non", "n'envoie pas", "surtout pas", "laisse tomber", "ok stop", "pas ça"))
            assertEquals(t, false, AssistantPipeline.readYesNo(listOf(t)))
    }

    @Test
    fun `toujours vaut oui, et pour la suite aussi`() {
        for (t in listOf("oui, toujours", "toujours", "oui et ne me demande plus", "arrête de me demander", "oui à chaque fois", "plus besoin de me demander"))
            assertEquals(t, com.nico.assistant.core.moteur.Accord.Toujours, com.nico.assistant.core.moteur.OuiNon.accord(listOf(t)))
        for (t in listOf("non", "non, pas toujours", "oui", "arrête", "non toujours pas"))
            assertFalse(t, com.nico.assistant.core.moteur.OuiNon.accord(listOf(t)) == com.nico.assistant.core.moteur.Accord.Toujours)
    }

    @Test
    fun `changer d avis n est pas un oui`() {
        for (t in listOf("envoie plutôt à Luca", "appelle maman", "oui mais à Luca", "ok attends", "envoie à papa"))
            assertNull(t, AssistantPipeline.readYesNo(listOf(t)))
    }

    @Test
    fun `une phrase ambigue ne donne rien`() {
        assertNull(AssistantPipeline.readYesNo(listOf("peut-être")))
    }

    @Test
    fun `une liste vide ne donne rien`() {
        assertNull(AssistantPipeline.readYesNo(emptyList()))
    }

    @Test
    fun `le non l emporte quand les hypotheses se contredisent`() {
        assertEquals(false, AssistantPipeline.readYesNo(listOf("oui", "non")))
        assertTrue(AssistantPipeline.readYesNo(listOf("blabla", "oui")) == true)
        assertFalse(AssistantPipeline.readYesNo(listOf("stop")) != false)
    }
}
