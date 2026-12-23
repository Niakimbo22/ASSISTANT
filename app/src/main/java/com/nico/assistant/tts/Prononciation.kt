package com.nico.assistant.tts

import com.nico.assistant.core.matching.TextNormalizer

/**
 * Le prénom de l'utilisateur, écrit comme il se dit. À l'écran, rien ne change : seul le texte
 * envoyé à la voix est réécrit. Fonctions pures.
 */
object Prononciation {

    /** « Angelina ❤️ » se lit « Angelina », pas « Angelina cœur rouge ». */
    fun sansEmojis(texte: String): String =
        EMOJIS.replace(texte, "").replace(Regex(" {2,}"), " ").trim()

    private val EMOJIS = Regex("[\\x{2600}-\\x{27BF}\\x{2B00}-\\x{2BFF}\\x{1F000}-\\x{1FAFF}\\x{FE0E}\\x{FE0F}\\x{200D}\\x{20E3}]")

    /** @param nom le mot affiché ; [commeOnDit] vide : rien à changer */
    fun appliquer(texte: String, nom: String, commeOnDit: String): String {
        if (nom.isBlank() || commeOnDit.isBlank() || nom == commeOnDit) return texte
        return Regex("(?<![\\p{L}\\d])${Regex.escape(nom.trim())}(?![\\p{L}\\d])", RegexOption.IGNORE_CASE)
            .replace(texte) { commeOnDit.trim() }
    }

    /**
     * Des écritures qui se lisent presque pareil, à écouter une par une. La première est le nom
     * lui-même. Mesuré sur « Nico » (environ 100 essais par écriture) : aucune ne gagne partout,
     * d'où le choix à l'oreille. « ô » final est écarté : la voix en fait « nikwa ».
     */
    fun variantes(nom: String): List<String> {
        val n = nom.trim()
        if (n.length < 2 || !n.all { it.isLetter() || it == '-' || it == ' ' }) return listOfNotNull(n.ifBlank { null })
        val k = n.replace(Regex("c(?=[aou])"), "k").replace(Regex("^C(?=[aou])"), "K")
        val fins = listOf("o" to "oh", "a" to "ah", "i" to "ie", "y" to "i")
        fun finir(mot: String) = fins.firstOrNull { mot.endsWith(it.first) }?.let { mot.dropLast(1) + it.second } ?: mot
        return listOfNotNull(n, k, finir(n), finir(k), if (k.endsWith("o")) k.dropLast(1) + "au" else null).distinctBy { it.lowercase() }
    }

    /** L'orthographe choisie vaut pour le nom du moment : un autre prénom repart de zéro. */
    fun memeNom(a: String, b: String) = TextNormalizer.normalize(a) == TextNormalizer.normalize(b)
}
