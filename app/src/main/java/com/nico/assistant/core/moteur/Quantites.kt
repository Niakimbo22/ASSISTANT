package com.nico.assistant.core.moteur

import com.nico.assistant.core.matching.TextNormalizer

/** Durées, heures et niveaux dits à voix haute. Tout ce qui n'est pas compris en entier rend `null`. */
internal object Quantites {

    private fun chiffres(norme: String) = TextNormalizer.wordsToDigits(norme.replace(Regex("\\bpour ?cents?\\b"), "").trim())

    private fun unite(mot: String): Int? = when (mot) {
        "h", "heure", "heures" -> 3600
        "min", "mn", "minute", "minutes" -> 60
        "s", "sec", "seconde", "secondes" -> 1
        else -> null
    }

    /** « dix minutes », « 1h30 », « une heure et demie », « trois quarts d'heure » → secondes. */
    fun duree(norme: String): Int? {
        val texte = chiffres(norme)
            .replace(Regex("\\b3 quarts? d heure\\b"), "45 minutes")
            .replace(Regex("\\b(?:un |1 )?quart d heure\\b"), "15 minutes")
            .replace(Regex("\\b(?:une )?demi(?:e)? heure\\b"), "30 minutes")
        var total = 0
        var nombre: Int? = null
        var derniere: Int? = null
        for (mot in texte.split(' ').filter { it.isNotEmpty() }) {
            val valeur = if (mot == "un" || mot == "une") 1 else mot.toIntOrNull()
            val unite = unite(mot)
            when {
                valeur != null -> {
                    if (nombre != null) return null
                    nombre = valeur
                }
                unite != null -> {
                    total += (nombre ?: return null) * unite
                    nombre = null
                    derniere = unite
                }
                mot == "et" -> if (derniere == null) return null
                mot == "demi" || mot == "demie" -> total += (derniere ?: return null) / 2
                mot == "quart" && derniere == 3600 -> {
                    // « une heure et un quart »
                    if (nombre != null && nombre != 1) return null
                    nombre = null
                    total += 900
                }
                else -> return null
            }
        }
        // « une heure trente », « deux minutes trente »
        nombre?.let { total += it * when (derniere) { 3600 -> 60; 60 -> 1; else -> return null } }
        return total.takeIf { it in 1..86_400 }
    }

    /**
     * « 7h30 », « sept heures et demie », « midi », « 8 heures du soir » → minutes depuis minuit.
     * @param seule on sait déjà qu'il s'agit d'une heure : « 7 » suffit
     */
    fun heure(norme: String, seule: Boolean = false): Int? {
        var texte = chiffres(norme).replace(Regex("^1 heures?\\b"), "1 h").replace(Regex("^une? heures?\\b"), "1 h")
        val soir = Regex(" (?:du soir|de l apres midi|cet apres midi|ce soir)$").find(texte)
        val matin = Regex(" (?:du matin|ce matin)$").find(texte)
        (soir ?: matin)?.let { texte = texte.substring(0, it.range.first) }
        val m = HEURE.matchEntire(texte) ?: return null
        var h = when (m.groupValues[1]) {
            "midi" -> 12
            "minuit" -> 0
            else -> m.groupValues[1].toInt()
        }
        val suite = m.groupValues[2]
        // « 7 30 » vient de « 7:30 », mais « 7 » tout court n'est pas une heure.
        if (!(seule && suite.isEmpty()) && m.groupValues[1].first().isDigit() && !Regex("^\\d+ (?:h|heures?)\\b").containsMatchIn(texte) && !Regex("^\\d+ \\d\\d$").matches(texte)) return null
        if (soir != null && h in 1..11) h += 12
        val minutes = when {
            suite.isEmpty() -> 0
            suite.startsWith("et demi") -> 30
            suite == "et quart" -> 15
            suite == "moins le quart" -> -15
            suite.startsWith("moins ") -> -(suite.removePrefix("moins ").toIntOrNull() ?: return null)
            else -> suite.toIntOrNull() ?: return null
        }
        if (h !in 0..23 || minutes !in -59..59) return null
        return (h * 60 + minutes + 1440) % 1440
    }

    private val HEURE = Regex("(\\d{1,2}|midi|minuit)(?: (?:h|heures?))?(?: (\\d{1,2}|et demie?|et quart|moins le quart|moins \\d{1,2}))?")

    /** « à 30 % », « à fond », « à la moitié » → 0 à 100. */
    fun niveau(norme: String): Int? {
        val texte = chiffres(norme).removePrefix("a ").trim()
        return when (texte) {
            "fond", "max", "maximum", "au max", "au maximum", "plein", "la fond" -> 100
            "la moitie", "moitie", "mi volume" -> 50
            "min", "minimum", "au min", "au minimum" -> 5
            else -> texte.toIntOrNull()?.takeIf { it in 0..100 }
        }
    }

    /** « 10 minutes », « 1 heure 30 » : comme on le dit. */
    fun dire(secondes: Int): String {
        fun n(valeur: Int, unite: String) = "$valeur $unite${if (valeur > 1) "s" else ""}"
        val h = secondes / 3600
        val min = secondes % 3600 / 60
        val s = secondes % 60
        return buildList {
            if (h > 0) add(n(h, "heure"))
            if (min > 0) add(if (h > 0 && s == 0) "$min" else n(min, "minute"))
            if (s > 0) add(if (min > 0 && h == 0) "$s" else n(s, "seconde"))
        }.joinToString(" ")
    }

    fun direHeure(minutes: Int): String = when {
        minutes == 720 -> "midi"
        minutes == 0 -> "minuit"
        minutes % 60 == 0 -> "${minutes / 60} h"
        else -> "${minutes / 60} h %02d".format(minutes % 60)
    }
}
