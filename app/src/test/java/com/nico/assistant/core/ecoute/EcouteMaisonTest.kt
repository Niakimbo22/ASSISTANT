package com.nico.assistant.core.ecoute

import android.Manifest
import android.app.Application
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Looper
import com.nico.assistant.core.stt.SpeechEvent
import com.nico.assistant.core.voix.RelaisMicro
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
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
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** Talos tient le micro : ce qu'il rend, selon ce que ses oreilles arrivent à écrire. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class EcouteMaisonTest {

    private val app = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(Dispatchers.Main)
    private val calculs = CoroutineScope(Dispatchers.Default)
    private val recus = CopyOnWriteArrayList<SpeechEvent>()
    private val calme = CopyOnWriteArrayList<Boolean>()
    private var pannes = 0

    @Volatile
    private var parle = false

    /** Google, joué par un faux : il écrit [suite] mot par mot tant qu'il entend de la voix, et finit quand on lui dit. */
    private inner class FausseLigne(private val suite: List<String>, private val finir: (String) -> String? = { it }) : EcouteEnLigne {
        lateinit var surTexte: (String) -> Unit
        override var texte = ""
        override var prete = true
        override var perdue = false
        var blocs = 0
        var conclusions = 0
        var fermee = false
        private var voix = 0

        override fun envoyer(son: ShortArray, voix: Boolean) {
            blocs++
            if (!voix || perdue || !prete) return
            val n = ++this.voix / 4
            if (n in 1..suite.size && texte != suite[n - 1]) {
                texte = suite[n - 1]
                surTexte(texte)
            }
        }

        override fun conclure() {
            conclusions++
        }

        override suspend fun terminer(delaiMs: Long): Boolean {
            val t = finir(texte)
            delay(if (t == null) delaiMs else 20)
            if (t != null) texte = t
            return t != null && texte.isNotEmpty() && !perdue
        }

        override fun close() {
            fermee = true
        }
    }

    private class FauxTelephone(private val lectures: (Int) -> List<String>?, override val chargee: Boolean = true, private val lenteur: Long = 0) : OreilleLocale {
        val sons = CopyOnWriteArrayList<Int>()
        override suspend fun prechauffer() = true
        override fun cout(echantillons: Int) = lenteur
        override suspend fun ecrire(son: ShortArray): List<String>? = lectures(son.size).also { sons += son.size }
    }

    @Before
    fun preparer() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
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
        calculs.cancel()
        avancer(200)
        RelaisMicro.jeter()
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

    private val fin get() = recus.lastOrNull { it is SpeechEvent.Final || it is SpeechEvent.Failed }
    private val phrase get() = (fin as? SpeechEvent.Final)?.best

    private fun oreilles(
        ligne: FausseLigne? = null, telephone: OreilleLocale? = null, noms: List<String> = emptyList(),
        rattraper: (suspend (ShortArray, List<String>) -> String?)? = null, secours: (suspend (ShortArray) -> List<String>)? = null
    ) = Oreilles(
        enLigne = ligne?.let { l -> { surTexte -> l.also { it.surTexte = surTexte } } }, locale = telephone, rattraper = rattraper, secours = secours,
        voix = { { trame -> if (trame.any { it != 0f }) 1f else 0f } }, noms = { noms }, calme = { calme += it }, surPanne = { pannes++ }
    )

    private fun ecouter(o: Oreilles, avant: ShortArray = ShortArray(0), patience: Long = 6_000, echo: Long = 0) {
        scope.launch { EcouteMaison(o, calculs).ecouter(700, avant, patience, echo).collect { recus += it } }
        avancer(3_000) { recus.any { it is SpeechEvent.Level } }
    }

    private fun dire(ms: Long) {
        parle = true
        avancer(ms)
        parle = false
    }

    @Test
    fun `Google ecrit pendant qu il parle, et le micro se ferme des qu il a fini`() {
        val ligne = FausseLigne(listOf("mets", "mets la", "mets la lampe"), finir = { "Mets la lampe." })
        val telephone = FauxTelephone({ listOf("autre chose") })
        ecouter(oreilles(ligne, telephone))
        assertEquals(listOf(true), calme.toList())
        avancer(400)
        dire(1_500)
        avancer(4_000) { fin != null }
        assertEquals("Mets la lampe.", phrase)
        assertEquals(Ouie.GOOGLE, (fin as SpeechEvent.Final).oreille)
        assertEquals(listOf("mets", "mets la", "mets la lampe"), recus.filterIsInstance<SpeechEvent.Partial>().map { it.text })
        assertEquals("rien à vérifier : le téléphone ne calcule pas pour rien", 0, telephone.sons.size)
        assertFalse("la musique peut reprendre", calme.last())
        assertTrue(ligne.fermee)
        assertTrue("la phrase entière est gardée pour savoir qui parle", (fin as SpeechEvent.Final).son!!().size > 16_000)
    }

    @Test
    fun `une respiration ne lui coupe pas la parole`() {
        val ligne = FausseLigne(listOf("rappelle-moi", "rappelle-moi d'acheter", "rappelle-moi d'acheter du pain", "rappelle-moi d'acheter du pain demain"))
        ecouter(oreilles(ligne))
        dire(600)
        avancer(450)
        assertEquals("il reprend son souffle", null, fin)
        dire(900)
        avancer(4_000) { fin != null }
        assertEquals("rappelle-moi d'acheter du pain demain", phrase)
        assertTrue("Google finit d'écrire à chaque pause, sans attendre", ligne.conclusions >= 2)
    }

    @Test
    fun `Google lache en route, l oreille du telephone ecrit toute la phrase`() {
        val ligne = FausseLigne(listOf("appelle"))
        val telephone = FauxTelephone({ listOf("Appelle le garage.", "Appelle le garages") })
        ecouter(oreilles(ligne, telephone))
        dire(600)
        ligne.perdue = true
        dire(600)
        avancer(4_000) { fin != null }
        assertEquals("Appelle le garage.", phrase)
        assertEquals(Ouie.TELEPHONE, (fin as SpeechEvent.Final).oreille)
        assertTrue("depuis le premier mot", telephone.sons.last() > 16_000)
    }

    @Test
    fun `la ligne ne s ouvre pas, Google reecoute le son d un bloc`() {
        val ligne = FausseLigne(emptyList(), finir = { null }).apply { prete = false }
        ecouter(oreilles(ligne, rattraper = { son, _ -> if (son.size > 8_000) "Quel temps fait-il ?" else null }))
        dire(900)
        avancer(6_000) { fin != null }
        assertEquals("Quel temps fait-il ?", phrase)
        assertEquals(0, pannes)
    }

    @Test
    fun `plus rien ne marche, il le dit au lieu de se taire`() {
        val ligne = FausseLigne(emptyList(), finir = { null }).apply { prete = false }
        ecouter(oreilles(ligne, rattraper = { _, _ -> null }, secours = { emptyList() }))
        dire(900)
        avancer(6_000) { fin != null }
        assertTrue((fin as SpeechEvent.Failed).pasCompris)
        assertEquals(1, pannes)
    }

    @Test
    fun `un dernier recours, le moteur vocal d Android`() {
        val ligne = FausseLigne(emptyList(), finir = { null }).apply { prete = false }
        ecouter(oreilles(ligne, rattraper = { _, _ -> null }, secours = { listOf("quelle heure est-il", "quel heure est-il") }))
        dire(900)
        avancer(6_000) { fin != null }
        assertEquals("quelle heure est-il", phrase)
        assertEquals(Ouie.ANDROID, (fin as SpeechEvent.Final).oreille)
    }

    @Test
    fun `une porte qui claque n est pas une phrase, on attend la sienne`() {
        var entendu = ""
        val telephone = FauxTelephone({ listOf(entendu) })
        ecouter(oreilles(telephone = telephone))
        dire(300)
        avancer(1_500)
        assertEquals(null, fin)
        entendu = "Il est quelle heure ?"
        dire(900)
        avancer(4_000) { fin != null }
        assertEquals("Il est quelle heure ?", phrase)
    }

    @Test
    fun `son nom tout seul, puis la demande, sans rouvrir le micro`() {
        var entendu = "Talos."
        ecouter(oreilles(telephone = FauxTelephone({ listOf(entendu) })))
        dire(500)
        avancer(2_500)
        assertEquals("il attend la suite", null, fin)
        entendu = "Talos, allume la lampe."
        dire(900)
        avancer(4_000) { fin != null }
        assertEquals("Talos, allume la lampe.", phrase)
    }

    @Test
    fun `dit d une traite apres Talos, le premier mot n est pas perdu`() {
        val veille = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, 64_000).apply { startRecording() }
        RelaisMicro.donner(RelaisMicro.Relais(veille, ShortArray(16_000) { 5_000 }))
        val telephone = FauxTelephone({ listOf("Talos, appelle Maman.") })
        parle = true
        ecouter(oreilles(telephone = telephone))
        dire(700)
        avancer(4_000) { fin != null }
        assertEquals("Talos, appelle Maman.", phrase)
        assertTrue("la seconde d'avant part avec la phrase", telephone.sons.last() > 16_000 + 8_000)
        avancer(200)
        assertEquals("le micro de la veille est bien refermé", AudioRecord.STATE_UNINITIALIZED, veille.state)
    }

    @Test
    fun `reveille, puis plus rien, le nom seul ne compte pas comme une phrase`() {
        val veille = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, 64_000).apply { startRecording() }
        RelaisMicro.donner(RelaisMicro.Relais(veille, ShortArray(16_000) { 5_000 }))
        val telephone = FauxTelephone({ listOf("Talos.") })
        ecouter(oreilles(telephone = telephone), patience = 3_000)
        avancer(5_000) { fin != null }
        assertTrue((fin as SpeechEvent.Failed).rienEntendu)
        assertEquals(0, telephone.sons.size)
    }

    @Test
    fun `l echo de Talos ne passe pas pour une reponse`() {
        val telephone = FauxTelephone({ listOf("la fin de ma phrase") })
        parle = true
        scope.launch { EcouteMaison(oreilles(telephone = telephone), calculs).ecouter(700, ShortArray(0), 3_000, 300).collect { recus += it } }
        avancer(3_000) { recus.any { it is SpeechEvent.Level } }
        avancer(50)
        parle = false
        avancer(5_000) { fin != null }
        assertTrue((fin as SpeechEvent.Failed).rienEntendu)
    }

    @Test
    fun `mais un oui du tac au tac est entendu en entier`() {
        val telephone = FauxTelephone({ listOf("Oui.") })
        parle = true
        ecouter(oreilles(telephone = telephone), echo = 300)
        dire(450)
        avancer(4_000) { fin != null }
        assertEquals("Oui.", phrase)
    }

    @Test
    fun `personne ne parle, il se rendort`() {
        ecouter(oreilles(FausseLigne(emptyList())), patience = 2_000)
        avancer(4_000) { fin != null }
        assertTrue((fin as SpeechEvent.Failed).rienEntendu)
        assertEquals(0, pannes)
    }

    @Test
    fun `sans Internet, les mots s affichent au fur et a mesure`() {
        val telephone = FauxTelephone({ n -> listOf(if (n < 30_000) "mets un" else "mets un minuteur de dix minutes") })
        ecouter(oreilles(telephone = telephone))
        dire(2_500)
        avancer(4_000) { fin != null }
        assertEquals("mets un minuteur de dix minutes", phrase)
        assertTrue(recus.filterIsInstance<SpeechEvent.Partial>().isNotEmpty())
    }

    /** Vu sur un téléphone simulé : la relecture en cours retardait la dernière, et il ne rendait plus rien. */
    @Test
    fun `un telephone lent n ecrit qu une fois, a la fin`() {
        val telephone = FauxTelephone({ listOf("mets un minuteur de dix minutes") }, lenteur = 3_000)
        ecouter(oreilles(telephone = telephone))
        dire(2_500)
        avancer(4_000) { fin != null }
        assertEquals("mets un minuteur de dix minutes", phrase)
        assertEquals(1, telephone.sons.size)
        assertTrue(recus.none { it is SpeechEvent.Partial })
    }

    @Test
    fun `sans Internet, une panne n est pas la faute d Internet`() {
        ecouter(oreilles(telephone = FauxTelephone({ null })))
        dire(900)
        avancer(6_000) { fin != null }
        assertTrue((fin as SpeechEvent.Failed).pasCompris)
        assertEquals("Je n'ai pas réussi à t'écouter. Redis-moi ?", (fin as SpeechEvent.Failed).message)
        assertEquals(0, pannes)
    }

    @Test
    fun `un telephone lent ne fait pas attendre Google pour un prenom`() {
        val ligne = FausseLigne(listOf("appelle", "appelle Élise"), finir = { "Appelle Élise." })
        val telephone = FauxTelephone({ listOf("Appelle Maëlys.") }, lenteur = 3_000)
        ecouter(oreilles(ligne, telephone, noms = listOf("Maëlys Roux", "Papa")))
        dire(1_000)
        avancer(4_000) { fin != null }
        assertEquals("Appelle Élise.", phrase)
        assertEquals(0, telephone.sons.size)
    }

    @Test
    fun `un prenom que Google ecrit mal, le telephone le retrouve dans le carnet`() {
        val ligne = FausseLigne(listOf("appelle", "appelle Élise"), finir = { "Appelle Élise." })
        val telephone = FauxTelephone({ listOf("Appelle Maëlys.") })
        ecouter(oreilles(ligne, telephone, noms = listOf("Maëlys Roux", "Papa")))
        dire(1_000)
        avancer(4_000) { fin != null }
        assertEquals("Appelle Maëlys.", phrase)
        assertEquals(Ouie.GOOGLE, (fin as SpeechEvent.Final).oreille)
    }
}
