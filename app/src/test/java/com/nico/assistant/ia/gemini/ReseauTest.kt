package com.nico.assistant.ia.gemini

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** Le vrai client, face à un faux serveur. */
class ReseauTest {

    private val serveur = MockWebServer()
    private val reseau = TransportHttp.DEFAUT
    private fun adresse() = serveur.url("/").toString()

    @Before
    fun preparer() = Reseau.couper()

    @After
    fun ranger() {
        Reseau.couper()
        runCatching { serveur.shutdown() }
    }

    @Test
    fun `la reponse arrive ligne par ligne`() = runBlocking {
        serveur.enqueue(MockResponse().setBody("data: un\n\ndata: deux\n\ndata: trois\n\n").setChunkedBody("data: un\n\ndata: deux\n\ndata: trois\n\n", 7))
        val lignes = mutableListOf<String>()
        val r = reseau.postFlux(adresse(), mapOf("x-goog-api-key" to "cle"), "{}", lignes::add)
        assertEquals(200, r.code)
        assertEquals(listOf("data: un", "data: deux", "data: trois"), lignes.filter { it.isNotEmpty() })
        val demande = serveur.takeRequest()
        assertEquals("cle", demande.getHeader("x-goog-api-key"))
        assertEquals("application/json; charset=utf-8", demande.getHeader("Content-Type"))
    }

    /** La voix commence à la première phrase, pas à la dernière. */
    @Test
    fun `la premiere ligne n attend pas la derniere`() = runBlocking {
        serveur.enqueue(MockResponse().setChunkedBody("data: un\n" + "data: deux\n".repeat(20), 11).throttleBody(11, 150, TimeUnit.MILLISECONDS))
        val arrivees = CopyOnWriteArrayList<Long>()
        val debut = System.nanoTime()
        reseau.postFlux(adresse(), emptyMap(), "{}") { arrivees += (System.nanoTime() - debut) / 1_000_000 }
        assertTrue("$arrivees", arrivees.last() - arrivees.first() > 500)
    }

    @Test
    fun `une erreur rend son explication, sans une ligne`() = runBlocking {
        serveur.enqueue(MockResponse().setResponseCode(429).setBody("{\"error\":{\"status\":\"RESOURCE_EXHAUSTED\"}}"))
        val lignes = mutableListOf<String>()
        val r = reseau.postFlux(adresse(), emptyMap(), "{}", lignes::add)
        assertEquals(429, r.code)
        assertTrue("RESOURCE_EXHAUSTED" in r.corps)
        assertEquals(emptyList<String>(), lignes)
    }

    /** Il coupe Talos : la demande s'arrête aussi chez Google, sans attendre la fin. */
    @Test
    fun `couper la parole ferme la demande`() = runBlocking {
        serveur.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val demande = launch(Dispatchers.Default) { reseau.postFlux(adresse(), emptyMap(), "{}") {} }
        serveur.takeRequest(5, TimeUnit.SECONDS)
        withTimeout(2_000) { demande.cancelAndJoin() }
        assertTrue(demande.isCancelled)
    }

    @Test
    fun `une connexion refusee est une erreur d Internet`() = runBlocking {
        val adresse = adresse()
        serveur.shutdown()
        val erreur = runCatching { reseau.postFlux(adresse, emptyMap(), "{}") {} }.exceptionOrNull()
        assertTrue("$erreur", erreur is IOException)
    }

    /** Une demande après l'autre garde la même ligne ; le renfort, lui, en ouvre toujours une autre. */
    @Test
    fun `le renfort ne passe jamais par la ligne principale`() = runBlocking {
        repeat(3) { serveur.enqueue(MockResponse().setBody("ok")) }
        reseau.postFlux(adresse(), emptyMap(), "{}") {}
        reseau.postFlux(adresse(), emptyMap(), "{}") {}
        reseau.renfort.postFlux(adresse(), emptyMap(), "{}") {}
        // Le rang d'une demande dans sa connexion : 0 pour une connexion neuve.
        assertEquals(listOf(0, 1, 0), List(3) { serveur.takeRequest().sequenceNumber })
        assertNotSame(reseau, reseau.renfort)
    }

    @Test
    fun `du Wi-Fi a la 5G, la ligne est rouverte`() = runBlocking {
        repeat(2) { serveur.enqueue(MockResponse().setBody("ok")) }
        reseau.postFlux(adresse(), emptyMap(), "{}") {}
        // La connexion est rendue juste après la dernière ligne.
        delay(100)
        reseau.renouveler()
        reseau.postFlux(adresse(), emptyMap(), "{}") {}
        assertEquals(listOf(0, 0), List(2) { serveur.takeRequest().sequenceNumber })
    }

    @Test
    fun `les connexions chaudes ne se rechauffent pas`() {
        assertTrue(Reseau.aChauffer())
        assertFalse(Reseau.aChauffer())
        Reseau.couper()
        assertTrue(Reseau.aChauffer())
    }

    /** Une réponse en cours va jusqu'au bout quand le réseau change. */
    @Test
    fun `renouveler ne coupe pas une reponse en cours`() = runBlocking {
        serveur.enqueue(MockResponse().setChunkedBody("data: un\n" + "data: deux\n".repeat(10), 11).throttleBody(11, 50, TimeUnit.MILLISECONDS))
        val lignes = CopyOnWriteArrayList<String>()
        val r = async(Dispatchers.Default) { reseau.postFlux(adresse(), emptyMap(), "{}", lignes::add) }
        while (lignes.isEmpty()) delay(5)
        reseau.renouveler()
        assertEquals(200, r.await().code)
        assertEquals(11, lignes.size)
    }
}
