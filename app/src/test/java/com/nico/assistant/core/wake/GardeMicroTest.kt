package com.nico.assistant.core.wake

import android.media.AudioManager
import android.media.MediaRecorder.AudioSource
import com.nico.assistant.core.wake.GardeMicro.Enregistrement
import org.junit.Assert.assertEquals
import org.junit.Test

class GardeMicroTest {

    private fun raison(mode: Int = AudioManager.MODE_NORMAL, vararg e: Enregistrement) = GardeMicro.raison(mode, e.toList(), notreSession = 7)

    @Test
    fun `un appel met l ecoute en pause, la sonnerie non`() {
        assertEquals(RaisonPause.APPEL, raison(AudioManager.MODE_IN_CALL))
        assertEquals(RaisonPause.APPEL, raison(AudioManager.MODE_IN_COMMUNICATION))
        assertEquals(null, raison(AudioManager.MODE_RINGTONE))
    }

    @Test
    fun `une dictee dans une autre appli met en pause, pas notre propre micro`() {
        assertEquals(null, raison(e = arrayOf(Enregistrement(7, AudioSource.VOICE_RECOGNITION, false))))
        assertEquals(RaisonPause.MICRO, raison(e = arrayOf(Enregistrement(12, AudioSource.VOICE_RECOGNITION, false))))
        assertEquals(RaisonPause.MICRO, raison(e = arrayOf(Enregistrement(12, AudioSource.MIC, false))))
    }

    @Test
    fun `pendant que Talos ecoute, le micro pris est le sien`() {
        val moteurVocal = listOf(Enregistrement(12, AudioSource.VOICE_RECOGNITION, false))
        assertEquals(null, GardeMicro.raison(AudioManager.MODE_NORMAL, moteurVocal, notreSession = 7, enSession = true))
        // Un vrai appel passe toujours avant.
        assertEquals(RaisonPause.APPEL, GardeMicro.raison(AudioManager.MODE_IN_CALL, moteurVocal, notreSession = 7, enSession = true))
    }

    @Test
    fun `un micro coupe par Android ou un detecteur de mot d un autre assistant ne comptent pas`() {
        assertEquals(null, raison(e = arrayOf(Enregistrement(12, AudioSource.MIC, true))))
        assertEquals(null, raison(e = arrayOf(Enregistrement(12, 1999, false))))
        assertEquals(null, raison(e = arrayOf(Enregistrement(12, AudioSource.REMOTE_SUBMIX, false))))
    }
}
