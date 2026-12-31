package com.nico.assistant.musique

import com.nico.assistant.a11y.MusicAccessibilityService
import com.nico.assistant.action.ActionResult
import com.nico.assistant.propositions.Geste
import com.nico.assistant.propositions.Phrases
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LanceurMusiqueTest {

    /** Une appli qui ne joue que sur certains gestes, et après un certain temps. */
    private class Faux(private val temps: TestScope, val joueSur: Set<String>, val apresMs: Long = 500, val ecran: Boolean = true, val refuse: Boolean = false) : TelephoneMusique {
        val gestes = mutableListOf<String>()
        var fini = false
        private var depuis: Long? = null
        private fun geste(nom: String) {
            gestes += nom
            if (nom in joueSur && depuis == null) depuis = temps.currentTime + apresMs
        }
        override fun joue() = depuis?.let { temps.currentTime >= it } ?: false
        override fun touche() = geste("touche")
        override suspend fun demander(paquet: String): Boolean = ("demander" in joueSur).also { if (it) geste("demander") }
        override fun bouton(paquet: String) = geste("bouton")
        override fun ouvrir(paquet: String, auHasard: Boolean): ActionResult {
            if (refuse) return ActionResult.Failure("bloqué")
            geste(if (auHasard) "ouvrir" else "ouvrir sans choisir")
            return ActionResult.Success()
        }
        override fun toucherLecture(paquet: String, auHasard: Boolean): Boolean = ecran.also { if (it) geste("ecran") }
        override fun finir() { fini = true }
    }

    @Test
    fun `une appli qui ecoute joue sans s ouvrir`() = runTest {
        val t = Faux(this, setOf("demander"))
        assertEquals(Lancement.Joue, LanceurMusique(t).lancer("musique", reprendre = false))
        assertEquals(listOf("demander"), t.gestes)
        assertTrue(t.fini)
    }

    @Test
    fun `Deezer ferme, le lien le lance meme s il met quatre secondes a demarrer`() = runTest {
        val t = Faux(this, setOf("ouvrir"), apresMs = 4_000)
        assertEquals(Lancement.Joue, LanceurMusique(t).lancer("musique", reprendre = false))
        assertEquals(listOf("ouvrir"), t.gestes)
    }

    @Test
    fun `une appli ouverte mais muette recoit la touche puis l ecran`() = runTest {
        val t = Faux(this, setOf("ecran"))
        assertEquals(Lancement.Joue, LanceurMusique(t).lancer("musique", reprendre = false))
        assertEquals(listOf("ouvrir", "bouton", "ecran"), t.gestes)
    }

    @Test
    fun `rien ne s entend, il ne dit pas que c est fait`() = runTest {
        val t = Faux(this, emptySet(), ecran = false)
        assertEquals(Lancement.Ouverte, LanceurMusique(t).lancer("musique", reprendre = true))
        assertTrue(currentTime < LanceurMusique.DELAI_MS)
    }

    @Test
    fun `sans appli connue ou sans autorisation, il dit pourquoi`() = runTest {
        assertEquals(Lancement.SansAppli, LanceurMusique(Faux(this, emptySet())).lancer(null, reprendre = false))
        assertEquals(Lancement.Bloque("bloqué"), LanceurMusique(Faux(this, emptySet(), refuse = true)).lancer("musique", reprendre = false))
    }

    @Test
    fun `reprendre commence par ce qui etait en pause`() = runTest {
        val t = Faux(this, setOf("touche"))
        assertEquals(Lancement.Joue, LanceurMusique(t).lancer("musique", reprendre = true))
        assertEquals(listOf("touche"), t.gestes)
    }

    @Test
    fun `remets ma musique attend que l appli se reveille au lieu de l ouvrir`() = runTest {
        val t = Faux(this, setOf("touche"), apresMs = 3_000)
        assertEquals(Lancement.Joue, LanceurMusique(t).lancer("musique", reprendre = true, auHasard = false))
        assertEquals(listOf("touche"), t.gestes)
    }

    @Test
    fun `remets ma musique ne lance jamais autre chose`() = runTest {
        val t = Faux(this, setOf("ouvrir"))
        assertEquals(Lancement.Ouverte, LanceurMusique(t).lancer("musique", reprendre = true, auHasard = false))
        assertTrue("ouvrir sans choisir" in t.gestes)
        assertTrue(currentTime < LanceurMusique.DELAI_MS)
    }

    @Test
    fun `le bouton lecture, pas les playlists`() {
        assertEquals(0, MusicAccessibilityService.rangLecture(null, "Lecture"))
        assertEquals(0, MusicAccessibilityService.rangLecture("Écouter", null))
        assertEquals(1, MusicAccessibilityService.rangLecture(null, "Lancer Flow"))
        assertNull(MusicAccessibilityService.rangLecture("Playlists", null))
        assertNull(MusicAccessibilityService.rangLecture(null, "Pause"))
        assertNull(MusicAccessibilityService.rangLecture("Lecture en cours", null))
    }

    @Test
    fun `le compte rendu dit quoi faire`() {
        assertEquals("Ton appli est ouverte", Phrases.bilan(emptyList(), listOf(Geste.MUSIQUE), emptyList()).first)
        assertEquals("Je n'ai pas pu lancer la musique", Phrases.bilan(emptyList(), emptyList(), listOf(Geste.MUSIQUE)).first)
    }
}
