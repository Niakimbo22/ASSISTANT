package com.nico.assistant.core.noms

import com.nico.assistant.core.stt.SpeechManager
import android.speech.RecognizerIntent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReentendusTest {

    private val memoire get() = Reentendus.de(ApplicationProvider.getApplicationContext())

    @Test
    fun `une erreur corrigee ne revient pas, et le mot est souffle au moteur vocal`() {
        assertTrue(memoire.retenir("c'est quoi un bouquet misère", "C'est quoi un bouc émissaire ?"))
        assertEquals("C'est quoi un bouc émissaire ?", memoire.juste("C'est quoi un bouquet misère ?"))
        assertNull("une autre phrase n'est pas touchée", memoire.juste("un bouquet misère"))
        assertEquals(listOf("bouc émissaire"), memoire.mots())
        val demande = SpeechManager(ApplicationProvider.getApplicationContext()).buildIntent()
        assertTrue("bouc émissaire" in demande.getStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS)!!)
        // Bug du 24/12 : la ponctuation n'avait jamais été demandée à Android.
        assertEquals("latency", demande.getStringExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING))

        memoire.oublier("c'est quoi un bouquet misère")
        assertNull(memoire.juste("c'est quoi un bouquet misère"))
    }

    @Test
    fun `rien d invraisemblable n est retenu`() {
        assertFalse(memoire.retenir("bouquet misère", "Laisse tomber, merci"))
        assertFalse("seule la ponctuation change", memoire.retenir("quoi de neuf", "Quoi de neuf ?"))
    }

    @Test
    fun `seulement les mots rates`() {
        assertEquals("bouc émissaire", Reentendus.difference("bouquet misere", "Bouc émissaire.")?.lowercase())
        assertEquals("l'ornithorynque", Reentendus.difference("parle moi de lors nitho rink", "Parle-moi de l'ornithorynque"))
        assertNull(Reentendus.difference("quoi de neuf", "Quoi de neuf ?"))
    }
}
