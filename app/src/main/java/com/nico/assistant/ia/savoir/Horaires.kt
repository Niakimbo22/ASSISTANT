package com.nico.assistant.ia.savoir

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale

/** Les jours fériés de France : ce jour-là, les horaires habituels ne prouvent rien. */
object JoursFeries {

    fun nom(date: LocalDate): String? = when (date.monthValue to date.dayOfMonth) {
        1 to 1 -> "le jour de l'an"
        5 to 1 -> "le 1er mai"
        5 to 8 -> "le 8 mai"
        7 to 14 -> "le 14 juillet"
        8 to 15 -> "le 15 août"
        11 to 1 -> "la Toussaint"
        11 to 11 -> "le 11 novembre"
        12 to 25 -> "Noël"
        else -> when (date) {
            paques(date.year).plusDays(1) -> "le lundi de Pâques"
            paques(date.year).plusDays(39) -> "l'Ascension"
            paques(date.year).plusDays(50) -> "le lundi de Pentecôte"
            else -> null
        }
    }

    /** Le 1er janvier, le 1er mai et Noël : ces jours-là, presque tous les magasins ferment. */
    fun toutFerme(date: LocalDate): Boolean = (date.monthValue to date.dayOfMonth) in setOf(1 to 1, 5 to 1, 12 to 25)

    /** Calcul de Meeus, valable pour tout le calendrier grégorien. */
    internal fun paques(annee: Int): LocalDate {
        val a = annee % 19
        val b = annee / 100
        val c = annee % 100
        val h = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30
        val l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val n = h + l - 7 * m + 114
        return LocalDate.of(annee, n / 31, n % 31 + 1)
    }
}

/**
 * Les horaires d'OpenStreetMap (« Mo-Th 11:00-23:00; Fr-Su 11:00-24:00; PH off »). On lit les formes
 * courantes ; le reste (saisons, semaines, « sur rendez-vous ») vaut « inconnu », jamais une supposition.
 */
class Horaires private constructor(private val regles: List<Regle>, private val toujours: Boolean) {

    /** @param plages minutes depuis minuit ; au-delà de 1440, c'est le lendemain. Vide : fermé. */
    private data class Regle(val jours: Set<DayOfWeek>, val ferie: Boolean, val plages: List<IntRange>)

    /** @param surs faux un jour férié, quand la fiche ne dit rien de ces jours-là */
    data class Etat(val ouvert: Boolean, val change: LocalDateTime?, val surs: Boolean)

    private fun plages(date: LocalDate): List<IntRange> {
        if (JoursFeries.nom(date) != null) regles.lastOrNull { it.ferie }?.let { return it.plages }
        return regles.lastOrNull { date.dayOfWeek in it.jours }?.plages.orEmpty()
    }

    fun etat(maintenant: LocalDateTime): Etat {
        if (toujours) return Etat(true, null, true)
        val jour = maintenant.toLocalDate()
        val surs = JoursFeries.nom(jour) == null || regles.any { it.ferie }
        // Depuis hier soir jusqu'à dans une semaine, en recollant ce qui se touche (… 24:00 puis 00:00 …).
        val ouvertures = mutableListOf<Pair<LocalDateTime, LocalDateTime>>()
        for (i in -1L..7L) {
            val d = jour.plusDays(i)
            plages(d).sortedBy { it.first }.forEach { p ->
                val debut = d.atStartOfDay().plusMinutes(p.first.toLong())
                val fin = d.atStartOfDay().plusMinutes(p.last.toLong())
                val avant = ouvertures.lastOrNull()
                if (avant != null && !debut.isAfter(avant.second)) ouvertures[ouvertures.lastIndex] = avant.first to maxOf(avant.second, fin) else ouvertures += debut to fin
            }
        }
        val ici = ouvertures.firstOrNull { !maintenant.isBefore(it.first) && maintenant.isBefore(it.second) }
        return if (ici != null) Etat(true, ici.second, surs) else Etat(false, ouvertures.firstOrNull { it.first.isAfter(maintenant) }?.first, surs)
    }

    /** « ouvert, ferme à 23 h » */
    fun enTexte(maintenant: LocalDateTime): String {
        val e = etat(maintenant)
        val quand = e.change?.let { c ->
            val heure = if (c.minute == 0) "${c.hour} h" else "${c.hour} h %02d".format(c.minute)
            val jours = c.toLocalDate().toEpochDay() - maintenant.toLocalDate().toEpochDay()
            val minuit = c.hour == 0 && c.minute == 0
            when {
                minuit && jours == 1L -> "à minuit"
                jours == 0L || jours == 1L && e.ouvert && c.hour < 6 -> "à $heure"
                jours == 1L -> "demain à $heure"
                else -> "${c.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.FRENCH)} à $heure"
            }
        }
        return when {
            e.ouvert && quand == null -> "ouvert 24 h sur 24"
            e.ouvert -> "ouvert, ferme $quand"
            quand == null -> "fermé"
            else -> "fermé, ouvre $quand"
        }
    }

    companion object {
        private val JOURS = listOf("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su")
        private const val J = "(?:Mo|Tu|We|Th|Fr|Sa|Su|PH|SH)"
        private val SUITE = Regex("(?<=\\d|off|closed),\\s*(?=$J)")
        private val REGLE = Regex("(?:($J(?:\\s*[-,]\\s*$J)*)\\s*:?\\s*)?(off|closed|\\d{1,2}:\\d{2}\\s*-\\s*\\d{1,2}:\\d{2}(?:\\s*,\\s*\\d{1,2}:\\d{2}\\s*-\\s*\\d{1,2}:\\d{2})*)?")
        private val PLAGE = Regex("(\\d{1,2}):(\\d{2})\\s*-\\s*(\\d{1,2}):(\\d{2})")

        /** @return `null` si on n'est pas sûr de bien lire */
        fun lire(brut: String): Horaires? {
            val propre = brut.replace(Regex("\"[^\"]*\""), "").trim().trimEnd(';')
            if (propre.isEmpty()) return null
            if (propre == "24/7") return Horaires(emptyList(), true)
            val regles = propre.split(';').flatMap { it.split(SUITE) }.map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { morceau ->
                val m = REGLE.matchEntire(morceau) ?: return null
                val (jours, heures) = m.destructured
                if (heures.isEmpty()) return null
                val cites = jours.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                // Les vacances scolaires ne changent rien à la règle générale.
                if (cites.isNotEmpty() && cites.all { it == "SH" }) return@mapNotNull null
                val plages = PLAGE.findAll(heures).map { p ->
                    val (h1, m1, h2, m2) = p.destructured
                    val debut = h1.toInt() * 60 + m1.toInt()
                    val fin = h2.toInt() * 60 + m2.toInt()
                    debut..(if (fin <= debut) fin + 1440 else fin)
                }.toList()
                Regle(if (cites.isEmpty()) DayOfWeek.entries.toSet() else cites.flatMap { jours(it) ?: return null }.toSet(), "PH" in cites, plages)
            }
            return if (regles.isEmpty()) null else Horaires(regles, false)
        }

        private fun jours(cite: String): List<DayOfWeek>? {
            if (cite == "PH" || cite == "SH") return emptyList()
            val bornes = cite.split('-').map { JOURS.indexOf(it.trim()) }
            if (bornes.any { it < 0 }) return null
            val (a, b) = bornes.first() to bornes.last()
            // « Sa-Mo » passe par dimanche.
            return (0..Math.floorMod(b - a, 7)).map { DayOfWeek.of((a + it) % 7 + 1) }
        }
    }
}
