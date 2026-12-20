package com.nico.assistant.tts.naturelle

import java.text.Normalizer

/**
 * Préparation du texte pour Supertonic 3, fidèle au `UnicodeProcessor` officiel (SDK Python) :
 * normalisation NFKD, nettoyage, point final, balises de langue, puis un indice par caractère.
 * Fonctions pures : testées sans modèle.
 */
object TexteSupertonic {

    private val EMOJIS = Regex(
        "[\\x{1F600}-\\x{1F64F}\\x{1F300}-\\x{1F5FF}\\x{1F680}-\\x{1F6FF}\\x{1F700}-\\x{1F77F}" +
            "\\x{1F780}-\\x{1F7FF}\\x{1F800}-\\x{1F8FF}\\x{1F900}-\\x{1F9FF}\\x{1FA00}-\\x{1FA6F}" +
            "\\x{1FA70}-\\x{1FAFF}\\x{2600}-\\x{26FF}\\x{2700}-\\x{27BF}\\x{1F1E6}-\\x{1F1FF}]+"
    )

    private val SYMBOLES = linkedMapOf(
        "\u2013" to "-", "\u2011" to "-", "\u2014" to "-", "\u00af" to " ", "_" to " ",
        "\u201c" to "\"", "\u201d" to "\"", "\u2018" to "'", "\u2019" to "'", "\u00b4" to "'",
        "`" to "'", "[" to " ", "]" to " ", "|" to " ", "/" to " ", "#" to " ", "→" to " ", "←" to " ",
        // Guillemets français : le modèle les lit mal, une pause suffit.
        "«" to "", "»" to ""
    )

    private val SPECIAUX = Regex("[♥☆♡©\\\\]")
    private val ESPACES_PONCTUATION = listOf(" ,", " .", " !", " ?", " ;", " :", " '")
    private val GUILLEMETS_DOUBLES = Regex("([\"'`])\\1+")
    private val BLANCS = Regex("\\s+")
    private val FIN = Regex("[.!?;:,'\")\\]}…。」』】〉》›»]$")

    fun preparer(texte: String, langue: String = "fr"): String {
        var t = Normalizer.normalize(texte, Normalizer.Form.NFKD)
        t = EMOJIS.replace(t, "")
        SYMBOLES.forEach { (ancien, nouveau) -> t = t.replace(ancien, nouveau) }
        t = SPECIAUX.replace(t, "")
        t = t.replace("@", " arobase ")
        // « Bonjour ! » → « Bonjour! » : l'espace avant la ponctuation n'est pas attendu.
        ESPACES_PONCTUATION.forEach { t = t.replace(it, it.trim()) }
        t = GUILLEMETS_DOUBLES.replace(t, "$1")
        t = BLANCS.replace(t, " ").trim()
        if (!FIN.containsMatchIn(t)) t += "."
        return "<$langue>$t</$langue>"
    }

    /** Indices du modèle ; les caractères inconnus (-1) sont simplement retirés. */
    fun indices(prepare: String, index: IntArray): LongArray =
        prepare.mapNotNull { c -> index.getOrNull(c.code)?.takeIf { it >= 0 }?.toLong() }.toLongArray()

    /**
     * Découpe en morceaux d'au plus [max] caractères, phrase par phrase : on peut ainsi jouer la
     * première phrase pendant que la suivante se calcule.
     */
    fun morceaux(texte: String, max: Int = 200): List<String> {
        val phrases = texte.trim().split(Regex("(?<=[.!?…])\\s+|\\n+")).map { it.trim() }.filter { it.isNotEmpty() }
        val resultat = mutableListOf<String>()
        var courant = ""
        for (phrase in phrases) {
            if (courant.isEmpty()) {
                courant = phrase
            } else if (courant.length + 1 + phrase.length <= max) {
                courant += " $phrase"
            } else {
                resultat += courant
                courant = phrase
            }
        }
        if (courant.isNotEmpty()) resultat += courant
        // La toute première phrase part seule : c'est elle qui fixe le temps de réaction.
        return resultat
    }
}
