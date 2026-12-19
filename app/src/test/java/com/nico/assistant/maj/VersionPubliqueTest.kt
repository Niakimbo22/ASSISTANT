package com.nico.assistant.maj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VersionPubliqueTest {

    private val sha = "9e3914a95cd89e3aa7aebbcbac0bc53fa9369aee019bc827fb166188c2df5dc1"

    /** Tel qu'écrit par build.yml. */
    private val publie = """{"numero-build": 45, "apk": "nicoassistant-debug.apk", "sha256": "$sha", "taille": 26842729}"""

    private fun version(numero: Long = 45) = VersionPublique(numero, "nicoassistant-debug.apk", sha, 26_842_729)

    @Test
    fun `lit le version_json de la CI`() {
        assertEquals(version(), lireVersionPublique(publie))
    }

    @Test
    fun `champ en plus ignore`() {
        val texte = """{"numero-build": 45, "apk": "nicoassistant-debug.apk", "sha256": "$sha", "taille": 1, "note": "x"}"""
        assertEquals(45L, lireVersionPublique(texte)?.numeroBuild)
    }

    @Test
    fun `illisible ou incoherent, jamais une installation`() {
        listOf(
            "",
            "<html>Not Found</html>",
            """{"numero-build": 45}""",
            """{"numero-build": 45, "apk": "autre.apk", "sha256": "$sha", "taille": 1}""",
            """{"numero-build": 45, "apk": "nicoassistant-debug.apk", "sha256": "abc", "taille": 1}""",
            """{"numero-build": 0, "apk": "nicoassistant-debug.apk", "sha256": "$sha", "taille": 1}""",
            """{"numero-build": 45, "apk": "nicoassistant-debug.apk", "sha256": "$sha", "taille": 0}""",
        ).forEach { texte -> assertNull(texte, lireVersionPublique(texte)) }
    }

    @Test
    fun `build plus recent, lien direct de la release`() {
        val maj = (resultatPublic(version(45), numeroInstalle = 44) as ResultatVerification.Disponible).miseAJour
        assertEquals(45L, maj.numeroBuild)
        assertEquals("https://github.com/Niakimbo22/ASSISTANT/releases/download/latest-debug/nicoassistant-debug.apk", maj.urlApk)
        assertEquals(sha, maj.sha256)
    }

    @Test
    fun `meme build ou plus ancien, rien`() {
        assertEquals(ResultatVerification.Rien, resultatPublic(version(45), numeroInstalle = 45))
        assertEquals(ResultatVerification.Rien, resultatPublic(version(44), numeroInstalle = 45))
    }
}
