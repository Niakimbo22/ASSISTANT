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
     * court, moins une même voix se ressemble : le repère monte avec la durée. Mesuré sur dix voix
     * de synthèse, avec un reste d'écho : au réglage par défaut, 0,8 s de parole suffit à
     * reconnaître la bonne personne neuf fois sur dix, et une autre passe environ deux fois sur cent.
     */
    fun parLaVoix(ressemblance: Float, secondes: Float): Float {
        val repere = when {
            secondes <= 0.5f -> 0.34f
            secondes <= 0.8f -> 0.34f + (secondes - 0.5f) / 0.3f * 0.09f
            secondes <= 1.1f -> 0.43f + (secondes - 0.8f) / 0.3f * 0.03f
            else -> 0.46f
        }
        return (DEFAUT + (ressemblance - repere) * 2.5f).coerceIn(0f, 0.99f)
    }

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
