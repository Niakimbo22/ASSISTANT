package com.nico.assistant.core.trigger

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.nico.assistant.R
import com.nico.assistant.ui.assist.AssistActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Les widgets passent par l'écran d'accueil, qui n'accepte pas tout, et ouvrent la carte sans l'appli. */
@RunWith(RobolectricTestRunner::class)
class WidgetsTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun poser(widget: Class<out android.appwidget.AppWidgetProvider>, dessin: Int): View {
        val manager = shadowOf(AppWidgetManager.getInstance(app))
        return manager.getViewFor(manager.createWidget(widget, dessin))
    }

    private fun ouvert(vue: View): Intent {
        vue.performClick()
        return shadowOf(app).nextStartedActivity.also { assertEquals(AssistActivity::class.java.name, it.component?.className) }
    }

    @Test
    @Config(sdk = [29])
    fun `parler ouvre la carte a l ecoute, avant Android 12`() {
        assertEquals(Intent.ACTION_ASSIST, ouvert(poser(ListenWidgetProvider::class.java, R.layout.widget_parler).findViewById(R.id.widget_parler)).action)
    }

    @Test
    @Config(sdk = [34])
    fun `la barre ecrit, son micro ecoute`() {
        val barre = poser(WidgetEcrire::class.java, R.layout.widget_ecrire)
        assertEquals(AssistActivity.ACTION_ECRIRE, ouvert(barre.findViewById(R.id.widget_ecrire_barre)).action)
        assertEquals(Intent.ACTION_ASSIST, ouvert(barre.findViewById(R.id.widget_ecrire_micro)).action)
    }
}
