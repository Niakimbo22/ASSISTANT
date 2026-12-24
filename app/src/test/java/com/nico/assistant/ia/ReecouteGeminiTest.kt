package com.nico.assistant.ia

import com.nico.assistant.ia.gemini.FormatReecoute
import com.nico.assistant.ia.gemini.ReecouteGemini
import com.nico.assistant.ia.gemini.ReponseHttp
import com.nico.assistant.ia.gemini.TransportHttp
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReecouteGeminiTest {

    private val demandes = mutableListOf<Pair<String, String>>()

    /** Chaque modèle répond après un délai ; un code d'erreur se donne par `null`. */
    private fun http(reponse: suspend (String) -> ReponseHttp) = object : TransportHttp {
        override fun post(url: String, entetes: Map<String, String>, corps: String) = error("en flux seulement")
        override fun get(url: String, entetes: Map<String, String>) = error("pas de GET")
        override suspend fun postFlux(url: String, entetes: Map<String, String>, corps: String, surLigne: (String) -> Unit): ReponseHttp {
            val modele = url.substringAfter("models/").substringBefore(":")
            demandes += modele to corps
            return reponse(modele).also { r -> if (r.code == 200) r.corps.lineSequence().forEach(surLigne) }
        }
    }

    private fun dit(t: String) = ReponseHttp(200, """{"candidates":[{"content":{"parts":[{"text":"$t"}]}}]}""")
    private val son = ShortArray(32_000)

    @Before
    fun preparer() = ReecouteGemini.oublierLesPannes()

    @Test
    fun `le modele fait pour ca repond, avec les mots de l utilisateur`() = runTest {
        val r = ReecouteGemini("CLE", { listOf("Deklan") }, http { delay(400); dit("Bouc émissaire.") }).transcrire(son, listOf("bouquet misère"))
        assertEquals("Bouc émissaire.", r)
        val (modele, corps) = demandes.single()
        assertEquals("gemini-transcribe-1", modele)
        val json = Json.parseToJsonElement(corps).jsonObject
        val config = json["generationConfig"]!!.jsonObject["audioTranscriptionConfig"]!!.jsonObject
        assertEquals("fr-FR", config["languageCodes"]!!.jsonArray.single().jsonPrimitive.content)
        assertEquals("Deklan", config["customVocabulary"]!!.jsonArray.single().jsonPrimitive.content)
        val audio = json["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray.single().jsonObject["inlineData"]!!.jsonObject
        assertEquals("audio/wav", audio["mimeType"]!!.jsonPrimitive.content)
        assertEquals(44 + 64_000, Base64.getDecoder().decode(audio["data"]!!.jsonPrimitive.content).size)
    }

    @Test
    fun `pas ouvert a la cle, un modele general ecoute a sa place`() = runTest {
        val h = http { if ("transcribe" in it) ReponseHttp(404, "{}") else dit("Bouc émissaire") }
        assertEquals("Bouc émissaire", ReecouteGemini("CLE", http = h).transcrire(son, listOf("bouquet misère")))
        assertEquals(listOf("gemini-transcribe-1", "gemini-3.5-transcribe", ModeGemini.RAPIDE.preferes[0]), demandes.map { it.first })
        assertTrue("bouquet misère" in demandes.last().second)
        // La fois d'après, on ne redemande pas à ceux qui ont dit non.
        demandes.clear()
        ReecouteGemini("CLE", http = h).transcrire(son, emptyList())
        assertEquals(listOf(ModeGemini.RAPIDE.preferes[0]), demandes.map { it.first })
    }

    @Test
    fun `trop lent, l autre gagne`() = runTest {
        val h = http { if ("transcribe" in it) delay(60_000) else delay(300); dit(it) }
        assertEquals(ModeGemini.RAPIDE.preferes[0], ReecouteGemini("CLE", http = h).transcrire(son, emptyList()))
        assertTrue(testScheduler.currentTime < 2_500)
    }

    @Test
    fun `sans reseau ou sans reponse, il rend la main vite`() = runTest {
        assertNull(ReecouteGemini("CLE", http = http { throw IOException("coupé") }).transcrire(son, emptyList()))
        val avant = testScheduler.currentTime
        assertNull(ReecouteGemini("CLE", http = http { delay(60_000); dit("trop tard") }).transcrire(son, emptyList()))
        assertTrue(testScheduler.currentTime - avant <= 5_000)
        assertNull(ReecouteGemini("", http = http { dit("x") }).transcrire(son, emptyList()))
        assertNull("trop court", ReecouteGemini("CLE", http = http { dit("x") }).transcrire(ShortArray(100), emptyList()))
    }

    @Test
    fun `lire et nettoyer`() {
        assertEquals("Bouc émissaire", FormatReecoute.lire("""{"candidates":[{"content":{"parts":[{"audioTranscription":{"text":"Bouc émissaire"}}]}}]}"""))
        assertEquals("Oui", FormatReecoute.lire("""{"candidates":[{"content":{"parts":[{"text":"je pense","thought":true},{"text":"Oui"}]}}]}"""))
        assertNull(FormatReecoute.lire("""{"candidates":[]}"""))
        assertNull(FormatReecoute.lire("pas du JSON"))
        assertEquals("Bouc émissaire", FormatReecoute.nettoyer("« Bouc émissaire »\n", 1.5f))
        assertNull(FormatReecoute.nettoyer("[inaudible]", 2f))
        assertNull(FormatReecoute.nettoyer("Inaudible.", 2f))
        assertNull("une réponse, pas une transcription", FormatReecoute.nettoyer("mot ".repeat(60), 1f))
    }
}
