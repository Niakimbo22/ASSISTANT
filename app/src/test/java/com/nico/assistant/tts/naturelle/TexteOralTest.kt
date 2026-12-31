package com.nico.assistant.tts.naturelle

import org.junit.Assert.assertEquals
import org.junit.Test

class TexteOralTest {

    private fun verifier(vararg cas: Pair<String, String>) = cas.forEach { (texte, attendu) -> assertEquals(texte, attendu, TexteOral.dire(texte)) }

    @Test
    fun `les verbes en -er se disent é`() = verifier(
        "Arrête de taper." to "Arrête de tapé.",
        "Je vais te guider jusqu'à la gare." to "Je vais te guidé jusqu'à la gare.",
        "Tu veux manger ?" to "Tu veux mangé ?",
        "Le premier janvier" to "Le premié janvié",
        "Il fait froid cet hiver, hier aussi, en mer." to "Il fait froid cet hiver, hier aussi, en mer.",
        "C'est super." to "C'est super.",
        "Lance le timer et le trailer." to "Lance le timer et le trailer.",
        "Un étranger" to "Un étrangé",
        "l'hiver" to "l'hiver"
    )

    @Test
    fun `signes et temperatures`() = verifier(
        "Il fait -5 °C" to "Il fait moins cinq degrés",
        "Il fait −5 °C" to "Il fait moins cinq degrés",
        "-10 %" to "moins dix pour cent",
        "1 °C, +3 °C et -1°" to "un degré, plus trois degrés et moins un degré",
        "De -2 à 4 °F" to "De moins deux à quatre degrés Fahrenheit",
        "10-12 ans" to "dix à douze ans",
        "Jean-Pierre" to "Jean-Pierre",
        "2024-2025" to "deux mille vingt-quatre à deux mille vingt-cinq",
        "Il a gagné 3-1, puis 2-0" to "Il a gagné trois-un, puis deux-zéro",
        "Entre 5-10 % et 20" to "Entre cinq et dix pour cent et vingt"
    )

    @Test
    fun `numeros de telephone par paires`() {
        val mobile = "zéro six, douze, trente-quatre, cinquante-six, soixante-dix-huit"
        listOf("0612345678", "06 12 34 56 78", "06.12.34.56.78", "06-12-34-56-78", "+33 6 12 34 56 78", "+33612345678")
            .forEach { assertEquals(it, mobile, TexteOral.dire(it)) }
        verifier(
            "04 76 00 00 01." to "zéro quatre, soixante-seize, zéro zéro, zéro zéro, zéro un.",
            "Appelle le 15, le 112 ou le 3639." to "Appelle le quinze, le cent douze ou le trente-six trente-neuf.",
            "3639" to "trente-six trente-neuf",
            "En 3600 secondes" to "En trois mille six cents secondes",
            "Le 3615" to "Le trente-six quinze"
        )
    }

    @Test
    fun `civilites`() = verifier(
        "M. Dupont et MM. Martin" to "Monsieur Dupont et Messieurs Martin",
        "Mme Roux, Mme. Blanc et Mlle Petit" to "Madame Roux, Madame Blanc et Mademoiselle Petit",
        "Le Dr Morel" to "Le Docteur Morel",
        "J'appelle Hugo H ?" to "J'appelle Hugo ache ?",
        "La lettre M. Je confirme." to "La lettre èm Je confirme."
    )

    @Test
    fun `unites en toutes lettres`() = verifier(
        "5 L et 5 l" to "cinq litres et cinq litres",
        "200 g, 250 ml, 25 cl" to "deux cents grammes, deux cent cinquante millilitres, vingt-cinq centilitres",
        "30 s puis 2 h" to "trente secondes puis deux heures",
        "2 To, 25 m², 3 m³" to "deux téras, vingt-cinq mètres carrés, trois mètres cubes",
        "100 W, 50 Hz, 5 kWh" to "cent watts, cinquante hertz, cinq kilowattheures",
        "1 km, 1 kg, 1 s, 1 h, 1 L" to "un kilomètre, un kilo, une seconde, une heure, un litre",
        "48 h et 1,5 h" to "quarante-huit heures et un virgule cinq heures",
        "1 h 30 min" to "une heure trente",
        "Dans 2 h (environ)" to "Dans deux heures (environ)",
        "Il y en a 2 s'il veut" to "Il y en a deux s'il veut"
    )

    @Test
    fun `monnaie`() = verifier(
        "2,50 €" to "deux euros cinquante",
        "1 €" to "un euro",
        "0,99 €" to "quatre-vingt-dix-neuf centimes",
        "19.99€" to "dix-neuf euros quatre-vingt-dix-neuf",
        "5 $" to "cinq dollars",
        "2€50 et €3" to "deux euros cinquante et trois euros",
        "12,5 euros" to "douze euros cinquante",
        "1 000 000 €" to "un million d'euros",
        "21 €." to "vingt et un euros."
    )

    @Test
    fun `barres obliques`() = verifier(
        "24h/24 et 7j/7" to "vingt-quatre heures sur vingt-quatre et sept jours sur sept",
        "7/7" to "sept jours sur sept",
        "1/2, 1/4, 3/4" to "un demi, un quart, trois quarts",
        "12/20" to "douze sur vingt",
        "1/2 heure" to "une demi-heure"
    )

    @Test
    fun `les noms propres en -er ne changent pas`() {
        val noms = "Quimper, Jennifer, Niger, Alger, Tanger, Kléber, Gérardmer, Prosper, Xavier, Olivier et Angers"
        assertEquals("Voici $noms", TexteOral.dire("Voici $noms"))
        noms.split(", ").forEach { assertEquals("$it.", "$it.", TexteOral.dire("$it.")) }
        verifier(
            "Appelle Roger." to "Appelle Rogé.",
            "Va voir Berger. Manger ensuite ?" to "Va voir Berger. Mangé ensuite ?",
            "D'accord. « Arrêter » ?" to "D'accord. « Arrêté » ?"
        )
    }

    /** Ce qu'écrit vraiment l'IA : des espaces insécables, qui cachaient le signe à la voix. */
    @Test
    fun `les espaces insecables ne cachent plus les signes`() = verifier(
        "De 10 à 20\u202f% de chance" to "De dix à vingt pour cent de chance",
        "20\u00a0%" to "vingt pour cent",
        "Il est 14\u202fh\u202f30" to "Il est quatorze heures trente",
        "Il fait 12\u202f°C" to "Il fait douze degrés",
        "1\u202f500\u202fkm" to "mille cinq cents kilomètres"
    )

    @Test
    fun `dates et signes de comparaison`() = verifier(
        "Le 25/12/2026 et le 01/01/2027" to "Le vingt-cinq décembre deux mille vingt-six et le premié janvié deux mille vingt-sept",
        "Le 2026-12-31" to "Le trente et un décembre deux mille vingt-six",
        "< 5 %, > 10 m, ≥ 18 ans" to "moins de cinq pour cent, plus de dix mètres, au moins dix-huit ans",
        "6 × 7 = 42, 10 ÷ 2, ~20 €" to "six fois sept égale quarante-deux, dix divisé par deux, environ vingt euros",
        "60 fps, 100 Mbit/s, 5000 mAh, x2, 2,5x plus" to "soixante images par seconde, cent mégabits par seconde, cinq mille milliampères heure, fois deux, deux virgule cinq fois plus"
    )

    @Test
    fun `adresses web`() = verifier(
        "Va sur talos.fr." to "Va sur talos point fr.",
        "www.exemple.com" to "www point exemple point com"
    )

    @Test
    fun `aucun texte ne plante`() {
        val enorme = "9".repeat(60)
        listOf(
            "", " ", "€$%°+-/.:", "+33", "M.", "-", enorme, "0$enorme", "1,$enorme", "$enorme €", "${enorme}e", "$enorme km",
            "-$enorme °C", "999999999999999 €", "$enorme/2"
        ).forEach { TexteOral.dire(it) }
    }

    @Test
    fun `M point ne coupe pas la phrase`() {
        assertEquals("Voici M. Dupont.", TexteSupertonic.morceaux("Voici M. Dupont.", max = 10).joinToString("|"))
    }

    @Test
    fun `une phrase trop longue est coupee aux virgules`() {
        val longue = (1..12).joinToString(", ") { "voici le bout numéro $it de la phrase" } + "."
        val bouts = TexteSupertonic.morceaux(longue)
        assert(bouts.size > 1 && bouts.all { it.length <= 200 }) { bouts.toString() }
        assertEquals(longue, bouts.joinToString(" "))
    }

    @Test
    fun `une initiale seule se dit comme une lettre`() = verifier(
        "J'appelle Hugo H ?" to "J'appelle Hugo ache ?",
        "J'envoie à Lucas B. : « J'arrive » ?" to "J'envoie à Lucas bé : « J'arrive » ?",
        "Message pour Léo W." to "Message pour Léo double vé.",
        "Envoie un SMS par GPS, J'arrive. A plus, Y a pas." to "Envoie un SMS par GPS, J'arrive. A plus, Y a pas.",
        "Le Wi-Fi, la 4G et l'USB-C" to "Le Wi-Fi, la 4G et l'USB-C"
    )

    @Test
    fun `heures`() = verifier(
        "Il est 14 h 50." to "Il est quatorze heures cinquante.",
        "Réveil à 7h05." to "Réveil à sept heures cinq.",
        "À 1 h." to "À une heure.",
        "Rendez-vous à 21:30" to "Rendez-vous à vingt et une heures trente",
        "Vers 12h" to "Vers douze heures",
        "à 0 h 15" to "à minuit quinze"
    )

    @Test
    fun `nombres, symboles et unites`() = verifier(
        "Batterie à 56 %." to "Batterie à cinquante-six pour cent.",
        "Il fait 21 °C." to "Il fait vingt et un degrés.",
        "Ça coûte 12,50 €." to "Ça coûte douze euros cinquante.",
        "Un minuteur de 10 minutes." to "Un minuteur de dix minutes.",
        "Dans 21 minutes" to "Dans vingt et une minutes",
        "1 heure 30" to "une heure trente",
        "Il y a 1 254 habitants." to "Il y a mille deux cent cinquante-quatre habitants.",
        "En 2026" to "En deux mille vingt-six",
        "Au 1er étage, le 2e jour." to "Au premié étage, le deuxième jour.",
        "Le 06 12 34 56 78" to "Le zéro six, douze, trente-quatre, cinquante-six, soixante-dix-huit",
        "3,05 km" to "trois virgule zéro cinq kilomètres",
        "200 000 personnes, 80 ans, 71, 99, 180" to "deux cent mille personnes, quatre-vingts ans, soixante et onze, quatre-vingt-dix-neuf, cent quatre-vingts"
    )
}

/** Écrit les phrases réécrites, pour les faire écouter à la vraie voix hors de l'app. */
class TexteOralEcoute {
    @Test
    fun ecrire() {
        val f = System.getenv("ECOUTE_SORTIE") ?: return
        java.io.File(f).writeText(java.io.File(System.getenv("ECOUTE_ENTREE")).readLines().joinToString("\n") { it + "\t" + TexteOral.dire(it) })
    }
}
