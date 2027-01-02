package com.nico.assistant.core.ecoute

import com.nico.assistant.apps.AppEntry
import com.nico.assistant.core.moteur.ContactTel
import com.nico.assistant.core.moteur.Instant
import com.nico.assistant.core.moteur.MoteurInterne
import com.nico.assistant.core.moteur.Phrase
import com.nico.assistant.core.moteur.Repertoire
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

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
            val attendus = NomsAttendus.de(Carnet.pourTelephone(listOf("Talos"), noms, applis), p.morceaux)
            val phrases = File(dossier, "phrases.tsv").readLines().filter { it.isNotBlank() }.map { it.split('\t') }
            for ((titre, souffle) in listOf("sans rien souffler" to null, "avec ses noms" to attendus)) {
                var justes = 0
                var bons = 0
                val t = System.nanoTime()
                val rates = mutableListOf<String>()
                for ((fichier, attendu, nom) in phrases) {
                    val lu = p.ecrire(lireWav(File(dossier, fichier).readBytes()), souffle).firstOrNull().orEmpty()
                    if (Phrase.normer(lu) == Phrase.normer(attendu)) justes++
                    if (nom.isEmpty() || Phrase.normer(nom) in Phrase.normer(lu)) bons++ else rates += "$nom → $lu"
                }
                println("$titre : $justes phrases parfaites, $bons noms justes sur ${phrases.size}, ${(System.nanoTime() - t) / 1_000_000 / phrases.size} ms par phrase")
                if (souffle != null) rates.take(12).forEach { println("   $it") }
            }
        }
    }

    private val proches = listOf("Papa", "Maman", "Lucas Martin", "Ophélie", "Maëlys Roux")
    private val applis = listOf("YouTube", "Instagram", "Spotify", "Snapchat", "WhatsApp")

    private val moteur = MoteurInterne(object : Repertoire {
        override fun contacts() = proches.mapIndexed { i, n -> ContactTel(n, "061111111$i") }
        override fun applis() = (applis + "Réglages").map { AppEntry(it, "app.${it.lowercase()}") }
        override fun musique() = "app.spotify"
    })

    /** Ce que Talos ferait de cette phrase, sans l'IA. `null` : rien, elle est pour l'IA. */
    private fun sens(phrase: String, autres: List<String> = emptyList()): String? = moteur.comprendre(phrase, autres, Instant(1_798_900_000_000, 80))?.let { c ->
        (c.commandes.map { k -> if (k.actions.isEmpty()) k.libelle else k.actions.joinToString { "${it.type} ${it.params.mapValues { (_, v) -> Phrase.normer(v) }}" } } + listOfNotNull(c.question?.question)).joinToString(" ; ")
    }

    /**
     * De la voix à l'ordre : ce que Talos ferait de la phrase entendue, comparé à ce qu'il ferait de la phrase
     * écrite. `ordres.tsv` : des ordres dits par des voix de synthèse ; `pieges.tsv` : des phrases qui n'en sont pas,
     * mais qui commencent presque pareil ; `reels.tsv` : de vraies personnes.
     */
    @Test
    fun `un ordre entendu est un ordre compris`() {
        val dossier = System.getProperty("oreille")?.let(::File)
        assumeTrue("pas de modèle ici", dossier != null)
        for (liste in listOf("ordres", "pieges", "reels").filter { File(dossier, "$it.tsv").exists() }) {
            val rates = mutableListOf<String>()
            var ordres = 0
            var compris = 0
            var abus = 0
            val phrases = ecouter(dossier!!, liste)
            for ((ecrit, lus) in phrases) {
                val voulu = sens(ecrit)
                val obtenu = sens(lus.firstOrNull().orEmpty(), lus.drop(1))
                if (voulu != null) ordres++
                if (voulu != null && voulu == obtenu) compris++
                if (voulu == null && obtenu != null) abus++
                if (voulu != obtenu) rates += "$ecrit → ${lus.joinToString(" | ")} : $obtenu au lieu de $voulu"
            }
            println("$liste : $compris ordres compris sur $ordres ; $abus phrases prises à tort pour un ordre sur ${phrases.size - ordres}")
            File(dossier, "$liste-rates.txt").writeText(rates.joinToString("\n"))
        }
    }

    /** Ce que l'oreille écrit de chaque phrase. Gardé à côté, dans `…-lus.tsv` : à effacer pour réécouter. */
    private fun ecouter(dossier: File, liste: String): List<Pair<String, List<String>>> {
        val deja = File(dossier, "$liste-lus.tsv")
        if (!deja.exists()) Parakeet(File(dossier, "modele"), coeurs = 2).use { p ->
            val attendus = NomsAttendus.de(Carnet.pourTelephone(listOf("Talos"), proches, applis), p.morceaux)
            val phrases = File(dossier, "$liste.tsv").readLines().filter { it.isNotBlank() }.map { it.split('\t') }
            deja.writeText(phrases.joinToString("\n") { (fichier, ecrit) -> (listOf(ecrit) + p.ecrire(lireWav(File(dossier, fichier).readBytes()), attendus)).joinToString("\t") })
        }
        return deja.readLines().map { l -> l.split('\t').let { it.first() to it.drop(1) } }
    }
}
