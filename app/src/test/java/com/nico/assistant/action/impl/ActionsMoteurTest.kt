package com.nico.assistant.action.impl

import android.app.Application
import android.content.Context
import android.media.AudioManager
import android.provider.AlarmClock
import androidx.test.core.app.ApplicationProvider
import com.nico.assistant.action.ActionResult
import com.nico.assistant.core.executor.ExecutionContext
import com.nico.assistant.core.executor.Speaker
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Ce que le moteur interne demande de plus aux actions : secondes, écarts de volume, WhatsApp. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ActionsMoteurTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val ctx = ExecutionContext(app, emptyMap(), Speaker.SILENT)
    private val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    @Test
    fun `un minuteur de 90 secondes`() = runTest {
        SetTimerAction().execute(ctx, mapOf("seconds" to "90"))
        assertEquals(90, shadowOf(app).nextStartedActivity.getIntExtra(AlarmClock.EXTRA_LENGTH, 0))
    }

    @Test
    fun `un appel peut partir en haut-parleur`() = runTest {
        shadowOf(app).grantPermissions(android.Manifest.permission.CALL_PHONE)
        CallNumberAction().execute(ctx, mapOf("number" to "0611111111", "speaker" to "on"))
        assertTrue(shadowOf(app).nextStartedActivity.getBooleanExtra(android.telecom.TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, false))
        CallNumberAction().execute(ctx, mapOf("number" to "0611111111"))
        assertTrue(!shadowOf(app).nextStartedActivity.hasExtra(android.telecom.TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE))
    }

    @Test
    fun `le volume monte et descend d un cran au moins, sans sortir des bornes`() = runTest {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 5, 0)
        SetVolumeAction().execute(ctx, mapOf("change" to "+1"))
        assertEquals(6, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        SetVolumeAction().execute(ctx, mapOf("change" to "-1"))
        assertEquals(5, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        SetVolumeAction().execute(ctx, mapOf("change" to "+100"))
        assertEquals(max, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
    }

    @Test
    fun `sans niveau ni ecart, le volume echoue`() = runTest {
        assertTrue(SetVolumeAction().execute(ctx, emptyMap()) is ActionResult.Failure)
    }

    @Test
    fun `whatsapp recoit un numero international`() {
        assertEquals("33612345678", OpenWhatsAppChatAction.international("06 12 34 56 78"))
        assertEquals("33612345678", OpenWhatsAppChatAction.international("+33 6 12 34 56 78"))
        assertEquals("41791234567", OpenWhatsAppChatAction.international("0041 79 123 45 67"))
    }
}
