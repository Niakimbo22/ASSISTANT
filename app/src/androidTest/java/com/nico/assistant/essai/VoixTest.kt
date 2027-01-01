package com.nico.assistant.essai

import android.content.Intent
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nico.assistant.MainActivity
import com.nico.assistant.core.wake.DecisionReveil
import com.nico.assistant.core.wake.TalosService
import com.nico.assistant.core.wake.TalosStatus
import com.nico.assistant.core.wake.WakeEngine
import com.nico.assistant.core.wake.WakePipeline
import com.nico.assistant.core.wake.WakeWord
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.tts.TtsManager
import com.nico.assistant.tts.naturelle.ModeleVoix
import com.nico.assistant.tts.naturelle.MoteurSupertonic
import com.nico.assistant.tts.naturelle.VoixNaturelle
import com.nico.assistant.tts.naturelle.VoixSupertonic
import com.nico.assistant.ui.nouveautes.QuoiDeNeuf
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** La voix naturelle téléchargée pour de vrai, puis l'écoute permanente laissée allumée. */
@RunWith(AndroidJUnit4::class)
class VoixTest {

    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext

    private fun wav(fichier: File, onde: FloatArray, frequence: Int) {
        val silence = frequence / 2
        val b = ByteBuffer.allocate(44 + (onde.size + 2 * silence) * 2).order(ByteOrder.LITTLE_ENDIAN)
        val n = (onde.size + 2 * silence) * 2
        b.put("RIFF".toByteArray()).putInt(36 + n).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(frequence).putInt(frequence * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(n)
        repeat(silence) { b.putShort(0) }
        onde.forEach { b.putShort((it.coerceIn(-1f, 1f) * 32767).toInt().toShort()) }
        repeat(silence) { b.putShort(0) }
        fichier.writeBytes(b.array())
    }

    /** Les vrais modèles, sur le téléphone : six « Talos » de synthèse, puis des phrases pièges. */
    @Test
    fun reveil() {
        fun reveils(nom: String): Int {
            val son = InstrumentationRegistry.getInstrumentation().context.assets.open("reveil/$nom.pcm").use { it.readBytes() }
            val lecture = ByteBuffer.wrap(son).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val decision = DecisionReveil(WakeEngine.seuil(0.85f, WakeWord.TALOS), repetition = true)
            val bloc = ShortArray(WakePipeline.CHUNK)
            val debut = System.currentTimeMillis()
            var n = 0
            WakePipeline.load(ctx, WakeWord.TALOS).use { modele ->
                while (lecture.remaining() >= bloc.size) {
                    lecture.get(bloc)
                    if (decision.trame(modele.push(bloc), modele::fenetre)) n++
                }
            }
            Log.i("ESSAI", "réveil, $nom : $n fois, ${son.size / 32} ms de son en ${System.currentTimeMillis() - debut} ms")
            return n
        }
        assertEquals(6, reveils("appels"))
        assertEquals(0, reveils("bavardage"))
    }

    @Test
    fun voix() = runBlocking {
        ReglagesIa(ctx).accueilVu = true
        QuoiDeNeuf.noterVu(ctx)
        ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val debut = System.currentTimeMillis()
        ModeleVoix.telecharger(ctx, wifiSeulement = false)
        while (!ModeleVoix.estPret(ctx) && System.currentTimeMillis() - debut < 900_000) {
            delay(5_000)
            ModeleVoix.rafraichir(ctx)
            Log.i("ESSAI", "voix : ${ModeleVoix.etat.value}")
        }
        assertTrue("Voix pas téléchargée : ${ModeleVoix.etat.value}", ModeleVoix.estPret(ctx))
        val dossier = File(ctx.getExternalFilesDir(null), "essai").apply { mkdirs() }
        MoteurSupertonic(ModeleVoix.dossierModele(ctx)).use { m ->
            VoixSupertonic.entries.forEach { v ->
                val style = MoteurSupertonic.lireStyle(ModeleVoix.fichierStyle(ctx, v))
                val t = System.currentTimeMillis()
                val onde = m.synthetiser("Talos.", style)
                Log.i("ESSAI", "voix ${v.name} : ${onde.size * 1000L / m.frequence} ms de son en ${System.currentTimeMillis() - t} ms")
                wav(File(dossier, "talos-${v.name}.wav"), onde, m.frequence)
            }
            val m5 = MoteurSupertonic.lireStyle(ModeleVoix.fichierStyle(ctx, VoixSupertonic.M5))
            listOf("Talos, il est quelle heure ?" to "talos-phrase", "Il fait beau ce matin, on va marcher." to "piege-1", "Ta l'os du chien ?" to "piege-2", "Les taxis sont à la gare." to "piege-3")
                .forEach { (texte, nom) -> wav(File(dossier, "$nom.wav"), m.synthetiser(texte, m5), m.frequence) }
        }
        val tts = TtsManager.shared(ctx)
        tts.applyVoice()
        tts.speak("Bonjour Nico. Il est 18 h 30, et il fait -2 degrés à Meylan.")
        delay(1_500)
        Log.i("ESSAI", "parle : volume=${tts.volumeJoue()} erreur=${VoixNaturelle.erreur.value}")
        tts.awaitSilence()
        assertEquals(null, VoixNaturelle.erreur.value)
        coupure(tts)
        TalosService.start(ctx)
        delay(8_000)
        Log.i("ESSAI", "écoute : ${TalosService.status.value}")
        assertTrue("Écoute : ${TalosService.status.value}", TalosService.status.value is TalosStatus.Listening)
    }

    /** Coupé, il se tait tout de suite, attend sans se croire en panne, et reprend où il en était. */
    private suspend fun coupure(tts: TtsManager) {
        val phrases = listOf("Épluche les pommes de terre, puis coupe-les en rondelles.", "Fais revenir les oignons et les lardons dix minutes.", "Enfourne trente minutes à deux cents degrés.")
        val trame = FloatArray(512)
        fun fort() = tts.sonJoue(trame) && trame.maxOf { kotlin.math.abs(it) } > 0.003f
        suspend fun parler() {
            phrases.forEach(tts::ajouter)
            tts.finir()
            val t = System.currentTimeMillis()
            while (!fort() && System.currentTimeMillis() - t < 30_000) delay(20)
            assertTrue("on sait ce qu'il joue", fort())
        }
        parler()
        delay(1_000)
        tts.pauser(true)
        // Plus long que le délai au bout duquel une sortie muette passe pour une panne.
        repeat(65) { delay(100); assertTrue("en pause, il ne joue rien", !fort() && tts.isSpeaking) }
        val reprise = System.currentTimeMillis()
        tts.pauser(false)
        tts.awaitSilence(120_000)
        Log.i("ESSAI", "pause puis reprise : encore ${System.currentTimeMillis() - reprise} ms, erreur=${VoixNaturelle.erreur.value}")
        assertEquals(null, VoixNaturelle.erreur.value)
        assertTrue("il a fini sa réponse", System.currentTimeMillis() - reprise in 3_000..60_000)

        parler()
        delay(1_500)
        val reste = tts.couper()
        Log.i("ESSAI", "coupé, il reste : $reste")
        assertTrue("$reste", reste.size in 1..3 && reste.last().startsWith("Enfourne") && !tts.isSpeaking)
        tts.redire(reste)
        tts.finir()
        delay(300)
        assertTrue(tts.isSpeaking)
        tts.awaitSilence(120_000)
        assertTrue(!tts.isSpeaking && VoixNaturelle.erreur.value == null)
    }
}
