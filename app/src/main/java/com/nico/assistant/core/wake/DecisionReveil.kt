package com.nico.assistant.core.wake

/**
 * Transforme les scores du modèle (un toutes les 80 ms) en réveil, ou pas. Un pic isolé ne
 * suffit pas : il faut [SUITE] trames d'affilée, et, si Talos connaît la voix de l'utilisateur,
 * que ce soit bien elle. Logique pure, partagée entre l'écoute permanente et la coupure de parole.
 *
 * @param signature la voix apprise, ou `null` : tout le monde peut l'appeler
 */
class DecisionReveil(private val seuil: Float, private val signature: SignatureVoix? = null) {

    private var suite = 0
    private var voix = 0f
    private var trames = 0
    private var gardeJusqua = 0

    /** Dernier réveil refusé parce que ce n'était pas la bonne voix : utile dans le journal. */
    var refuse = false
        private set

    /**
     * @param fenetre les 16 derniers embeddings, demandés seulement si la voix doit être vérifiée
     * @return vrai une seule fois par mot prononcé
     */
    fun trame(score: Float, fenetre: () -> FloatArray): Boolean {
        trames++
        if (score < seuil) {
            refuse = suite >= SUITE && signature != null && trames >= gardeJusqua && voix < SignatureVoix.SEUIL
            suite = 0
            voix = 0f
            return false
        }
        refuse = false
        suite++
        if (signature != null) voix = maxOf(voix, signature.score(fenetre()))
        if (suite < SUITE || trames < gardeJusqua) return false
        if (signature != null && voix < SignatureVoix.SEUIL) return false
        gardeJusqua = trames + GARDE
        return true
    }

    companion object {
        const val SUITE = 2

        /** 2 s sans nouveau réveil : une seule détection par mot. */
        private const val GARDE = 25
    }
}
