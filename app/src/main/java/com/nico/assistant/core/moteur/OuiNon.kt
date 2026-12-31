package com.nico.assistant.core.moteur

/** Ce que l'utilisateur répond à « J'appelle Papa ? ». */
sealed interface Accord {
    data object Oui : Accord
    data object Non : Accord

    /** « Oui, toujours », « oui, et ne me demande plus » : oui, et pour les prochaines fois aussi. */
    data object Toujours : Accord

    /** « Non, plutôt Luca. » [quoi] : ce qu'il veut à la place, dans chaque transcription possible. */
    data class Corrige(val quoi: List<String>) : Accord
}

/** Lit un oui, un non, ou un changement d'avis. */
internal object OuiNon {

    private val HESITE = Regex("^(?:(?:euh|heu|ah|eh|bah|ben|bon|alors|hum|talos) )+")
    private val OUI = Regex(
        "^(?:oui|ouais|ouaip|ouai|yes|yep|vas y|ok|okay|d accord|carrement|exact|exactement|(?:je )?confirme|go|c est (?:bon|ca|ok|parti)|parfait|bien sur|" +
            "evidemment|absolument|tout a fait|volontiers|ca marche|ca roule|nickel|affirmatif|pourquoi pas|pas de (?:souci|probleme))\\b"
    )
    /** Seuls : « envoie » veut dire oui, « envoie plutôt à Luca » sûrement pas. */
    private val OUI_SEUL = Regex("(?:envoie|appelle|lance|valide|note|fais|allez)(?: (?:le|la|ca))?")
    private val NON = Regex("\\b(?:non|nan|nope|annule|annuler|stop|arrete|laisse (?:tomber|beton)|surtout pas|jamais)\\b")
    private val PAS_UN_REFUS = Regex("\\b(?:pourquoi pas|pas de (?:souci|probleme)|pas mal)\\b")
    /** Il change d'avis en route : ni oui ni non, on redemande. */
    private val RESERVE = Regex("\\b(?:mais|plutot|attends|sauf|enfin)\\b")

    /** @return `null` si ce n'est ni l'un ni l'autre */
    fun lire(entendus: List<String>): Boolean? {
        val phrases = entendus.map { Phrase.normer(it).replace(HESITE, "") }.filter { it.isNotEmpty() }
        return when {
            // « n'envoie pas », « pas ça » : au moindre refus, on ne fait rien.
            phrases.any { NON.containsMatchIn(it) || Regex("\\bpas\\b").containsMatchIn(it.replace(PAS_UN_REFUS, "")) } -> false
            phrases.any { (OUI.containsMatchIn(it) && !RESERVE.containsMatchIn(it)) || OUI_SEUL.matches(it) } -> true
            else -> null
        }
    }

    private val TOUJOURS = Regex(
        "\\b(?:toujours|a chaque fois|(?:ne )?me (?:le )?(?:re)?demandes? plus|(?:ne )?demandes? plus|plus (?:besoin|la peine) de (?:me (?:le )?)?(?:re)?demander|" +
            "(?:arrete|stop|evite) de (?:me (?:le )?)?(?:re)?demander|sans (?:me (?:le )?)?(?:re)?demander)\\b"
    )
    private val PAS_TOUJOURS = Regex("^(?:non|nan)\\b|\\b(?:pas toujours|toujours pas|n (?:appelle|envoie) pas)\\b")

    /** Il ne veut plus de la question. Seule la meilleure transcription compte : ça s'engage pour longtemps. */
    private fun pourToujours(entendus: List<String>): Boolean {
        val dit = Phrase.normer(entendus.firstOrNull() ?: return false).replace(HESITE, "")
        return TOUJOURS.containsMatchIn(dit) && !PAS_TOUJOURS.containsMatchIn(dit)
    }

    /** Une correction se lit d'abord dans la meilleure transcription : sans elle, un simple oui ou non. */
    fun accord(entendus: List<String>): Accord? {
        if (pourToujours(entendus)) return Accord.Toujours
        if (entendus.isEmpty() || lire(entendus.take(1)) != true) {
            val corriges = entendus.mapNotNull(::correction).distinct()
            if (corriges.isNotEmpty() && correction(entendus.first()) != null) return Accord.Corrige(corriges)
        }
        return when (lire(entendus)) {
            true -> Accord.Oui
            false -> Accord.Non
            null -> null
        }
    }

    private val VIRAGE = "(?:plutot|c est|c etait|c etait plutot|je (?:voulais|veux|voulait) dire|je parle de|je parlais de|mais|enfin|attends|pardon|en fait|mets|a la place)"
    private val CORRECTIONS = listOf(
        // « non, pas papa, plutôt maman », « pas lui, c'est Luca »
        Regex("^(?:(?:non|nan|mais non|oui) )*pas .{1,40}? (?:(?:mais|plutot|c est|c etait) )+(.+)$"),
        // « non, plutôt Luca », « attends, c'est Luca »
        Regex("^(?:(?:non|nan|mais non) )*(?:$VIRAGE )+(.+)$"),
        // « oui, mais en haut-parleur »
        Regex("^(?:oui|ouais|ok) (?:mais|plutot|enfin|attends|par contre) (?:$VIRAGE )*(.+)$"),
        // « non, Luca », « non, à Luca »
        Regex("^(?:(?:non|nan|mais non) )+(.+)$"),
        // « à Luca plutôt », « Luca plutôt »
        Regex("^(.+) (?:plutot|a la place)$")
    )
    /** « C'est qui ? », « c'est quoi son numéro ? » : il demande, il ne corrige pas. */
    private val QUESTION = Regex("^(?:qui|quoi|quel|quelle|lequel|laquelle|ou|pourquoi|comment|combien|est ce)\\b")
    /** Ce qui suit « non » sans rien proposer d'autre. */
    private val RIEN_A_LA_PLACE = Regex(
        "(?:non|nan|merci|c est bon|laisse(?: tomber| beton)?|annule(?:r| tout)?|rien|stop|arrete|tant pis|surtout pas|pas|pas ca|ca|jamais|oui|ouais|ok|d accord|" +
            "plus tard|pas maintenant|(?:c est )?pas (?:la peine|grave)|(?:finalement )?(?:j ai change d avis|on verra|oublie)|j ai rien dit|(?:une?|deux|1|2) (?:secondes?|minutes?|instant)|je (?:reflechis|verifie|sais pas)|n (?:appelle|envoie|ecris) (?:pas|rien|personne)|je (?:veux|voulais) pas|c est pas ca|personne|lui|elle)(?: (?:merci|talos|du tout|laisse|finalement|oublie|plus tard))*"
    )

    /** « non, plutôt Luca » → « Luca », dans son écriture d'origine ; `null` si rien n'est proposé à la place. */
    fun correction(entendu: String): String? {
        val p = Phrase.de(entendu).let { p -> HESITE.find(p.norme)?.let { p.depuis(it.range.last + 1) } ?: p }
        val sansNon = p.norme.replace(Regex("^(?:(?:non|nan|mais non) )+"), "")
        for (motif in CORRECTIONS) {
            val m = motif.matchEntire(p.norme) ?: continue
            var quoi = Politesse.sansFin(p.sous(m.groups[1]!!.range))
            Regex("^(.+) (?:plutot|a la place)$").matchEntire(quoi.norme)?.let { quoi = quoi.sous(it.groups[1]!!.range) }
            if (quoi.vide || QUESTION.containsMatchIn(quoi.norme) || RIEN_A_LA_PLACE.matches(sansNon) || RIEN_A_LA_PLACE.matches(quoi.norme) || Regex("^(?:pas|n) ").containsMatchIn(quoi.norme)) return null
            return quoi.brut(ponctuation = true)
        }
        return null
    }
}
