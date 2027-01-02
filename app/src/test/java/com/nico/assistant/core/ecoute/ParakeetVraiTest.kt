package com.nico.assistant.core.ecoute

import com.nico.assistant.core.moteur.Phrase
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Le vrai modèle, sur ordinateur : `./gradlew testDebugUnitTest --tests '*ParakeetVrai*' -Poreille=/dossier`.
 * Voir outils/oreille/LISEZMOI.md. Sans le dossier, rien ne se passe.
 */
class ParakeetVraiTest {

    @Test
    fun `mesurer l oreille du telephone`() {
        val dossier = System.getProperty("oreille")?.let(::File)
        assumeTrue("pas de modèle ici", dossier != null)
        val debut = System.nanoTime()
        Parakeet(File(dossier!!, "modele"), coeurs = 2).use { p ->
            println("chargée en ${(System.nanoTime() - debut) / 1_000_000} ms")
            val noms = File(dossier, "noms.txt").readLines().filter { it.isNotBlank() }
            val attendus = NomsAttendus((noms.map { it to Ecoutes.POIDS_NOM } + Ecoutes.ORDRES.map { it to Ecoutes.POIDS_ORDRE }).flatMap { (m, w) -> setOf(m, m.lowercase()).map { p.morceaux.decouper(it) to w } })
            val phrases = File(dossier, "phrases.tsv").readLines().filter { it.isNotBlank() }.map { it.split('\t') }
            for ((titre, souffle) in listOf("sans rien souffler" to null, "avec ses noms" to attendus)) {
                var justes = 0
                var bons = 0
                val t = System.nanoTime()
                val rates = mutableListOf<String>()
                for ((fichier, attendu, nom) in phrases) {
                    val lu = p.ecrire(wav(File(dossier, fichier)), souffle).firstOrNull().orEmpty()
                    if (Phrase.normer(lu) == Phrase.normer(attendu)) justes++
                    if (nom.isEmpty() || Phrase.normer(nom) in Phrase.normer(lu)) bons++ else rates += "$nom → $lu"
                }
                println("$titre : $justes phrases parfaites, $bons noms justes sur ${phrases.size}, ${(System.nanoTime() - t) / 1_000_000 / phrases.size} ms par phrase")
                if (souffle != null) rates.take(12).forEach { println("   $it") }
            }
        }
    }

    private fun wav(f: File): ShortArray {
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        var i = 12
        while (true) {
            val nom = String(b.array(), i, 4)
            val taille = b.getInt(i + 4)
            if (nom == "data") return ShortArray(minOf(taille, b.capacity() - i - 8) / 2) { k -> b.getShort(i + 8 + 2 * k) }
            i += 8 + taille
        }
    }
}
