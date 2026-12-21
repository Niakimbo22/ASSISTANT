package com.nico.assistant.tts.naturelle

import kotlin.math.sqrt

/**
 * Mémoire du volume de ce qui a été envoyé au haut-parleur, par tranches de 20 ms : on sait
 * ainsi, à tout instant, à quel point Talos parle fort.
 */
class NiveauxJoues {

    private val tranches = FloatArray(TRANCHES)
    private var pas = 882
    private var somme = 0.0
    private var compte = 0

    @Volatile
    var ecrits = 0L
        private set

    @Synchronized
    fun vider(frequence: Int) {
        pas = frequence / 50
        tranches.fill(0f)
        ecrits = 0L
        somme = 0.0
        compte = 0
    }

    @Synchronized
    fun ajouter(onde: FloatArray, debut: Int, n: Int) {
        for (i in debut until debut + n) {
            somme += onde[i] * onde[i]
            compte++
            ecrits++
            if (compte == pas) {
                tranches[(((ecrits - 1) / pas) % TRANCHES).toInt()] = sqrt(somme / compte).toFloat()
                somme = 0.0
                compte = 0
            }
        }
    }

    /** Volume le plus fort autour de l'échantillon [tete] : les [fenetreMs] d'avant, et un peu après. */
    @Synchronized
    fun maximum(tete: Long, fenetreMs: Int): Float {
        val fin = tete / pas + 2
        val debut = (fin - fenetreMs / 20 - 2).coerceAtLeast(0)
        val dernier = ecrits / pas - 1
        var max = 0f
        for (t in debut..minOf(fin, dernier)) if (t > dernier - TRANCHES) max = maxOf(max, tranches[(t % TRANCHES).toInt()])
        return max
    }

    private companion object {
        /** 20 s : bien plus que ce que la piste audio peut avoir d'avance. */
        const val TRANCHES = 1000
    }
}
