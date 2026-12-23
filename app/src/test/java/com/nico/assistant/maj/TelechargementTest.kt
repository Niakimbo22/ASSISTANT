package com.nico.assistant.maj

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import kotlin.concurrent.thread

@OptIn(ExperimentalCoroutinesApi::class)
class TelechargementTest {

    @get:Rule
    val dossier = TemporaryFolder()

    private val apk = ByteArray(200_000) { (it % 251).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    private val serveur = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
    private val url get() = "http://127.0.0.1:${serveur.localPort}/talos.apk"
    private val demandes = mutableListOf<String?>()

    @Before
    fun avant() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun apres() {
        serveur.close()
        Dispatchers.resetMain()
    }

    /** Répond une fois par entrée : le code, l'annonce de taille, et ce qui part vraiment. */
    private fun repondre(vararg reponses: (String?) -> Triple<String, Int, ByteArray>) = thread {
        for (reponse in reponses) {
            serveur.accept().use { client ->
                val entree = client.getInputStream().bufferedReader()
                var plage: String? = null
                while (true) {
                    val ligne = entree.readLine() ?: break
                    if (ligne.isEmpty()) break
                    if (ligne.startsWith("Range:", ignoreCase = true)) plage = ligne.substringAfter(':').trim()
                }
                demandes += plage
                val (statut, annonce, corps) = reponse(plage)
                client.getOutputStream().apply {
                    write("HTTP/1.1 $statut\r\nContent-Length: $annonce\r\nConnection: close\r\n\r\n".toByteArray())
                    write(corps)
                    flush()
                }
            }
        }
    }

    private fun telecharger(cible: File, visee: String? = sha) = runBlocking { telechargerApk(url, cible, visee) {} }

    private fun motif(bloc: () -> Unit): MotifEchec? = try {
        bloc()
        null
    } catch (erreur: EchecMiseAJour) {
        erreur.motif
    }

    private val entier = { _: String? -> Triple("200 OK", apk.size, apk) }
    private val coupe = { _: String? -> Triple("200 OK", apk.size, apk.copyOf(50_000)) }

    @Test
    fun `une coupure garde le debut, puis la suite seule est demandee`() {
        val cible = File(dossier.root, "a.apk")
        repondre(coupe, { plage ->
            val depuis = plage!!.removePrefix("bytes=").removeSuffix("-").toInt()
            val suite = apk.copyOfRange(depuis, apk.size)
            Triple("206 Partial Content\r\nContent-Range: bytes $depuis-${apk.size - 1}/${apk.size}", suite.size, suite)
        })
        assertEquals(MotifEchec.COUPURE, motif { telecharger(cible) })
        assertEquals(sha, telecharger(cible))
        assertArrayEquals(apk, cible.readBytes())
        assertEquals(listOf(null, "bytes=50000-"), demandes)
    }

    @Test
    fun `un serveur sans reprise renvoie tout, sans doubler le debut`() {
        val cible = File(dossier.root, "a.apk")
        repondre(coupe, entier)
        motif { telecharger(cible) }
        assertEquals(sha, telecharger(cible))
        assertArrayEquals(apk, cible.readBytes())
    }

    @Test
    fun `une autre empreinte visee repart de zero`() {
        val cible = File(dossier.root, "a.apk")
        repondre(coupe, entier)
        motif { telecharger(cible, "ancienne") }
        telecharger(cible)
        assertEquals(listOf(null, null), demandes)
    }

    @Test
    fun `fichier absent et reseau absent ne se disent pas pareil`() {
        val cible = File(dossier.root, "a.apk")
        repondre({ Triple("404 Not Found", 0, ByteArray(0)) }, { Triple("404 Not Found", 0, ByteArray(0)) })
        assertEquals(MotifEchec.EN_PUBLICATION, motif { telecharger(cible) })
        assertEquals(MotifEchec.EN_PUBLICATION, motif { lireVersionDistante(url) })
        serveur.close()
        assertEquals(MotifEchec.PAS_DE_RESEAU, motif { telecharger(cible) })
        assertEquals(MotifEchec.PAS_DE_RESEAU, motif { lireVersionDistante(url) })
        assertFalse(cible.exists())
    }
}
