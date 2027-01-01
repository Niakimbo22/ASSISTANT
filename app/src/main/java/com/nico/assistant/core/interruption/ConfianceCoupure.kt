package com.nico.assistant.core.interruption

import com.nico.assistant.ia.ReglagesIa

/**
 * À quel point on est sûr que c'est bien l'utilisateur qui coupe la parole à Talos, de 0 à 1.
 * Dehors, tout le monde parle : entendre une voix ne suffit pas.
 */
object ConfianceCoupure {
    const val DEFAUT = 0.7f
    const val MIN = 0.4f
    const val MAX = 0.95f

    /**
     * Voix apprise : ressemblance entre ce qui vient d'être dit et sa voix. Plus l'extrait est
     * court, moins une même voix se ressemble : le repère monte avec la durée. Mesuré sur 18 vrais
     * lecteurs français (01/01/2027), Talos en pause : au réglage par défaut, 0,4 s de parole suffit à
     * reconnaître la bonne personne huit fois sur dix, 0,8 s neuf fois sur dix, et une autre passe
     * sept puis deux fois sur cent. Mieux vaut s'arrêter pour rien, et reprendre, que l'ignorer.
     */
    fun parLaVoix(ressemblance: Float, secondes: Float): Float {
        val (avant, apres) = REPERES.zipWithNext().firstOrNull { secondes <= it.second.first } ?: (REPERES.last() to REPERES.last())
        val part = if (apres == avant) 0f else ((secondes - avant.first) / (apres.first - avant.first)).coerceAtLeast(0f)
        val repere = avant.second + part * (apres.second - avant.second)
        return (DEFAUT + (ressemblance - repere) * 2.5f).coerceIn(0f, 0.99f)
    }

    private val REPERES = listOf(0.35f to 0.20f, 0.5f to 0.27f, 0.65f to 0.33f, 0.8f to 0.38f, 1.1f to 0.40f, 1.5f to 0.44f)

    /** Voix pas encore apprise : il ne reste que la distance. Celui qui tient le téléphone est plus fort. */
    fun parLeVolume(excesDb: Float): Float = (0.5f + (excesDb - 6f) * 0.0375f).coerceIn(0f, 0.95f)
}

/** Les dernières tentatives de coupure, avec leur taux : de quoi régler sans deviner. */
object JournalCoupures {
    data class Ligne(val quand: Long, val confiance: Float, val coupe: Boolean)

    private const val MAX = 5

    @Synchronized
    fun noter(reglages: ReglagesIa, confiance: Float, coupe: Boolean, quand: Long = System.currentTimeMillis()) {
        reglages.journalCoupures = (listOf(Ligne(quand, confiance, coupe)) + lire(reglages)).take(MAX)
            .joinToString(";") { "${it.quand},${it.confiance},${it.coupe}" }
    }

    fun lire(reglages: ReglagesIa): List<Ligne> = reglages.journalCoupures.split(';').mapNotNull { l ->
        val p = l.split(',')
        runCatching { Ligne(p[0].toLong(), p[1].toFloat(), p[2].toBooleanStrict()) }.getOrNull()
    }
}
