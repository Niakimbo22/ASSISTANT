package com.nico.assistant.core.moteur

import com.nico.assistant.core.matching.TextNormalizer

/**
 * Une phrase entendue sous deux formes : [norme] (minuscules, sans accents ni ponctuation) pour
 * la comprendre, et l'original, pour rendre tel quel un message, un titre ou une adresse.
 */
class Phrase private constructor(private val original: String, val norme: String, private val index: IntArray) {

    /** Un bout de la phrase, d'après sa position dans [norme]. */
    fun sous(plage: IntRange): Phrase {
        var debut = plage.first
        var fin = plage.last + 1
        while (debut < fin && norme[debut] == ' ') debut++
        while (fin > debut && norme[fin - 1] == ' ') fin--
        return Phrase(original, norme.substring(debut, fin), index.copyOfRange(debut, fin))
    }

    fun depuis(debut: Int): Phrase = sous(debut until norme.length)

    /** La phrase sans ce bout-là. */
    fun sans(plage: IntRange): Phrase = Phrase(
        original, norme.removeRange(plage), IntArray(index.size - plage.count()) { i -> index[if (i < plage.first) i else i + plage.count()] }
    )

    /** Le texte d'origine, avec ses accents, et sa ponctuation finale si [ponctuation]. */
    fun brut(ponctuation: Boolean = false): String {
        if (index.isEmpty()) return ""
        var fin = index.last() + 1
        if (ponctuation) {
            val apres = Regex("\\s*[!?.…]+").matchAt(original, fin)
            if (apres != null) fin = apres.range.last + 1
        }
        return original.substring(index.first(), fin).trim()
    }

    val vide: Boolean get() = norme.isEmpty()

    /** Où l'original marque une pause : « allume la lampe, coupe le son ». Positions dans [norme]. */
    fun virgules(): List<Int> = norme.indices.filter { i -> norme[i] == ' ' && original.substring(index[i], index[i + 1]).any { it in ",;.!?" } }

    /**
     * La phrase commence par une citation : « "je pars", coupe le wifi ». @return les mots cités
     * (vides s'il n'y a rien entre les guillemets), et tout ce qui suit
     */
    fun citation(): Pair<Phrase, Phrase>? {
        val debut = index.firstOrNull() ?: return null
        val ouvrant = original.substring(0, debut).trimEnd().lastOrNull() ?: return null
        val fermants = FERMANTS[ouvrant] ?: return null
        val fin = (debut until original.length).firstOrNull { original[it] in fermants && !(original[it] in "'’" && original.getOrNull(it + 1)?.isLetter() == true) } ?: return null
        val coupe = index.indexOfFirst { it >= fin }.takeIf { it >= 0 } ?: norme.length
        return sous(0 until coupe) to depuis(coupe)
    }

    companion object {
        /** Ce qui peut refermer chaque guillemet : les claviers en mélangent volontiers. */
        private val FERMANTS = mapOf('"' to "\"”“", '“' to "”\"“", '”' to "”\"", '„' to "”“\"", '«' to "»", '‘' to "’'", '\'' to "'’")

        fun de(texte: String): Phrase {
            val norme = StringBuilder()
            val index = ArrayList<Int>()
            fun ajouter(c: Char, i: Int) {
                val precedent = norme.lastOrNull()
                if (c == ' ') {
                    if (precedent == null || precedent == ' ') return
                } else if (precedent != null && precedent != ' ' && precedent.isDigit() != c.isDigit()) {
                    // « 10h30 » → « 10 h 30 »
                    norme.append(' ')
                    index += i
                }
                norme.append(c)
                index += i
            }
            texte.forEachIndexed { i, c ->
                when (c.lowercaseChar()) {
                    'œ' -> { ajouter('o', i); ajouter('e', i) }
                    'æ' -> { ajouter('a', i); ajouter('e', i) }
                    else -> TextNormalizer.stripAccents(c.lowercase()).forEach { ajouter(if (it in 'a'..'z' || it in '0'..'9') it else ' ', i) }
                }
            }
            while (norme.isNotEmpty() && norme.last() == ' ') {
                norme.setLength(norme.length - 1)
                index.removeAt(index.lastIndex)
            }
            return Phrase(texte, norme.toString(), index.toIntArray())
        }

        fun normer(texte: String): String = de(texte).norme
    }
}

/** Ce qu'on dit autour d'une demande, et qui ne change rien à son sens. */
internal object Politesse {

    private val DEBUTS = listOf(
        "(?:ok|okay|hey|eh|euh|bon|ben|alors|donc|du coup|et|puis|ensuite|apres|maintenant|allez|vas y|oui|ouais|d accord|super|sinon|attends)",
        "(?:dis )?(?:talos|jarvis)",
        "(?:s il (?:te|vous) plait|s te plait|ste plait|stp|svp)",
        "(?:bah|hop|genre|dis moi juste)",
        // « tu me mets un minuteur » : un ordre poli. Pas « tu m'appelles », qui parle de lui.
        "tu (?:me|nous|m)(?= (?:mets|allumes|eteins|coupes|ouvres|lances|montes|baisses|actives|desactives|fais|reveilles|rappelles|passes|joues|previens|envoies) )",
        "(?:est ce que )?(?:tu (?:peux|pourrais|veux bien|sais)|vous (?:pouvez|pourriez)|(?:peux|pourrais) tu|veux tu(?: bien)?|(?:pouvez|pourriez) vous)(?: (?:me|nous)(?! rappeler (?!de |d |dans |que ))| m(?! (?:ap|rap)))?",
        "(?:je (?:veux|voudrais|souhaite|souhaiterais)|j aimerais|j ai envie d|j ai envie de|j ai besoin de|j ai besoin d|il faut|il faudrait|faudrait|faut)(?: bien)?(?: que tu(?: me| m)?)?"
    ).map { Regex("^$it(?= |$)") }

    private val FINS = Regex("(?:^| )(?:s il (?:te|vous) plait|s te plait|ste plait|stp|svp|merci(?: (?:beaucoup|bien|d avance))?|maintenant|tout de suite|talos|jarvis|hein|la maintenant|si tu peux)$")

    fun sansDebut(phrase: Phrase): Phrase {
        var p = phrase
        while (true) {
            val m = DEBUTS.firstNotNullOfOrNull { it.find(p.norme) } ?: return p
            p = p.depuis(m.range.last + 1)
        }
    }

    private val MILIEU = Regex("^\\S+(?: (?:moi|nous))?( (?:s il (?:te|vous) plait|s te plait|ste plait|stp|svp))(?= .)")

    /** « joue s'il te plaît ma playlist » : juste après le verbe. Plus loin, ça peut être dans un message. */
    fun sansMilieu(phrase: Phrase): Phrase = MILIEU.find(phrase.norme)?.let { phrase.sans(it.groups[1]!!.range) } ?: phrase

    fun sansFin(phrase: Phrase): Phrase {
        var p = phrase
        while (true) {
            val m = FINS.find(p.norme) ?: return p
            p = p.sous(0 until m.range.first)
        }
    }
}
