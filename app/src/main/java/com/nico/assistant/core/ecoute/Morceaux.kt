package com.nico.assistant.core.ecoute

/**
 * Les bouts de mots que l'oreille du téléphone sait écrire. Leur ordre dans la liste est celui où
 * elle a appris à les coller : il suffit à redécouper un prénom comme elle l'écrirait.
 *
 * @param lignes « morceau numéro », comme dans `vocab.txt`
 */
class Morceaux(lignes: List<String>) {

    private val textes: List<String> = lignes.filter { it.isNotBlank() }.map { it.substringBeforeLast(' ') }
    private val rang: Map<String, Int> = HashMap<String, Int>(textes.size * 2).apply { textes.forEachIndexed { i, t -> if (t !in this) put(t, i) } }

    val nombre: Int get() = textes.size

    /** Le dernier de la liste : rien à écrire à cet instant. */
    val silence: Int = textes.lastIndex

    /** Elle connaît vingt-cinq langues : sans ce tri, « blague » dit tout seul s'écrivait en russe. */
    val permis = BooleanArray(textes.size) { it == silence || ICI.matches(textes[it]) }

    /** Le même découpage que le modèle : on colle d'abord les bouts qui vont le plus souvent ensemble. */
    fun decouper(mots: String): IntArray {
        val bouts = (DEBUT + mots.trim().replace(' ', DEBUT)).map { it.toString() }.toMutableList()
        while (bouts.size > 1) {
            val i = (0 until bouts.lastIndex).minBy { rang[bouts[it] + bouts[it + 1]] ?: Int.MAX_VALUE }
            val colle = bouts[i] + bouts[i + 1]
            if (colle !in rang) break
            bouts[i] = colle
            bouts.removeAt(i + 1)
        }
        // Une lettre inconnue rendrait tout le mot introuvable.
        return if (bouts.any { it !in rang }) IntArray(0) else IntArray(bouts.size) { rang.getValue(bouts[it]) }
    }

    fun texte(jetons: List<Int>): String = jetons.joinToString("") { textes[it] }.replace(DEBUT, ' ').trim()
        // « dix-huit », écrit moitié en lettres, moitié en chiffres.
        .replace(DIX) { "1${it.groupValues[1]}" }

    private companion object {
        /** « ▁ » marque le début d'un mot. */
        const val DEBUT = '▁'
        val DIX = Regex("(?i)(?<![\\p{L}\\d-])dix[ -]([789])(?!\\d)")
        val ICI = Regex("[▁a-zA-Z0-9àâäéèêëîïôöùûüÿçœæÀÂÄÉÈÊËÎÏÔÖÙÛÜŸÇŒÆñáíóúÑÁÍÓÚ .,!?'’:;%€$&+/()-]+")
    }
}
