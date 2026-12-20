package com.nico.assistant.ia

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonnaliteTest {

    private fun profil(
        appellation: String = "Nico",
        ton: Ton = Ton.JARVIS,
        piloter: Boolean = true,
        memoire: Boolean = true,
        souvenirs: List<String> = emptyList()
    ) = ProfilTalos(
        appellation = appellation, ton = ton, longueur = Longueur.COURTE, humour = false,
        piloter = piloter, memoire = memoire, souvenirs = souvenirs, maintenant = 0L
    )

    @Test
    fun `le prompt contient l appellation`() {
        assertTrue(Personnalite.systeme(profil("Nico")).contains("Nico"))
    }

    @Test
    fun `Monsieur est vouvoye`() {
        val p = Personnalite.systeme(profil("Monsieur"))
        assertTrue(p.contains("vouvoies"))
        assertFalse(p.contains("tutoies"))
    }

    @Test
    fun `un prenom est tutoye`() {
        val p = Personnalite.systeme(profil("Nico"))
        assertTrue(p.contains("tutoies"))
        assertFalse(p.contains("vouvoies"))
    }

    @Test
    fun `sans piloter les actions sont desactivees`() {
        val sans = Personnalite.systeme(profil(piloter = false))
        assertTrue(sans.contains("désactivée"))
        assertFalse(sans.contains("appelle directement les outils"))
        val avec = Personnalite.systeme(profil(piloter = true))
        assertTrue(avec.contains("appelle directement les outils"))
    }

    @Test
    fun `les souvenirs n apparaissent qu avec la memoire`() {
        val souvenirs = listOf("Nico aime le rock")
        assertTrue(Personnalite.systeme(profil(memoire = true, souvenirs = souvenirs)).contains("Nico aime le rock"))
        assertFalse(Personnalite.systeme(profil(memoire = false, souvenirs = souvenirs)).contains("Nico aime le rock"))
    }

    @Test
    fun `les fins de conversation sont reconnues`() {
        for (phrase in listOf("merci", "ok merci", "c'est tout", "bonne nuit", "Merci !", "  Merci.  ")) {
            assertTrue("« $phrase » devrait être une fin", Personnalite.estUneFin(phrase))
        }
    }

    @Test
    fun `les demandes ne sont pas des fins`() {
        for (phrase in listOf("mets de la musique", "quelle heure est-il")) {
            assertFalse("« $phrase » n'est pas une fin", Personnalite.estUneFin(phrase))
        }
    }
}
