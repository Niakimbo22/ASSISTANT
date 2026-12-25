package com.nico.assistant.core.discussion

import com.nico.assistant.ia.savoir.Carte
import com.nico.assistant.ui.ecrire.moment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DiscussionTest {

    @get:Rule
    val dossier = TemporaryFolder()

    private var maintenant = 1_000L
    private val fichier by lazy { java.io.File(dossier.root, "discussion.json") }
    private fun ouvrir() = Discussion(fichier, { maintenant }) { it() }

    @Test
    fun `on la retrouve en rouvrant, et tout effacer efface pour de bon`() {
        ouvrir().ajouter("salut", "Bonjour Nico.", pourIa = "Bonjour Nico.")
        val apres = ouvrir()
        assertEquals("Bonjour Nico.", apres.echanges.value.single().talos)
        apres.vider()
        assertTrue(ouvrir().echanges.value.isEmpty())
    }

    @Test
    fun `l IA ne relit que ce qu elle a le droit de savoir`() {
        val d = ouvrir()
        d.ajouter("lis mes messages", "Maman : tu rentres quand ?")
        d.ajouter("quelle heure est-il", "14 h.", pourIa = "14 h.")
        assertEquals(listOf("quelle heure est-il" to "14 h."), d.pourIa())
    }

    @Test
    fun `deux echanges au meme instant restent distincts, et la liste est bornee`() {
        val d = ouvrir()
        repeat(Discussion.MAX + 5) { d.ajouter("q$it", "r$it") }
        assertEquals(Discussion.MAX, d.echanges.value.map { it.id }.toSet().size)
        assertEquals("q5", d.echanges.value.first().toi)
    }

    @Test
    fun `un schema fini apres coup va sous sa reponse, pas sous la suivante`() {
        val d = ouvrir()
        val vide = Carte.Schema(1, "Pythagore")
        val premier = d.ajouter("explique", "Voilà.", cartes = listOf(vide))
        d.montrer(listOf(vide.copy(svg = "<svg/>")))
        assertEquals("<svg/>", (d.cartes.value[premier.id]!!.single() as Carte.Schema).svg)
        d.commencer()
        d.montrer(listOf(Carte.Horloge("10:00", "Minuteur")))
        assertTrue(d.cartes.value[premier.id]!!.single() is Carte.Schema)
    }

    @Test
    fun `une nouvelle discussion range l ancienne, qu on peut rouvrir ou effacer`() {
        val d = ouvrir()
        d.nouvelle()
        assertTrue("rien à ranger", d.historique.value.isEmpty())
        d.ajouter("salut", "Bonjour.", pourIa = "Bonjour.")
        maintenant += 60_000
        d.nouvelle()
        assertTrue("l'IA repart sans contexte", d.pourIa().isEmpty())
        d.ajouter("quelle heure est-il", "14 h.", pourIa = "14 h.")

        // Rouverte après un redémarrage, elle retrouve son contexte et l'autre se range.
        val apres = ouvrir()
        val vieille = apres.historique.value.single()
        assertEquals("Salut", vieille.titre)
        apres.reprendre(vieille.id)
        assertEquals(listOf("salut" to "Bonjour."), apres.pourIa())
        assertEquals("Quelle heure est-il", apres.historique.value.single().titre)

        apres.supprimer(apres.historique.value.single().id)
        assertTrue(ouvrir().historique.value.isEmpty())
        assertEquals("salut", ouvrir().echanges.value.single().toi)
    }

    @Test
    fun `la discussion du build 142 part dans l historique`() {
        fichier.writeText("""[{"id":5,"toi":"salut","talos":"Bonjour.","quand":5}]""")
        val d = ouvrir()
        assertTrue(d.echanges.value.isEmpty())
        assertEquals("Salut", d.historique.value.single().titre)
    }

    @Test
    fun `un fichier abime ne bloque rien`() {
        fichier.writeText("[{oups")
        assertTrue(ouvrir().echanges.value.isEmpty())
    }

    @Test
    fun `le moment se lit comme on le dit`() {
        fun le(jour: Int, h: Int, m: Int) = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, jour, h, m, 0) }.timeInMillis
        assertEquals("Aujourd'hui, 0 h 10", moment(le(25, 0, 10), le(25, 23, 0)))
        assertEquals("Hier, 23 h 50", moment(le(24, 23, 50), le(25, 0, 10)))
        assertEquals("Lundi 21 décembre, 9 h 05", moment(le(21, 9, 5), le(25, 12, 0)))
    }
}
