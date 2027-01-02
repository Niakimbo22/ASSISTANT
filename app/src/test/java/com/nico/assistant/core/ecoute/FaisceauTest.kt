package com.nico.assistant.core.ecoute

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** La recherche de la phrase, avec un réseau de papier à la place des 650 Mo. */
class FaisceauTest {

    private val morceaux = Morceaux(
        ("<unk>|▁|M|C|e|t|s|a|i|l|o|n|u|p|d|x|8|ь|▁M|et|ets|ai|ais|▁Mais|▁l|▁le|▁s|on|▁son|▁m|▁mais|▁C|▁Co|up|upe|▁d|▁di|▁dix|▁Di|▁Dix|▁8|▁ь|<blk>").split('|').mapIndexed { i, m -> "$m $i" }
    )
    private val numero = ("<unk>|▁|M|C|e|t|s|a|i|l|o|n|u|p|d|x|8|ь|▁M|et|ets|ai|ais|▁Mais|▁l|▁le|▁s|on|▁son|▁m|▁mais|▁C|▁Co|up|upe|▁d|▁di|▁dix|▁Di|▁Dix|▁8|▁ь|<blk>").split('|').withIndex().associate { (i, m) -> m to i }

    /** @param sons ce que le réseau entend à chaque instant, selon le dernier morceau écrit : note de chaque morceau possible */
    private inner class Papier(private val sons: List<(String) -> Map<String, Float>>) : Plume {
        override val instants = sons.size
        override val memoireVide = Memoire(FloatArray(0), FloatArray(0))
        override fun lire(instant: Int, derniers: List<Pair<Int, Memoire>>) = derniers.map { (d, memoire) ->
            val notes = FloatArray(numero.size + 5) { -30f }
            val entendu = sons[instant](numero.entries.first { it.value == d }.key)
            entendu.forEach { (m, note) -> notes[numero.getValue(m)] = note }
            // Chaque morceau dure un instant.
            notes[numero.size + 1] = 0f
            Avis(notes, memoire)
        }
    }

    private fun entendre(vararg sons: Map<String, Float>) = Papier(sons.map { m -> { _: String -> m } })

    private fun chercher(plume: Plume, vararg mots: MotAttendu) = Faisceau(morceaux, NomsAttendus.de(mots.toList(), morceaux)).chercher(plume)

    /** « Mets le son » ou « Mais le son » : au premier mot, la différence tient à presque rien. */
    private fun metsLeSon(mais: Float, mets: Float) = Papier(
        listOf(
            { _ -> mapOf("▁Mais" to mais, "▁M" to mets) },
            { dernier -> if (dernier == "▁M") mapOf("ets" to -0.05f) else mapOf("<blk>" to -0.05f) },
            { _ -> mapOf("▁le" to -0.05f) },
            { _ -> mapOf("▁son" to -0.05f) }
        )
    )

    @Test
    fun `un mot se decoupe comme le reseau l ecrirait`() {
        assertArrayEquals(intArrayOf(numero.getValue("▁M"), numero.getValue("ets"), numero.getValue("▁le")), morceaux.decouper("Mets le"))
        // Une lettre qu'il ne connaît pas : le mot ne se souffle pas.
        assertEquals(0, morceaux.decouper("Zoé").size)
    }

    @Test
    fun `sans rien souffler, ce qui sonne le mieux`() {
        assertEquals("Mais le son", chercher(metsLeSon(-0.3f, -1.6f)).first())
        assertEquals("Mets le son", chercher(metsLeSon(-1.6f, -0.3f)).first())
        // L'autre lecture n'est pas perdue : le moteur interne la relira.
        assertTrue("Mets le son" in chercher(metsLeSon(-0.3f, -1.6f)))
    }

    @Test
    fun `un debut attendu departage deux mots qui se ressemblent`() {
        assertEquals("Mets le son", chercher(metsLeSon(-0.3f, -1.6f), MotAttendu("Mets le", 1.1f, enTete = true)).first())
    }

    @Test
    fun `mais un mot entendu clairement l emporte`() {
        assertEquals("Mais le son", chercher(metsLeSon(-0.01f, -8f), MotAttendu("Mets le", 1.1f, enTete = true)).first())
    }

    @Test
    fun `un mot attendu laisse en route ne rapporte rien`() {
        // « Mets le » est attendu, et la phrase s'arrête à « Mets » : ce qu'elle avait gagné est rendu.
        val plume = Papier(
            listOf(
                { _ -> mapOf("▁Mais" to -0.3f, "▁M" to -1.6f) },
                { dernier -> if (dernier == "▁M") mapOf("ets" to -0.05f) else mapOf("<blk>" to -0.05f) },
                { _ -> mapOf("▁son" to -0.05f) }
            )
        )
        assertEquals("Mais son", chercher(plume, MotAttendu("Mets le", 1.1f, enTete = true)).first())
    }

    @Test
    fun `un debut de phrase ne se souffle pas au milieu`() {
        fun gain(enTete: Boolean) = NomsAttendus.de(listOf(MotAttendu("Mais", 1f, enTete)), morceaux).suites(0).keys
        assertEquals(setOf(numero.getValue("▁Mais")), gain(enTete = true))
        assertEquals(setOf(numero.getValue("▁Mais"), numero.getValue("▁mais")), gain(enTete = false))
    }

    @Test
    fun `jamais un autre alphabet`() {
        assertEquals("Mais", chercher(entendre(mapOf("▁ь" to -0.01f, "▁Mais" to -5f))).first())
    }

    @Test
    fun `dix huit ecrit a moitie en chiffres`() {
        fun texte(vararg m: String) = morceaux.texte(m.map { numero.getValue(it) })
        assertEquals("18", texte("▁Dix", "▁8"))
        assertEquals("son 18", texte("▁son", "▁dix", "▁8"))
        assertEquals("dix 88", texte("▁dix", "▁8", "8"))
    }

    @Test
    fun `personne n a parle`() {
        assertEquals(emptyList<String>(), chercher(entendre(mapOf("<blk>" to 0f), mapOf("<blk>" to 0f))))
    }
}
