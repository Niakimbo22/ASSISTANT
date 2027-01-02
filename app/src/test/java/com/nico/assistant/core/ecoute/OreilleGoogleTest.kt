package com.nico.assistant.core.ecoute

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CopyOnWriteArrayList

/** L'écoute en direct, face à un faux Google : mêmes messages, mêmes caprices. */
@RunWith(RobolectricTestRunner::class)
class OreilleGoogleTest {

    private val serveur = MockWebServer()
    private val client = OkHttpClient()
    private val textes = CopyOnWriteArrayList<String>()

    /** Un faux Google : [repondre] reçoit chaque message et peut écrire. */
    private inner class Faux(private val muet: Boolean = false, private val repondre: (WebSocket, String) -> Unit = { _, _ -> }) : WebSocketListener() {
        val recus = CopyOnWriteArrayList<String>()

        override fun onMessage(webSocket: WebSocket, text: String) {
            recus += text
            if ("\"setup\"" in text) {
                if (!muet) webSocket.send("{\"setupComplete\":{}}".encodeUtf8())
            } else repondre(webSocket, text)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = onMessage(webSocket, bytes.utf8())
    }

    private fun provisoire(t: String) = "{\"serverContent\":{\"interimInputTranscription\":{\"text\":\"$t\"}}}".encodeUtf8()
    private fun definitif(t: String) = "{\"serverContent\":{\"inputTranscription\":{\"text\":\"$t\"}}}".encodeUtf8()

    private fun oreille(horloge: () -> Long = System::currentTimeMillis) = OreilleGoogle("cle", client, horloge, serveur.url("/ws").toString())
    private fun attendre(quoi: () -> Boolean) {
        val fin = System.currentTimeMillis() + 5_000
        while (!quoi() && System.currentTimeMillis() < fin) Thread.sleep(5)
        assertTrue(quoi())
    }

    private val bloc = ShortArray(800) { 1_000 }

    @Before
    fun preparer() = OreilleGoogle.oublierLesPannes()

    @After
    fun ranger() {
        OreilleGoogle.oublierLesPannes()
        runCatching { serveur.shutdown() }
        client.dispatcher.executorService.shutdown()
    }

    @Test
    fun `le son part des le debut, le texte arrive au fil de l eau, puis le definitif`() = runBlocking {
        val google = Faux { ws, m -> if ("audioStreamEnd" in m) ws.send(definitif("Appelle Maëlys.")) else if ("audio" in m) ws.send(provisoire("appelle")) }
        serveur.enqueue(MockResponse().withWebSocketUpgrade(google))
        val ligne = oreille().ouvrir(listOf("Maëlys")) { textes += it }!!
        // Il parle déjà, la connexion n'est pas faite : rien ne se perd.
        repeat(3) { ligne.envoyer(bloc, true) }
        attendre { ligne.prete && textes.isNotEmpty() }
        ligne.conclure()
        assertTrue(ligne.terminer(3_000))
        assertEquals("Appelle Maëlys.", ligne.texte)
        assertEquals(listOf("appelle", "Appelle Maëlys."), textes.toList())
        ligne.close()

        val demande = serveur.takeRequest()
        assertEquals("cle", demande.getHeader("x-goog-api-key"))
        assertFalse("la clé ne traîne pas dans l'adresse", "cle" in demande.path!!)
        val setup = Json.parseToJsonElement(google.recus.first()).jsonObject["setup"]!!.jsonObject
        assertEquals("models/gemini-transcribe-live-1", setup["model"]!!.jsonPrimitive.content)
        val ecoute = setup["inputAudioTranscription"]!!.jsonObject
        assertEquals("fr-FR", ecoute["languageCodes"]!!.jsonArray.single().jsonPrimitive.content)
        assertEquals("Maëlys", ecoute["customVocabulary"]!!.jsonArray.single().jsonPrimitive.content)
        assertEquals("trois blocs, puis la fin", 5, google.recus.size)
    }

    @Test
    fun `il reprend apres une pause, les deux morceaux se suivent`() = runBlocking {
        var n = 0
        serveur.enqueue(MockResponse().withWebSocketUpgrade(Faux { ws, m ->
            if ("audioStreamEnd" in m) ws.send(definitif(if (n++ == 0) "Rappelle-moi" else "d'acheter du pain."))
        }))
        val ligne = oreille().ouvrir(emptyList()) { textes += it }!!
        ligne.envoyer(bloc, true)
        ligne.conclure()
        assertTrue(ligne.terminer(3_000))
        ligne.envoyer(bloc, true)
        ligne.conclure()
        assertTrue(ligne.terminer(3_000))
        assertEquals("Rappelle-moi d'acheter du pain.", ligne.texte)
    }

    @Test
    fun `un modele retire laisse la place au suivant, sans perdre le son`() = runBlocking {
        val google = Faux { ws, m -> if ("audioStreamEnd" in m) ws.send(definitif("Bonjour.")) }
        serveur.enqueue(MockResponse().setResponseCode(404))
        serveur.enqueue(MockResponse().withWebSocketUpgrade(google))
        val ligne = oreille().ouvrir(emptyList()) { textes += it }!!
        ligne.envoyer(bloc, true)
        ligne.conclure()
        assertTrue(ligne.terminer(5_000))
        assertEquals("Bonjour.", ligne.texte)
        assertTrue("gemini-3.5-transcribe-live" in google.recus.first())
        assertEquals("le son gardé, puis la fin", 3, google.recus.size)
        assertTrue("le second suffit", OreilleGoogle.disponible())
    }

    @Test
    fun `plus de quota, l oreille du telephone prend la suite pendant dix minutes`() = runBlocking {
        serveur.enqueue(MockResponse().setResponseCode(429))
        serveur.enqueue(MockResponse().setResponseCode(429))
        val ligne = oreille().ouvrir(emptyList()) { textes += it }!!
        ligne.conclure()
        assertFalse(ligne.terminer(5_000))
        assertTrue(ligne.perdue)
        assertFalse(OreilleGoogle.disponible())
        assertNull(oreille().ouvrir(emptyList()) {})
        assertNotNull(oreille { System.currentTimeMillis() + 11 * 60_000L }.ouvrir(emptyList()) {})
    }

    @Test
    fun `la ligne lache au milieu, ce qui est ecrit reste`() = runBlocking {
        serveur.enqueue(MockResponse().withWebSocketUpgrade(Faux { ws, m -> if ("audio\"" in m) ws.send(provisoire("appelle le")) }))
        val ligne = oreille().ouvrir(emptyList()) { textes += it }!!
        ligne.envoyer(bloc, true)
        attendre { textes.isNotEmpty() }
        runCatching { serveur.shutdown() }
        attendre { ligne.perdue }
        ligne.conclure()
        assertFalse("il peut manquer la fin", ligne.terminer(1_000))
        assertEquals("appelle le", ligne.texte)
        assertTrue("une coupure de réseau n'est pas la faute du modèle", OreilleGoogle.disponible())
    }

    @Test
    fun `Google accepte la connexion et ne dit rien, on ne l attend pas pour toujours`() = runBlocking {
        serveur.enqueue(MockResponse().withWebSocketUpgrade(Faux(muet = true)))
        val ligne = oreille().ouvrir(emptyList()) { textes += it }!!
        ligne.envoyer(bloc, true)
        ligne.conclure()
        val debut = System.currentTimeMillis()
        assertFalse(ligne.terminer(300))
        assertTrue(System.currentTimeMillis() - debut < 2_000)
        assertFalse(ligne.prete)
    }

    @Test
    fun `sans cle, pas d oreille en ligne`() = assertNull(OreilleGoogle("", client, adresse = serveur.url("/").toString()).ouvrir(emptyList()) {})
}
