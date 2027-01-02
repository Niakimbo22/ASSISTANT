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

    @org.junit.Before
    fun preparer() = CerveauGemini.oublierLesPannes()

    private class FauxTransport(private val reponses: MutableList<Any>, secours: TransportHttp? = null) : TransportHttp {
        override val renfort: TransportHttp = secours ?: this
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

    /** Le flux arrive en lignes « data: » (SSE). */
    private fun ok(vararg morceaux: String) = ReponseHttp(200, morceaux.joinToString("\r\n\r\n") { "data: $it" })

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

    private fun modeles(http: FauxTransport) = http.urls.map { it.substringAfter("models/").substringBefore(":") }

    @Test
    fun `un modele surcharge, epuise ou retire passe la main au suivant`() = runTest {
        for (code in listOf(503, 500, 429, 404)) {
            val http = FauxTransport(mutableListOf(ReponseHttp(code, "{}"), texte("Salut"), texte("Encore")))
            val cerveau = CerveauGemini("CLE", "a$code", http, secours = listOf("a$code", "b$code"))
            val session = cerveau.ouvrir("s", emptyList())
            assertEquals("Salut", session.envoyer("coucou").texte)
            assertEquals("b$code", cerveau.dernierModele)
            // Le modèle en panne est évité ensuite, et la question n'est pas en double.
            session.envoyer("suite")
            assertEquals(listOf("a$code", "b$code", "b$code"), modeles(http))
            assertEquals(listOf("user", "model", "user"), roles(http.corps.last()))
        }
    }

    /** Un transport où chaque modèle a son propre temps de réponse. */
    private inner class Lent(private val delais: Map<String, Long>) : TransportHttp {
        val urls = java.util.Collections.synchronizedList(mutableListOf<String>())
        val finis = java.util.Collections.synchronizedList(mutableListOf<String>())
        override fun post(url: String, entetes: Map<String, String>, corps: String) = error("flux attendu")
        override fun get(url: String, entetes: Map<String, String>) = error("pas de GET attendu")
        override suspend fun postFlux(url: String, entetes: Map<String, String>, corps: String, surLigne: (String) -> Unit): ReponseHttp {
            val modele = url.substringAfter("models/").substringBefore(":")
            urls += modele
            kotlinx.coroutines.delay(delais.getValue(modele))
            texte("Je suis $modele").corps.lineSequence().forEach(surLigne)
            finis += modele
            return ReponseHttp(200, "")
        }
    }

    @Test
    fun `un modele qui traine est double par le suivant, sans melanger leurs mots`() = kotlinx.coroutines.runBlocking {
        val http = Lent(mapOf("traine" to 8_000L, "vite" to 50L))
        val cerveau = CerveauGemini("CLE", "traine", http, listOf("traine", "vite"))
        val session = cerveau.ouvrir("s", emptyList())
        val entendu = StringBuilder()
        val debut = System.nanoTime()
        assertEquals("Je suis vite", session.envoyer("coucou") { entendu.append(it) }.texte)
        assertTrue("moins de 4 s au lieu de 8", System.nanoTime() - debut < 4_000_000_000)
        assertEquals("Je suis vite", entendu.toString())
        assertEquals(listOf("vite"), http.finis.toList())
        // La phrase suivante va droit au bon.
        session.envoyer("suite")
        assertEquals(listOf("traine", "vite", "vite"), http.urls.toList())
    }

    @Test
    fun `un modele rapide n en derange pas un second`() = kotlinx.coroutines.runBlocking {
        val http = Lent(mapOf("prompt" to 20L, "autre" to 20L))
        CerveauGemini("CLE", "prompt", http, listOf("prompt", "autre")).ouvrir("s", emptyList()).envoyer("coucou")
        assertEquals(listOf("prompt"), http.urls.toList())
    }

    @Test
    fun `apres la panne, le modele prefere revient`() = runTest {
        var t = 0L
        val http = FauxTransport(mutableListOf(ReponseHttp(503, "{}"), texte("un"), texte("deux")))
        val session = CerveauGemini("CLE", "retour-a", http, listOf("retour-b"), horloge = { t }).ouvrir("s", emptyList())
        session.envoyer("un")
        t = 61_000
        session.envoyer("deux")
        assertEquals(listOf("retour-a", "retour-b", "retour-a"), modeles(http))
    }

    @Test
    fun `une cle refusee n essaie pas les autres modeles, et tout en panne se dit`() = runTest {
        val http = FauxTransport(mutableListOf(ReponseHttp(403, "{}")))
        val refus = runCatching { CerveauGemini("CLE", "c1", http, listOf("c2")).ouvrir("s", emptyList()).envoyer("x") }.exceptionOrNull() as ErreurCerveau
        assertEquals(ErreurCerveau.Type.CLE, refus.type)
        val http2 = FauxTransport(mutableListOf(ReponseHttp(503, "{}"), ReponseHttp(503, "{}")))
        val panne = runCatching { CerveauGemini("CLE", "d1", http2, listOf("d2")).ouvrir("s", emptyList()).envoyer("x") }.exceptionOrNull() as ErreurCerveau
        assertTrue(panne.repliPossible)
        assertEquals("code 503, d1 · code 503, d2", panne.cause?.message)
    }

    @Test
    fun `la cle et l url sont envoyees`() = runTest {
        val http = FauxTransport(mutableListOf(texte("Salut")))
        CerveauGemini("MA_CLE", "gemini-test", http).ouvrir("s", emptyList()).envoyer("coucou")
        assertEquals("MA_CLE", http.entetes.single()["x-goog-api-key"])
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-test:streamGenerateContent?alt=sse", http.urls.single())
        assertFalse(http.urls.single().contains("MA_CLE"))
    }

    @Test
    fun `une IOException devient une erreur reseau`() = runTest {
        val http = FauxTransport(mutableListOf(IOException("hors ligne"), IOException("toujours hors ligne")))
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

    @Test
    fun `le texte arrive morceau par morceau et l historique garde la reponse entiere`() = runTest {
        fun bout(t: String) = """{"candidates":[{"content":{"role":"model","parts":[{"text":"$t"}]}}]}"""
        val http = FauxTransport(mutableListOf(ok(bout("Il fait "), bout("beau. "), bout("Voilà.")), texte("Ok")))
        val session = CerveauGemini("K", "m", http).ouvrir("s", emptyList())
        val recus = mutableListOf<String>()
        val r = session.envoyer("météo") { recus += it }
        assertEquals(listOf("Il fait ", "beau. ", "Voilà."), recus)
        assertEquals("Il fait beau. Voilà.", r.texte)
        session.envoyer("merci")
        val modele = contenus(http.corps[1])[1]
        assertEquals("Il fait beau. Voilà.", modele["parts"]!!.jsonArray.single().jsonObject["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun `un modele qui refuse le reglage de reflexion est redemande sans`() = runTest {
        val refus = ReponseHttp(400, """{"error":{"code":400,"message":"Thinking level is not supported for this model."}}""")
        val http = FauxTransport(mutableListOf(refus, texte("Salut"), texte("Re")))
        val session = CerveauGemini("K", "gemini-3-essai", http).ouvrir("s", emptyList())
        assertEquals("Salut", session.envoyer("coucou").texte)
        assertTrue("thinkingConfig" in http.corps[0])
        assertFalse("thinkingConfig" in http.corps[1])
        session.envoyer("encore")
        assertFalse("thinkingConfig" in http.corps[2])
    }

    @Test
    fun `un outil reste sans reponse est retire avant la demande suivante`() = runTest {
        val http = FauxTransport(mutableListOf(appelOutil, texte("Oui ?")))
        val session = CerveauGemini("K", "m", http).ouvrir("s", listOf(outil))
        session.envoyer("minuteur")
        // Coupé pendant l'action : rendre() n'est jamais appelé.
        session.envoyer("non, attends")
        assertEquals(listOf("user"), roles(http.corps[1]))
        assertFalse("functionCall" in http.corps[1])
    }

    @Test
    fun `une erreur en cours de flux est signalee`() = runTest {
        val http = FauxTransport(mutableListOf(ok("""{"error":{"code":503,"message":"overloaded"}}""")))
        try {
            CerveauGemini("K", "m", http).ouvrir("s", emptyList()).envoyer("coucou")
            fail("ErreurCerveau attendue")
        } catch (e: ErreurCerveau) {
            assertEquals(ErreurCerveau.Type.RESEAU, e.type)
        }
    }

    @Test
    fun `la signature de pensee survit au flux`() {
        val flux = com.nico.assistant.ia.gemini.FluxGemini()
        flux.ajouter("""data: {"candidates":[{"content":{"parts":[{"text":"Bon","thought":true}]}}]}""")
        assertEquals("Fait", flux.ajouter("""data: {"candidates":[{"content":{"parts":[{"text":"Fait"}]}}]}"""))
        flux.ajouter("""data: {"candidates":[{"content":{"parts":[{"text":"","thoughtSignature":"abc"}]},"finishReason":"STOP"}]}""")
        val (contenu, r) = flux.conclure()
        assertEquals("Fait", r.texte)
        assertEquals("abc", contenu!!["parts"]!!.jsonArray.last().jsonObject["thoughtSignature"]!!.jsonPrimitive.content)
    }

    @Test
    fun `aucun modele ne repond, il le dit au lieu de laisser attendre`() = kotlinx.coroutines.runBlocking {
        val muet = object : TransportHttp {
            override fun post(url: String, entetes: Map<String, String>, corps: String): ReponseHttp = error("flux attendu")
            override fun get(url: String, entetes: Map<String, String>): ReponseHttp = error("pas de GET")
            override suspend fun postFlux(url: String, entetes: Map<String, String>, corps: String, surLigne: (String) -> Unit): ReponseHttp = kotlinx.coroutines.awaitCancellation()
        }
        val debut = System.currentTimeMillis()
        try {
            CerveauGemini("CLE", "muet-1", muet, listOf("muet-2", "muet-3")).ouvrir("", emptyList()).envoyer("allô")
            fail("une erreur était attendue")
        } catch (e: ErreurCerveau) {
            assertTrue(e.message!!, "ne répond pas" in e.message!!)
        }
        assertTrue("${System.currentTimeMillis() - debut} ms", System.currentTimeMillis() - debut < 10_000)
    }

    private fun question(http: TransportHttp, vararg modeles: String, heure: () -> Long = System::currentTimeMillis) =
        CerveauGemini("K", modeles.first(), http, secours = modeles.toList(), horloge = heure)

    @Test
    fun `ce qui se calcule garde le modele rapide, avec un peu de reflexion`() = runTest {
        val http = FauxTransport(mutableListOf(texte("Fait"), texte("Douze"), texte("Fait")))
        val session = question(http, "gemini-3.5-flash-lite", "autre-lite").ouvrir("s", emptyList())
        session.envoyer("allume la lampe")
        session.exigeante(true)
        assertEquals("Douze", session.envoyer("combien font 144 divisé par 12").texte)
        session.exigeante(false)
        session.envoyer("coupe la lampe")
        assertEquals(List(3) { "gemini-3.5-flash-lite" }, modeles(http))
        assertEquals(listOf("minimal", "low", "minimal"), http.corps.map { Regex("\"thinkingLevel\":\"(\\w+)\"").find(it)!!.groupValues[1] })
    }

    @Test
    fun `un modele a court de quota pour la journee ne se redemande que le lendemain`() = runTest {
        var heure = 1_767_200_000_000L
        val epuise = ReponseHttp(429, """{"error":{"code":429,"message":"Quota","details":[{"quotaId":"GenerateRequestsPerDayPerProjectPerModel-FreeTier"}]}}""")
        val http = FauxTransport(mutableListOf(epuise, texte("Un"), texte("Deux"), texte("Trois")))
        val session = question(http, "jour-a", "jour-b") { heure }.ouvrir("s", emptyList())
        session.envoyer("pourquoi")
        heure += 3_600_000L
        session.envoyer("pourquoi")
        heure += 24 * 3_600_000L
        session.envoyer("pourquoi")
        assertEquals(listOf("jour-a", "jour-b", "jour-b", "jour-a"), modeles(http))
    }

    @Test
    fun `une demande refusee par un modele passe a un autre, sans ecarter le premier`() = runTest {
        val refus = ReponseHttp(400, """{"error":{"code":400,"message":"Developer instruction is not enabled"}}""")
        val http = FauxTransport(mutableListOf(refus, texte("Oui"), texte("Encore")))
        val session = question(http, "refuse-a", "refuse-b").ouvrir("s", emptyList())
        assertEquals("Oui", session.envoyer("pourquoi").texte)
        session.envoyer("et pourquoi")
        assertEquals(listOf("refuse-a", "refuse-b", "refuse-a"), modeles(http))
    }

    /** « Je préfère ne pas répondre à ça », à une question banale : Gemini avait bafouillé, ou fini sans un mot. */
    @Test
    fun `une reponse vide ou illisible passe au modele suivant, sans rien dire`() = runTest {
        for (raison in listOf("STOP", "MALFORMED_FUNCTION_CALL", "OTHER", "MAX_TOKENS")) {
            CerveauGemini.oublierLesPannes()
            val http = FauxTransport(mutableListOf(ok("""{"candidates":[{"finishReason":"$raison"}]}"""), texte("Canberra."), texte("Oui.")))
            val session = question(http, "vide-a", "vide-b").ouvrir("s", emptyList())
            assertEquals(raison, "Canberra.", session.envoyer("la capitale de l'Australie").texte)
            session.envoyer("sûr ?")
            assertEquals(listOf("user", "model", "user"), roles(http.corps.last()))
        }
    }

    @Test
    fun `rien d utilisable nulle part, une autre IA prend la suite, sauf un vrai refus`() = runTest {
        val vide = ok("""{"candidates":[{"finishReason":"OTHER"}]}""")
        val e = runCatching { question(FauxTransport(mutableListOf(vide, vide)), "v1", "v2").ouvrir("s", emptyList()).envoyer("x") }.exceptionOrNull() as ErreurCerveau
        assertTrue(e.repliPossible)
        assertEquals("vide OTHER, v1 · vide OTHER, v2", e.cause?.message)
        val bloque = ok("""{"promptFeedback":{"blockReason":"PROHIBITED_CONTENT"}}""")
        val session = question(FauxTransport(mutableListOf(bloque, bloque, texte("Salut"))), "r1", "r2").ouvrir("s", emptyList())
        assertEquals("Je préfère ne pas répondre à ça.", session.envoyer("x").texte)
        assertEquals("et la conversation continue", "Salut", session.envoyer("coucou").texte)
    }

    @Test
    fun `le renfort passe par une autre connexion`() = kotlinx.coroutines.runBlocking {
        val neuve = FauxTransport(mutableListOf(texte("Me voilà.")))
        val morte = object : TransportHttp {
            override val renfort: TransportHttp = neuve
            override fun post(url: String, entetes: Map<String, String>, corps: String): ReponseHttp = error("flux attendu")
            override fun get(url: String, entetes: Map<String, String>): ReponseHttp = error("pas de GET")
            override suspend fun postFlux(url: String, entetes: Map<String, String>, corps: String, surLigne: (String) -> Unit): ReponseHttp = kotlinx.coroutines.awaitCancellation()
        }
        val debut = System.nanoTime()
        assertEquals("Me voilà.", question(morte, "ligne-a", "ligne-b").ouvrir("s", emptyList()).envoyer("allô").texte)
        assertTrue("en deux secondes", System.nanoTime() - debut < 2_500_000_000)
        assertEquals(listOf("ligne-b"), modeles(neuve))
    }

    @Test
    fun `celui qui a demande l outil recoit le resultat, meme s il n est pas le prefere`() = runTest {
        var heure = 0L
        val http = FauxTransport(mutableListOf(ReponseHttp(503, "{}"), appelOutil, texte("Voilà")))
        val session = question(http, "outil-a", "outil-b") { heure }.ouvrir("s", listOf(outil))
        val r = session.envoyer("minuteur")
        // Le préféré est de nouveau libre.
        heure = 61_000
        session.rendre(listOf(ResultatOutil(r.appels.single(), true, "ok")))
        assertEquals(listOf("outil-a", "outil-b", "outil-b"), modeles(http))
    }

    @Test
    fun `la signature d un autre modele est remplacee par celle prevue pour ca`() = runTest {
        var heure = 0L
        val signe = ok("""{"candidates":[{"content":{"role":"model","parts":[{"text":"Je lance.","thoughtSignature":"xyz"},{"functionCall":{"name":"action_set_timer","args":{}},"thoughtSignature":"abc"},{"text":"","thoughtSignature":"z"}]}}]}""")
        val http = FauxTransport(mutableListOf(signe, ReponseHttp(503, "{}"), texte("Voilà"), texte("Oui")))
        val session = question(http, "gemini-3.5-flash-lite", "gemini-3.1-flash-lite") { heure }.ouvrir("s", listOf(outil))
        val r = session.envoyer("minuteur")
        session.rendre(listOf(ResultatOutil(r.appels.single(), true, "ok")))
        fun parts(corps: String) = contenus(corps)[1]["parts"]!!.jsonArray.map { it.jsonObject }
        assertEquals("la sienne, telle quelle", listOf("xyz", "abc", "z"), parts(http.corps[1]).map { it["thoughtSignature"]!!.jsonPrimitive.content })
        val autre = parts(http.corps[2])
        assertEquals(2, autre.size)
        assertFalse("thoughtSignature" in autre[0])
        assertEquals("skip_thought_signature_validator", autre[1]["thoughtSignature"]!!.jsonPrimitive.content)
    }

    @Test
    fun `Talos conclut lui-meme, et la conversation continue normalement`() = runTest {
        val http = FauxTransport(mutableListOf(appelOutil, texte("Cinq minutes.")))
        val session = question(http, "seul").ouvrir("s", listOf(outil))
        val r = session.envoyer("minuteur de 5 minutes")
        assertTrue(session.conclure(listOf(ResultatOutil(r.appels.single(), true, "ok")), "C'est fait."))
        assertEquals("aucune demande de plus", 1, http.corps.size)
        assertEquals("Cinq minutes.", session.envoyer("il dure combien").texte)
        assertEquals(listOf("user", "model", "user", "model", "user"), roles(http.corps[1]))
    }

    @Test
    fun `une coupure d une seconde se rattrape sans rien dire`() = runTest {
        val http = FauxTransport(mutableListOf(IOException("changement d'antenne"), texte("Canberra")))
        val session = CerveauGemini("K", "m-coupe", http).ouvrir("s", emptyList())
        assertEquals("Canberra", session.envoyer("la capitale de l'Australie").texte)
        assertEquals("la question n'est posée qu'une fois dans le fil", listOf("user"), roles(http.corps[1]))
    }

    /** Le 2 janvier 2027 : deux modèles muets, et Gemma répondait à côté alors que d'autres étaient libres. */
    @Test
    fun `deux modeles muets, une question passe aux suivants`() = kotlinx.coroutines.runBlocking {
        val demandes = java.util.Collections.synchronizedList(mutableListOf<String>())
        val http = object : TransportHttp {
            override fun post(url: String, entetes: Map<String, String>, corps: String): ReponseHttp = error("flux attendu")
            override fun get(url: String, entetes: Map<String, String>): ReponseHttp = error("pas de GET")
            override suspend fun postFlux(url: String, entetes: Map<String, String>, corps: String, surLigne: (String) -> Unit): ReponseHttp {
                val m = url.substringAfter("models/").substringBefore(":")
                demandes += m
                if (demandes.size <= 2) kotlinx.coroutines.awaitCancellation()
                return texte("Oui, en avril.").also { it.corps.lineSequence().forEach(surLigne) }
            }
        }
        val session = CerveauGemini("K", "rapide-lite", http, secours = listOf("autre-lite", "gemma"), horloge = { Long.MAX_VALUE / 4 }).ouvrir("s", emptyList())
        session.exigeante(true)
        assertEquals("Oui, en avril.", session.envoyer("il y a pas eu une histoire à Grenoble").texte)
        assertEquals("trois modèles différents", 3, demandes.toSet().size)
    }

    @Test
    fun `l echec garde le detail de chaque modele`() = runTest {
        val http = FauxTransport(mutableListOf(ReponseHttp(503, "{}"), ReponseHttp(429, "{}")))
        try {
            CerveauGemini("K", "detail-1", http, secours = listOf("detail-2")).ouvrir("s", emptyList()).envoyer("coucou")
            fail("ErreurCerveau attendue")
        } catch (e: ErreurCerveau) {
            assertEquals("code 503, detail-1 · code 429, detail-2", e.cause?.message)
        }
    }
}
