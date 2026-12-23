package com.nico.assistant.core.wake

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.nico.assistant.prefs.Prefs
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** L'appli s'appelle Talos : après une installation neuve, c'est ce nom qui la réveille. */
@RunWith(RobolectricTestRunner::class)
class MotActivationTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `sans choix, Talos repond a Talos`() {
        assertEquals("Talos", TalosService.wordLabel(context))
    }

    @Test
    fun `Hey Jarvis reste a qui l a choisi`() {
        Prefs(context).wakeWord = WakeWord.HEY_JARVIS.name
        assertEquals("Hey Jarvis", TalosService.wordLabel(context))
    }
}
