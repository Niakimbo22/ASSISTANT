package com.nico.assistant.core.voix

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** Le micro passe de la veille à l'écoute sans se fermer, et ne reste jamais ouvert pour rien. */
@RunWith(RobolectricTestRunner::class)
class RelaisMicroTest {

    private fun micro() = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, 64_000)
        .also { assertEquals(AudioRecord.STATE_INITIALIZED, it.state) }

    private val AudioRecord.ferme get() = state == AudioRecord.STATE_UNINITIALIZED

    @After
    fun ranger() = RelaisMicro.jeter()

    @Test
    fun `l ecoute recoit le micro ouvert et le debut de la phrase, une seule fois`() {
        val m = micro()
        RelaisMicro.donner(RelaisMicro.Relais(m, shortArrayOf(1, 2, 3)))
        val recu = RelaisMicro.prendre()
        assertNotNull(recu)
        assertArrayEquals(shortArrayOf(1, 2, 3), recu!!.debut)
        assertEquals(false, recu.micro.ferme)
        assertNull(RelaisMicro.prendre())
        m.release()
    }

    /** Il attend depuis trop longtemps : du son s'est perdu, mieux vaut rouvrir. */
    @Test
    fun `un relais trop vieux se referme`() {
        val m = micro()
        RelaisMicro.donner(RelaisMicro.Relais(m, ShortArray(0)))
        ShadowSystemClock.advanceBy(Duration.ofMillis(1_600))
        assertNull(RelaisMicro.prendre())
        assertEquals(true, m.ferme)
    }

    @Test
    fun `personne ne le prend, il se ferme`() {
        val premier = micro()
        val second = micro()
        RelaisMicro.donner(RelaisMicro.Relais(premier, ShortArray(0)))
        RelaisMicro.donner(RelaisMicro.Relais(second, ShortArray(0)))
        assertEquals(listOf(true, false), listOf(premier.ferme, second.ferme))
        RelaisMicro.jeter()
        assertEquals(true, second.ferme)
        assertNull(RelaisMicro.prendre())
    }
}
