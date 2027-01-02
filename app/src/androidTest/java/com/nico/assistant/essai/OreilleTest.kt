package com.nico.assistant.essai

import android.content.Intent
import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nico.assistant.MainActivity
import com.nico.assistant.core.ecoute.Carnet
import com.nico.assistant.core.ecoute.EcouteMaison
import com.nico.assistant.core.ecoute.Ecoutes
import com.nico.assistant.core.ecoute.ModeleOreille
import com.nico.assistant.core.ecoute.OreilleTelephone
import com.nico.assistant.core.ecoute.Ouie
import com.nico.assistant.core.stt.SpeechEvent
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.ui.nouveautes.QuoiDeNeuf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** L'oreille du téléphone, téléchargée pour de vrai, puis toute l'écoute, du micro au texte. */
@RunWith(AndroidJUnit4::class)
class OreilleTest {

    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext

    /** « Appelle Maëlys Roux, et mets le son à cinquante pour cent », dit par une voix de synthèse. */
    private val phrase: ShortArray by lazy {
        val octets = InstrumentationRegistry.getInstrumentation().context.assets.open("oreille/maelys.wav").use { it.readBytes() }
        val son = ByteBuffer.wrap(octets, EN_TETE, octets.size - EN_TETE).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        ShortArray(son.remaining()).also(son::get)
    }

    private fun noter(quoi: String) = Log.i("ESSAI", "oreille : $quoi")

    @Test
    fun oreille() = runBlocking {
        ReglagesIa(ctx).accueilVu = true
        QuoiDeNeuf.noterVu(ctx)
        ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        telecharger()
        ecrire()
        ecouter()
    }

    private suspend fun telecharger() {
        val debut = System.currentTimeMillis()
        ModeleOreille.telecharger(ctx, wifiSeulement = false)
        while (!ModeleOreille.estPret(ctx) && System.currentTimeMillis() - debut < 1_200_000) {
            delay(5_000)
            ModeleOreille.rafraichir(ctx)
            noter("${ModeleOreille.etat.value}")
        }
        assertTrue("Pas téléchargée : ${ModeleOreille.etat.value}", ModeleOreille.estPret(ctx))
    }

    private suspend fun ecrire() {
        val debut = System.currentTimeMillis()
        assertTrue("Elle ne se charge pas", OreilleTelephone.prechauffer(ctx))
        noter("chargée en ${System.currentTimeMillis() - debut} ms, ${Debug.getPss() / 1024} Mo")
        val noms = Carnet.pourTelephone(listOf("Talos"), listOf("Maëlys Roux"), emptyList())
        repeat(3) {
            val t = System.currentTimeMillis()
            val lus = OreilleTelephone.ecrire(ctx, phrase, noms).orEmpty()
            noter("« ${lus.firstOrNull()} », ${phrase.size / 16} ms de son en ${System.currentTimeMillis() - t} ms")
            assertTrue("$lus", "Maëlys" in lus.firstOrNull().orEmpty())
        }
    }

    /** La phrase arrive comme si Talos venait de la capter, puis le vrai micro, qui n'entend rien. */
    private suspend fun ecouter() {
        val calculs = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        suspend fun ecoute(avant: ShortArray, patience: Long) = withTimeout(60_000) { EcouteMaison(Ecoutes.oreilles(ctx, memeLente = true)!!, calculs).ecouter(700, avant, patience).toList() }
        repeat(2) {
            val debut = System.currentTimeMillis()
            val recus = ecoute(phrase, 9_000)
            val fin = recus.filterIsInstance<SpeechEvent.Final>().singleOrNull()
            noter("écoute : ${fin?.best} (${fin?.oreille}), ${recus.count { it is SpeechEvent.Partial }} brouillons, en ${System.currentTimeMillis() - debut} ms")
            assertEquals("${recus.filterNot { it is SpeechEvent.Level }}", Ouie.TELEPHONE, fin?.oreille)
            assertTrue(fin!!.best, fin.best.startsWith("Appelle"))
        }
        val silence = ecoute(ShortArray(0), 3_000)
        noter("sans un mot : ${silence.last()}")
        assertTrue("${silence.last()}", silence.last() is SpeechEvent.Failed)
    }

    private companion object {
        const val EN_TETE = 44
    }
}
