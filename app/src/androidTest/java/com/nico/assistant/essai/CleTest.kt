package com.nico.assistant.essai

import android.content.pm.PackageManager
import androidx.core.content.pm.PackageInfoCompat
import androidx.test.platform.app.InstrumentationRegistry
import com.nico.assistant.maj.verifierApk
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Le changement de clé vu par la mise à jour intégrée et par les applis NC.OS. */
class CleTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun avant() {
        val numero = PackageInfoCompat.getLongVersionCode(ctx.packageManager.getPackageInfo(ctx.packageName, 0))
        assertNull(verifierApk(ctx, File("/data/local/tmp/nouveau.apk"), numero))
        assertNotNull(verifierApk(ctx, File("/data/local/tmp/faux.apk"), numero))
    }

    /** Dial, Ping, Brume et Clock reconnaissent Talos à l'empreinte de son ancienne clé. */
    @Test
    fun apres() {
        val pm = ctx.packageManager
        val passe = pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo!!.signingCertificateHistory
        assertTrue(passe.size == 2)
        val ancienne = MessageDigest.getInstance("SHA-256").digest(passe.first().toByteArray())
        assertTrue(pm.hasSigningCertificate(ctx.packageName, ancienne, PackageManager.CERT_INPUT_SHA256))
    }
}
