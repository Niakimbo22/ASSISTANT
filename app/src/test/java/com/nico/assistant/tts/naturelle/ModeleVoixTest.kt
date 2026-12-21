package com.nico.assistant.tts.naturelle

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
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
}
