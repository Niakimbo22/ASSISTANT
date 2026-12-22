package com.nico.assistant.ia

/** Apprendre à connaître l'utilisateur petit à petit : une petite question par jour, pas plus. */
object Curiosite {

    private const val ECART_MS = 20 * 3_600_000L

    private val THEMES = listOf(
        "les gens qui comptent pour lui", "la musique qu'il écoute", "ce qu'il fait de ses journées", "ses passions",
        "un projet en cours", "ce qu'il aime manger", "ses habitudes du matin", "ce qu'il regarde ou à quoi il joue",
        "ses animaux", "ce que tu pourrais faire de plus pour lui"
    )

    fun theme(r: ReglagesIa, maintenant: Long): String? =
        if (!r.curieux || maintenant - r.derniereCuriosite < ECART_MS) null else THEMES[Math.floorMod(r.themeCuriosite, THEMES.size)]

    fun noter(r: ReglagesIa, maintenant: Long) {
        r.derniereCuriosite = maintenant
        r.themeCuriosite += 1
    }
}
