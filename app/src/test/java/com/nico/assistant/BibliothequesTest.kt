package com.nico.assistant

import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Ce que les bibliothèques ajoutent d'elles-mêmes au manifeste. */
@RunWith(RobolectricTestRunner::class)
class BibliothequesTest {

    @Test
    fun `aucune bibliotheque n envoie de statistiques`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fournisseurs = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PROVIDERS).providers.orEmpty().map { it.name }
        assertTrue("$fournisseurs", fournisseurs.isNotEmpty())
        assertTrue("$fournisseurs", fournisseurs.none { "telemetry" in it.lowercase() || "analytics" in it.lowercase() })
    }
}
