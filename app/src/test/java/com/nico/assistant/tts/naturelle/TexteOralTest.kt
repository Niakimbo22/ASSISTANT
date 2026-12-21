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
        "Ça coûte 12,50 €." to "Ça coûte douze virgule cinquante euros.",
        "Un minuteur de 10 minutes." to "Un minuteur de dix minutes.",
        "Dans 21 minutes" to "Dans vingt et une minutes",
        "1 heure 30" to "une heure trente",
        "Il y a 1 254 habitants." to "Il y a mille deux cent cinquante-quatre habitants.",
        "En 2026" to "En deux mille vingt-six",
        "Au 1er étage, le 2e jour." to "Au premié étage, le deuxième jour.",
        "Le 06 12 34 56 78" to "Le zéro six douze trente-quatre cinquante-six soixante-dix-huit",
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
