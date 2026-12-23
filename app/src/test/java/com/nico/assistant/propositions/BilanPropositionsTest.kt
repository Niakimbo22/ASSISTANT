package com.nico.assistant.propositions

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BilanPropositionsTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val notifications get() = app.getSystemService(NotificationManager::class.java)

    @Before
    fun preparer() {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test
    fun `un ecran ouvert ne s annonce jamais comme fait`() {
        val (titre, texte) = Phrases.bilan(listOf(Geste.SILENCIEUX), listOf(Geste.WIFI), emptyList())
        assertEquals("Je t'ai ouvert l'écran", titre)
        assertEquals("Couper le Wi-Fi", texte)
        assertEquals("Je t'ai ouvert l'écran", Phrases.bilanRetour(emptyList(), listOf(Geste.WIFI), emptyList()).first)
        assertEquals("C'est fait", Phrases.bilan(listOf(Geste.WIFI), emptyList(), emptyList()).first)
        assertEquals("Fait, sauf", Phrases.bilan(listOf(Geste.WIFI), emptyList(), listOf(Geste.BLUETOOTH)).first)
        assertEquals("C'est remis", Phrases.bilanRetour(listOf(Geste.WIFI), emptyList(), emptyList()).first)
    }

    @Test
    fun `en vibreur, le telephone est deja silencieux`() {
        app.getSystemService(AudioManager::class.java).ringerMode = AudioManager.RINGER_MODE_VIBRATE
        assertTrue(Effets(app).inutile(Geste.SILENCIEUX, Details()))
    }

    @Test
    fun `toucher la notification quand la carte ne peut pas s afficher la garde`() {
        Propositions.init(app)
        Settings.Global.putInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 1)
        // Sans le droit d'afficher par-dessus les applis, la carte ne peut pas s'ouvrir.
        Propositions.essayer(app, Situation.AVION)
        val posee = shadowOf(notifications).allNotifications.single()
        assertEquals(0, posee.flags and Notification.FLAG_AUTO_CANCEL)

        RecepteurProposition().onReceive(
            app,
            Intent(RecepteurProposition.OUVRIR).putExtra(RecepteurProposition.SITUATION, "AVION").putExtra(RecepteurProposition.RETOUR, false)
        )
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))

        assertEquals(1, shadowOf(notifications).allNotifications.size)
    }

    @Test
    fun `un oui par notification laisse la carte d une autre situation`() {
        shadowOf(notifications).setNotificationPolicyAccessGranted(true)
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
        try {
            Propositions.init(app)
            Settings.Global.putInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 1)
            Propositions.essayer(app, Situation.NUIT)
            runBlocking { Propositions.repondreNotification(app, Situation.AVION, retour = false, oui = false) }
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(Propositions.carte.value == null)
            assertEquals(Situation.NUIT, Propositions.carte.value?.situation)
        } finally {
            Propositions.fermer()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(4))
            org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(false)
        }
    }
}
