package com.nico.assistant.core.interruption

/**
 * Talos vient de se taire parce que quelqu'un a parlé : est-ce bien à lui qu'on s'adresse ? Comme il
 * ne fait plus de bruit, on entend bien mieux. Il rend la parole à celui qui l'a prise, ou reprend
 * sa phrase où il l'avait laissée. Logique pure, une trame de 32 ms à la fois.
 *
 * @param connue il a appris la voix de l'utilisateur : c'est elle qui décide, dès qu'il y en a assez
 */
internal class JugeCoupure(avant: List<ShortArray>, private val connue: Boolean, private val depassement: Float) {

    private val trames = avant.toMutableList()
    private val nettes = mutableListOf<ShortArray>()
    private val niveaux = mutableListOf<Float>()
    private var ecoulees = 0
    private var parlees = DetecteurEcho.NECESSAIRES
    private var silence = 0

    /** La meilleure confiance obtenue, pour le journal. */
    var meilleure = 0f

    /** Plus rien à attendre : il s'est tu, ou ça dure trop. */
    val fini get() = ecoulees >= MAX_TRAMES ||
        // « Attends, tu peux… » : après un mot trop court pour reconnaître la voix, la suite arrive souvent.
        silence >= if (connue && niveaux.size < COURT) SILENCE_COURT else SILENCE

    /** @return vrai s'il faut juger maintenant */
    fun trame(son: ShortArray, voix: Float, niveauDb: Float, depassementDb: Float): Boolean {
        ecoulees++
        trames += son
        // L'écho de sa dernière syllabe traîne encore un peu.
        val nette = ecoulees > TRAINE
        if (nette) nettes += son
        val parle = voix >= 0.5f && if (ecoulees > TRAINE + 2) niveauDb >= 6f else depassementDb >= 3f
        if (parle) {
            parlees++
            silence = 0
            if (nette) niveaux += niveauDb
        } else silence++
        return fini || parle && (if (connue) niveaux.size in PALIERS_VOIX else parlees in PALIERS)
    }

    /** Assez de sa voix, sans celle de Talos, pour la reconnaître. */
    val reconnaissable: Boolean get() = connue && niveaux.size >= if (fini) COURT else PALIERS_VOIX.first()
    val secondes: Float get() = niveaux.size * DetecteurEcho.TRAME / 16_000f
    fun parole(): ShortArray = coller(nettes.dropLast(silence))
    fun tout(): ShortArray = coller(trames)

    /** « Stop », trop court pour reconnaître une voix : il compte s'il est dit assez fort. */
    fun parLeVolume(): Float = ConfianceCoupure.parLeVolume(if (niveaux.size >= 3) niveaux.sorted()[niveaux.size / 2] - 2 else 4 + depassement)

    private fun coller(l: List<ShortArray>) = ShortArray(l.size * DetecteurEcho.TRAME) { l[it / DetecteurEcho.TRAME][it % DetecteurEcho.TRAME] }

    private companion object {
        const val TRAINE = 4
        const val SILENCE = 10
        const val SILENCE_COURT = 20
        const val MAX_TRAMES = 80

        /** Le moins qu'il faille pour comparer deux voix : 0,32 s. */
        const val COURT = 10

        /** 0,4 s, 0,6 s, 0,8 s, 1,1 s et 1,6 s de parole. */
        val PALIERS = setOf(12, 19, 25, 35, 50)
        val PALIERS_VOIX = linkedSetOf(20, 27, 35, 50)
    }
}
