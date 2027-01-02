package com.nico.assistant.ia

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RelectureTest {

    @Test
    fun `seul un FAUX clair fait changer d avis`() {
        for (avis in listOf(null, "", "OK", "« OK »", "**OK**", "OK, c'est juste.", "C'est faux", "La réponse semble correcte.", "FAUX", "FAUX :", "FAUX : " + "x".repeat(500))) assertNull("$avis", Relecture.lire(avis))
        for (avis in listOf("FAUX : C'est Canberra.", "faux: C'est Canberra.", "« FAUX : C'est Canberra. »", "**FAUX** : C'est **Canberra**.", "FAUX : « C'est Canberra. »", "FAUX :\nC'est Canberra."))
            assertEquals(avis, "C'est Canberra.", Relecture.lire(avis))
    }

    @Test
    fun `il se corrige, ou il a fini par trouver`() {
        assertEquals("Je me corrige. C'est Canberra.", Relecture.dire("C'est Sydney.", "c'est Canberra."))
        assertEquals("Finalement, j'ai la réponse. C'est Canberra.", Relecture.dire("Je ne sais pas.", "C'est Canberra."))
        assertEquals("Finalement, j'ai la réponse. C'est Canberra.", Relecture.dire("Désolé, je n'ai pas trouvé.", "C'est Canberra."))
    }

    @Test
    fun `le relecteur sait de quoi on parlait`() {
        assertTrue("Joconde" in Relecture.demande("elle mesure combien", "77 centimètres", "qui a peint la Joconde" to "Léonard de Vinci"))
        assertFalse("avant" in Relecture.demande("qui a peint la Joconde", "Léonard de Vinci", null))
        assertTrue("samedi 2 janvier 2027" in Relecture.consigne("samedi 2 janvier 2027"))
    }

    @Test
    fun `ce qui se verifie, un fait ou un calcul, pas un avis ni un ordre`() {
        for (p in listOf("quelle est la capitale de l'Australie ?", "qui a peint la Joconde", "combien font 17 fois 23", "combien de jours avant noël", "c'est quoi un trou noir")) assertTrue(p, Personnalite.seVerifie(p))
        for (p in listOf("allume la lampe", "mets du rock", "donne-moi la recette des crêpes", "tu préfères les chats ou les chiens", "raconte-moi une blague", "à ton avis je prends lequel", "salut ça va"))
            assertFalse(p, Personnalite.seVerifie(p))
    }

    @Test
    fun `ce qui merite une seconde de reflexion`() {
        for (p in listOf("combien font 17 fois 23", "convertis 30 euros en dollars", "c'est quoi la différence entre un virus et une bactérie", "traduis bonjour en japonais", "20 pour cent de 85")) assertTrue(p, Personnalite.seCalcule(p))
        for (p in listOf("quelle est la capitale de l'Australie", "allume la lampe", "qui est Zidane", "raconte-moi une blague")) assertFalse(p, Personnalite.seCalcule(p))
    }

    @Test
    fun `ce qui a pu changer la semaine derniere`() {
        for (p in listOf("qui est le président du Brésil en ce moment ?", "qui a gagné le match hier soir ?", "c'est quoi les dernières nouvelles", "il y a pas eu une histoire à Grenoble avec un avion ?", "quand sort GTA 6 ?", "combien coûte une Switch 2 ?", "quel est le prix de l'essence ?"))
            assertTrue(p, Personnalite.estDActualite(p))
        for (p in listOf("quelle est la capitale de l'Australie ?", "pourquoi le ciel est bleu ?", "allume la lampe", "raconte-moi une histoire", "qui a peint la Joconde ?", "c'est quoi mon prochain rendez-vous ?"))
            assertFalse(p, Personnalite.estDActualite(p))
    }

    @Test
    fun `une seule chose a faire`() {
        for (p in listOf("remets-moi le son que j'écoutais", "baisse un peu la luminosité", "lance la playlist du matin")) assertTrue(p, Personnalite.uneSeuleChose(p))
        for (p in listOf("mets un minuteur et lance du rock", "ouvre Maps puis emmène-moi chez Papa", "si je dors, coupe le son", "coupe le son pendant une heure")) assertFalse(p, Personnalite.uneSeuleChose(p))
    }
}
