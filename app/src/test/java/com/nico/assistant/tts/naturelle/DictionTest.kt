package com.nico.assistant.tts.naturelle

import org.junit.Assert.assertEquals
import org.junit.Test

class DictionTest {

    /** Du texte de l'IA à ce que la voix reçoit. */
    private fun verifier(vararg cas: Pair<String, String>) =
        cas.forEach { (texte, attendu) -> assertEquals(texte, attendu, Diction.dire(texte)) }

    @Test
    fun `les nombres s ecrivent comme ils sonnent`() = verifier(
        "Il a 78 ans." to "Il a soissante-dize-huite ans.",
        "De 10 à 20\u202f% de chance" to "De disse à vin pour cent de chance",
        "26 jours, 21 fois, 20 ans" to "vinte-sis jours, vinte et une fois, vinte ans",
        "10 heures, 6 amis, 6 minutes, 18." to "dise heures, sise amis, sis minutes, dize-huite.",
        "90 kg et 80 ans" to "quatre-vin-dis kilos et quatre-vinze ans",
        "Le sixième et la soixantaine" to "Le sizième et la soissantaine",
        "Dix minutes" to "Dis minutes",
        "Un dixit, la vingtaine, Sixte" to "Un dixit, la vingtaine, Sixte"
    )

    @Test
    fun `le -ent des verbes au pluriel est muet`() = verifier(
        "Les gens parlent, écoutent et oublient souvent." to "Les gens parle, écoute et oublie souvent.",
        "Ils jouent dehors. Elles s'aiment." to "Ils joue dehors. Elles s'aime.",
        "Les voitures se garent" to "Les voitures se gare",
        "Les clients de l'agent, un moment" to "Les clients de l'agent, un moment",
        "Le vent est violent. Son accent aussi." to "Le vent est violent. Son accent aussi.",
        "Les enfants dorment dans l'appartement" to "Les enfants dorme dans l'appartement",
        "Ils étaient contents du changement" to "Ils étaient contents du changement"
    )

    @Test
    fun `mon fils, pas les fils electriques`() = verifier(
        "Mon fils et ses fils" to "Mon fisse et ses fisse",
        "Les fils électriques" to "Les fils électriques"
    )

    @Test
    fun `les mots etrangers se disent comme ici`() = verifier(
        "Ouvre YouTube et Deezer." to "Ouvre Youtoube et Dizeur.",
        "Deezer marche en Bluetooth" to "Dizeur marche en Blou-tousse",
        "Un burger, la Premier League et ChatGPT" to "Un beurgueur, la Prémieur Ligue et Tchatte GPT",
        "Le premier pixel d'une googlisation" to "Le premié pixel d'une googlisation"
    )

    @Test
    fun `les mots francais ecorches`() = verifier(
        "La fille a 10 secondes au réveil." to "La fiye a dis segondes au réveille.",
        "Au travail, monsieur !" to "Au travaille, meussieu !"
    )
}
