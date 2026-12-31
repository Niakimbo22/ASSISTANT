package com.nico.assistant.core.wake

/**
 * Transforme les scores du modèle (un toutes les 80 ms) en réveil, ou pas. Un pic isolé ne
 * suffit pas : il faut [SUITE] trames d'affilée, et une confiance d'au moins [seuil]. Logique
 * pure, partagée entre l'écoute permanente et la coupure de parole.
 *
 * La confiance est le score du modèle. Si Talos connaît la voix de l'utilisateur, elle sert à écarter
 * ce qui ne lui ressemble pas du tout. Elle rend donc plus exigeant, jamais moins : avant le 22/12,
 * elle baissait le seuil du modèle de 25 %, et Talos se réveillait pour rien. Du 22 au 29/12, elle
 * comptait pour un tiers de la confiance : apprise au calme, elle ne se ressemblait plus dans la
 * musique, et refusait un appel sur deux que le modèle avait bien reconnu.
 *
 * Quand on n'est pas entendu, on répète : deux mots ressemblants à moins de cinq secondes valent un
 * réveil, même faibles ([repetition]). Mesuré sur 3 h de français lu : aucun faux réveil de plus.
 *
 * @param signature la voix apprise, ou `null` : tout le monde peut l'appeler
 */
class DecisionReveil(private val seuil: Float, private val signature: SignatureVoix? = null, private val repetition: Boolean = false) {

    /** Quand un premier appel, trop faible pour le réveiller, a été entendu. */
    private var premierAppel = -1
    private var prochainAppel = 0
    private var trameAvant = 0f

    /** Le téléphone joue du son : la voix apprise se reconnaît moins bien par-dessus. */
    @Volatile
    var musique = false

    /** En dessous, ce n'est même pas un candidat. */
    private val plancher = seuil * 0.9f

    private var suite = 0
    private var voix = 0f
    private var tenu = 0f
    private var precedent = 0f
    private var reveille = false
    private var trames = 0
    private var gardeJusqua = 0

    /** Confiance du dernier mot entendu, réveil ou non (0 à 1). */
    var confiance = 0f
        private set

    /** Un mot ressemblant vient de se terminer sans réveiller : utile dans le journal. */
    var refuse = false
        private set

    /**
     * @param fenetre les 16 derniers embeddings, demandés seulement si la voix doit être vérifiée
     * @return vrai une seule fois par mot prononcé
     */
    fun trame(score: Float, fenetre: () -> FloatArray): Boolean {
        trames++
        val avant = trameAvant
        trameAvant = score
        if (repetition && trames >= gardeJusqua && repete(avant, score)) {
            confiance = maxOf(avant, score)
            suite = SUITE
            return reveiller()
        }
        if (score < plancher) {
            refuse = suite >= SUITE && !reveille && trames >= gardeJusqua
            suite = 0
            voix = 0f
            tenu = 0f
            reveille = false
            return false
        }
        if (suite == 0) confiance = 0f
        refuse = false
        suite++
        // Le score tenu sur deux trames, pas le pic.
        if (suite >= SUITE) tenu = maxOf(tenu, minOf(precedent, score))
        precedent = score
        if (signature != null) voix = maxOf(voix, signature.score(fenetre()))
        if (suite < SUITE) return false
        confiance = tenu
        if (trames < gardeJusqua || confiance < seuil) return false
        if (signature != null && voix < (if (musique) VOIX_MIN_MUSIQUE else VOIX_MIN)) return false
        return reveiller()
    }

    private fun reveiller(): Boolean {
        gardeJusqua = trames + GARDE
        premierAppel = -1
        prochainAppel = gardeJusqua
        reveille = true
        refuse = false
        return true
    }

    /** @return vrai au deuxième appel faible, s'il suit le premier de peu */
    private fun repete(avant: Float, score: Float): Boolean {
        if (trames < prochainAppel || maxOf(avant, score) < seuil * FAIBLE || minOf(avant, score) < seuil * FAIBLE / 2) return false
        val ecart = trames - premierAppel
        if (premierAppel >= 0 && ecart in ECART) return true
        premierAppel = trames
        prochainAppel = trames + MEME_MOT
        return false
    }

    companion object {
        const val SUITE = 2

        /** Sous ces valeurs, ce n'est pas lui. Mesures dans outils/talos/LISEZMOI.md. */
        private const val VOIX_MIN = 0.3f
        private const val VOIX_MIN_MUSIQUE = 0.2f

        /** Un appel faible : la moitié de ce qu'il faut pour réveiller du premier coup. */
        private const val FAIBLE = 0.5f

        /** Le même mot fait plusieurs trames : pendant 0,8 s, c'est encore lui. */
        private const val MEME_MOT = 10

        /** De 0,8 à 5 s entre les deux appels. */
        private val ECART = 10..62

        /** 2 s sans nouveau réveil : une seule détection par mot. */
        private const val GARDE = 25
    }
}
