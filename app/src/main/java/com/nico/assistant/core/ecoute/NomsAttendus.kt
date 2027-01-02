package com.nico.assistant.core.ecoute

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ln

/** @param enTete seulement au tout début d'une phrase, où il porte une majuscule : « Mets le », pas « … mais le » */
data class MotAttendu(val mot: String, val poids: Float, val enTete: Boolean = false)

/**
 * Les mots qu'on souffle à l'oreille du téléphone : ses contacts, ses applis, les ordres courants.
 * Un arbre dit, à chaque bout de mot écrit, si on est en train d'écrire l'un d'eux. Y avancer
 * rapporte un peu ; l'abandonner en route rend ce qui avait été gagné. Un mot entendu clairement
 * l'emporte donc toujours.
 *
 * Mesuré sur 120 phrases avec des prénoms variés : 67 prénoms bien écrits sans rien souffler, 104 avec.
 *
 * @param suites chaque mot, découpé par [Morceaux], et son poids
 */
class NomsAttendus(suites: List<Pair<IntArray, Float>>) {

    /** Le bout suivant d'un mot attendu : où il mène, et ce qu'il rapporte. */
    class Suite(val noeud: Int, val gain: Float)

    private val fils = arrayListOf(HashMap<Int, Int>())
    private val valeur = arrayListOf(0f)
    private val complet = arrayListOf(false)

    /** Quand la suite ne colle plus : le plus long mot attendu qui commence par la fin de celui-ci. */
    private val repli: IntArray
    private val connues = ConcurrentHashMap<Int, Map<Int, Suite>>()

    init {
        for ((jetons, poids) in suites) {
            var n = 0
            var v = 0f
            jetons.forEachIndexed { k, j ->
                // Plus on est avancé dans le mot, plus il est probable que ce soit lui.
                v += poids * (1f + ln(k + 1f))
                val suivant = fils[n][j]
                if (suivant == null) {
                    fils += HashMap<Int, Int>()
                    valeur += v
                    complet += false
                    fils[n][j] = fils.lastIndex
                    n = fils.lastIndex
                } else {
                    valeur[suivant] = maxOf(valeur[suivant], v)
                    n = suivant
                }
            }
            if (jetons.isNotEmpty()) complet[n] = true
        }
        repli = IntArray(fils.size)
        val file = ArrayDeque(fils[0].values)
        while (file.isNotEmpty()) {
            val n = file.removeFirst()
            for ((j, f) in fils[n]) {
                var e = repli[n]
                while (e != 0 && j !in fils[e]) e = repli[e]
                repli[f] = fils[e][j]?.takeIf { it != f } ?: 0
                file += f
            }
        }
    }

    val vide: Boolean get() = fils.size == 1

    /** Ce qu'il faut rendre en s'arrêtant ici : rien si le mot est entier. */
    fun perte(noeud: Int): Float = if (complet[noeud]) 0f else valeur[noeud]

    /** Tous les bouts attendus après [noeud]. Un bout qui n'y est pas ramène au départ et coûte [perte]. */
    fun suites(noeud: Int): Map<Int, Suite> = connues.getOrPut(noeud) {
        val r = HashMap<Int, Suite>()
        val rendu = perte(noeud)
        var n = noeud
        while (true) {
            for ((j, f) in fils[n]) if (j !in r) r[j] = Suite(f, valeur[f] - rendu)
            if (n == 0) break
            n = repli[n]
        }
        r
    }

    companion object {
        fun de(mots: List<MotAttendu>, morceaux: Morceaux) = NomsAttendus(
            mots.flatMap { m -> (if (m.enTete) setOf(m.mot) else setOf(m.mot, m.mot.lowercase())).map { morceaux.decouper(it) to m.poids } }.filter { it.first.isNotEmpty() }
        )
    }
}
