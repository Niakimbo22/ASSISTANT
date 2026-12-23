package com.nico.assistant.a11y

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BoutonsNavigationTest {

    @Test
    fun `un bouton de navigation n est jamais un resultat`() {
        for (d in listOf("Retour", "Back", "Naviguer vers le haut", "Navigate up", "Menu", "Fermer", "Effacer la recherche", "Micro")) {
            assertTrue(d, MusicAccessibilityService.estNavigation(null, d))
        }
        assertFalse(MusicAccessibilityService.estNavigation("Back to Black", null))
        assertFalse(MusicAccessibilityService.estNavigation(null, "Back to Black • Amy Winehouse • 4:01"))
        assertFalse(MusicAccessibilityService.estNavigation("Daft Punk", null))
    }
}
