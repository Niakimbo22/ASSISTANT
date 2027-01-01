package com.nico.assistant.tts.naturelle

/**
 * Les dernières secondes envoyées au haut-parleur, ramenées à 16 kHz comme le micro : en sachant
 * exactement ce que Talos est en train de dire, on reconnaît son écho et on ne garde que ta voix.
 */
class SonJoue {

    private val anneau = FloatArray(TAILLE)
    private var frequence = FREQUENCE
    private var lus = 0L
    private var ecrits = 0L
    private var somme = 0f
    private var compte = 0

    @Synchronized
    fun vider(frequence: Int) {
        this.frequence = frequence
        anneau.fill(0f)
        lus = 0
        ecrits = 0
        somme = 0f
        compte = 0
    }

    @Synchronized
    fun ajouter(onde: FloatArray, debut: Int, n: Int) {
        for (i in debut until debut + n) {
            somme += onde[i]
            compte++
            lus++
            // La moyenne des échantillons qui tombent dans la même case suffit pour comparer des volumes.
            if (lus * FREQUENCE / frequence > ecrits) {
                anneau[(ecrits % TAILLE).toInt()] = somme / compte
                ecrits++
                somme = 0f
                compte = 0
            }
        }
    }

    /** Remplit [sortie] avec ce qui vient de sortir, jusqu'à l'échantillon [tete] (à la fréquence jouée). */
    @Synchronized
    fun extraire(tete: Long, sortie: FloatArray) {
        val debut = tete * FREQUENCE / frequence - sortie.size
        for (i in sortie.indices) {
            val p = debut + i
            sortie[i] = if (p < 0 || p >= ecrits || p < ecrits - TAILLE) 0f else anneau[(p % TAILLE).toInt()]
        }
    }

    private companion object {
        const val FREQUENCE = 16_000

        /** Quatre secondes : bien plus que l'avance de la piste audio. */
        const val TAILLE = 65_536
    }
}
