package com.nico.assistant.tts.naturelle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TexteSupertonicTest {

    @Test
    fun `le texte est balise en francais et se termine par une ponctuation`() {
        assertEquals("<fr>Bonjour Nico.</fr>", TexteSupertonic.preparer("Bonjour   Nico"))
        assertEquals("<fr>Autre chose?</fr>", TexteSupertonic.preparer("Autre chose ?"))
    }

    @Test
    fun `les accents sont decomposes comme dans le SDK officiel`() {
        val prepare = TexteSupertonic.preparer("é")
        assertTrue(prepare.contains("e\u0301"))
    }

    @Test
    fun `emojis, guillemets francais et symboles disparaissent`() {
        assertEquals("<fr>C'est fait.</fr>", TexteSupertonic.preparer("« C’est fait » \uD83D\uDE00"))
    }

    @Test
    fun `les caracteres inconnus du modele sont retires des indices`() {
        val index = IntArray(128) { -1 }.apply { this['a'.code] = 5; this['.'.code] = 7 }
        assertEquals(listOf(5L, 7L), TexteSupertonic.indices("a#.", index).toList())
    }

    @Test
    fun `decoupe par phrases sans depasser la taille maximale`() {
        val texte = "Première phrase. Deuxième phrase ! Troisième ?"
        assertEquals(listOf(texte), TexteSupertonic.morceaux(texte))
        val morceaux = TexteSupertonic.morceaux(texte, max = 20)
        assertEquals(listOf("Première phrase.", "Deuxième phrase !", "Troisième ?"), morceaux)
    }
}
