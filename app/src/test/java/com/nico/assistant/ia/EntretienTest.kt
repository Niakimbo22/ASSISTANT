package com.nico.assistant.ia

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EntretienTest {

    private class Faux(private val reponses: List<String?>) : Cerveau {
        override val nom = "Faux"
        val systemes = mutableListOf<String>()
        val recus = mutableListOf<String>()
        private var i = 0
        override suspend fun ouvrir(systeme: String, outils: List<OutilIa>): SessionCerveau {
            systemes += systeme
            return object : SessionCerveau {
                override suspend fun envoyer(texte: String): Reponse {
                    recus += texte
                    return Reponse(reponses[minOf(i++, reponses.lastIndex)] ?: throw ErreurCerveau("panne", ErreurCerveau.Type.RESEAU))
                }
                override suspend fun rendre(resultats: List<ResultatOutil>) = error("aucun outil")
            }
        }
    }

    @Test
    fun `une discussion puis la liste a valider`() = runTest {
        val c = Faux(listOf("Sympa ! Et tes amis ?", "- Nico est au lycée.\n- Nico est au lycée.\n**Bilan**\n- Le meilleur ami de Nico s'appelle Deklan"))
        val e = Entretien(listOf(c), "Nico", emptyList())
        assertTrue("Nico" in e.question)
        assertEquals("Sympa ! Et tes amis ?", e.repondre("je suis au lycée"))
        assertNull(e.repondre("c'est tout"))
        assertEquals(listOf("Nico est au lycée", "Le meilleur ami de Nico s'appelle Deklan"), e.bilan())
        assertTrue("je suis au lycée" in c.recus.last())
    }

    @Test
    fun `elle s arrete toute seule, et une panne ne la bloque pas`() = runTest {
        val e = Entretien(listOf(Faux(listOf(null))), "", emptyList())
        val questions = mutableListOf(e.question)
        while (true) questions += e.repondre("bla") ?: break
        assertEquals(Entretien.QUESTIONS, questions.size)
        assertEquals(questions.size, questions.toSet().size)
        assertNull("rien n'est inventé si le bilan échoue", e.bilan())
    }

    @Test
    fun `rien dit, rien a retenir`() = runTest {
        val e = Entretien(listOf(Faux(listOf("Et sinon ?"))), "Nico", emptyList())
        e.repondre("")
        assertEquals(emptyList<String>(), e.bilan())
        assertEquals(emptyList<String>(), Entretien.lireFaits("RIEN"))
    }
}
