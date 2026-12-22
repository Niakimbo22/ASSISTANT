package com.nico.assistant.core.noms

import com.nico.assistant.core.matching.TextNormalizer

/**
 * Comment un mot sonne en français, en gros : « Deklan », « Déclan » et « des clans » donnent le
 * même code. Sert à retrouver un nom rare dans une transcription qui l'a écorché. Fonctions pures.
 */
object Phonetique {

    private const val V = "aeiouyEUIAO"

    /** @param nasales faux : « an » se lit « ane », comme dans beaucoup de prénoms étrangers */
    fun code(mot: String, nasales: Boolean = true): String {
        var s = mot.lowercase().replace(Regex("[éèêë]"), "E").replace("ç", "s").replace("œ", "e")
        s = TextNormalizer.stripAccents(s).filter { it.isLetter() }
        if (s.isEmpty()) return ""
        fun r(motif: String, par: String) { s = s.replace(Regex(motif), par) }
        r("ph", "f"); r("tch", "C"); r("sch|ch|sh", "C"); r("gn", "N")
        r("qu|q|ck", "k"); r("c(?=[eiyE])", "s"); r("c", "k")
        r("g(?=[eiyE])", "j"); r("gu(?=[eiyE])", "g"); r("x", "ks"); r("w", "v")
        r("(?<=[$V])s(?=[$V])", "z")
        r("([a-zA-Z])\\1+", "$1")
        r("e?au", "o"); r("oi", "va"); r("ou", "U"); r("ai|ei|er$|ez$|et$", "E")
        if (nasales) {
            r("(?:ain|ein|aim|in|im|yn|ym|un|um|En)(?![${V}nm])", "I")
            r("ien$", "iI")
            r("(?:an|am|en|em)(?![${V}nm])", "A")
            r("(?:on|om)(?![${V}nm])", "O")
        }
        r("h", ""); r("y", "i")
        if (s.length > 2) { r("(?<=.)[tdsxz]+$", ""); r("(?<=..)e$", "") }
        r("E", "e"); r("z", "s")
        r("([a-zA-Z])\\1+", "$1")
        return s
    }

    /** Les deux façons plausibles de dire un nom. */
    fun codesDuNom(nom: String): Set<String> =
        setOf(true, false).map { n -> nom.split(' ', '-').joinToString("") { code(it, n) } }.filter { it.isNotEmpty() }.toSet()

    fun distance(a: String, b: String): Int {
        var avant = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val ligne = IntArray(b.length + 1).also { it[0] = i }
            for (j in 1..b.length) {
                ligne[j] = minOf(avant[j] + 1, ligne[j - 1] + 1, avant[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            avant = ligne
        }
        return avant[b.length]
    }
}
