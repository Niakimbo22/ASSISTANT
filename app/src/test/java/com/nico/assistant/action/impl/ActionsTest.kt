package com.nico.assistant.action.impl

import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.app.SearchManager
import android.content.Intent
import android.provider.AlarmClock
import android.net.wifi.WifiManager
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.nico.assistant.R
import com.nico.assistant.action.Action
import com.nico.assistant.action.ActionResult
import com.nico.assistant.core.executor.ExecutionContext
import com.nico.assistant.core.executor.Speaker
import java.util.Calendar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/** Les actions de la première vague, vérifiées sur les intents réellement émis. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ActionsTest {

    private lateinit var application: Application
    private lateinit var spoken: MutableList<String>
    private lateinit var ctx: ExecutionContext

    @Before
    fun setUp() {
        // Toast exige Dispatchers.Main ; le looper de Robolectric est en pause par défaut.
        Dispatchers.setMain(UnconfinedTestDispatcher())
        application = ApplicationProvider.getApplicationContext()
        spoken = mutableListOf()
        ctx = ExecutionContext(application, emptyMap(), Speaker { spoken += it })
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // --- Annuler un réveil ---------------------------------------------------

    /** Un réveil posé à cette heure, demain. */
    private fun poser(heure: Int, minute: Int): PendingIntent {
        val quand = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 1); set(Calendar.HOUR_OF_DAY, heure); set(Calendar.MINUTE, minute); set(Calendar.SECOND, 0) }.timeInMillis
        val pi = PendingIntent.getBroadcast(application, heure * 60 + minute, Intent("reveil"), PendingIntent.FLAG_IMMUTABLE)
        application.getSystemService(AlarmManager::class.java).setAlarmClock(AlarmManager.AlarmClockInfo(quand, null), pi)
        return pi
    }

    private suspend fun annuler(vararg params: Pair<String, String>, horloge: () -> Unit = {}): String {
        // Ce que fait l'horloge en recevant la demande.
        val demande = CancelAlarmAction(verifierMs = 600)
        return coroutineScope {
            val r = async { demande.execute(ctx, params.toMap()) }
            launch { delay(200); horloge() }
            (r.await() as ActionResult.Success).message.orEmpty()
        }
    }

    @Test
    fun `annuler tous les reveils, et le dire seulement si c est vrai`() = runTest {
        assertEquals("Tu n'as aucun réveil prévu.", annuler("quoi" to "tout"))
        assertNull(shadowOf(application).nextStartedActivity)

        val reveil = poser(7, 0)
        val alarmes = application.getSystemService(AlarmManager::class.java)
        assertEquals("Il en reste. Je t'ai ouvert l'horloge, éteins-les d'un geste.", annuler("quoi" to "tout"))
        val intent = lastActivity()
        assertEquals(AlarmClock.ACTION_DISMISS_ALARM, intent.action)
        assertEquals(AlarmClock.ALARM_SEARCH_MODE_ALL, intent.getStringExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE))
        assertEquals("Tous tes réveils sont annulés.", annuler("quoi" to "tout") { alarmes.cancel(reveil) })
    }

    @Test
    fun `annuler le reveil d une heure`() = runTest {
        val reveil = poser(19, 30)
        val alarmes = application.getSystemService(AlarmManager::class.java)
        assertEquals("Ton horloge ne veut pas l'annuler toute seule. Je te l'ai ouverte.", annuler("quoi" to "heure", "time" to "19:30"))
        val intent = lastActivity()
        assertEquals(AlarmClock.ALARM_SEARCH_MODE_TIME, intent.getStringExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE))
        assertEquals(19, intent.getIntExtra(AlarmClock.EXTRA_HOUR, -1))
        assertEquals(30, intent.getIntExtra(AlarmClock.EXTRA_MINUTES, -1))
        assertTrue(intent.getBooleanExtra(AlarmClock.EXTRA_IS_PM, false))
        assertTrue(annuler("quoi" to "heure", "time" to "08:00").startsWith("J'ai demandé à ton horloge d'annuler le réveil de 8 h."))
        assertEquals("Le prochain réveil de 19 h 30 ne sonnera pas.", annuler("quoi" to "heure", "time" to "19:30") { alarmes.cancel(reveil) })
    }

    @Test
    fun `arreter ce qui sonne n envoie aucun mode`() = runTest {
        CancelAlarmAction().execute(ctx, mapOf("quoi" to "sonne"))

        val intent = lastActivity()
        assertEquals(AlarmClock.ACTION_DISMISS_ALARM, intent.action)
        assertFalse(intent.hasExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE))
    }

    @Test
    fun `sans heure lisible, aucun reveil n est touche`() = runTest {
        for (heure in listOf("", "7 heures", "25:00")) {
            val result = CancelAlarmAction().execute(ctx, mapOf("quoi" to "heure", "time" to heure))
            assertTrue(heure, result is ActionResult.Failure)
        }
        assertNull(shadowOf(application).nextStartedActivity)
    }

    @Test
    fun `sans appli horloge, l echec est une phrase complete`() = runTest {
        poser(7, 0)
        shadowOf(application).checkActivities(true)
        val result = CancelAlarmAction().execute(ctx, mapOf("quoi" to "tout")) as ActionResult.Failure
        assertEquals("Aucune appli de ton téléphone ne sait annuler un réveil à ma demande.", result.reason)
    }

    // --- Applications & web --------------------------------------------------

    @Test
    fun `ouvrir un lien complete le schema manquant`() = runTest {
        val result = OpenUrlAction().execute(ctx, mapOf("url" to "exemple.fr"))

        assertTrue(result is ActionResult.Success)
        val intent = lastActivity()
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("https://exemple.fr", intent.data.toString())
    }

    @Test
    fun `ouvrir un lien respecte un schema deja present`() = runTest {
        OpenUrlAction().execute(ctx, mapOf("url" to "http://nothing.tech"))
        assertEquals("http://nothing.tech", lastActivity().data.toString())
    }

    @Test
    fun `ouvrir un lien sans adresse echoue proprement`() = runTest {
        val result = OpenUrlAction().execute(ctx, mapOf("url" to "  "))
        assertTrue(result is ActionResult.Failure)
    }

    @Test
    fun `la recherche web transmet la requete`() = runTest {
        val result = SearchWebAction().execute(ctx, mapOf("query" to "horaires train lyon"))

        assertTrue(result is ActionResult.Success)
        val intent = lastActivity()
        assertEquals(Intent.ACTION_WEB_SEARCH, intent.action)
        assertEquals("horaires train lyon", intent.getStringExtra(SearchManager.QUERY))
    }

    @Test
    fun `lancer une app par son nom de paquet`() = runTest {
        val result = LaunchAppAction().execute(ctx, mapOf("package" to application.packageName))

        assertTrue(describe(result), result is ActionResult.Success)
        assertNotNull(lastActivity())
    }

    @Test
    fun `lancer une app par son libelle parle`() = runTest {
        val label = application.getString(R.string.app_name)

        val result = LaunchAppAction().execute(ctx, mapOf("package" to label))

        assertTrue(describe(result), result is ActionResult.Success)
    }

    @Test
    fun `lancer une app inconnue echoue sans planter`() = runTest {
        val result = LaunchAppAction().execute(ctx, mapOf("package" to "zzz application fantome"))

        assertTrue(result is ActionResult.Failure)
        assertTrue((result as ActionResult.Failure).reason.contains("Je ne trouve pas"))
    }

    // --- Communication -------------------------------------------------------

    @Test
    fun `appeler sans numero ni contact echoue`() = runTest {
        val result = CallNumberAction().execute(ctx, emptyMap())

        assertTrue(result is ActionResult.Failure)
        assertTrue((result as ActionResult.Failure).reason.contains("Ni numéro ni contact"))
    }

    @Test
    fun `sans autorisation d appel, le composeur s ouvre pre-rempli`() = runTest {
        val result = CallNumberAction().execute(ctx, mapOf("number" to "0612345678"))

        assertTrue(describe(result), result is ActionResult.Success)
        val intent = lastActivity()
        assertEquals(Intent.ACTION_DIAL, intent.action)
        assertEquals("tel:0612345678", intent.data.toString())
    }

    @Test
    fun `en mode avion, l appel est refuse franchement, sauf un numero d urgence`() = runTest {
        Settings.Global.putInt(application.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 1)
        @Suppress("DEPRECATION")
        application.getSystemService(WifiManager::class.java).isWifiEnabled = false
        val refus = CallNumberAction().execute(ctx, mapOf("number" to "0612345678"))
        assertEquals("Le mode avion est activé, je ne peux pas appeler.", (refus as ActionResult.Failure).reason)
        assertTrue(CallNumberAction().execute(ctx, mapOf("number" to "112")) is ActionResult.Success)
    }

    @Test
    fun `un contact deja saisi en chiffres est utilise tel quel`() = runTest {
        CallNumberAction().execute(ctx, mapOf("contact" to "0612345678"))
        assertEquals("tel:0612345678", lastActivity().data.toString())
    }

    @Test
    fun `un SMS s ouvre pre-rempli par defaut`() = runTest {
        val result = SendSmsAction().execute(
            ctx,
            mapOf("number" to "0612345678", "message" to "Je suis parti")
        )

        assertTrue(describe(result), result is ActionResult.Success)
        val intent = lastActivity()
        assertEquals(Intent.ACTION_SENDTO, intent.action)
        assertEquals("smsto:0612345678", intent.data.toString())
        assertEquals("Je suis parti", intent.getStringExtra("sms_body"))
    }

    @Test
    fun `un SMS sans message echoue`() = runTest {
        val result = SendSmsAction().execute(ctx, mapOf("number" to "0612345678"))
        assertTrue(result is ActionResult.Failure)
    }

    // --- Utilitaires ---------------------------------------------------------

    @Test
    fun `parler transmet le texte au moteur vocal`() = runTest {
        val result = SpeakAction().execute(ctx, mapOf("text" to "Il est 22:30"))

        assertTrue(result is ActionResult.Success)
        assertEquals(listOf("Il est 22:30"), spoken)
    }

    @Test
    fun `parler sans texte echoue`() = runTest {
        assertTrue(SpeakAction().execute(ctx, emptyMap()) is ActionResult.Failure)
        assertTrue(spoken.isEmpty())
    }

    @Test
    fun `le message a l ecran s affiche`() = runTest {
        val result = ShowToastAction().execute(ctx, mapOf("text" to "coucou"))

        assertTrue(describe(result), result is ActionResult.Success)
        assertEquals("coucou", ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `vibrer rend la main`() = runTest {
        val result = VibrateAction().execute(ctx, mapOf("pattern" to VibrateAction.PATTERN_DOUBLE))
        assertTrue(describe(result), result is ActionResult.Success)
    }

    @Test
    fun `attendre repousse son propre delai maximum`() {
        val action = WaitAction()

        assertTrue(action.timeoutMs(mapOf("ms" to "30000")) > 30_000)
        // Une valeur absurde retombe sur la valeur par défaut plutôt que de bloquer la chaîne.
        assertTrue(action.timeoutMs(mapOf("ms" to "pas un nombre")) <= Action.DEFAULT_TIMEOUT_MS)
    }

    @Test
    fun `attendre respecte la duree demandee`() = runTest {
        val result = WaitAction().execute(ctx, mapOf("ms" to "250"))
        assertTrue(result is ActionResult.Success)
    }

    @Test
    fun `attendre une duree nulle echoue`() = runTest {
        assertTrue(WaitAction().execute(ctx, mapOf("ms" to "0")) is ActionResult.Failure)
    }

    // --- Helpers -------------------------------------------------------------

    private fun lastActivity(): Intent = shadowOf(application).nextStartedActivity

    private fun describe(result: ActionResult): String = when (result) {
        is ActionResult.Success -> "Success(${result.message})"
        is ActionResult.Failure -> "Failure(${result.reason})"
    }
}
