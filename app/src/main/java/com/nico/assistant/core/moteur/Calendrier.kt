package com.nico.assistant.core.moteur

import com.nico.assistant.core.matching.TextNormalizer
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.IsoFields
import java.time.temporal.TemporalAdjusters

/**
 * « Noël tombe quel jour ? », « combien de jours avant le 14 juillet ? », « on sera quel jour dans trois
 * semaines ? » : compté par le téléphone, donc juste. Une IA devine les jours de la semaine, et se
 * trompe une fois sur quelques-unes.
 *
 * Même méthode que [QuestionsSimples] : une date, un signe de question, et rien d'autre que des mots
 * connus. « Je travaille le 14 juillet ? » n'est donc pas pour lui. Fonctions pures.
 */
internal object Calendrier {

    /** « dans dix jours », « samedi prochain », « le 14 juillet », « Pâques ». */
    private enum class Sorte { ECART, SEMAINE, DATE, FETE }

    /** Une date trouvée dans la phrase, et comment la redire, avec son article. */
    private class Trouvee(val date: LocalDate, val sorte: Sorte, val nom: String, val place: IntRange)

    fun repondre(norme: String, jour: LocalDate): String? {
        val n = nombres(norme)
        if (n.count { it == ' ' } >= MAX_MOTS) return null
        if (SEMAINE.matches(n)) return "On est en semaine ${jour.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)}."
        val t = trouver(n, jour) ?: return null
        val reste = n.replaceRange(t.place, "#").replace(ANNEE, " ").replace(Regex(" +"), " ").trim()
        if (reste.split(' ').any { it !in CONNUS }) return null
        return when {
            QUEL_JOUR.containsMatchIn(reste) -> quand(t, jour)
            t.sorte != Sorte.ECART && "combien" in reste -> attente(t, jour, UNITE.find(reste)?.groupValues?.get(1) ?: "temps")
            else -> null
        }
    }

    // --- Répondre ------------------------------------------------------------------

    private fun quand(t: Trouvee, jour: LocalDate): String {
        val ecart = ChronoUnit.DAYS.between(jour, t.date)
        val nom = t.nom.replaceFirstChar { it.uppercase() }
        if (ecart == 0L) return "$nom, c'est aujourd'hui."
        return when (t.sorte) {
            Sorte.ECART -> if (ecart > 0) "On sera ${dire(t.date, jour)}." else "On était ${dire(t.date, jour)}."
            Sorte.SEMAINE -> "$nom, c'est le ${dire(t.date, jour).substringAfter(' ')}."
            // Il a la date, il demande le jour.
            Sorte.DATE -> "$nom ${if (ecart > 0) "tombe" else "tombait"} un ${JOURS[t.date.dayOfWeek.value - 1]}."
            Sorte.FETE -> "$nom, " + when (ecart) {
                1L -> "c'est demain, ${dire(t.date, jour)}."
                -1L -> "c'était hier, ${dire(t.date, jour)}."
                else -> if (ecart > 0) "c'est ${dire(t.date, jour)}, dans ${n(ecart, "jour")}." else "c'était ${dire(t.date, jour)}."
            }
        }
    }

    private fun attente(t: Trouvee, jour: LocalDate, unite: String): String {
        val nom = t.nom.replaceFirstChar { it.uppercase() }
        val jours = ChronoUnit.DAYS.between(jour, t.date)
        if (jours == 0L) return "$nom, c'est aujourd'hui."
        if (jours == 1L) return "$nom, c'est demain."
        val (a, b) = if (jours > 0) jour to t.date else t.date to jour
        val total = ChronoUnit.DAYS.between(a, b)
        val duree = when {
            unite.startsWith("semaine") && total >= 7 -> n(total / 7, "semaine") + if (total % 7 == 0L) "" else " et ${n(total % 7, "jour")}"
            unite == "mois" || unite == "temps" && total > 45 -> {
                val mois = ChronoUnit.MONTHS.between(a, b)
                val reste = ChronoUnit.DAYS.between(a.plusMonths(mois), b)
                if (mois == 0L) n(total, "jour") else "$mois mois" + if (reste == 0L) "" else " et ${n(reste, "jour")}"
            }
            unite.startsWith("dodo") || unite.startsWith("nuit") -> n(total, unite.trimEnd('s'))
            else -> n(total, "jour")
        }
        return if (jours > 0) "$nom, c'est dans $duree." else "$nom, c'était il y a $duree."
    }

    private fun n(valeur: Long, unite: String) = "$valeur $unite${if (valeur > 1) "s" else ""}"

    /** « samedi 25 décembre », avec l'année si ce n'est pas celle-ci. */
    private fun dire(d: LocalDate, jour: LocalDate) =
        "${JOURS[d.dayOfWeek.value - 1]} ${if (d.dayOfMonth == 1) "1er" else "${d.dayOfMonth}"} ${MOIS_DITS[d.monthValue - 1]}${if (d.year == jour.year) "" else " ${d.year}"}"

    // --- Trouver la date -------------------------------------------------------------

    private fun trouver(n: String, jour: LocalDate): Trouvee? {
        val an = ANNEE.find(n)?.let { m -> m.groupValues[1].toIntOrNull() ?: if ("prochaine" in m.value) jour.year + 1 else if ("derniere" in m.value) jour.year - 1 else jour.year }
        val passe = Regex("\\b(?:tombait|etait)\\b").containsMatchIn(n)

        /** L'année dite ; sinon la prochaine fois, ou la dernière s'il parle au passé. */
        fun choisir(quand: (Int) -> LocalDate?): LocalDate? = when {
            an != null -> quand(an)
            passe -> quand(jour.year)?.takeIf { it < jour } ?: quand(jour.year - 1)
            else -> quand(jour.year)?.takeIf { it >= jour } ?: quand(jour.year + 1)
        }
        fun avecAnnee(d: LocalDate) = if (d.year == jour.year) "" else " ${d.year}"

        FETES.firstNotNullOfOrNull { f -> f.motif.find(n)?.let { f to it } }?.let { (f, m) -> return choisir(f.quand)?.let { Trouvee(it, Sorte.FETE, f.nom, m.range) } }
        HEURE.find(n)?.let { m ->
            fun change(mois: Int) = listOf(jour.year, jour.year + 1).map { dernier(it, mois, DayOfWeek.SUNDAY) }.first { it >= jour }
            val d = if (m.value.endsWith("hiver")) change(10) else if (m.value.endsWith("ete")) change(3) else minOf(change(3), change(10))
            return Trouvee(d, Sorte.FETE, if (d.monthValue == 3) "le passage à l'heure d'été" else "le passage à l'heure d'hiver", m.range)
        }
        DATE.find(n)?.let { m ->
            val quel = m.groupValues[1].let { if (it == "premier") 1 else it.toInt() }
            val mois = MOIS.indexOf(m.groupValues[2]) + 1
            val d = choisir { a -> if (YearMonth.of(a, mois).isValidDay(quel)) LocalDate.of(a, mois, quel) else null } ?: return null
            return Trouvee(d, Sorte.DATE, "le ${if (quel == 1) "1er" else "$quel"} ${MOIS_DITS[mois - 1]}${avecAnnee(d)}", m.range)
        }
        DANS.find(n)?.let { m ->
            val combien = (if (m.groupValues[2].startsWith("un")) 1L else m.groupValues[2].toLong()) * if (m.groupValues[1] == "dans") 1 else -1
            val unite = m.groupValues[3]
            val d = when { unite.startsWith("jour") -> jour.plusDays(combien); unite.startsWith("semaine") -> jour.plusWeeks(combien); unite == "mois" -> jour.plusMonths(combien); else -> jour.plusYears(combien) }
            return Trouvee(d, Sorte.ECART, "", m.range)
        }
        JOUR_SEUL.find(n)?.let { m ->
            val quel = m.groupValues[1].toInt()
            if (quel == 0) return null
            val d = generateSequence(YearMonth.from(jour)) { it.plusMonths(1) }.filter { it.isValidDay(quel) }.map { it.atDay(quel) }.first { it >= jour }
            return Trouvee(d, Sorte.DATE, "le ${if (quel == 1) "1er" else "$quel"} ${MOIS_DITS[d.monthValue - 1]}", m.range)
        }
        SEMAINE_JOUR.find(n)?.let { m ->
            val d = jour.with(TemporalAdjusters.next(DayOfWeek.of(JOURS.indexOf(m.groupValues[1]) + 1)))
            return Trouvee(d, Sorte.SEMAINE, m.groupValues[1] + if (m.groupValues[2].isEmpty()) "" else " prochain", m.range)
        }
        return null
    }

    private fun nombres(norme: String): String = TextNormalizer.wordsToDigits(norme)
        // « deux mille vingt-sept » : les nombres en lettres s'arrêtent à 999.
        .replace(Regex("\\b(\\d) mille (\\d{1,3})\\b")) { "${it.groupValues[1].toInt() * 1000 + it.groupValues[2].toInt()}" }

    private val JOURS = listOf("lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi", "dimanche")
    private val MOIS = listOf("janvier", "fevrier", "mars", "avril", "mai", "juin", "juillet", "aout", "septembre", "octobre", "novembre", "decembre")
    private val MOIS_DITS = listOf("janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août", "septembre", "octobre", "novembre", "décembre")

    private const val LE = "(?:(?:le|la|l|les|au|du) )?"
    private val DATE = Regex("\\b$LE(\\d{1,2}|premier)(?: er)? (${MOIS.joinToString("|")})\\b")
    private val JOUR_SEUL = Regex("\\b(?:le|au) ([12]?\\d|3[01])(?: (?:du|de ce|ce) mois(?: ci)?)?(?= |$)(?! (?:heures?|h|jours?|minutes?|mille)\\b)")
    private val DANS = Regex("\\b(dans|il y a) (un|une|\\d{1,5}) (jours?|semaines?|mois|ans?|annees?)\\b")
    private val SEMAINE_JOUR = Regex("\\b$LE(${JOURS.joinToString("|")})( (?:prochain|qui vient|suivant))?\\b(?! (?:dernier|de|matin|soir))")
    private val ANNEE = Regex("\\b(?:(?:en |de )?((?:19|20)\\d\\d)|(?:de |d )?cette annee|(?:de )?l ?annee (?:prochaine|derniere))\\b")
    private val SEMAINE = Regex("(?:(?:on est|nous sommes)(?: en| a)? quelle semaine|(?:quelle semaine (?:on est|sommes nous)|quel est le )?numero de (?:la |cette )?semaine|quelle semaine (?:on est|sommes nous|est on)|c est (?:la )?quelle semaine)(?: de l annee)?(?: aujourd hui| actuellement)?")

    private class Fete(motif: String, val nom: String, val quand: (Int) -> LocalDate) {
        val motif = Regex("\\b$LE(?:(?:fete|jour|dimanche) de )?$LE(?:$motif)\\b")
    }

    private fun fixe(mois: Int, jour: Int): (Int) -> LocalDate = { LocalDate.of(it, mois, jour) }
    private fun dernier(annee: Int, mois: Int, j: DayOfWeek): LocalDate = LocalDate.of(annee, mois, 1).with(TemporalAdjusters.lastInMonth(j))
    private fun rang(annee: Int, mois: Int, rang: Int, j: DayOfWeek): LocalDate = LocalDate.of(annee, mois, 1).with(TemporalAdjusters.dayOfWeekInMonth(rang, j))
    private fun apresPaques(jours: Long): (Int) -> LocalDate = { paques(it).plusDays(jours) }

    /** Le calcul de Meeus : juste pour toutes les années du calendrier grégorien. */
    private fun paques(annee: Int): LocalDate {
        val a = annee % 19
        val b = annee / 100
        val c = annee % 100
        val h = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30
        val l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val s = h + l - 7 * m + 114
        return LocalDate.of(annee, s / 31, s % 31 + 1)
    }

    /** Les plus précises d'abord : « le lundi de Pâques » n'est pas « Pâques ». */
    private val FETES = listOf(
        Fete("(?:reveillon|veille) de noel", "le réveillon de Noël", fixe(12, 24)),
        Fete("reveillon du (?:31(?: decembre)?|nouvel an|jour de l an)|(?:saint|st) sylvestre", "le réveillon du Nouvel An", fixe(12, 31)),
        Fete("noel", "Noël", fixe(12, 25)),
        Fete("jour de l an|nouvel an|premier de l an", "le jour de l'An", fixe(1, 1)),
        Fete("chandeleur", "la Chandeleur", fixe(2, 2)),
        Fete("(?:saint|st) valentin", "la Saint-Valentin", fixe(2, 14)),
        Fete("(?:saint|st) patrick", "la Saint-Patrick", fixe(3, 17)),
        Fete("poisson d avril", "le poisson d'avril", fixe(4, 1)),
        Fete("fete du travail", "la fête du Travail", fixe(5, 1)),
        Fete("fete de la musique", "la fête de la Musique", fixe(6, 21)),
        Fete("fete nationale", "la fête nationale", fixe(7, 14)),
        Fete("assomption", "l'Assomption", fixe(8, 15)),
        Fete("halloween", "Halloween", fixe(10, 31)),
        Fete("toussaint", "la Toussaint", fixe(11, 1)),
        Fete("armistice", "l'Armistice", fixe(11, 11)),
        Fete("(?:saint|st) nicolas", "la Saint-Nicolas", fixe(12, 6)),
        Fete("mardi gras", "Mardi gras", apresPaques(-47)),
        Fete("vendredi saint", "le Vendredi saint", apresPaques(-2)),
        Fete("lundi de paques", "le lundi de Pâques", apresPaques(1)),
        Fete("paques", "Pâques", apresPaques(0)),
        Fete("ascension", "l'Ascension", apresPaques(39)),
        Fete("lundi de (?:la )?pentecote", "le lundi de Pentecôte", apresPaques(50)),
        Fete("pentecote", "la Pentecôte", apresPaques(49)),
        Fete("fete des grands? meres", "la fête des Grands-mères") { rang(it, 3, 1, DayOfWeek.SUNDAY) },
        // Le dernier dimanche de mai, sauf si c'est la Pentecôte : alors le premier de juin.
        Fete("fete des meres", "la fête des Mères") { a -> dernier(a, 5, DayOfWeek.SUNDAY).let { if (it == paques(a).plusDays(49)) it.plusWeeks(1) else it } },
        Fete("fete des peres", "la fête des Pères") { rang(it, 6, 3, DayOfWeek.SUNDAY) },
        Fete("black ?friday", "le Black Friday") { rang(it, 11, 4, DayOfWeek.THURSDAY).plusDays(1) }
    )

    private val HEURE = Regex("\\b(?:(?:le )?(?:prochain )?changement d heure|(?:on )?change(?:r)? (?:d heure|l heure)|(?:passage a )?l heure d (?:ete|hiver))\\b")

    private val UNITE = Regex("\\b(jours?|semaines?|mois|temps|dodos?|nuits?)\\b")
    private val QUEL_JOUR = Regex("\\b(?:quels? jours?|quelle date|le combien|quand|un quoi)\\b")
    private val CONNUS = (
        "# quel quels quelle jour jours date semaine semaines mois temps combien dodo dodos nuit nuits dans avant d de du ici jusqu a au pour la le l les c est ce ca cela il y en on que qu " +
            "sera serons nous sommes etait etions tombe tombera tombait tombent quand reste restent t encore moi dis dire me sais tu peux donne un quoi comme exactement exacte precisement arrive arrivera separe separent deja alors et prochain prochaine aujourd hui depuis maintenant"
        ).split(' ').toSet()
    private const val MAX_MOTS = 18
}
