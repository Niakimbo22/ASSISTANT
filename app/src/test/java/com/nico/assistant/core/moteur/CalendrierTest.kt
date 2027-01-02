package com.nico.assistant.core.moteur

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class CalendrierTest {

    /** Un samedi. */
    private val jour = LocalDate.of(2027, 1, 2)

    private fun demander(phrase: String, le: LocalDate = jour) = Calendrier.repondre(Phrase.normer(phrase), le)

    private fun verifier(vararg cas: Pair<String, String?>) {
        val rates = cas.mapNotNull { (phrase, attendu) -> demander(phrase).takeIf { it != attendu }?.let { "« $phrase »\n   attendu : $attendu\n   obtenu  : $it" } ?: if (attendu != null && demander(phrase) == null) "« $phrase » : rien, au lieu de $attendu" else null }
        assertEquals("", rates.joinToString("\n"))
    }

    @Test
    fun `le jour d une date`() = verifier(
        "quel jour tombe le 14 juillet ?" to "Le 14 juillet tombe un mercredi.",
        "Le 14 juillet, c'est quel jour" to "Le 14 juillet tombe un mercredi.",
        "quel jour de la semaine est le vingt-sept juin de cette année" to "Le 27 juin tombe un dimanche.",
        "c'est quel jour le 1er mai" to "Le 1er mai tombe un samedi.",
        "le premier mars ça tombe quel jour" to "Le 1er mars tombe un lundi.",
        "on est quel jour le 25" to "Le 25 janvier tombe un lundi.",
        "le 14 juillet 2030 c'est quel jour" to "Le 14 juillet 2030 tombe un dimanche.",
        "quel jour était le 8 mai 1945" to "Le 8 mai 1945 tombait un mardi.",
        "quel jour tombait le 31 décembre" to "Le 31 décembre 2026 tombait un jeudi.",
        "quel jour tombe le 1er janvier" to "Le 1er janvier 2028 tombe un samedi.",
        "quel jour sera le 2 janvier" to "Le 2 janvier, c'est aujourd'hui."
    )

    @Test
    fun `une fete, meme celles qui bougent`() = verifier(
        "c'est quand Noël ?" to "Noël, c'est samedi 25 décembre, dans 357 jours.",
        "quand est Pâques cette année" to "Pâques, c'est dimanche 28 mars, dans 85 jours.",
        "Pâques c'est quand en 2030" to "Pâques, c'est dimanche 21 avril 2030, dans 1205 jours.",
        "le lundi de Pâques c'est quand" to "Le lundi de Pâques, c'est lundi 29 mars, dans 86 jours.",
        "c'est quand la fête des mères" to "La fête des Mères, c'est dimanche 30 mai, dans 148 jours.",
        "la fête des pères c'est quel jour" to "La fête des Pères, c'est dimanche 20 juin, dans 169 jours.",
        "quand tombe l'Ascension" to "L'Ascension, c'est jeudi 6 mai, dans 124 jours.",
        "quel jour tombe la Saint-Valentin" to "La Saint-Valentin, c'est dimanche 14 février, dans 43 jours.",
        "c'est quand le changement d'heure" to "Le passage à l'heure d'été, c'est dimanche 28 mars, dans 85 jours.",
        "quand est-ce qu'on change d'heure" to "Le passage à l'heure d'été, c'est dimanche 28 mars, dans 85 jours.",
        "c'est quand l'heure d'hiver" to "Le passage à l'heure d'hiver, c'est dimanche 31 octobre, dans 302 jours."
    )

    /** Quand la Pentecôte tombe le dernier dimanche de mai, la fête des mères passe en juin. */
    @Test
    fun `la fete des meres laisse la place a la Pentecote`() {
        assertEquals("La fête des Mères, c'est dimanche 7 juin, dans 157 jours.", demander("c'est quand la fête des mères", LocalDate.of(2020, 1, 2)))
        assertEquals("La fête des Mères, c'est dimanche 29 mai, dans 147 jours.", demander("c'est quand la fête des mères", LocalDate.of(2022, 1, 2)))
    }

    @Test
    fun `combien de temps avant`() = verifier(
        "combien de jours avant Noël" to "Noël, c'est dans 357 jours.",
        "dans combien de temps c'est Noël" to "Noël, c'est dans 11 mois et 23 jours.",
        "il reste combien de semaines avant Noël" to "Noël, c'est dans 51 semaines.",
        "combien de semaines reste-t-il pour Noël" to "Noël, c'est dans 51 semaines.",
        "combien reste-t-il de jours jusqu'au 14 juillet" to "Le 14 juillet, c'est dans 193 jours.",
        "combien de dodos avant la Saint-Valentin" to "La Saint-Valentin, c'est dans 43 dodos.",
        "dans combien de temps on est le 25 janvier" to "Le 25 janvier, c'est dans 23 jours.",
        "il y a combien de jours avant le 3 janvier" to "Le 3 janvier, c'est demain.",
        "il reste combien de mois avant la Toussaint" to "La Toussaint, c'est dans 9 mois et 30 jours."
    )

    @Test
    fun `le jour dans tant de temps`() = verifier(
        "on sera quel jour dans 10 jours" to "On sera mardi 12 janvier.",
        "dans trois semaines on sera le combien" to "On sera samedi 23 janvier.",
        "quel jour on sera dans un mois" to "On sera mardi 2 février.",
        "on était quel jour il y a 10 jours" to "On était mercredi 23 décembre 2026.",
        "samedi prochain c'est le combien" to "Samedi prochain, c'est le 9 janvier.",
        "quelle est la date de lundi" to null,
        "lundi c'est le combien" to "Lundi, c'est le 4 janvier.",
        "on est quelle semaine" to "On est en semaine 53."
    )

    /** Un mot inconnu de trop, et c'est à l'IA de voir. */
    @Test
    fun `le reste n est pas pour lui`() = listOf(
        "quel temps fera-t-il à Noël", "quel temps dans 3 jours", "quand est-ce que je travaille le 14 juillet", "on fait quoi à Noël", "qu'est-ce qui s'est passé le 14 juillet 1789", "Noël",
        "mets un réveil le 14 juillet", "rappelle-moi dans 10 jours", "raconte-moi Noël", "combien de jours fériés en mai", "c'est quoi Pâques", "combien de jours entre Noël et Pâques",
        "quand est-ce que papa rentre lundi", "dans combien de temps sonne mon réveil", "il reste combien de temps au minuteur", "quel jour est né Mozart", "combien de temps dure le ramadan",
        "c'est quand les vacances", "quel jour on part", "on est quel jour", "demain c'est quel jour", "quand est mort Napoléon", "le 30 février c'est quel jour", "idée de cadeau de Noël pour maman"
    ).forEach { assertNull(it, demander(it)) }

    /** Comparé aux dates publiées, sur tout le siècle. */
    @Test
    fun `Paques, sur des annees connues`() {
        for ((annee, date) in mapOf(2000 to "23 avril", 2008 to "23 mars", 2011 to "24 avril", 2016 to "27 mars", 2019 to "21 avril", 2024 to "31 mars", 2025 to "20 avril", 2026 to "5 avril", 2038 to "25 avril")) {
            assertEquals("Pâques, c'est dimanche $date", demander("c'est quand Pâques", LocalDate.of(annee, 1, 1))!!.substringBeforeLast(", dans"))
        }
    }
}
