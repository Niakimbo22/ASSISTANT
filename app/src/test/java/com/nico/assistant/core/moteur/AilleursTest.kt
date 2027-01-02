package com.nico.assistant.core.moteur

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class AilleursTest {

    private val paris = ZoneId.of("Europe/Paris")
    private val hiver = ZonedDateTime.of(2027, 1, 2, 20, 30, 0, 0, paris).toInstant().toEpochMilli()
    private val ete = ZonedDateTime.of(2027, 7, 14, 10, 0, 0, 0, paris).toInstant().toEpochMilli()

    private fun demander(phrase: String, quand: Long = hiver, ici: ZoneId = paris) = Ailleurs.repondre(Phrase.de(phrase), quand, ici)

    @Test
    fun `l heure dans une ville ou un pays`() {
        for ((phrase, attendu) in listOf(
            "quelle heure est-il à Tokyo ?" to "Il est 4 h 30 à Tokyo, et on est déjà dimanche.",
            "il est quelle heure au Japon" to "Il est 4 h 30 au Japon, et on est déjà dimanche.",
            "Quelle heure il est à new york en ce moment" to "Il est 14 h 30 à New York.",
            "à Los Angeles il est quelle heure" to "Il est 11 h 30 à Los Angeles.",
            "donne-moi l'heure de Montréal" to "Il est 14 h 30 à Montréal.",
            "c'est quoi l'heure en Inde" to "Il est 1 h en Inde, et on est déjà dimanche.",
            "quelle heure est-il à la Réunion" to "Il est 23 h 30 à la Réunion.",
            "il est quelle heure à l'île Maurice" to "Il est 23 h 30 à l'île Maurice.",
            "quelle heure est-il à Lyon" to "Il est 20 h 30 à Lyon.",
            "quelle heure est-il aux États-Unis" to "Aux États-Unis, ça dépend : 14 h 30 à New York, 11 h 30 à Los Angeles."
        )) assertEquals(phrase, attendu, demander(phrase))
    }

    /** L'heure d'été ne commence pas partout en même temps, ni partout tout court. */
    @Test
    fun `l heure d ete est comptee`() {
        assertEquals("Il est 17 h à Tokyo.", demander("quelle heure est-il à Tokyo", ete))
        assertEquals("Il est 4 h à New York.", demander("quelle heure est-il à New York", ete))
        // Deux semaines par an, New York n'est qu'à cinq heures.
        val mars = ZonedDateTime.of(2027, 3, 20, 12, 0, 0, 0, paris).toInstant().toEpochMilli()
        assertEquals("Il est 7 h à New York.", demander("quelle heure est-il à New York", mars))
    }

    @Test
    fun `le decalage`() {
        assertEquals("À Tokyo, c'est 8 heures de plus qu'ici.", demander("combien d'heures de décalage avec Tokyo"))
        assertEquals("Au Japon, c'est 8 heures de plus qu'ici.", demander("quel est le décalage horaire avec le Japon"))
        assertEquals("À New York, c'est 6 heures de moins qu'ici.", demander("il y a combien de décalage avec New York"))
        assertEquals("À Tokyo, c'est 8 heures de plus qu'à Paris.", demander("quel est le décalage horaire entre Paris et Tokyo", ici = ZoneId.of("America/New_York")))
        assertEquals("À Marseille, il est la même heure qu'ici.", demander("combien de décalage avec Marseille"))
        assertEquals("En Inde, c'est 4 heures 30 de plus qu'ici.", demander("combien d'heures de décalage avec l'Inde"))
    }

    @Test
    fun `le reste n est pas pour lui`() {
        for (phrase in listOf(
            "à quelle heure est la réunion", "quelle est l'heure de la réunion", "à quelle heure ferme le musée à Paris", "il est quelle heure", "c'est quoi la capitale du Japon", "à quelle heure part le train pour Lyon",
            "il est l'heure d'aller à Paris", "quelle heure est-il chez Maurice à côté", "quel temps fait-il à Tokyo", "quelle heure est-il à Trifouillis"
        )) assertNull(phrase, demander(phrase))
    }

    /** Une faute dans un nom de fuseau ne se verrait que le jour où quelqu'un pose la question. */
    @Test
    fun `chaque lieu a un vrai fuseau, et une reponse`() {
        for (lieu in Ailleurs.lieux) assertEquals(lieu, true, demander(if (lieu == "reunion") "quelle heure est-il à la réunion" else "quelle heure est-il à $lieu")?.contains(" h"))
    }
}
