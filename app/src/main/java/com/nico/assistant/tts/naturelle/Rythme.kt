package com.nico.assistant.tts.naturelle

import kotlin.math.abs

/**
 * Les silences entre deux morceaux de voix. Le modèle en laisse au début et à la fin, plus ou moins
 * longs d'une fois à l'autre : on les retire, et la ponctuation décide de la pause. Fonctions pures.
 */
internal object Rythme {

    /** En dessous, une phrase dite seule sonne hachée : « Oui. », « Bien sûr. ». */
    const val TROP_COURT = 16

    /** Ce qui se dit d'un même souffle, en caractères. Au-delà, la voix se perd. */
    const val SOUFFLE = 170

    private const val AVANT_MS = 15
    private const val APRES_MS = 45

    /** Silence à laisser après [morceau], en millisecondes. */
    fun pauseApres(morceau: String): Int = when (morceau.trimEnd(' ', '"', '»', ')').lastOrNull()) {
        ',' -> 90
        ';', ':' -> 160
        '?', '!' -> 300
        else -> 260
    }

    /** [onde] sans ses silences de bord ; un souffle ou une consonne finale restent. */
    fun rogner(onde: FloatArray, frequence: Int): FloatArray {
        val pas = frequence / 200
        if (onde.size < pas * 4) return onde
        val seuil = onde.maxOf { abs(it) } * SEUIL
        fun sonne(bloc: Int) = (bloc * pas until minOf(onde.size, (bloc + 1) * pas)).any { abs(onde[it]) > seuil }
        val blocs = (onde.size + pas - 1) / pas
        val debut = (0 until blocs).firstOrNull(::sonne) ?: return onde
        val fin = (blocs - 1 downTo debut).first(::sonne)
        return onde.copyOfRange(
            (debut * pas - frequence * AVANT_MS / 1000).coerceAtLeast(0),
            ((fin + 1) * pas + frequence * APRES_MS / 1000).coerceAtMost(onde.size)
        )
    }

    private const val SEUIL = 0.012f
}
