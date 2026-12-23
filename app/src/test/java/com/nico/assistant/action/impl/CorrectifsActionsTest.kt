package com.nico.assistant.action.impl

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import android.os.Looper
import android.telephony.SmsManager
import androidx.test.core.app.ApplicationProvider
import com.nico.assistant.action.ActionResult
import com.nico.assistant.core.executor.ExecutionContext
import com.nico.assistant.core.executor.Speaker
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowSmsManager

/** Robolectric ne sait pas découper un SMS sans service téléphonique. */
@Implements(SmsManager::class)
class SmsDecoupe : ShadowSmsManager() {
    @Implementation
    protected fun divideMessage(texte: String): ArrayList<String> = arrayListOf(texte)
}

/** Ne jamais annoncer ce qui n'a pas eu lieu. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [SmsDecoupe::class])
class CorrectifsActionsTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val ctx get() = ExecutionContext(app, emptyMap(), Speaker.SILENT)
    private val sms = mapOf("number" to "0612345678", "message" to "Coucou", "direct" to "on")

    private fun raison(r: ActionResult) = (r as ActionResult.Failure).reason

    @Test
    fun `seul Android confirme un envoi`() {
        val ok = Activity.RESULT_OK
        assertEquals("SMS envoyé", (SendSmsAction.lireEnvoi(2, listOf(ok, ok)) as ActionResult.Success).message)
        assertEquals("Le SMS n'est pas parti : pas de réseau.", raison(SendSmsAction.lireEnvoi(1, listOf(SmsManager.RESULT_ERROR_NO_SERVICE))))
        assertEquals("Le SMS n'est pas parti : le mode avion est activé.", raison(SendSmsAction.lireEnvoi(1, listOf(SmsManager.RESULT_ERROR_RADIO_OFF))))
        assertEquals("Le SMS n'est parti qu'en partie : Android a refusé l'envoi.", raison(SendSmsAction.lireEnvoi(2, listOf(ok, 1))))
        assertEquals("Je ne sais pas si le SMS est parti, vérifie avant de recommencer.", raison(SendSmsAction.lireEnvoi(2, listOf(ok))))
    }

    @Test
    fun `sans reponse d Android, pas de SMS envoye ni de SMS pre-rempli`() = runTest {
        shadowOf(app).grantPermissions(Manifest.permission.SEND_SMS)

        val resultat = SendSmsAction().execute(ctx, sms)

        assertEquals("Je ne sais pas si le SMS est parti, vérifie avant de recommencer.", raison(resultat))
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun `la confirmation d Android annonce l envoi`() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.SEND_SMS)
        val envoi = async(Dispatchers.Unconfined) { SendSmsAction().execute(ctx, sms) }
        yield()
        val manager = app.getSystemService(SmsManager::class.java)
        shadowOf(manager).lastSentMultipartTextMessageParams.sentIntents.forEach { it.send(Activity.RESULT_OK) }
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("SMS envoyé", (envoi.await() as ActionResult.Success).message)
    }

    @Test
    fun `ne pas deranger qui ne s eteint pas ouvre les reglages`() = runTest {
        val notifications = app.getSystemService(NotificationManager::class.java)
        shadowOf(notifications).setNotificationPolicyAccessGranted(true)
        val allume = ToggleDndAction().execute(ctx, mapOf("state" to "on"))
        assertEquals("Ne pas déranger activé", (allume as ActionResult.Success).message)
    }

    @Test
    fun `ecran ferme sans autorisation, l ouverture echoue franchement`() = runTest {
        val bloque = ctx.copy(peutOuvrir = { false })

        val resultat = OpenUrlAction().execute(bloque, mapOf("url" to "exemple.fr"))

        assertEquals(OUVERTURE_BLOQUEE, raison(resultat))
        assertNull(shadowOf(app).nextStartedActivity)
        assertTrue(!peutOuvrirDepuisLeFond(app))
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
        assertTrue(peutOuvrirDepuisLeFond(app))
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(false)
    }

    @Test
    fun `le jour demande est traduit pour Brume`() {
        // Un mercredi.
        val jour = LocalDate.of(2026, 12, 23)
        fun t(q: String, d: LocalDate = jour) = NcosMeteoAction.normaliserQuand(q, d)
        assertEquals("", t(""))
        assertEquals("", t("ce soir"))
        assertEquals("", t("Cet après-midi"))
        assertEquals("", t("maintenant"))
        assertEquals("aujourd'hui", t("aujourd’hui"))
        assertEquals("demain", t("demain après-midi"))
        assertEquals("après-demain", t("après-demain"))
        assertEquals("samedi", t("ce week-end"))
        assertEquals("samedi", t("samedi prochain"))
        assertEquals("2027-01-02", t("samedi prochain", LocalDate.of(2026, 12, 26)))
        assertEquals("", t("ce week-end", LocalDate.of(2026, 12, 27)))
        assertEquals("2026-12-24", t("le 24 décembre"))
        assertEquals("2026-12-24", t("jeudi 24 décembre"))
        assertEquals("2027-01-03", t("le 3"))
        assertEquals("2026-12-26", t("2026-12-26"))
        assertEquals("2026-12-26", t("dans 3 jours"))
        assertNull(t("à Noël"))
        assertNull(t("dimanche en huit"))
        assertNull(t("le 31 février"))
    }

    @Test
    fun `une recherche se reconnait a son champ`() {
        assertTrue(estChampRecherche("Rechercher", null, null))
        assertTrue(estChampRecherche(null, null, "com.android.chrome:id/url_bar"))
        assertTrue(estChampRecherche(null, "Search YouTube", null))
        assertTrue(!estChampRecherche("Message", null, "com.google.android.googlequicksearchbox:id/composer"))
        assertTrue(!estChampRecherche(null, null, null))
    }
}
