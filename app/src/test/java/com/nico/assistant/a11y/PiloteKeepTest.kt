package com.nico.assistant.a11y

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PiloteKeepTest {

    private class Fiche(val titre: String, val lignes: List<LigneKeep>, val image: Boolean = false)

    /**
     * Un Keep de poche : une liste de cartes qui ne montrent que le début, des notes qui défilent
     * ligne à ligne, les éléments cochés repliés. [nomme] : ses champs disent leur nom.
     */
    private class FauxKeep(val fiches: List<Fiche>, val nomme: Boolean = true, val parPage: Int = 10, val devant: () -> Boolean = { true },
        /** Notes d'où le retour ne marche pas, et d'où il ferme Keep. */
        val collees: Set<String> = emptySet(), val fermantes: Set<String> = emptySet(), val listeMouvante: Boolean = false, val raides: Set<String> = emptySet()) : EcranPilote {
        var ferme = false
        var ouvertures = 0
        var ouverte: Fiche? = null
        var debut = 0
        var ligne = 0
        var deplie = false
        var retours = 0
        val touches = ArrayList<String>()

        override fun racine(): Vu? = if (!devant() || ferme) null else Vu(classe = "FrameLayout", droite = 1080, bas = 2400, enfants = ouverte?.let(::note) ?: liste())

        private fun liste(): List<Vu> {
            // Trois cartes et demie : la quatrième dépasse, sans montrer son texte.
            val cartes = fiches.drop(debut).take(4).mapIndexed { i, f ->
                val textes = if (f.image) emptyList() else listOf(f.titre) + if (i == 3) emptyList() else f.lignes.take(3).map { it.texte.take(60) }
                Vu(classe = "CardView", cliquable = true, gauche = 20, droite = 1060, haut = 300 + i * 500, bas = 780 + i * 500, touche = f,
                    enfants = textes.filter { it.isNotEmpty() }.mapIndexed { k, t -> Vu(texte = t, classe = "TextView", gauche = 40, droite = 1000, haut = 320 + i * 500 + k * 50, bas = 360 + i * 500 + k * 50) })
            }
            return listOf(
                Vu(texte = "Rechercher dans vos notes", cliquable = true, gauche = 20, droite = 1060, haut = 100, bas = 220, touche = "recherche"),
                Vu(classe = "RecyclerView", id = if (listeMouvante) "keep:id/browse$retours" else "keep:id/browse", defilable = true, droite = 1080, haut = 240, bas = 2300, touche = "liste", enfants = listOf(Vu(texte = "Autres", gauche = 20, droite = 1060, haut = 250, bas = 290)) + cartes),
                Vu(description = "Nouvelle note", cliquable = true, gauche = 880, droite = 1040, haut = 2100, bas = 2260, touche = "nouvelle")
            )
        }

        private fun note(f: Fiche): List<Vu> {
            val rangs = ArrayList<List<Vu>>()
            rangs += listOf(Vu(texte = f.titre, indice = if (nomme) "Titre" else "", id = if (nomme) "keep:id/editable_title" else "", classe = "EditText", champ = true, gauche = 60, droite = 1000))
            if (f.image) rangs += listOf(Vu(classe = "ImageView", description = "", gauche = 0, droite = 1080))
            else {
                val coches = f.lignes.filter { it.coche == true }
                (f.lignes.filter { it.coche != true }).forEach { rangs += rang(it) }
                if (coches.isNotEmpty()) {
                    rangs += listOf(Vu(texte = "${coches.size} éléments cochés", cliquable = true, gauche = 60, droite = 1000, touche = "deplier"))
                    if (deplie) coches.forEach { rangs += rang(it) }
                }
            }
            dernier = rangs.size
            val vus = rangs.drop(ligne).take(parPage).flatMapIndexed { i, r -> r.map { it.a(300 + i * 150) } }
            return listOf(
                Vu(description = "Revenir en haut de la page", cliquable = true, droite = 150, haut = 80, bas = 220, touche = "retour"),
                Vu(classe = "RecyclerView", defilable = true, droite = 1080, haut = 240, bas = 2200, touche = "note", enfants = vus),
                Vu(description = "Supprimer", cliquable = true, gauche = 900, droite = 1060, haut = 2220, bas = 2380, touche = "supprimer")
            )
        }

        private var dernier = 0
        private fun rang(l: LigneKeep) = listOfNotNull(
            l.coche?.let { Vu(classe = "CheckBox", cochable = true, coche = it, cliquable = true, gauche = 60, droite = 140, touche = "case") },
            Vu(texte = l.texte, classe = "EditText", champ = true, gauche = 160, droite = 940)
        )
        private fun Vu.a(y: Int) = Vu(texte, description, id, indice, classe, cliquable, champ, cochable, coche, defilable, gauche, y, droite, y + 100, enfants, touche)

        override fun toucher(v: Vu): Boolean {
            when (val t = v.touche) {
                is Fiche -> { ouverte = t; ligne = 0; deplie = false }
                "deplier" -> { touches += "deplier"; deplie = true }
                else -> { touches += "$t"; return false }
            }
            return true
        }
        override fun defiler(v: Vu): Boolean = when (v.touche) {
            "liste" -> if (debut + 4 >= fiches.size) false else { debut = minOf(debut + 3, fiches.size - 4); true }
            else -> if (ouverte!!.titre in raides || ligne + parPage >= dernier) false else { ligne = minOf(ligne + parPage - 2, dernier - parPage); true }
        }
        override fun retour() { retours++; check(ouverte != null) { "un retour depuis la liste fermerait Keep" }
            if (ouverte!!.titre in collees) return
            if (ouverte!!.titre in fermantes) ferme = true
            ouverte = null
        }
        override suspend fun glisser(v: Vu): Boolean { if (ligne + parPage < dernier) ligne = minOf(ligne + parPage - 2, dernier - parPage); return true }
        override fun rouvrir(): Boolean { ouvertures++; ferme = false; ouverte = null; debut = 0; return true }
    }

    private fun copier(k: FauxKeep, compte: (Int) -> Unit = {}) = runBlocking { PiloteKeep(k, attente = {}).copier(compte) }
    private fun texte(n: Int, long: Int = 1) = Fiche("Note $n", listOf(LigneKeep("Contenu $n. " + "Une phrase de plus. ".repeat(long))))

    @Test
    fun `toutes les notes et tout leur texte`() {
        val fiches = (1..23).map { texte(it, if (it % 5 == 0) 900 else 1) }
        val k = FauxKeep(fiches)
        val fait = copier(k)
        assertTrue(fait.complete)
        assertEquals(0, fait.ratees)
        assertEquals(fiches.map { it.titre }, fait.notes.map { it.titre })
        fiches.zip(fait.notes).forEach { (f, n) -> assertEquals(f.lignes.map { it.texte.trim() }, n.lignes.map { it.texte.trim() }) }
        assertEquals("rien d'autre n'est touché", emptyList<String>(), k.touches)
    }

    @Test
    fun `une longue liste, avec ses éléments cochés repliés`() {
        val lignes = (1..60).map { LigneKeep("Article $it", it % 3 == 0) }
        val k = FauxKeep(listOf(Fiche("Courses", lignes), texte(2)))
        val fait = copier(k)
        assertEquals(lignes.filter { it.coche == false } + lignes.filter { it.coche == true }, fait.notes[0].lignes)
        assertEquals(0, fait.ratees)
        assertEquals(listOf("deplier"), k.touches)
    }

    @Test
    fun `une note en plusieurs champs garde toutes ses lignes, même sans noms`() {
        val lignes = (1..40).map { LigneKeep("Paragraphe $it") }
        val n = copier(FauxKeep(listOf(Fiche("Journal", lignes)), nomme = false)).notes.single()
        assertEquals("Journal", n.titre)
        assertEquals(lignes, n.lignes)
    }

    @Test
    fun `une image seule compte comme ratée, sans arrêter les autres`() {
        val fait = copier(FauxKeep(listOf(texte(1), Fiche("", emptyList(), image = true), texte(3))))
        assertEquals(listOf("Note 1", "Note 3"), fait.notes.map { it.titre })
    }

    @Test
    fun `quitter Keep en route rend ce qui est déjà lu`() {
        var devant = true
        val fait = copier(FauxKeep((1..20).map { texte(it) }, devant = { devant })) { if (it == 5) devant = false }
        assertEquals(5, fait.notes.size)
        assertFalse(fait.complete)
        assertFalse("aucun mot des notes dans le journal", "Contenu" in fait.journal || "Note 1" in fait.journal)
    }

    @Test
    fun `une liste qui change de forme après chaque note reste la liste`() {
        val k = FauxKeep((1..20).map { texte(it) }, listeMouvante = true)
        val fait = copier(k)
        assertEquals((1..20).map { "Note $it" }, fait.notes.map { it.titre })
        assertTrue(fait.complete)
        assertEquals("sans avoir à rouvrir Keep", 0, k.ouvertures)
    }

    @Test
    fun `perdu en route, on rouvre Keep et on continue`() {
        val k = FauxKeep((1..20).map { texte(it) }, collees = setOf("Note 1", "Note 9"), fermantes = setOf("Note 4"))
        val fait = copier(k)
        assertEquals((1..20).map { "Note $it" }, fait.notes.map { it.titre })
        assertTrue(fait.complete)
        // La note 4 dépasse d'abord en bas de l'écran : elle s'ouvre deux fois, et ferme Keep deux fois.
        assertEquals(4, k.ouvertures)
    }

    @Test
    fun `une note qui ne défile qu'au doigt est lue jusqu'au bout`() {
        val lignes = (1..60).map { LigneKeep("Couplet $it") }
        val fait = copier(FauxKeep(listOf(Fiche("Jersey", lignes), texte(2)), raides = setOf("Jersey", "Note 2")))
        assertEquals(lignes, fait.notes[0].lignes)
        assertEquals(2, fait.notes.size)
        // Et les cochées, une fois dépliées.
        val cases = (1..60).map { LigneKeep("Article $it", it % 2 == 0) }
        assertEquals(60, copier(FauxKeep(listOf(Fiche("Courses", cases)), raides = setOf("Courses"))).notes[0].lignes.size)
    }

    @Test
    fun `Keep toujours fermé, on n'insiste pas`() {
        val k = FauxKeep((1..20).map { texte(it) }, fermantes = (1..20).map { "Note $it" }.toSet())
        val fait = copier(k)
        assertEquals(3, fait.notes.size)
        assertFalse(fait.complete)
        assertEquals(2, k.ouvertures)
    }

    @Test
    fun `rien à lire`() {
        assertEquals(0, copier(FauxKeep(emptyList())).notes.size)
        assertEquals(0, copier(FauxKeep(listOf(texte(1)), devant = { false })).notes.size)
    }

    @Test
    fun `coller deux pages`() {
        fun l(vararg t: String) = t.map { LigneKeep(it) }
        assertEquals(l("a", "b", "c", "d"), PiloteKeep.enchainer(l("a", "b", "c"), l("b", "c", "d")))
        assertEquals(l("a", "b", "c"), PiloteKeep.enchainer(l("a", "b", "c"), l("a", "b")))
        assertEquals(l("a", "a", "a"), PiloteKeep.enchainer(l("a", "a"), l("a", "a", "a")))
        assertEquals(l("a", "b"), PiloteKeep.enchainer(l("a"), l("b")))
    }

    @Test
    fun `le fichier se lit comme un export de Google`() {
        val zip = CopieKeep.enZip(CopieFaite(listOf(NoteKeep("Courses", listOf(LigneKeep("lait", true), LigneKeep("pain", false))), NoteKeep("", listOf(LigneKeep("un\ndeux")))), 1, true, ""), 1_000_000)
        val pieces = HashMap<String, String>()
        ZipInputStream(ByteArrayInputStream(zip)).use { z -> while (true) { val e = z.nextEntry ?: break; pieces[e.name] = String(z.readBytes()) } }
        val courses = org.json.JSONObject(pieces["Keep/00000.json"]!!)
        assertTrue(courses.getJSONArray("listContent").getJSONObject(0).getBoolean("isChecked"))
        assertEquals("un\ndeux", org.json.JSONObject(pieces["Keep/00001.json"]!!).getString("textContent"))
        assertEquals(1, org.json.JSONObject(pieces["talos.json"]!!).getInt("ratees"))
    }

    @Test
    fun `la recherche n est jamais une note`() {
        assertNull(PiloteKeep.liste(Vu(defilable = true, droite = 1000, bas = 1000, enfants = listOf(Vu(texte = "Rechercher", cliquable = true, droite = 1000, bas = 100)))))
    }

    @Test
    fun `une rangée touchable n'est pas une note, celles qu'elle contient si`() {
        fun note(t: String, x: Int) = Vu(cliquable = true, gauche = x, droite = x + 500, haut = 100, bas = 400, enfants = listOf(Vu(texte = t, gauche = x, droite = x + 400, haut = 100, bas = 150)))
        val rang = Vu(cliquable = true, droite = 1000, haut = 100, bas = 420, enfants = listOf(note("Une", 0), note("Deux", 500)))
        val liste = Vu(defilable = true, droite = 1000, bas = 2000, enfants = listOf(rang))
        assertEquals(listOf("Une", "Deux"), PiloteKeep.cartes(liste).map { it.first })
    }

    @Test
    fun `une ligne à cheval sur le bas, sans sa case, attend la page suivante`() {
        fun ligne(t: String, y: Int, bas: Int, case: Boolean) = listOfNotNull(
            Vu(cochable = true, gauche = 0, droite = 80, haut = y, bas = bas).takeIf { case }, Vu(texte = t, champ = true, gauche = 100, droite = 900, haut = y, bas = bas))
        val zone = Vu(defilable = true, droite = 1000, haut = 100, bas = 420, enfants = ligne("un", 120, 220, true) + ligne("deux", 220, 320, true) + ligne("trois", 410, 420, false))
        assertEquals(listOf("un", "deux"), PiloteKeep.page(Vu(droite = 1000, bas = 1000, enfants = listOf(zone)), premiere = false).lignes.map { it.texte })
        // Du texte simple, lui, est toujours lu en entier.
        val texte = Vu(defilable = true, droite = 1000, haut = 100, bas = 420, enfants = ligne("un long texte", 120, 420, false))
        assertEquals(1, PiloteKeep.page(Vu(droite = 1000, bas = 1000, enfants = listOf(texte)), premiere = false).lignes.size)
    }
}
