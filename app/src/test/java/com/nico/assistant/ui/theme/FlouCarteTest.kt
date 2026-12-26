package com.nico.assistant.ui.theme

import android.view.WindowManager
import androidx.activity.ComponentActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FlouCarteTest {
    private val activite = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    private val flou = FlouCarte(activite)

    @Test
    fun `la fenetre floue suit la carte, sous l'activite, sans prendre les touchers`() {
        flou.permettre(true)
        flou.suivre(20, 900, 1040, 700, 90f)
        ShadowLooper.idleMainLooper()
        flou.suivre(20, 700, 1040, 900, 90f)
        assertTrue(flou.actif)
        val a = checkNotNull(ShadowDialog.getLatestDialog().window).attributes
        assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_MEDIA, a.type)
        assertEquals(listOf(20, 700, 1040, 900), listOf(a.x, a.y, a.width, a.height))
        assertTrue(a.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0)
        assertTrue(a.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
        assertEquals(0, a.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    }

    @Test
    fun `sans flou permis, aucune fenetre et une carte pleine`() {
        flou.suivre(0, 0, 100, 100, 10f)
        ShadowLooper.idleMainLooper()
        assertFalse(flou.actif)
    }

    @Test
    fun `tout se referme avec la carte ou quand le telephone passe en economie`() {
        flou.permettre(true)
        flou.suivre(0, 0, 100, 100, 10f)
        ShadowLooper.idleMainLooper()
        val fenetre = ShadowDialog.getLatestDialog()
        assertNotNull(fenetre)
        flou.permettre(false)
        assertFalse(flou.actif)
        assertFalse(fenetre.isShowing)
        // Fin de l'économie d'énergie : le flou revient à sa place.
        flou.permettre(true)
        assertTrue(flou.actif)
        flou.oublier()
        assertFalse(flou.actif)
        assertFalse(ShadowDialog.getLatestDialog().isShowing)
    }
}
