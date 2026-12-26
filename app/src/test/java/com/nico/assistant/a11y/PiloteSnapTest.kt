package com.nico.assistant.a11y

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiloteSnapTest {

    /**
     * Un Snap de poche, avec les identifiants de la 14.33 : une loupe sans nom, une liste dessinée à
     * la main, une recherche dont les résultats ne disent leur nom que dans leur description.
     * @param sourds boutons qui ignorent l'accessibilité : il faut un vrai appui
     */
    private class FauxSnap(
        val liste: List<String>, val amis: List<String> = liste, val sourds: Set<String> = emptySet(), var page: String = "photo", val devant: Boolean = true,
        val ids: Boolean = true, val unBloc: Boolean = false
    ) : EcranPilote {
        var cherche = ""
        val touches = ArrayList<String>()
        val ecrits = ArrayList<String>()
        private fun id(i: String) = if (ids) "com.snapchat.android:id/$i" else "com.snapchat.android:id/0_resource_name_obfuscated"

        override fun racine(): Vu? {
            if (!devant) return null
            val bas = listOf(
                Vu(id = id("ngs_chat_icon_container"), gauche = 200, droite = 400, haut = 2250, bas = 2390, touche = "chat"),
                Vu(id = id("ngs_camera_icon_container"), gauche = 400, droite = 600, haut = 2250, bas = 2390, touche = "camera")
            )
            val loupe = Vu(id = id("hova_header_search_icon"), classe = "FrameLayout", gauche = 130, droite = 230, haut = 100, bas = 200, touche = "loupe")
            val contenu = when {
                page == "photo" -> listOf(loupe, Vu(description = "Camera Capture", cliquable = true, gauche = 400, droite = 700, haut = 1900, bas = 2100, touche = "declencheur")) + bas
                page == "chat" -> listOf(loupe, Vu(texte = "Chat", cliquable = true, gauche = 400, droite = 700, haut = 100, bas = 200, touche = "titre")) +
                    liste.mapIndexed { i, t -> Vu(classe = "View", droite = 1080, haut = 400 + i * 200, bas = 580 + i * 200, touche = "liste:$t", enfants = listOf(Vu(classe = "javaClass", texte = if (unBloc) "$t\nNouveau Snap" else t, droite = 500, haut = 410 + i * 200, bas = 450 + i * 200), Vu(texte = "Nouveau Snap", droite = 500, haut = 460 + i * 200, bas = 500 + i * 200))) } + bas
                page == "recherche" -> listOf(Vu(id = "search-textfield", texte = cherche, champ = true, cliquable = true, gauche = 100, droite = 900, haut = 100, bas = 200, touche = "champ")) +
                    amis.filter { a -> cherche.length > 1 && a.lowercase().split(' ').any { it.startsWith(cherche.lowercase().split(' ').last()) } }.mapIndexed { i, t ->
                        Vu(id = "friend-result-cell", cliquable = true, droite = 1080, haut = 400 + i * 200, bas = 580 + i * 200, touche = "ligne:$t", enfants = listOf(Vu(id = "result-title", description = t, droite = 600, haut = 410 + i * 200, bas = 450 + i * 200)))
                    }
                else -> listOf(
                    Vu(texte = page, droite = 600, haut = 100, bas = 200), Vu(description = "Appel vocal", cliquable = true, gauche = 800, droite = 900, haut = 100, bas = 200, touche = "appel"),
                    Vu(id = id("chat_input_text_field"), champ = true, droite = 900, haut = 2200, bas = 2300, touche = "ecrire")
                )
            }
            return Vu(droite = 1080, bas = 2400, enfants = contenu)
        }

        private fun aller(t: String) {
            touches += t
            page = when { t == "loupe" -> "recherche"; t.startsWith("ligne:") -> t.removePrefix("ligne:"); t == "chat" -> "chat"; else -> page }
        }
        override fun toucher(v: Vu): Boolean = (v.touche as? String)?.takeIf { it !in sourds }?.let { aller(it); true } ?: false
        override suspend fun appuyer(v: Vu): Boolean = (v.touche as? String)?.let { aller(it); true } ?: false
        override fun ecrire(v: Vu, texte: String): Boolean { check(v.touche == "champ") { "écrit dans une discussion" }; cherche = texte; ecrits += texte; return true }
        override fun defiler(v: Vu) = false
        override fun retour() { page = if (page == "photo") "photo" else "chat" }
    }

    private fun ouvrir(snap: FauxSnap, nom: String) = runBlocking { PiloteSnap(snap) {}.ouvrir(nom) }

    @Test
    fun `la loupe n a pas de nom, il la trouve quand meme`() {
        val snap = FauxSnap(listOf("Théo", "Le Crew 🚓", "Le Crew du lundi"))
        assertEquals(PiloteSnap.Issue.OUVERTE, ouvrir(snap, "le crew"))
        // Jamais une ligne de la liste : elle ouvrirait le Snap reçu.
        assertEquals(listOf("chat", "loupe", "ligne:Le Crew 🚓"), snap.touches)
        assertEquals("", PiloteSnap.rapport)
    }

    @Test
    fun `des boutons sourds a l accessibilite recoivent un vrai appui`() {
        val snap = FauxSnap(listOf("Le Crew"), sourds = setOf("chat", "loupe", "ligne:Le Crew"))
        assertEquals(PiloteSnap.Issue.OUVERTE, ouvrir(snap, "Le Crew"))
        assertEquals(listOf("chat", "loupe", "ligne:Le Crew"), snap.touches)
    }

    @Test
    fun `un nom mal dicte se rattrape avec ceux que Snap affiche`() {
        for (dit in listOf("Le GPN", "le gipène", "le gypn", "G.I.P.N.")) {
            for (bloc in listOf(false, true)) {
                val snap = FauxSnap(listOf("Théo", "Le GIPN", "Maman", "Paul"), unBloc = bloc)
                assertEquals(dit, PiloteSnap.Issue.OUVERTE, ouvrir(snap, dit))
                assertEquals("Le GIPN", snap.page)
            }
        }
        // Deux noms aussi proches l'un que l'autre : il ne tire pas au sort.
        assertNull(PiloteSnap.proche(listOf("Crew A", "Crew B"), "crewc"))
        assertNull(PiloteSnap.proche(listOf("Théo", "Maman"), "crew"))
    }

    @Test
    fun `absent de la liste, la recherche suffit`() {
        val snap = FauxSnap(listOf("Théo"), amis = listOf("Théo", "Le Crew"))
        assertEquals(PiloteSnap.Issue.OUVERTE, ouvrir(snap, "Le Crew"))
    }

    @Test
    fun `Snap rouvre au fond d une discussion`() {
        val autre = FauxSnap(listOf("Théo", "Le Crew"), page = "Théo")
        assertEquals(PiloteSnap.Issue.OUVERTE, ouvrir(autre, "Le Crew"))
        assertEquals("Le Crew", autre.page)
        val deja = FauxSnap(listOf("Le Crew"), page = "Le Crew")
        assertEquals(PiloteSnap.Issue.OUVERTE, ouvrir(deja, "Le Crew"))
        assertTrue(deja.touches.isEmpty() && deja.ecrits.isEmpty())
    }

    @Test
    fun `introuvable, il ne touche a rien d autre`() {
        val snap = FauxSnap(listOf("Théo", "Maman"))
        assertEquals(PiloteSnap.Issue.INTROUVABLE, ouvrir(snap, "Le Crew"))
        assertEquals(listOf("chat", "loupe"), snap.touches)
        assertEquals(listOf("Le Crew", "Crew"), snap.ecrits)
        assertEquals(PiloteSnap.Issue.PAS_DEVANT, ouvrir(FauxSnap(emptyList(), devant = false), "Le Crew"))
    }

    @Test
    fun `Snap a change de tete, il le dit, avec un rapport sans aucun nom`() {
        assertEquals(PiloteSnap.Issue.PERDU, ouvrir(FauxSnap(listOf("Théo", "Le Crew"), ids = false, page = "chat"), "Le Crew"))
        assertTrue("0_resource_name_obfuscated" in PiloteSnap.rapport)
        assertFalse(Regex("Théo|Crew").containsMatchIn(PiloteSnap.rapport))
    }

    @Test
    fun `un nom dicte s ecrit de plusieurs facons`() {
        for (n in listOf("Le CREW", "crew", "C.R.E.W.", "le c r e w", "Le CREW 🚓")) assertEquals("crew", PiloteSnap.cle(n))
        assertEquals("le", PiloteSnap.cle("Le"))
    }
}
