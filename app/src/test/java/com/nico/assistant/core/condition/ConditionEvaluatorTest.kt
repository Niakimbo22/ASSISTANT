package com.nico.assistant.core.condition

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import com.nico.assistant.data.db.ConditionType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConditionEvaluatorTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val wifi = Condition(type = ConditionType.WIFI_CONNECTED)

    private fun transport(transport: Int) {
        val reseaux = app.getSystemService(ConnectivityManager::class.java)
        val capacites = ShadowNetworkCapabilities.newInstance()
        shadowOf(capacites).addTransportType(transport)
        reseaux.allNetworks.forEach { shadowOf(reseaux).setNetworkCapabilities(it, capacites) }
    }

    @Test
    fun `le wifi se juge sur la connexion`() {
        transport(NetworkCapabilities.TRANSPORT_CELLULAR)
        assertFalse(ConditionEvaluator(app).evaluate(listOf(wifi)).satisfied)
        transport(NetworkCapabilities.TRANSPORT_WIFI)
        assertTrue(ConditionEvaluator(app).evaluate(listOf(wifi)).satisfied)
    }

    @Test
    fun `une ancienne condition avec nom de reseau bloque, meme inversee, et le dit`() {
        transport(NetworkCapabilities.TRANSPORT_WIFI)
        for (inversee in listOf(false, true)) {
            val verdict = ConditionEvaluator(app).evaluate(listOf(wifi.copy(params = mapOf("ssid" to "Freebox"), negated = inversee)))
            assertFalse(verdict.satisfied)
            assertTrue(verdict.blockedBy.orEmpty().contains("plus vérifiable"))
        }
        assertTrue(ConditionSpecs.paramsOf(ConditionType.WIFI_CONNECTED).isEmpty())
    }

    @Test
    fun `le nom de l appareil bluetooth compte`() {
        assertTrue(ConditionRules.nomPresent("ecouteurs", listOf("Enceinte salon", "Écouteurs de Nico")))
        assertFalse(ConditionRules.nomPresent("Voiture", listOf("Écouteurs de Nico")))
        assertFalse(ConditionRules.nomPresent("Voiture", emptyList()))
    }
}
