package com.nico.assistant.core.stt

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.os.Looper
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import com.nico.assistant.core.voix.MoteurPartage
import com.nico.assistant.core.voix.PartageMicro
import com.nico.assistant.prefs.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.shadows.ShadowSpeechRecognizer
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Bug du 22/12 : voix apprise, Talos entendait la phrase puis s'éteignait. Le moteur vocal est
 * joué ici par un faux, qui se comporte mal de toutes les façons imaginées.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class EcoutePartageeTest {

    private val app = RuntimeEnvironment.getApplication()
    private val prefs = Prefs(app)
    private val scope = CoroutineScope(Dispatchers.Main)
    private val recus = CopyOnWriteArrayList<SpeechEvent>()

    @Volatile
    private var parle = false

    @Before
    fun preparer() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val service = ComponentName("moteur", "moteur.Vocal")
        shadowOf(app.packageManager).run {
            addOrUpdateService(ServiceInfo().apply { packageName = service.packageName; name = service.className })
            addIntentFilterForService(service, IntentFilter(RecognitionService.SERVICE_INTERFACE))
        }
        File(app.noBackupFilesDir, "voix").mkdirs()
        File(app.noBackupFilesDir, "voix/moi.bin").writeBytes(ByteArray(8))
        prefs.partageMicro = PartageMicro.MOTEUR.name
        ShadowAudioRecord.setSourceProvider {
            object : ShadowAudioRecord.AudioRecordSource {
                override fun readInShortArray(donnees: ShortArray, debut: Int, n: Int, bloquant: Boolean): Int {
                    Thread.sleep(5)
                    for (i in 0 until n) donnees[debut + i] = if (parle) (if (i % 20 < 10) 9000 else -9000).toShort() else 0
                    return n
                }
            }
        }
    }

    @After
    fun ranger() {
        scope.cancel()
        avancer(200)
        ShadowAudioRecord.clearSource()
    }

    /** Le temps d'Android et le vrai avancent ensemble, dix fois plus vite. */
    private fun avancer(ms: Long, jusqua: () -> Boolean = { false }) {
        var t = 0L
        while (t < ms && !jusqua()) {
            Thread.sleep(5)
            ShadowSystemClock.advanceBy(Duration.ofMillis(50))
            shadowOf(Looper.getMainLooper()).idle()
            t += 50
        }
    }

    private fun moteur() = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
    private fun texte(t: String) = Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(t)) }
    private val fin get() = recus.lastOrNull { it is SpeechEvent.Final || it is SpeechEvent.Failed }

    private fun ecouterUnePhrase() {
        val avant = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        recus.clear()
        parle = false
        scope.launch { SpeechManager(app).listen(preferOffline = true, silenceMs = 700).collect { recus += it } }
        avancer(3_000) { ShadowSpeechRecognizer.getLatestSpeechRecognizer().let { it != null && it !== avant } && recus.any { it is SpeechEvent.Level } }
        avancer(300)
        parle = true
        avancer(1_200)
        parle = false
    }

    private fun repasser(reponse: (org.robolectric.shadows.ShadowSpeechRecognizer) -> Unit) {
        val avant = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        avancer(3_000) { ShadowSpeechRecognizer.getLatestSpeechRecognizer() !== avant }
        assertTrue("la phrase est repassée", ShadowSpeechRecognizer.getLatestSpeechRecognizer() !== avant)
        avancer(200)
        reponse(moteur())
        avancer(3_000) { fin != null }
    }

    @Test
    fun `rien compris en direct, la phrase repassee sauve l echange, puis le micro est rendu`() {
        repeat(2) { n ->
            ecouterUnePhrase()
            moteur().triggerOnError(SpeechRecognizer.ERROR_NO_MATCH)
            repasser { it.triggerOnResults(texte("quelle heure est-il")) }
            assertEquals("quelle heure est-il", (fin as SpeechEvent.Final).best)
            assertEquals(if (n == 0) PartageMicro.MOTEUR.name else PartageMicro.NON.name, prefs.partageMicro)
        }
        assertTrue(prefs.souciPartage.isNotEmpty())
    }

    @Test
    fun `le texte deja donne n est jamais perdu`() {
        ecouterUnePhrase()
        moteur().triggerOnPartialResults(texte("allume la lampe"))
        moteur().triggerOnError(SpeechRecognizer.ERROR_NO_MATCH)
        avancer(1_000) { fin != null }
        assertEquals("allume la lampe", (fin as SpeechEvent.Final).best)
        assertEquals(PartageMicro.MOTEUR.name, prefs.partageMicro)
    }

    @Test
    fun `un moteur qui attend la fin du son pour repondre`() {
        ecouterUnePhrase()
        avancer(2_000)
        moteur().triggerOnResults(texte("mets un minuteur"))
        avancer(1_000) { fin != null }
        assertEquals("mets un minuteur", (fin as SpeechEvent.Final).best)
    }

    @Test
    fun `un moteur muet ne laisse pas Talos eteint`() {
        ecouterUnePhrase()
        avancer(1_400)
        repasser { it.triggerOnResults(texte("quel jour on est")) }
        assertEquals("quel jour on est", (fin as SpeechEvent.Final).best)
    }

    @Test
    fun `personne ne parle, rien n est repasse ni coupe`() {
        val avant = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        scope.launch { SpeechManager(app).listen(preferOffline = true, silenceMs = 700).collect { recus += it } }
        avancer(3_000) { ShadowSpeechRecognizer.getLatestSpeechRecognizer().let { it != null && it !== avant } }
        avancer(500)
        moteur().triggerOnError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        avancer(1_000) { fin != null }
        assertTrue((fin as SpeechEvent.Failed).rienEntendu)
        assertEquals(PartageMicro.MOTEUR.name, prefs.partageMicro)
    }

    @Test
    fun `une phrase a redire s enregistre sans le moteur vocal, et l ecoute se termine`() {
        val avant = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        recus.clear()
        scope.launch { SpeechManager(app).enregistrer().collect { recus += it } }
        avancer(3_000) { recus.any { it is SpeechEvent.Level } }
        parle = true
        avancer(1_200)
        assertEquals("il parle encore", null, fin)
        parle = false
        avancer(4_000) { recus.any { it is SpeechEvent.Enregistre || it is SpeechEvent.Failed } }
        // Ce son carré n'est pas une voix : rien ne doit partir pour être transcrit.
        assertTrue((fin as SpeechEvent.Failed).rienEntendu)
        assertTrue("le moteur vocal n'est pas sollicité", ShadowSpeechRecognizer.getLatestSpeechRecognizer() === avant)
    }

    @Test
    fun `apres un plantage en pleine ecoute, le micro est rendu`() {
        prefs.partageEnCours = true
        MoteurPartage.verifierApresPlantage(prefs)
        assertEquals(PartageMicro.NON.name, prefs.partageMicro)
        assertFalse(prefs.partageEnCours)
    }
}
