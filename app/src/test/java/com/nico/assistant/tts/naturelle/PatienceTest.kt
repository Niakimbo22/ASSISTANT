package com.nico.assistant.tts.naturelle

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.abs

/** « Son avec phrase, ça alterne » (Nico, 02/01/2027). */
@OptIn(ExperimentalCoroutinesApi::class)
class PatienceTest {

    @get:Rule
    val dossier = TemporaryFolder()

    private val entendu = mutableListOf<String>()
    private var pretes = true

    private fun TestScope.meuble() = object : Meuble {
        override fun patienter(texte: String): Boolean = pretes.also { if (it) entendu += "$currentTime $texte" }
        override fun sonner() {
            entendu += "$currentTime ♪"
        }
    }

    private suspend fun TestScope.attendre(p: Patience, ms: Long, silence: () -> Boolean = { true }, cherche: () -> Boolean = { false }): List<String> {
        entendu.clear()
        val debut = currentTime
        val job = launch { p.meubler(silence, cherche) }
        advanceTimeBy(ms)
        job.cancel()
        return entendu.map { val (t, quoi) = it.split(" ", limit = 2); "${t.toLong() - debut} $quoi" }
    }

    @Test
    fun `une reponse rapide ne s accompagne de rien`() = runTest {
        assertEquals(emptyList<String>(), attendre(Patience(meuble()), 3_400))
    }

    @Test
    fun `un son, une phrase, un son, et la fois d apres l inverse`() = runTest {
        val p = Patience(meuble())
        assertEquals(listOf("3500 ♪", "8500 Je réfléchis.", "13500 ♪", "18500 J'y suis presque."), attendre(p, 19_000))
        assertEquals(listOf("3500 Je regarde ça.", "8500 ♪", "13500 Encore un petit instant."), attendre(p, 14_000))
        assertEquals("encore une fois un son", "3500 ♪", attendre(p, 4_000).single())
    }

    @Test
    fun `il dit ce qu il fait, et pas toujours pareil`() = runTest {
        val p = Patience(meuble())
        attendre(p, 4_000)
        val recherche = attendre(p, 4_000, cherche = { true }).single()
        assertTrue(recherche, "Je cherche" in recherche || "Je vérifie" in recherche)
        attendre(p, 4_000)
        assertFalse(recherche == attendre(p, 4_000, cherche = { true }).single())
    }

    @Test
    fun `une phrase pas encore prete laisse la place au son`() = runTest {
        pretes = false
        assertEquals(listOf("3500 ♪", "8500 ♪"), attendre(Patience(meuble()), 9_000))
    }

    @Test
    fun `rien pendant qu il attend un oui`() = runTest {
        var libre = false
        val p = Patience(meuble())
        assertEquals(listOf("8500 ♪"), attendre(p, 9_000, silence = { libre.also { libre = true } }))
    }

    @Test
    fun `les notes sont courtes, douces, et s eteignent`() {
        val son = ClipsAttente.notes(24_000)
        assertTrue(son.size in 24_000 * 4 / 10..24_000 * 8 / 10)
        val pic = son.maxOf { abs(it) }
        assertTrue("$pic", pic in 0.05f..0.2f)
        assertTrue("sans claquement à la fin", son.takeLast(240).all { abs(it) < pic / 30 })
        assertTrue("ni au début", abs(son[0]) < 0.001f)
    }

    @Test
    fun `une phrase gardee sur le telephone se relit telle quelle`() {
        val f = java.io.File(dossier.root, "attente/a.son")
        assertEquals(null, ClipsAttente.lire(f))
        ClipsAttente.ecrire(f, 24_000, floatArrayOf(0f, 0.5f, -0.5f, 2f))
        val (frequence, onde) = ClipsAttente.lire(f)!!
        assertEquals(24_000, frequence)
        assertEquals(listOf(0f, 0.5f, -0.5f, 1f), onde.map { Math.round(it * 100) / 100f })
        f.writeBytes(ByteArray(3))
        assertEquals("abîmée, elle ne se joue pas", null, ClipsAttente.lire(f))
    }
}
