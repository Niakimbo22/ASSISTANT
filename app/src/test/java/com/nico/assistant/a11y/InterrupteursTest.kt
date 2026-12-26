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
    fun `dans le volet, la tuile Internet n est pas celle du mode avion`() {
        fun tuile(t: String) = Element(t, cochable = true, cliquable = true)
        val avion = tuile("Mode Avion, Activé Mode Avion")
        val volet = Element("", enfants = listOf(tuile("Internet, Mode Avion Internet"), tuile("Bluetooth, Désactivé Bluetooth."), avion))
        assertSame(avion, Interrupteurs.tuile(volet, Cible.AVION.mots))
        assertNull(Interrupteurs.tuile(volet, Cible.ECONOMISEUR.mots))
    }

    @Test
    fun `l economie d energie, et rien d autre sur son ecran`() {
        val fin = ligne("Désactiver lorsque la batterie est chargée")
        val utiliser = Element("Utiliser l'économiseur de batterie", cochable = true, cliquable = true)
        assertSame(utiliser, choisir(Element("", enfants = listOf(texte("Économiseur de batterie"), utiliser, fin)), Cible.ECONOMISEUR.mots))
        // Pendant la charge, Android le grise : on le voit, pour le dire tout de suite.
        val grise = Element("Utiliser l'économiseur de batterie", cochable = true, grise = true)
        assertSame(grise, choisir(Element("", enfants = listOf(grise, fin)), Cible.ECONOMISEUR.mots))
    }

    @Test
    fun `les donnees mobiles, pas l interrupteur qui en parle`() {
        fun pose(ecran: Element) = choisir(ecran, Cible.DONNEES.mots, Cible.DONNEES.exact)
        val mms = Element("", cliquable = true, enfants = listOf(texte("MMS"), texte("Envoyer et recevoir des MMS lorsque les données mobiles sont désactivées"), Element("", cochable = true)))
        val donnees = Element("", cliquable = true, enfants = listOf(texte("Données mobiles"), texte("Accéder à Internet"), Element("", cochable = true)))
        assertNull(pose(Element("", enfants = listOf(ligne("Itinérance"), mms))))
        assertSame(donnees, pose(Element("", enfants = listOf(mms, donnees))))
    }

    @Test
    fun `au moindre doute, rien`() {
        assertNull(choisir(Element("", enfants = listOf(ligne("Données mobiles"), ligne("Itinérance"))), Cible.AVION.mots))
        assertNull("le titre ne suffit pas", choisir(Element("Mode avion", enfants = listOf(ligne("Itinérance"), ligne("Données"))), Cible.AVION.mots))
        assertNull("rien à cocher", choisir(Element("", enfants = listOf(texte("Mode avion"))), Cible.AVION.mots))
        assertNull(choisir(Element("", enfants = listOf(Element("Wi-Fi", cochable = true))), Cible.WIFI.mots))
    }

    @Test
    fun `l appareil a connecter, pas sa roue de reglages`() {
        val roue = Element("Nothing Ear, configurer les détails", cliquable = true)
        val ear = Element("", cliquable = true, enfants = listOf(texte("Nothing Ear"), texte("Enregistré"), roue))
        val autre = Element("", cliquable = true, enfants = listOf(texte("Nothing Ear (a)"), texte("Enregistré")))
        val ecran = Element("", enfants = listOf(texte("Appareils connectés"), autre, ear, Element("", cliquable = true, enfants = listOf(texte("Tout afficher")))))
        assertSame(ear, Interrupteurs.ligne(ecran, listOf("nothing ear")))
        assertNull(Interrupteurs.ligne(ecran, listOf("jbl")))
    }

    @Test
    fun `chez Nothing, le Bluetooth est deux ecrans plus loin`() {
        val preferences = Element("", cliquable = true, enfants = listOf(texte("Préférences de connexion"), texte("Bluetooth, Android Auto, NFC")))
        val tout = Element("", cliquable = true, enfants = listOf(texte("Tout afficher"), texte("Le Bluetooth sera activé")))
        val ecran = Element("", enfants = listOf(texte("Appareils connectés"), tout, preferences, texte("Activez le Bluetooth pour vous connecter à d'autres appareils.")))
        assertNull(choisir(ecran, Cible.BLUETOOTH.mots))
        assertSame(preferences, Interrupteurs.ligne(ecran, Cible.BLUETOOTH.chemin[0]))
        assertNull(Interrupteurs.ligne(ecran, Cible.BLUETOOTH.chemin[1]))
        val bluetooth = Element("", cliquable = true, enfants = listOf(texte("Bluetooth"), texte("Désactivé")))
        assertSame(bluetooth, Interrupteurs.ligne(Element("", enfants = listOf(bluetooth, ligne("NFC"))), Cible.BLUETOOTH.chemin[1]))
    }
}
