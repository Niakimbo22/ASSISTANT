package com.nico.assistant.ia

import com.nico.assistant.ia.gemini.CerveauGemini
import com.nico.assistant.ia.gemini.ReponseHttp
import com.nico.assistant.ia.gemini.TransportHttp
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class SessionGeminiTest {

    private class FauxTransport(private val reponses: MutableList<Any>) : TransportHttp {
        val urls = mutableListOf<String>()
        val entetes = mutableListOf<Map<String, String>>()
        val corps = mutableListOf<String>()

        override fun post(url: String, entetes: Map<String, String>, corps: String): ReponseHttp {
            urls += url
            this.entetes += entetes
            this.corps += corps
            val suivante = reponses.removeAt(0)
            if (suivante is IOException) throw suivante
            return suivante as ReponseHttp
        }

        override fun get(url: String, entetes: Map<String, String>): ReponseHttp = error("pas de GET attendu")
    }

    private fun ok(corps: String) = ReponseHttp(200, corps)

    private val appelOutil = ok(
        """{"candidates":[{"content":{"role":"model","parts":[{"functionCall":{"id":"c1","name":"action_set_timer","args":{"duree":5}}}]}}]}"""
    )
    private fun texte(t: String) = ok("""{"candidates":[{"content":{"role":"model","parts":[{"text":"$t"}]}}]}""")

    private val outil = OutilIa("action_set_timer", "Minuteur.", listOf(ParamIa("duree", "Durée", TypeParam.ENTIER, true)), "Minuteur")

    private fun contenus(corps: String) = Json.parseToJsonElement(corps).jsonObject["contents"]!!.jsonArray.map { it.jsonObject }

    private fun roles(corps: String) = contenus(corps).map { it["role"]!!.jsonPrimitive.content }

    @Test
    fun `envoyer puis rendre construisent l historique attendu`() = runTest {
        val http = FauxTransport(mutableListOf(appelOutil, texte("Voilà")))
        val session = CerveauGemini("CLE", "gemini-test", http).ouvrir("Tu es Talos", listOf(outil))

        val r1 = session.envoyer("minuteur de 5 minutes")
        assertEquals("action_set_timer", r1.appels.single().nom)
        val r2 = session.rendre(listOf(ResultatOutil(r1.appels.single(), true, "ok")))
        assertEquals("Voilà", r2.texte)

        assertEquals(listOf("user"), roles(http.corps[0]))
        val c = contenus(http.corps[1])
        assertEquals(listOf("user", "model", "user"), c.map { it["role"]!!.jsonPrimitive.content })
        assertTrue(c[1]["parts"]!!.jsonArray[0].jsonObject.containsKey("functionCall"))
        val fr = c[2]["parts"]!!.jsonArray[0].jsonObject["functionResponse"]!!.jsonObject
        assertEquals("action_set_timer", fr["name"]!!.jsonPrimitive.content)
        assertEquals("c1", fr["id"]!!.jsonPrimitive.content)
        assertEquals("true", fr["response"]!!.jsonObject["ok"]!!.jsonPrimitive.content)
    }

    @Test
    fun `la cle et l url sont envoyees`() = runTest {
        val http = FauxTransport(mutableListOf(texte("Salut")))
        CerveauGemini("MA_CLE", "gemini-test", http).ouvrir("s", emptyList()).envoyer("coucou")
        assertEquals("MA_CLE", http.entetes.single()["x-goog-api-key"])
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-test:generateContent", http.urls.single())
        assertFalse(http.urls.single().contains("MA_CLE"))
    }

    @Test
    fun `une IOException devient une erreur reseau`() = runTest {
        val http = FauxTransport(mutableListOf(IOException("hors ligne")))
        val session = CerveauGemini("K", "m", http).ouvrir("s", emptyList())
        try {
            session.envoyer("coucou")
            fail("ErreurCerveau attendue")
        } catch (e: ErreurCerveau) {
            assertEquals(ErreurCerveau.Type.RESEAU, e.type)
        }
    }

    @Test
    fun `une erreur HTTP est convertie selon son code`() = runTest {
        val http = FauxTransport(mutableListOf(ReponseHttp(429, "{}")))
        val session = CerveauGemini("K", "m", http).ouvrir("s", emptyList())
        try {
            session.envoyer("coucou")
            fail("ErreurCerveau attendue")
        } catch (e: ErreurCerveau) {
            assertEquals(ErreurCerveau.Type.QUOTA, e.type)
        }
    }

    @Test
    fun `apres une erreur sur rendre le tour entier est retire de l historique`() = runTest {
        val http = FauxTransport(mutableListOf(appelOutil, ReponseHttp(503, "{}"), texte("Reprise")))
        val session = CerveauGemini("K", "m", http).ouvrir("s", listOf(outil))

        val r1 = session.envoyer("minuteur")
        try {
            session.rendre(listOf(ResultatOutil(r1.appels.single(), true, "ok")))
            fail("ErreurCerveau attendue")
        } catch (e: ErreurCerveau) {
            assertEquals(ErreurCerveau.Type.RESEAU, e.type)
        }

        session.envoyer("autre chose")
        val c = contenus(http.corps[2])
        assertEquals(listOf("user"), c.map { it["role"]!!.jsonPrimitive.content })
        assertEquals("autre chose", c[0]["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertFalse(http.corps[2].contains("functionCall"))
    }

    @Test
    fun `les tours precedents restent apres un echec d un nouveau tour`() = runTest {
        val http = FauxTransport(mutableListOf(texte("Premier"), ReponseHttp(500, "{}"), texte("Troisième")))
        val session = CerveauGemini("K", "m", http).ouvrir("s", emptyList())
        session.envoyer("un")
        try {
            session.envoyer("deux")
            fail("ErreurCerveau attendue")
        } catch (_: ErreurCerveau) {
        }
        session.envoyer("trois")
        assertEquals(listOf("user", "model", "user"), roles(http.corps[2]))
    }
}
