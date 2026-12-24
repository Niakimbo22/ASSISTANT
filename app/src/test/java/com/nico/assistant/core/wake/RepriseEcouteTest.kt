package com.nico.assistant.core.wake

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import com.nico.assistant.core.pipeline.AssistantPipeline
import com.nico.assistant.core.session.MicArbiter
import com.nico.assistant.prefs.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings
import java.time.Duration

/** « Rien du tout, tout le temps depuis la dernière mise à jour » (24/12) : l'écoute ne repartait pas. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RepriseEcouteTest {

    private val app = RuntimeEnvironment.getApplication()
    private val notifications get() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.size

    @Before
    fun preparer() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        Prefs(app).wakeEnabled = true
    }


    @Test
    fun `apres une mise a jour, l ecoute repart toute seule`() {
        ShadowSettings.setCanDrawOverlays(true)
        TalosBootReceiver().onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        assertEquals(TalosStartActivity::class.java.name, shadowOf(app).nextStartedActivity.component!!.className)

        Robolectric.buildActivity(TalosStartActivity::class.java).setup()
        assertEquals(TalosService::class.java.name, shadowOf(app).nextStartedService.component!!.className)
    }

    @Test
    fun `sans le droit de s afficher, ou si ca n a pas suffi, une notification le demande`() {
        ShadowSettings.setCanDrawOverlays(false)
        TalosBootReceiver().onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        assertNull(shadowOf(app).nextStartedActivity)
        assertEquals(1, notifications)

        app.getSystemService(NotificationManager::class.java).cancelAll()
        ShadowSettings.setCanDrawOverlays(true)
        TalosBootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(0, notifications)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(7))
        assertEquals(1, notifications)
    }

    @Test
    fun `ecoute coupee par l utilisateur, rien ne la relance`() {
        Prefs(app).wakeEnabled = false
        ShadowSettings.setCanDrawOverlays(true)
        TalosBootReceiver().onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        TalosService.reparer(app)
        assertNull(shadowOf(app).nextStartedActivity)
        assertNull(shadowOf(app).nextStartedService)
    }

    @Test
    fun `un micro jamais rendu se reprend`() {
        var ecoute = true
        val detection = object : MicArbiter.Holder {
            override fun pause() { ecoute = false }
            override fun resume() { ecoute = true }
        }
        val avant = MicArbiter.horloge
        var t = 1_000L
        MicArbiter.horloge = { t }
        MicArbiter.register(detection)
        MicArbiter.borrow()
        assertFalse(ecoute)
        t += 90_000
        assertEquals(90_000L, MicArbiter.preteDepuisMs())
        MicArbiter.reprendre()
        assertTrue(ecoute)
        assertEquals(0L, MicArbiter.preteDepuisMs())
        MicArbiter.unregister(detection)
        MicArbiter.horloge = avant
    }

    @Test
    fun `son nom tout seul`() {
        val noms = listOf("Talos", "hey jarvis", "talos", "jarvis")
        for (t in listOf("Talos", "Talos ?", "Thalos.", "Dis Talos", "hey Jarvis")) assertTrue(t, AssistantPipeline.seulementSonNom(t, noms))
        for (t in listOf("Talos, quelle heure est-il", "merci Talos", "quelle heure", "")) assertFalse(t, AssistantPipeline.seulementSonNom(t, noms))
    }
}
