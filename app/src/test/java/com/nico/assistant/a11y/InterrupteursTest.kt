package com.nico.assistant.a11y

import com.nico.assistant.a11y.Interrupteurs.Cible
import com.nico.assistant.a11y.Interrupteurs.Element
import com.nico.assistant.a11y.Interrupteurs.choisir
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Ne toucher que le bon interrupteur, sur des écrans dessinés de plusieurs façons. */
class InterrupteursTest {

    private fun texte(t: String) = Element(t)
    private fun ligne(nom: String, bouton: Element = Element("", cochable = true)) =
        Element("", cliquable = true, enfants = listOf(texte(nom), bouton))

    @Test
    fun `la ligne entiere se touche, son bouton ne reagit pas`() {
        val avion = ligne("Mode avion")
        val ecran = Element("", enfants = listOf(texte("Réseau et Internet"), ligne("Économiseur de données"), avion, ligne("Point d'accès Wi-Fi")))
        assertSame(avion, choisir(ecran, Cible.AVION.mots))
    }

    @Test
    fun `une ligne fusionnee, ou un bouton a part`() {
        val fusionnee = Element("Utiliser le Wi-Fi", cochable = true, cliquable = true)
        assertSame(fusionnee, choisir(Element("", enfants = listOf(fusionnee, texte("Freebox"))), Cible.WIFI.mots))
        val bouton = Element("", cochable = true, cliquable = true)
        assertSame(bouton, choisir(Element("", enfants = listOf(ligne("Utiliser le Bluetooth", bouton), ligne("Visible"))), Cible.BLUETOOTH.mots))
    }

    @Test
    fun `au moindre doute, rien`() {
        assertNull(choisir(Element("", enfants = listOf(ligne("Données mobiles"), ligne("Itinérance"))), Cible.AVION.mots))
        assertNull("le titre ne suffit pas", choisir(Element("Mode avion", enfants = listOf(ligne("Itinérance"), ligne("Données"))), Cible.AVION.mots))
        assertNull("rien à cocher", choisir(Element("", enfants = listOf(texte("Mode avion"))), Cible.AVION.mots))
        assertNull(choisir(Element("", enfants = listOf(Element("Wi-Fi", cochable = true))), Cible.WIFI.mots))
    }
}
