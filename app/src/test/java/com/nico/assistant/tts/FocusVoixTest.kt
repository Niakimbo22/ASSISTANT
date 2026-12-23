package com.nico.assistant.tts

import android.content.Context
import android.media.AudioManager
import android.os.Looper
import android.speech.tts.TextToSpeech
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class FocusVoixTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val audio get() = shadowOf(context.getSystemService(AudioManager::class.java))
    private val a = Any()
    private val b = Any()

    @After
    fun rendreTout() {
        FocusVoix.rendre(a)
        FocusVoix.rendre(b)
    }

    @Test
    fun `une seule demande, rendue quand plus personne ne parle`() {
        FocusVoix.prendre(context, a)
        val demande = audio.lastAudioFocusRequest.audioFocusRequest
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, demande.focusGain)
        FocusVoix.prendre(context, b)
        assertEquals(demande, audio.lastAudioFocusRequest.audioFocusRequest)
        FocusVoix.rendre(a)
        assertNull(audio.lastAbandonedAudioFocusRequest)
        FocusVoix.rendre(b)
        assertEquals(demande, audio.lastAbandonedAudioFocusRequest)
    }

    @Test
    fun `la voix d Android prend le focus puis le rend, meme coupee`() {
        val manager = TtsManager(context)
        manager.onInit(TextToSpeech.SUCCESS)
        manager.speak("Bonjour")
        assertNotNull(audio.lastAudioFocusRequest)
        shadowOf(Looper.getMainLooper()).idle()
        manager.stop()
        assertNotNull(audio.lastAbandonedAudioFocusRequest)
    }

    @Test
    fun `sans moteur vocal, Talos ne fait pas semblant de parler`() {
        val manager = TtsManager(context)
        manager.speak("En attente")
        manager.onInit(TextToSpeech.ERROR)
        assertFalse(manager.isSpeaking)
        manager.speak("Encore")
        manager.ajouter("Et encore")
        assertFalse(manager.isSpeaking)
    }
}
