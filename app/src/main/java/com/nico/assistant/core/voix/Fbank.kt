package com.nico.assistant.core.voix

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin

/**
 * Spectrogramme mel façon Kaldi (80 bandes, trames de 25 ms toutes les 10 ms), l'entrée attendue
 * par le modèle qui reconnaît les personnes. Chaque bande est centrée sur sa moyenne : le volume
 * et le micro comptent peu. Fonction pure, comparée à la référence Python dans les tests.
 */
object Fbank {
    const val BANDES = 80
    private const val FREQUENCE = 16_000
    private const val TRAME = 400
    private const val PAS = 160
    private const val FFT = 512
    private const val EPSILON = 1.1920929e-7f

    private val fenetre = FloatArray(TRAME) { (0.54 - 0.46 * cos(2 * PI * it / (TRAME - 1))).toFloat() }

    private fun mel(f: Double) = 1127.0 * ln(1.0 + f / 700.0)

    /** Pour chaque bande : premier point de la FFT concerné, puis les poids. */
    private val filtres: List<Pair<Int, FloatArray>> = run {
        val bas = mel(20.0)
        val pas = (mel(FREQUENCE / 2.0) - bas) / (BANDES + 1)
        List(BANDES) { b ->
            val gauche = bas + b * pas
            val centre = gauche + pas
            val droite = centre + pas
            val points = (0 until FFT / 2).filter { mel(it * FREQUENCE.toDouble() / FFT).let { m -> m > gauche && m < droite } }
            (points.firstOrNull() ?: 0) to FloatArray(points.size) {
                val m = mel(points[it] * FREQUENCE.toDouble() / FFT)
                (if (m <= centre) (m - gauche) / pas else (droite - m) / pas).toFloat()
            }
        }
    }

    /** @return les trames à la suite ([BANDES] valeurs chacune), vide si l'audio est trop court */
    fun calculer(audio: ShortArray): FloatArray {
        val n = if (audio.size < TRAME) 0 else 1 + (audio.size - TRAME) / PAS
        val sortie = FloatArray(n * BANDES)
        val re = FloatArray(FFT)
        val im = FloatArray(FFT)
        for (t in 0 until n) {
            re.fill(0f)
            im.fill(0f)
            var moyenne = 0f
            for (i in 0 until TRAME) moyenne += audio[t * PAS + i]
            moyenne /= TRAME
            for (i in 0 until TRAME) re[i] = audio[t * PAS + i] - moyenne
            // Préaccentuation, de la fin vers le début pour lire les valeurs d'origine.
            for (i in TRAME - 1 downTo 1) re[i] -= 0.97f * re[i - 1]
            re[0] -= 0.97f * re[0]
            for (i in 0 until TRAME) re[i] *= fenetre[i]
            fft(re, im)
            for (b in 0 until BANDES) {
                val (debut, poids) = filtres[b]
                var e = 0f
                for (k in poids.indices) {
                    val i = debut + k
                    e += poids[k] * (re[i] * re[i] + im[i] * im[i])
                }
                sortie[t * BANDES + b] = ln(max(e, EPSILON))
            }
        }
        for (b in 0 until BANDES) {
            var m = 0f
            for (t in 0 until n) m += sortie[t * BANDES + b]
            m /= max(n, 1)
            for (t in 0 until n) sortie[t * BANDES + b] -= m
        }
        return sortie
    }

    private val cosinus = FloatArray(FFT / 2) { cos(2 * PI * it / FFT).toFloat() }
    private val sinus = FloatArray(FFT / 2) { sin(2 * PI * it / FFT).toFloat() }

    /** Transformée de Fourier sur place, de 512 points. */
    internal fun fft(re: FloatArray, im: FloatArray) {
        var j = 0
        for (i in 1 until FFT) {
            var bit = FFT shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j or bit
            if (i < j) {
                val x = re[i]; re[i] = re[j]; re[j] = x
                val y = im[i]; im[i] = im[j]; im[j] = y
            }
        }
        var taille = 2
        while (taille <= FFT) {
            val moitie = taille / 2
            val saut = FFT / taille
            for (d in 0 until FFT step taille) for (k in 0 until moitie) {
                val c = cosinus[k * saut]
                val s = -sinus[k * saut]
                val a = d + k
                val b = a + moitie
                val x = re[b] * c - im[b] * s
                val y = re[b] * s + im[b] * c
                re[b] = re[a] - x
                im[b] = im[a] - y
                re[a] += x
                im[a] += y
            }
            taille *= 2
        }
    }
}
