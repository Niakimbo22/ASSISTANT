package com.nico.assistant.core.interruption

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Décide si quelqu'un parle par-dessus Talos. Le micro entend aussi le haut-parleur, et l'écho de
 * Talos est une voix : un détecteur de voix seul se déclencherait tout seul. On apprend donc à
 * quel point le micro capte Talos (son « gain d'écho »), et on ne réagit que si le micro reçoit
 * nettement plus que cet écho. Logique pure, une trame de 32 ms à la fois.
 */
class DetecteurInterruption(
    private val margeDb: Float = 6f,
    private val seuilVoix: Float = 0.6f
) {
    /** Volume capté pour un volume joué de 1. Au départ, on suppose le pire. */
    private var gain = GAIN_MAX
    private val rapports = ArrayDeque<Float>()
    private var bruit = Float.NaN
    private var trames = 0
    private var avecSon = 0

    /** De combien (dB) la dernière trame dépassait l'écho de Talos et le bruit de fond. */
    var exces = 0f
        private set

    /** Repart de zéro après une fausse alerte, sans oublier l'écho déjà appris. */
    fun oublier() = recentes.clear()

    /** Dernières trames : vrai si une voix y dépassait l'écho. */
    private val recentes = ArrayDeque<Boolean>()

    /**
     * @param micro volume du micro (0..1)
     * @param joue volume du haut-parleur (0..1), au plus fort des dernières 300 ms
     * @param voix probabilité que la trame contienne une voix (0..1)
     * @return vrai quand il faut couper Talos
     */
    fun trame(micro: Float, joue: Float, voix: Float): Boolean {
        trames++
        if (joue <= SILENCE) {
            bruit = if (bruit.isNaN() || micro < bruit) micro else bruit + 0.02f * (micro - bruit)
        }
        val fond = if (bruit.isNaN()) BRUIT_MIN else max(bruit, BRUIT_MIN)
        exces = 20 * log10(max(micro, 1e-6f) / (gain * joue + fond))

        // On n'apprend que sur les passages bien audibles : ailleurs, le rapport ne veut rien dire.
        if (joue > AUDIBLE) {
            avecSon++
            // Une trame qui dépasse l'écho est sans doute une voix : elle compte peu, mais elle
            // compte, sinon un volume monté en cours de route couperait Talos sans fin.
            if (avecSon <= APPRENTISSAGE || exces < margeDb || trames % 8 == 0) {
                rapports.addLast((max(micro - fond, 0f) / joue).coerceAtMost(GAIN_MAX))
                if (rapports.size > MEMOIRE) rapports.removeFirst()
            }
            gain = rapports.sorted()[((rapports.size - 1) * 0.9f).roundToInt()]
        }

        recentes.addLast(avecSon > APPRENTISSAGE && voix >= seuilVoix && exces >= margeDb)
        if (recentes.size > FENETRE) recentes.removeFirst()
        return recentes.count { it } >= NECESSAIRES
    }

    companion object {
        /** 32 ms à 16 kHz, la trame de Silero VAD. */
        const val TRAME = 512

        /** ~320 ms de Talos avant de pouvoir le couper à la voix. */
        private const val APPRENTISSAGE = 10
        private const val MEMOIRE = 45
        internal const val FENETRE = 9

        /** ~220 ms de parole : une toux, un choc ou un bout d'écho ne suffisent pas. */
        internal const val NECESSAIRES = 7
        private const val SILENCE = 0.004f
        private const val AUDIBLE = 0.03f
        private const val BRUIT_MIN = 0.0012f
        private const val GAIN_MAX = 4f
    }
}
