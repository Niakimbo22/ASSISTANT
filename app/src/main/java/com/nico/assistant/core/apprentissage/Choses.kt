package com.nico.assistant.core.apprentissage

/** Une chose à lui, que lui seul peut nommer : « ma playlist », « ma banque », « mon jeu ». */
data class Chose(val cle: String, val question: String)

internal object Choses {

    private val MUSIQUE = Regex("(ma|mon) ((playlist|radio|podcast|album|artiste|groupe|chanteur|chanteuse|rappeur|rappeuse|chanson)(?: (?:preferee?|favorite?|fetiche|du (?:matin|soir|moment)|pour .+))?)")
    private val APPLI = Regex("(ma|mon) ((?:banque|messagerie|navigateur|jeu)(?: (?:prefere|favori|du moment|de .+))?|appli(?:cation)? (?:de|pour|preferee) ?.*)")

    /** « mets ma playlist du matin » */
    fun musique(n: String): Chose? = MUSIQUE.matchEntire(n)?.let { m ->
        val feminin = m.groupValues[3] in setOf("playlist", "radio", "chanteuse", "rappeuse", "chanson")
        Chose(m.groupValues[2], "C'est ${if (feminin) "laquelle, ta" else "lequel, ton"} ${accents(m.groupValues[2])} ? Donne-moi son nom.")
    }

    /** « ouvre ma banque » */
    fun appli(n: String): Chose? = APPLI.matchEntire(n)?.let { m ->
        val quoi = m.groupValues[2].trim()
        Chose(quoi, "C'est quelle appli, ${if (m.groupValues[1] == "ma") "ta" else "ton"} ${accents(quoi)} ?")
    }

    /** « elle s'appelle Chill du soir » → « Chill du soir » */
    fun nom(dit: String): String? = dit.trim().trimEnd('.', '!', '?')
        .replace(Regex("^(?:(?:euh|alors|bah|c'est|elle s'appelle|il s'appelle|ça s'appelle|son nom(?:,)? c'est|la playlist|le groupe|l'appli)\\s+)+", RegexOption.IGNORE_CASE), "").trim()
        .takeIf { it.isNotEmpty() && it.split(' ').size <= 8 && !Regex("^(?:oui|non|ouais|nan|rien|annule|laisse|je sais|aucune idée|n'importe|merci|attends)\\b", RegexOption.IGNORE_CASE).containsMatchIn(it) }

    private fun accents(n: String) = n.replace("preferee", "préférée").replace("prefere", "préféré").replace("fetiche", "fétiche")

    fun titre(cle: String) = "« ${accents(cle).replaceFirstChar { it.uppercase() }} »"
}
