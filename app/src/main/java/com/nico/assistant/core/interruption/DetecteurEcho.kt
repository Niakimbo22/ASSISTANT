package com.nico.assistant.core.interruption

import com.nico.assistant.core.voix.Fbank
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Entend quelqu'un parler par-dessus la voix naturelle de Talos.
 *
 * On sait exactement ce que le haut-parleur joue. Pour chaque bande de sons, du grave à l'aigu, on
 * apprend donc combien le micro en récupère, et on prédit l'écho. Une voix s'entend dans les bandes
 * où Talos ne dit rien à cet instant, même plus faible que lui : comparer seulement les volumes,
 * comme avant, demandait de parler nettement plus fort que le haut-parleur.
 *
 * Logique pure, une trame de 32 ms à la fois.
 */
class DetecteurEcho(private val seuilDb: Float = 3.5f) {

    private val gains = FloatArray(BANDES) { 1f }
    private val rapports = Array(BANDES) { ArrayDeque<Float>() }
    private val jouees = ArrayDeque<FloatArray>()
    private val echo = FloatArray(BANDES)
    private var bruit: FloatArray? = null

    /** De combien dépassent d'ordinaire les bandes, quand Talos est seul : aucune prédiction n'est parfaite. */
    private val habituels = ArrayDeque<Float>()
    private val recentes = ArrayDeque<Boolean>()
    private var trames = 0
    private var audibles = 0

    /** De combien (dB) la dernière trame dépasse l'écho attendu. */
    var depassement = 0f
        private set

    /** De combien (dB) la dernière trame dépasse le bruit de la pièce. */
    var niveau = 0f
        private set

    /** Repart de zéro après une fausse alerte, sans oublier l'écho déjà appris. */
    fun oublier() = recentes.clear()

    /** Trop de fausses alertes : le volume a dû changer, l'écho se réapprend. */
    fun reapprendre() {
        oublier()
        rapports.forEach { it.clear() }
        habituels.clear()
        audibles = 0
    }

    /**
     * @param micro ce que le micro vient d'entendre, entre -1 et 1
     * @param joue ce que le haut-parleur jouait au même moment
     * @param voix probabilité que la trame contienne une voix (0..1)
     * @return vrai quand quelqu'un parle
     */
    fun trame(micro: FloatArray, joue: FloatArray, voix: Float): Boolean {
        trames++
        val m = bandes(micro)
        jouees.addLast(bandes(joue))
        if (jouees.size > TENUE) jouees.removeFirst()
        for (b in 0 until BANDES) echo[b] = max(jouees.maxOf { it[b] }, echo[b] * DECLIN)
        val fond = bruit?.also { for (b in 0 until BANDES) it[b] = if (m[b] < it[b]) it[b] * 0.7f + m[b] * 0.3f else it[b] * 1.01f } ?: m.copyOf().also { bruit = it }

        niveau = 10 * log10(m.average().toFloat() / (fond.average().toFloat() * 2 + 1e-9f))
        depassement = FloatArray(BANDES) { b -> (10 * log10(m[b] / (gains[b] * echo[b] + fond[b] * 2))).coerceIn(0f, 15f) }
            .sortedDescending().take(BANDES / 2).average().toFloat()

        val fort = echo.max()
        val depasse: Boolean
        if (fort > AUDIBLE) {
            audibles++
            val habituel = if (habituels.size < 10) 0f else habituels.sorted()[((habituels.size - 1) * 0.9f).roundToInt()]
            depasse = audibles > APPRENTISSAGE && depassement >= habituel + seuilDb
            // Une trame qui dépasse est sans doute une voix : elle compte peu, mais elle compte,
            // sinon un volume monté en cours de route l'arrêterait sans fin.
            if (!depasse || trames % 6 == 0) {
                for (b in 0 until BANDES) if (echo[b] > fort * 1e-3f) {
                    val r = rapports[b]
                    r.addLast((max(m[b] - fond[b], 0f) / echo[b]).coerceAtMost(GAIN_MAX))
                    if (r.size > MEMOIRE) r.removeFirst()
                    if (r.size >= 4) gains[b] = r.sorted()[((r.size - 1) * 0.85f).roundToInt()]
                }
                if (audibles > APPRENTISSAGE / 2) {
                    habituels.addLast(depassement)
                    if (habituels.size > MEMOIRE) habituels.removeFirst()
                }
            }
        } else depasse = depassement >= seuilDb

        recentes.addLast(depasse && voix >= 0.5f)
        if (recentes.size > FENETRE) recentes.removeFirst()
        return recentes.count { it } >= NECESSAIRES
    }

    private val re = FloatArray(TRAME)
    private val im = FloatArray(TRAME)

    /** L'énergie de chaque bande. */
    private fun bandes(x: FloatArray): FloatArray {
        for (i in 0 until TRAME) re[i] = x[i] * FENETRAGE[i]
        im.fill(0f)
        Fbank.fft(re, im)
        return FloatArray(BANDES) { b ->
            var e = 0f
            for (k in BORDS[b] until BORDS[b + 1]) e += re[k] * re[k] + im[k] * im[k]
            e / (BORDS[b + 1] - BORDS[b]) / TRAME + 1e-10f
        }
    }

    companion object {
        /** 32 ms à 16 kHz, la trame de Silero VAD. */
        const val TRAME = DetecteurInterruption.TRAME
        private const val BANDES = 16

        /** L'écho arrive avec un retard mal connu, puis traîne dans la pièce. */
        private const val TENUE = 5
        private const val DECLIN = 0.35f

        /** Une demi-seconde de Talos avant de pouvoir le couper à la voix. */
        private const val APPRENTISSAGE = 15
        private const val MEMOIRE = 60
        private const val FENETRE = 5

        /** ~100 ms de parole. Une fausse alerte ne coûte qu'une courte pause. */
        internal const val NECESSAIRES = 3
        private const val AUDIBLE = 1e-7f
        private const val GAIN_MAX = 30f

        private val FENETRAGE = FloatArray(TRAME) { (0.5 - 0.5 * cos(2 * PI * it / (TRAME - 1))).toFloat() }

        /** De 150 à 5 000 Hz, serrées dans les graves comme l'oreille. */
        private val BORDS: IntArray = run {
            fun mel(f: Double) = ln(1 + f / 700)
            val pas = (mel(5_000.0) - mel(150.0)) / BANDES
            val bruts = IntArray(BANDES + 1) { (700 * (exp(mel(150.0) + it * pas) - 1) / 16_000 * TRAME).roundToInt() }
            for (i in 1..BANDES) bruts[i] = max(bruts[i], bruts[i - 1] + 1)
            bruts
        }
    }
}
