package com.nico.assistant.core.ecoute

import kotlin.math.exp
import kotlin.math.ln

/** Ce que le réseau retient de ce qu'il a déjà écrit. */
class Memoire(val a: FloatArray, val b: FloatArray)

/** L'avis du réseau à un instant, pour un début de phrase : une note par morceau, puis une par durée. */
class Avis(val notes: FloatArray, val memoire: Memoire)

/** Le réseau qui écrit, derrière une interface : la recherche se teste sans ses 650 Mo. */
interface Plume {
    val instants: Int
    val memoireVide: Memoire

    /** @param derniers pour chaque début de phrase, son dernier morceau (ou le silence) et sa mémoire */
    fun lire(instant: Int, derniers: List<Pair<Int, Memoire>>): List<Avis>
}

/**
 * Cherche la phrase la plus probable en gardant plusieurs débuts en parallèle, au lieu de trancher à
 * chaque bout de mot : « appel à », « appelle »… la suite de la phrase départage. C'est aussi ce qui
 * laisse aux [NomsAttendus] le temps de se confirmer.
 */
class Faisceau(private val morceaux: Morceaux, private val noms: NomsAttendus? = null, private val largeur: Int = LARGEUR) {

    /** Une suite de morceaux partagée entre les débuts de phrase qui en viennent. */
    private class Ecrit(val avant: Ecrit?, val jeton: Int) {
        val cle: Long = (avant?.cle ?: 7L) * 1_000_003L + jeton + 1
        fun liste(): List<Int> = ArrayDeque<Int>().also { l ->
            var e: Ecrit? = this
            while (e != null) { l.addFirst(e.jeton); e = e.avant }
        }
    }

    private class Debut(val ecrit: Ecrit?, val memoire: Memoire, val son: Float, val noeud: Int, val bonus: Float) {
        val cle: Long get() = ecrit?.cle ?: 0L
        val total: Float get() = son + bonus
    }

    /** @return les phrases possibles, la meilleure d'abord */
    fun chercher(plume: Plume): List<String> {
        val fin = plume.instants
        val aVenir = Array(fin + 1) { ArrayList<Debut>() }
        aVenir[0] += Debut(null, plume.memoireVide, 0f, 0, 0f)
        for (t in 0 until fin) {
            var ici: List<Debut> = aVenir[t]
            var tours = 0
            while (ici.isNotEmpty() && tours++ < TOURS) {
                val gardes = garder(ici)
                val avis = plume.lire(t, gardes.map { (it.ecrit?.jeton ?: morceaux.silence) to it.memoire })
                val surPlace = ArrayList<Debut>()
                gardes.forEachIndexed { i, d -> prolonger(d, avis[i], t, fin, aVenir, surPlace) }
                ici = surPlace
            }
        }
        val meilleurs = HashMap<Long, Pair<Ecrit?, Float>>()
        for (d in aVenir[fin]) {
            val v = d.total - (noms?.perte(d.noeud) ?: 0f)
            if (v > (meilleurs[d.cle]?.second ?: Float.NEGATIVE_INFINITY)) meilleurs[d.cle] = d.ecrit to v
        }
        return meilleurs.values.sortedByDescending { it.second }.map { morceaux.texte(it.first?.liste().orEmpty()) }.filter { it.isNotEmpty() }.distinct()
    }

    /** Le même texte n'est gardé qu'une fois, et les débuts trop loin du meilleur sont abandonnés. */
    private fun garder(tous: List<Debut>): List<Debut> {
        val uniques = HashMap<Long, Debut>()
        for (d in tous) if (d.total > (uniques[d.cle]?.total ?: Float.NEGATIVE_INFINITY)) uniques[d.cle] = d
        val tries = uniques.values.sortedByDescending { it.total }.take(largeur)
        return tries.filter { it.total > tries[0].total - ECART }
    }

    private fun prolonger(d: Debut, avis: Avis, t: Int, fin: Int, aVenir: Array<ArrayList<Debut>>, surPlace: ArrayList<Debut>) {
        val notes = avis.notes
        val n = morceaux.nombre
        val silence = morceaux.silence
        var haut = Float.NEGATIVE_INFINITY
        for (k in 0 until n) if (morceaux.permis[k] && notes[k] > haut) haut = notes[k]
        var somme = 0.0
        for (k in 0 until n) if (morceaux.permis[k] && notes[k] > haut - 20f) somme += exp((notes[k] - haut).toDouble())
        val base = haut + ln(somme).toFloat()

        // Combien d'instants sauter : le réseau le dit en même temps que le morceau.
        var duree = 0
        var dureeSilence = 1
        var hautD = Float.NEGATIVE_INFINITY
        for (j in 0 until notes.size - n) {
            if (notes[n + j] > notes[n + duree]) duree = j
            if (j > 1 && notes[n + j] > notes[n + dureeSilence]) dureeSilence = j
            if (notes[n + j] > hautD) hautD = notes[n + j]
        }
        var sommeD = 0.0
        for (j in 0 until notes.size - n) sommeD += exp((notes[n + j] - hautD).toDouble())
        val baseD = hautD + ln(sommeD).toFloat()

        aVenir[minOf(fin, t + dureeSilence)] += Debut(d.ecrit, d.memoire, d.son + notes[silence] - base + notes[n + dureeSilence] - baseD, d.noeud, d.bonus)

        // Les morceaux qui sonnent le mieux, et ceux qui continuent un mot attendu.
        val attendus = noms?.suites(d.noeud).orEmpty()
        val rendu = noms?.perte(d.noeud) ?: 0f
        val choix = ArrayList<Triple<Int, Float, NomsAttendus.Suite?>>(largeur * 2)
        fun proposer(k: Int, suite: NomsAttendus.Suite?) {
            val note = notes[k] - base + (suite?.gain ?: -rendu)
            if (choix.size < largeur) choix += Triple(k, note, suite)
            else {
                var pire = 0
                for (i in 1 until choix.size) if (choix[i].second < choix[pire].second) pire = i
                if (note > choix[pire].second) choix[pire] = Triple(k, note, suite)
            }
        }
        val seuil = base - AU_SON
        for (k in 0 until silence) if (notes[k] > seuil && morceaux.permis[k] && k !in attendus) proposer(k, null)
        for ((k, suite) in attendus) if (notes[k] > base - ATTENDU) proposer(k, suite)
        for ((k, _, suite) in choix) {
            val suivant = Debut(
                Ecrit(d.ecrit, k), avis.memoire, d.son + notes[k] - base + notes[n + duree] - baseD,
                suite?.noeud ?: 0, d.bonus + (suite?.gain ?: -rendu)
            )
            if (duree == 0) surPlace += suivant else aVenir[minOf(fin, t + duree)] += suivant
        }
    }

    companion object {
        const val LARGEUR = 5

        /** Au plus tant de morceaux au même instant. */
        private const val TOURS = 4

        /** En logarithme : un début mille fois moins probable que le meilleur ne le rattrapera pas. */
        private const val ECART = 10f
        private const val AU_SON = 8f

        /** Un mot attendu peut être proposé même s'il sonne un peu moins bien. */
        private const val ATTENDU = 9f
    }
}
