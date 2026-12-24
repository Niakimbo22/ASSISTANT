package com.nico.assistant.core.recette

import com.nico.assistant.core.matching.FuzzyMatcher
import com.nico.assistant.core.moteur.OuiNon
import com.nico.assistant.core.moteur.Phrase

/** « Je suis chez mon père » → la réponse « chez papa ». Se fait sur le téléphone, sans Internet. */
internal object Reponses {

    /** @return `null` si rien ne correspond, ou si deux réponses se valent : mieux vaut redemander */
    fun choisir(choix: List<Choix>, dit: String): Choix? {
        val entendu = Phrase.normer(dit)
        if (entendu.isEmpty()) return null
        val nommes = choix.filterNot { it.autrement }
        nommes.filter { c -> c.si.any { Phrase.normer(it) == entendu } }.singleOrNull()?.let { return it }

        val oui = nommes.firstOrNull { c -> c.si.any { Phrase.normer(it) == "oui" } }
        val non = nommes.firstOrNull { c -> c.si.any { Phrase.normer(it) == "non" } }
        if (oui != null || non != null) when (OuiNon.lire(listOf(dit))) {
            true -> return oui
            false -> return non
            null -> Unit
        }

        RANG.matchEntire(entendu)?.let { m -> return nommes.getOrNull(RANGS.indexOfFirst { m.groupValues[1].startsWith(it) }) }

        val mots = nommes.map { c -> c.si.flatMap(::mots).toSet() }
        val propres = mots.mapIndexed { i, m -> m - mots.filterIndexed { j, _ -> j != i }.flatten().toSet() }
        val entendus = mots(entendu)
        val scores = propres.map { p -> entendus.count { e -> p.any { proche(e, it) } } }
        val meilleur = scores.maxOrNull()?.takeIf { it > 0 } ?: return null
        val i = scores.indexOf(meilleur)
        if (scores.count { it > 0 } > 1) return null
        // « Pas chez ma mère » ne veut pas dire chez elle.
        if (NEGATION.containsMatchIn(entendu) && nommes[i].si.none { NEGATION.containsMatchIn(Phrase.normer(it)) }) return null
        return nommes[i]
    }

    /** Il ne veut plus rien. */
    fun annule(dit: String): Boolean = ANNULE.matches(Phrase.normer(dit))

    private fun mots(texte: String): Set<String> =
        Phrase.normer(texte).split(' ').map { PAREILS[it] ?: it }.filterNot { it in VIDES || (it.length < 2 && !it[0].isDigit()) }.toSet()

    private fun proche(a: String, b: String) = a == b || (a.length >= 5 && b.length >= 5 && FuzzyMatcher.levenshtein(a, b) <= 1)

    private val PAREILS = mapOf(
        "maman" to "mere", "mama" to "mere", "daronne" to "mere", "papa" to "pere", "daron" to "pere",
        "taf" to "travail", "taff" to "travail", "boulot" to "travail", "bureau" to "travail"
    )
    private val VIDES = setOf(
        "je", "suis", "serai", "vais", "chez", "mon", "ma", "mes", "ton", "ta", "tes", "le", "la", "les", "un", "une", "des", "du", "de", "au", "aux", "en", "et", "ou",
        "dans", "pour", "sur", "ce", "cette", "ca", "est", "sera", "euh", "ben", "bah", "bon", "alors", "talos", "plutot", "moi", "me", "on", "il", "elle", "pas", "non", "oui", "dors", "reste"
    )
    private val NEGATION = Regex("\\b(?:pas|ni|sauf)\\b")
    private val RANGS = listOf("prem", "deux", "trois", "quatr")
    private val RANG = Regex("(?:le |la )?(premiere?|deuxieme|troisieme|quatrieme)(?: (?:choix|reponse|option))?")
    private val ANNULE = Regex("(?:(?:non|bon|euh|en fait|finalement) )*(?:annule(?:r)?(?: tout| ca)?|laisse(?: tomber| beton)?|oublie(?: ca)?|rien(?: du tout)?|tant pis|stop|arrete|c est bon laisse(?: tomber)?|aucun(?:e)?(?: des deux)?|ni l un ni l autre)")
}
