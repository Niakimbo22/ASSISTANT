package com.nico.assistant.propositions

import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** Le parcours complet du mode avion, du vrai événement Android jusqu'au son remis. Carte par notification. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ParcoursTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val notifications get() = app.getSystemService(NotificationManager::class.java)
    private val audio get() = app.getSystemService(AudioManager::class.java)

    @Before
    fun brancher() {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(notifications).setNotificationPolicyAccessGranted(true)
        Guetteur.brancher(app, "test")
    }

    @After
    fun debrancher() = Guetteur.debrancher("test")

    private fun avion(actif: Boolean) {
        Settings.Global.putInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON, if (actif) 1 else 0)
        app.sendBroadcast(Intent(Intent.ACTION_AIRPLANE_MODE_CHANGED))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
    }

    private fun textes() = shadowOf(notifications).allNotifications.map { it.extras.getCharSequence("android.text").toString() }

    @Test
    fun `mode avion - il propose, on accepte, il coupe le son puis propose de le remettre`() {
        avion(true)
        assertEquals(listOf("Je coupe la sonnerie et j'active Ne pas déranger ?"), textes())

        runBlocking { Propositions.repondreNotification(app, Situation.AVION, retour = false, oui = true) }
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, notifications.currentInterruptionFilter)
        assertNotNull(ReglagesPropositions(app).avant(Situation.AVION))

        avion(false)
        assertTrue(textes().toString(), textes().single().startsWith("Je "))

        runBlocking { Propositions.repondreNotification(app, Situation.AVION, retour = true, oui = true) }
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, notifications.currentInterruptionFilter)
        assertEquals(AudioManager.RINGER_MODE_NORMAL, audio.ringerMode)
        assertNull(ReglagesPropositions(app).avant(Situation.AVION))

        // Rebasculé dans la foulée : il ne redemande pas.
        avion(true)
        assertTrue(textes().toString(), textes().isEmpty())
    }

    /** La fenêtre flottante vit sans activité : on vérifie que Compose s'y affiche et s'en va proprement. */
    @Test
    fun `la carte flotte par dessus les applis, puis disparait`() {
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
        try {
            Propositions.essayer(app, Situation.NUIT)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(800))
            assertTrue(Propositions.carte.value is Carte.Demande)
            val fenetres = org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowWindowManagerImpl>(
                app.getSystemService(android.view.WindowManager::class.java)
            )
            assertEquals(1, fenetres.views.size)

            Propositions.repondre(oui = false)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(4))
            assertNull(Propositions.carte.value)
            assertEquals(0, fenetres.views.size)
        } finally {
            org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(false)
        }
    }
}
