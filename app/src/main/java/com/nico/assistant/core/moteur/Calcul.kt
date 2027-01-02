package com.nico.assistant.core.moteur

import com.nico.assistant.core.matching.TextNormalizer
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * « combien font 12 fois 8 », « 20 % de 45 », « 3,5 + 2 ça fait combien » : compté par le
 * téléphone, donc juste. L'IA hors ligne, elle, a répondu 64 à « 12 fois 8 ».
 */
internal object Calcul {

    private val AVANT = Regex("^(?:combien (?:ca )?(?:font|fait|vaut|valent|c est)|ca fait combien|c est combien|c est quoi(?: le resultat de)?|quel(?:le)? est (?:le resultat de|la reponse a)|calcule(?: moi)?|dis moi(?: combien (?:font|fait|ca fait|c est))?|donne moi le resultat de|le resultat de) ")
    private val APRES = Regex(" (?:(?:ca |cela )?(?:fait|font|donne) (?:combien|quoi)|c est combien|c est quoi|egale?(?: a)?(?: combien| quoi)?|=)$")
    private val OPERATIONS = listOf(
        Regex("(?:multiplie par|fois|[x×*])") to "*", Regex("(?:divise par|[/÷:])") to "/", Regex("(?:plus|\\+)") to "+", Regex("(?:moins|[-−–])") to "-", Regex("% (?:de|des|d)") to "%"
    )
    private const val NOMBRE = "\\d+(?:\\.\\d+)?"

    /** @param dit la phrase d'origine : les signes « × » et « % » comptent. `null` si ce n'est pas un calcul entier. */
    fun repondre(dit: String): String? {
        var t = TextNormalizer.stripAccents(dit.lowercase()).replace(Regex("['’?!\\u00A0\\u202F]"), " ").trimEnd('.', ' ')
        // « dix-sept » : un seul nombre, pas dix moins sept.
        t = t.replace(Regex("(?<=[a-z])-(?=[a-z])"), " ")
        // Un « x » entre deux nombres multiplie ; celui de « six » et de « deux », non.
        t = t.replace(Regex("(\\d)\\s?[,.]\\s?(\\d)"), "$1.$2").replace(Regex("((?<![a-z])x(?![a-z])|[×*/÷+−–%=])"), " $1 ").replace(Regex("(?<=\\d)\\s?-\\s?(?=\\d)"), " - ")
        t = t.replace(Regex("\\s+"), " ").trim()
        t = t.replace(Regex("\\bpour ?cents?\\b"), "%")
        t = AVANT.replace(APRES.replace(t, ""), "").trim()
        t = chiffres(t)
        val jetons = lire(t) ?: return null
        if (jetons.size < 3) return null
        val resultat = calculer(jetons) ?: return "On ne peut pas diviser par zéro."
        return dire(resultat)
    }

    private fun chiffres(t: String): String = TextNormalizer.wordsToDigits(t)
        .replace(Regex("\\bune?\\b"), "1").replace(Regex("(\\d+) virgule (\\d+)"), "$1.$2")
        // « 1 000 » : un seul nombre.
        .replace(Regex("(?<![\\d.])(\\d{1,3})((?: \\d{3})+)(?![\\d.])")) { it.groupValues[1] + it.groupValues[2].replace(" ", "") }

    /** Nombre, signe, nombre… et rien d'autre. */
    private fun lire(t: String): List<String>? {
        val jetons = mutableListOf<String>()
        var reste = t
        while (reste.isNotEmpty()) {
            val nombre = Regex("^$NOMBRE(?= |$)").find(reste) ?: return null
            jetons += nombre.value
            reste = reste.substring(nombre.range.last + 1).trim()
            if (reste.isEmpty()) return jetons
            val (trouve, signe) = OPERATIONS.firstNotNullOfOrNull { (r, s) -> Regex("^${r.pattern}(?= )").find(reste)?.let { it to s } } ?: return null
            jetons += signe
            reste = reste.substring(trouve.range.last + 1).trim()
        }
        return null
    }

    /** Les multiplications d'abord, comme à l'école. `null` : division par zéro. */
    private fun calculer(jetons: List<String>): BigDecimal? {
        val termes = mutableListOf(BigDecimal(jetons[0]))
        for (i in 1 until jetons.size step 2) {
            val b = BigDecimal(jetons[i + 1])
            val a = termes.last()
            when (jetons[i]) {
                "+" -> termes += b
                "-" -> termes += b.negate()
                "*" -> termes[termes.lastIndex] = a.multiply(b)
                "%" -> termes[termes.lastIndex] = a.multiply(b).divide(BigDecimal(100))
                else -> termes[termes.lastIndex] = if (b.signum() == 0) return null else a.divide(b, MathContext.DECIMAL64)
            }
        }
        return termes.fold(BigDecimal.ZERO, BigDecimal::add)
    }

    private fun dire(r: BigDecimal): String? {
        val arrondi = r.setScale(2, RoundingMode.HALF_UP)
        // Trop long à écouter, et l'IA en ligne le dira mieux.
        if (arrondi.abs() >= BigDecimal("1000000000000")) return null
        val juste = arrondi.compareTo(r) == 0
        if (!juste && arrondi.signum() == 0) return null
        return "Ça fait ${if (juste) "" else "environ "}${if (arrondi.signum() < 0) "moins " else ""}${arrondi.abs().stripTrailingZeros().toPlainString().replace('.', ',')}."
    }
}
