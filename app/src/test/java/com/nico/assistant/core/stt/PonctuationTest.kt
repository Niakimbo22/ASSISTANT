package com.nico.assistant.core.stt

import org.junit.Assert.assertEquals
import org.junit.Test

class PonctuationTest {

    private fun verifier(vararg cas: Pair<String, String>) = cas.forEach { (dit, ecrit) -> assertEquals(ecrit, Ponctuation.mettre(dit)) }

    @Test
    fun `un message dicte sans ponctuation`() = verifier(
        "j'arrive" to "J'arrive",
        "coucou maman j'arrive dans dix minutes est-ce que tu peux sortir le plat" to "Coucou maman, j'arrive dans dix minutes. Est-ce que tu peux sortir le plat ?",
        "tu viens ce soir" to "Tu viens ce soir ?",
        "salut tu fais quoi" to "Salut, tu fais quoi ?",
        "je suis en retard mais j'arrive" to "Je suis en retard, mais j'arrive",
        "on se retrouve où" to "On se retrouve où ?",
        "peux-tu me rappeler" to "Peux-tu me rappeler ?"
    )

    @Test
    fun `dans le doute, on ne touche a rien`() = verifier(
        "quand j'arrive je t'appelle" to "Quand j'arrive je t'appelle",
        "tu me manques" to "Tu me manques",
        "je sais pas quand est-ce que je rentre" to "Je sais pas quand est-ce que je rentre",
        "rappelle-moi" to "Rappelle-moi",
        "ok" to "Ok",
        "" to ""
    )

    @Test
    fun `la ponctuation du moteur vocal est gardee`() = verifier(
        "Coucou, j'arrive. Tu as mangé ?" to "Coucou, j'arrive. Tu as mangé ?",
        "coucou ! tu viens ?" to "Coucou ! Tu viens ?",
        "rendez-vous à 7.30" to "Rendez-vous à 7.30"
    )
}
