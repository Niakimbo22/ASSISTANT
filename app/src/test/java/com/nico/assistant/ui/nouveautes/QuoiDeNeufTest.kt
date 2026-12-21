package com.nico.assistant.ui.nouveautes

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QuoiDeNeufTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `montre une seule fois apres une mise a jour`() {
        assertTrue(QuoiDeNeuf.aMontrer(app, premiereFois = false))
        QuoiDeNeuf.noterVu(app)
        assertFalse(QuoiDeNeuf.aMontrer(app, premiereFois = false))
    }

    @Test
    fun `jamais a la premiere installation`() {
        assertFalse(QuoiDeNeuf.aMontrer(app, premiereFois = true))
        assertFalse(QuoiDeNeuf.aMontrer(app, premiereFois = false))
    }
}
