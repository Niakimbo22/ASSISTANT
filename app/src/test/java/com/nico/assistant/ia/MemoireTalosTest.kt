package com.nico.assistant.ia

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MemoireTalosTest {

    private lateinit var memoire: MemoireTalos

    @Before
    fun setUp() {
        // Singleton : on repart d'une mémoire vide à chaque test.
        memoire = MemoireTalos.de(ApplicationProvider.getApplicationContext<Context>())
        memoire.toutEffacer()
    }

    private fun textes() = memoire.souvenirs.value.map { it.texte }

    @Test
    fun `retenir ajoute un fait`() {
        assertTrue(memoire.retenir("Nico aime le rock."))
        assertEquals(listOf("Nico aime le rock"), textes())
    }

    @Test
    fun `retenir refuse un doublon sans tenir compte de la casse`() {
        assertTrue(memoire.retenir("Nico aime le rock"))
        assertFalse(memoire.retenir("NICO AIME LE ROCK"))
        assertEquals(1, textes().size)
    }

    @Test
    fun `retenir refuse un texte vide`() {
        assertFalse(memoire.retenir("   "))
        assertTrue(textes().isEmpty())
    }

    @Test
    fun `la memoire est plafonnee en gardant les plus recents`() {
        for (i in 1..MemoireTalos.MAX + 5) memoire.retenir("fait numero $i", maintenant = i.toLong())
        val t = textes()
        assertEquals(MemoireTalos.MAX, t.size)
        assertEquals("fait numero 6", t.first())
        assertEquals("fait numero ${MemoireTalos.MAX + 5}", t.last())
    }

    @Test
    fun `oublier par mot cle renvoie le nombre retire`() {
        memoire.retenir("Nico aime le rock")
        memoire.retenir("Sa soeur aime le jazz")
        memoire.retenir("Il habite à Meylan")
        assertEquals(2, memoire.oublier("AIME"))
        assertEquals(listOf("Il habite à Meylan"), textes())
        assertEquals(0, memoire.oublier("inconnu"))
        assertEquals(0, memoire.oublier("  "))
    }

    @Test
    fun `toutEffacer vide la memoire`() {
        memoire.retenir("un")
        memoire.retenir("deux")
        memoire.toutEffacer()
        assertTrue(textes().isEmpty())
    }

    @Test
    fun `les souvenirs survivent a une relecture du fichier`() {
        memoire.retenir("Nico aime le rock")
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val brut = ctx.getSharedPreferences("talos_memoire", Context.MODE_PRIVATE).getString("souvenirs", "")
        assertTrue(brut.orEmpty().contains("Nico aime le rock"))
    }
}
