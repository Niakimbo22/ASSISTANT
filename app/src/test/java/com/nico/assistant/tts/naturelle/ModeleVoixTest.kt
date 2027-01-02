package com.nico.assistant.tts.naturelle

import androidx.test.core.app.ApplicationProvider
import com.nico.assistant.modeles.Paquet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Le moteur doit lire ses fichiers là où le téléchargement les range (bug du build 39). */
@RunWith(RobolectricTestRunner::class)
class ModeleVoixTest {

    @Test
    fun `les modeles sont lus dans le sous-dossier onnx du telechargement`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals(File(ModeleVoix.dossier(context), "onnx"), ModeleVoix.dossierModele(context))
        assertEquals(File(ModeleVoix.dossier(context), "voice_styles/M5.json"), ModeleVoix.fichierStyle(context, VoixSupertonic.M5))
    }

    @Test
    fun `un telechargement annule depuis la notification devient un echec`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        ModeleVoix.supprimer(context)
        ModeleVoix.telecharger(context, wifiSeulement = true)
        val prefs = context.getSharedPreferences("talos_voix", android.content.Context.MODE_PRIVATE)
        val premier = prefs.getString("telechargements", "")!!.substringBefore(',').toLong()
        context.getSystemService(android.app.DownloadManager::class.java).remove(premier)
        attendre { ModeleVoix.etat.value is Paquet.Etat.Erreur }
        assertEquals("", prefs.getString("telechargements", ""))
    }

    @Test
    fun `un modele prechauffe finit par etre libere, et pas de chargement quand Talos est muet`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        // Des fichiers factices suffisent : le chargement échoue, la libération reste programmée.
        val fichiers = listOf(
            "onnx/duration_predictor.onnx", "onnx/text_encoder.onnx", "onnx/vector_estimator.onnx",
            "onnx/vocoder.onnx", "onnx/tts.json", "onnx/unicode_indexer.json"
        ) + VoixSupertonic.entries.map { "voice_styles/${it.name}.json" }
        fichiers.forEach { File(ModeleVoix.dossier(context), it).apply { parentFile?.mkdirs() }.writeText("x") }
        val prefs = com.nico.assistant.prefs.Prefs(context)
        try {
            prefs.speakReplies = false
            com.nico.assistant.tts.TtsManager(context).warmUp()
            Thread.sleep(300)
            assertFalse(VoixNaturelle.liberationProgrammee)
            prefs.speakReplies = true
            com.nico.assistant.tts.TtsManager(context).warmUp()
            attendre { VoixNaturelle.liberationProgrammee }
        } finally {
            ModeleVoix.dossier(context).deleteRecursively()
        }
    }

    private fun attendre(condition: () -> Boolean) {
        val fin = System.currentTimeMillis() + 10_000
        while (!condition() && System.currentTimeMillis() < fin) Thread.sleep(20)
        assertTrue(condition())
    }
}
