package com.nico.assistant.core.wake

import com.nico.assistant.prefs.Prefs

/** Les derniers réveils avec leur confiance : de quoi choisir le bon réglage au lieu de deviner. */
object JournalReveils {

    enum class Suite { REVEIL, RIEN, REFUS }

    data class Ligne(val quand: Long, val confiance: Float, val suite: Suite)

    private const val MAX = 6

    @Synchronized
    fun noter(prefs: Prefs, confiance: Float, reveille: Boolean, quand: Long = System.currentTimeMillis()) =
        ecrire(prefs, listOf(Ligne(quand, confiance, if (reveille) Suite.REVEIL else Suite.REFUS)) + lire(prefs))

    /** Réveillé, et personne n'a parlé : c'était sans doute pour rien. */
    @Synchronized
    fun pourRien(prefs: Prefs) {
        val lignes = lire(prefs)
        val i = lignes.indexOfFirst { it.suite != Suite.REFUS }
        if (i >= 0) ecrire(prefs, lignes.mapIndexed { j, l -> if (j == i) l.copy(suite = Suite.RIEN) else l })
    }

    fun lire(prefs: Prefs): List<Ligne> = prefs.journalReveils.split(';').mapNotNull { l ->
        val p = l.split(',')
        runCatching { Ligne(p[0].toLong(), p[1].toFloat(), Suite.valueOf(p[2])) }.getOrNull()
    }

    private fun ecrire(prefs: Prefs, lignes: List<Ligne>) {
        prefs.journalReveils = lignes.take(MAX).joinToString(";") { "${it.quand},${it.confiance},${it.suite}" }
    }
}
