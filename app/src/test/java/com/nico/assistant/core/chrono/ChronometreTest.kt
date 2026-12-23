package com.nico.assistant.core.chrono

import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import com.nico.assistant.action.ActionResult
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.impl.StopwatchAction
import com.nico.assistant.core.executor.ExecutionContext
import com.nico.assistant.core.executor.Speaker
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChronometreTest {

    private lateinit var application: Application
    private lateinit var ctx: ExecutionContext
    private var heure = 1_000_000L

    @Before
    fun setUp() {
        application = ApplicationProvider.getApplicationContext()
        shadowOf(application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        ctx = ExecutionContext(application, emptyMap(), Speaker.SILENT)
    }

    private suspend fun dire(commande: String): String =
        (StopwatchAction { heure }.execute(ctx, mapOf("commande" to commande)) as ActionResult.Success).message!!

    private fun notifications() = shadowOf(application.getSystemService(NotificationManager::class.java)).allNotifications.size

    private fun apres(secondes: Int) {
        heure += secondes * 1000L
    }

    @Test
    fun `un chrono complet`() = runTest {
        assertEquals("Aucun chrono en cours.", dire("lire"))
        assertEquals("Chrono lancé.", dire("lancer"))
        assertEquals(1, notifications())
        apres(133)
        assertEquals("2 minutes 13.", dire("lire"))
        assertEquals("Le chrono tourne déjà : 2 minutes 13.", dire("lancer"))
        assertEquals("Chrono en pause à 2 minutes 13.", dire("pause"))
        assertEquals(0, notifications())
        apres(600)
        assertEquals("2 minutes 13, en pause.", dire("lire"))
        assertEquals("Chrono repris à 2 minutes 13.", dire("reprendre"))
        assertEquals(1, notifications())
        apres(7)
        assertEquals("Chrono arrêté à 2 minutes 20.", dire("arreter"))
        assertEquals(0, notifications())
        assertEquals("Aucun chrono en cours.", dire("arreter"))
    }

    @Test
    fun `remis a zero, il ne reste rien`() = runTest {
        dire("lancer")
        apres(10)
        assertEquals("Chrono remis à zéro.", dire("zero"))
        assertEquals("Aucun chrono en cours.", dire("reprendre"))
        assertEquals(0, notifications())
    }

    @Test
    fun `il survit a l arret de l appli`() {
        Chronometre.de(application) { heure }.demarrer()
        apres(45)
        assertEquals(45_000L, Chronometre.de(application) { heure }.ecoule())
        // Une heure reculée ne donne pas un temps négatif.
        assertEquals(0L, Chronometre.de(application) { 0L }.ecoule())
    }

    @Test
    fun `les durees se disent bien`() {
        assertEquals("0 seconde", Chronometre.dire(400))
        assertEquals("45 secondes", Chronometre.dire(45_900))
        assertEquals("2 minutes 13", Chronometre.dire(133_000))
        assertEquals("1 heure", Chronometre.dire(3_600_000))
        assertEquals("1 heure 4 minutes", Chronometre.dire(3_853_000))
        assertEquals("2 heures 1 minute", Chronometre.dire(7_260_000))
    }

    @Test
    fun `sa reponse se dit telle quelle`() {
        assertEquals(true, ActionType.STOPWATCH.repond)
    }
}
