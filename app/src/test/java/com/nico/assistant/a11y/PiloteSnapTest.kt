package com.nico.assistant.a11y

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class PiloteSnapTest {

    /** Un Snap de poche : l'appareil photo d'abord, les discussions, et une recherche. */
    private class FauxSnap(val liste: List<String>, val autres: List<String> = emptyList(), val dansUnBloc: Boolean = false, val devant: Boolean = true) : EcranPilote {
        var page = "photo"
        var cherche = ""
        val touches = ArrayList<String>()

        private fun rangee(t: String, i: Int): Vu {
            val (nom, etat) = t.split("|").let { it[0] to it.getOrElse(1) { "Reçu" } }
            val place = 400 + i * 200
            return if (dansUnBloc) Vu(description = "$nom, $etat, il y a 2 h", cliquable = true, droite = 1080, haut = place, bas = place + 180, touche = "ligne:$nom")
            else Vu(cliquable = true, droite = 1080, haut = place, bas = place + 180, touche = "ligne:$nom", enfants = listOf(Vu(texte = nom), Vu(texte = etat), Vu(description = "Appareil photo", cliquable = true, touche = "appareil")))
        }

        override fun racine(): Vu? {
            if (!devant) return null
            val bas = listOf(Vu(description = "Carte", cliquable = true, haut = 2250, bas = 2390, touche = "carte"), Vu(description = "Chat", cliquable = true, haut = 2250, bas = 2390, touche = "chat"))
            val haut = listOf(Vu(description = "Rechercher", cliquable = true, haut = 100, bas = 200, touche = "loupe"))
            val contenu = when (page) {
                "photo" -> haut + Vu(description = "Prendre un Snap", cliquable = true, haut = 1900, bas = 2100, touche = "declencheur") + bas
                "chat" -> haut + liste.mapIndexed { i, t -> rangee(t, i) } + bas
                "recherche" -> listOf(Vu(texte = cherche, champ = true, cliquable = true, haut = 100, bas = 200, touche = "champ")) +
                    (liste + autres).filter { cherche.isNotEmpty() && cherche.lowercase().last() in it.lowercase() }.mapIndexed { i, t -> rangee(t, i) }
                else -> listOf(Vu(texte = page), Vu(champ = true, indice = "Envoyer un Chat"), Vu(description = "Appel vocal", cliquable = true, touche = "appel"))
            }
            return Vu(droite = 1080, bas = 2400, enfants = contenu)
        }

        override fun toucher(v: Vu): Boolean {
            val t = v.touche as? String ?: return false
            touches += t
            page = when { t == "loupe" -> "recherche"; t.startsWith("ligne:") -> t.removePrefix("ligne:"); t == "chat" -> "chat"; else -> page }
            return true
        }
        override fun ecrire(v: Vu, texte: String): Boolean { cherche = texte; return true }
        override fun defiler(v: Vu) = false
        override fun retour() = Unit
    }

    private fun ouvrir(snap: FauxSnap, nom: String) = runBlocking { PiloteSnap(snap) {}.ouvrir(nom) }

    @Test
    fun `le groupe est dans les discussions`() {
        for (bloc in listOf(false, true)) {
            val snap = FauxSnap(listOf("Théo", "Le Gang 🚓", "Le Gang du lundi"), dansUnBloc = bloc)
            assertEquals(PiloteSnap.Issue.OUVERTE, ouvrir(snap, "le gang"))
            assertEquals(listOf("chat", "ligne:Le Gang 🚓"), snap.touches)
        }
    }

    @Test
    fun `plus bas dans la liste, il le cherche`() {
        val snap = FauxSnap(listOf("Théo"), autres = listOf("Le Gang"))
        assertEquals(PiloteSnap.Issue.OUVERTE, ouvrir(snap, "Le Gang"))
        assertEquals(listOf("chat", "loupe", "ligne:Le Gang"), snap.touches)
    }

    @Test
    fun `un Snap recu ne s ouvre pas depuis la liste`() {
        val snap = FauxSnap(listOf("Le Gang|Nouveau Snap"))
        ouvrir(snap, "Le Gang")
        assertEquals(listOf("chat", "loupe", "ligne:Le Gang"), snap.touches)
    }

    @Test
    fun `introuvable, il ne touche a rien d autre`() {
        val snap = FauxSnap(listOf("Théo", "Le Gang du lundi"))
        assertEquals(PiloteSnap.Issue.INTROUVABLE, ouvrir(snap, "Le Gang"))
        assertEquals(listOf("chat", "loupe"), snap.touches)
        assertEquals(PiloteSnap.Issue.PAS_DEVANT, ouvrir(FauxSnap(emptyList(), devant = false), "Le Gang"))
    }

    @Test
    fun `un nom dicte s ecrit de plusieurs facons`() {
        for (n in listOf("Le CREW", "crew", "C.R.E.W.", "le c r e w", "Le CREW 🚓")) assertEquals("crew", PiloteSnap.cle(n))
        assertEquals("le", PiloteSnap.cle("Le"))
    }
}
