package com.nico.assistant.core.noms

import com.nico.assistant.core.matching.TextNormalizer

/** Un mot appris : comment il s'écrit, et ce que Talos entend quand on le dit. */
@kotlinx.serialization.Serializable
data class MotAppris(val ecrit: String, val entendus: List<String> = emptyList())

/**
 * Retrouve les noms de l'utilisateur dans une transcription. Logique pure.
 *
 * Deux niveaux : un mot **appris** (validé par l'utilisateur) est remplacé d'office ; un nom
 * seulement **ressemblant** (contact, proche) donne une autre version de la phrase, que le
 * moteur interne et l'IA essaient à côté de l'originale. « Mon mari » ne devient pas « Marie ».
 */
class NomsConnus(private val appris: List<MotAppris>, noms: Collection<String>) {

    private class Nom(val ecrit: String, val simple: String, val codes: Set<String>)

    private val nomsAppris = appris.map { nom(it.ecrit) }
    private val tous = (nomsAppris + noms.flatMap(::morceaux).map(::nom)).filter { it.codes.isNotEmpty() }.distinctBy { it.ecrit.lowercase() }

    /** « Deklan Martin » : le nom entier, et chaque morceau assez long. */
    private fun morceaux(nom: String): List<String> {
        val propre = nom.replace(Regex("[^\\p{L} '-]"), " ").replace(Regex("\\s+"), " ").trim()
        return (listOf(propre) + propre.split(' ')).filter { it.length >= 3 }.distinct()
    }

    private fun nom(ecrit: String) = Nom(ecrit, TextNormalizer.normalize(ecrit), Phonetique.codesDuNom(ecrit).filter { it.length >= CODE_MIN }.toSet())

    /** La phrase avec les mots appris remis à l'endroit. */
    fun corriger(phrase: String): String {
        var s = phrase
        for (m in appris) for (e in m.entendus.filter { it.length >= 2 }.sortedByDescending { it.length }) {
            s = Regex("(?<![\\p{L}\\d])${Regex.escape(e)}(?![\\p{L}\\d])", RegexOption.IGNORE_CASE).replace(s) { m.ecrit }
        }
        // Un seul mot qui sonne exactement pareil : « Déclan » → « Deklan ».
        return MOT.replace(s) { mot ->
            val code = Phonetique.code(mot.value)
            nomsAppris.firstOrNull { code in it.codes && it.ecrit.none { c -> c == ' ' } }?.ecrit ?: mot.value
        }
    }

    /** D'autres lectures de [phrase], avec un nom connu à la place de mots qui sonnent comme lui. */
    fun variantes(phrase: String): List<String> {
        val mots = MOT.findAll(phrase).toList()
        val codes = mots.map { Phonetique.code(it.value) }
        val trouves = mutableListOf<Triple<Int, Int, String>>()
        for (taille in 1..3) for (i in 0..mots.size - taille) {
            val debut = mots[i].range.first
            val fin = mots[i + taille - 1].range.last + 1
            val texte = phrase.substring(debut, fin)
            val code = codes.subList(i, i + taille).joinToString("")
            if (code.length < CODE_MIN) continue
            val simple = TextNormalizer.normalize(texte)
            if (tous.any { it.simple == simple }) continue
            for (n in tous) {
                // Une erreur permise sur un nom assez long, et seulement mot pour mot.
                val d = n.codes.minOf { Phonetique.distance(it, code) }
                val large = taille == 1 && code.length >= 5 && code.first() in n.codes.map { it.first() }
                if (d == 0 || (large && d == 1)) trouves += Triple(d, taille, phrase.replaceRange(debut, fin, n.ecrit))
            }
        }
        return trouves.sortedBy { it.first }.map { it.third }.distinct().take(MAX)
    }

    companion object {
        private const val CODE_MIN = 4
        private const val MAX = 2
        private val MOT = Regex("[\\p{L}]+(?:-[\\p{L}]+)*")

        /** Les noms propres d'un texte écrit par Talos ou l'utilisateur, hors début de phrase. */
        fun nomsPropres(texte: String): List<String> =
            Regex("(?<=[\\p{L},;:'’] ?)\\p{Lu}[\\p{Ll}]{2,}(?:-\\p{Lu}[\\p{Ll}]+)?").findAll(texte).map { it.value }.distinct().toList()

        /**
         * L'utilisateur a réécrit un souvenir. S'il n'a changé qu'un mot pour un nom qui sonne
         * presque pareil, c'est un mot à apprendre.
         */
        fun apprendreDe(avant: String, apres: String): MotAppris? {
            val a = avant.trim().trimEnd('.').split(Regex("\\s+"))
            val b = apres.trim().trimEnd('.').split(Regex("\\s+"))
            var debut = 0
            while (debut < minOf(a.size, b.size) && a[debut] == b[debut]) debut++
            var fin = 0
            while (fin < minOf(a.size, b.size) - debut && a[a.size - 1 - fin] == b[b.size - 1 - fin]) fin++
            val entendu = a.subList(debut, a.size - fin).joinToString(" ").trim(',', '.')
            val ecrit = b.subList(debut, b.size - fin).singleOrNull()?.trim(',', '.') ?: return null
            if (entendu.isEmpty() || !ecrit.first().isUpperCase() || ecrit.length < 3) return null
            val code = entendu.split(' ').joinToString("") { Phonetique.code(it) }
            val proche = Phonetique.codesDuNom(ecrit).any { Phonetique.distance(it, code) <= 2 }
            return if (proche) MotAppris(ecrit, listOf(entendu)) else null
        }
    }
}
