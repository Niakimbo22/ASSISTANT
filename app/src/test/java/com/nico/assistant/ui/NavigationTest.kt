package com.nico.assistant.ui

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.core.view.WindowCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.nico.assistant.MainActivity
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.ui.nouveautes.QuoiDeNeuf
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** L'appli entière : ce qui se perdait à la rotation, et les icônes de la barre d'état. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-notnight")
class NavigationTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `l ecran ouvert survit a la recreation et la barre suit l apparence`() {
        ReglagesIa(app).accueilVu = true
        QuoiDeNeuf.noterVu(app)
        Prefs(app).appearance = "DARK"
        // L'orbe tourne sans fin : l'horloge avance à la main.
        compose.mainClock.autoAdvance = false
        fun avancer() = compose.mainClock.advanceTimeBy(2_000)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            avancer()
            scenario.onActivity {
                // Téléphone en clair, appli en sombre : icônes claires.
                assertFalse(WindowCompat.getInsetsController(it.window, it.window.decorView).isAppearanceLightStatusBars)
            }
            compose.onNodeWithContentDescription("Réglages").performClick()
            avancer()
            compose.onNodeWithText("Intelligence").assertExists()

            compose.onNodeWithText("Intelligence").performTouchInput { swipeUp(startY = 0f, endY = -350f, durationMillis = 600) }
            avancer()
            compose.onNodeWithText("Clair").performClick()
            avancer()
            scenario.onActivity {
                assertTrue(WindowCompat.getInsetsController(it.window, it.window.decorView).isAppearanceLightStatusBars)
            }

            scenario.recreate()
            avancer()
            compose.onNodeWithText("Intelligence").assertExists()
            compose.onAllNodesWithText("Mes réflexes").assertCountEquals(0)
        }
    }
}
