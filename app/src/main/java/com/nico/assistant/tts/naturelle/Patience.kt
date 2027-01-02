package com.nico.assistant.tts.naturelle

import kotlinx.coroutines.delay

/** Ce qui peut se faire entendre pendant qu'on attend : voir [ClipsAttente]. */
interface Meuble {
    /** @return faux si cette phrase n'est pas prête */
    fun patienter(texte: String): Boolean
    fun sonner()
}

/**
 * Quoi faire entendre, et quand, si la réponse tarde (choix de Nico, 02/01/2027) : un son et une phrase,
 * en alternance. D'une attente à l'autre, ce n'est pas le même qui commence.
 */
class Patience(private val meuble: Meuble) {

    private var tour = 0

    /** Combien de fois chaque sorte de phrase a servi : il ne dit pas deux fois la même de suite. */
    private val dites = HashMap<List<String>, Int>()

    /**
     * Ne rend jamais la main : à annuler dès que la réponse arrive.
     * @param silence faux s'il ne faut rien faire entendre maintenant (Talos attend un oui, ou parle déjà)
     * @param cherche il est en train de chercher sur Internet
     */
    suspend fun meubler(silence: () -> Boolean, cherche: () -> Boolean) {
        val premier = tour++
        var n = 0
        delay(PREMIER_MS)
        while (true) {
            if (silence()) {
                if ((premier + n) % 2 == 0 || !meuble.patienter(phrase(if (n > 1) ENCORE else if (cherche()) CHERCHE else REFLECHIT))) meuble.sonner()
                n++
            }
            delay(SUIVANT_MS)
        }
    }

    private fun phrase(parmi: List<String>): String = parmi[(dites.merge(parmi, 1, Int::plus)!! - 1) % parmi.size]

    companion object {
        /** Avant, la réponse est d'ordinaire déjà là. */
        const val PREMIER_MS = 3_500L
        const val SUIVANT_MS = 5_000L

        private val REFLECHIT = listOf("Je réfléchis.", "Je regarde ça.")
        private val CHERCHE = listOf("Je cherche sur Internet.", "Je vérifie en ligne.")
        private val ENCORE = listOf("J'y suis presque.", "Encore un petit instant.")
        val TOUTES = REFLECHIT + CHERCHE + ENCORE
    }
}
