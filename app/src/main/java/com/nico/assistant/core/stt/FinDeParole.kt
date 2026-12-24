package com.nico.assistant.core.stt

import com.nico.assistant.core.creation.Compositeur
import com.nico.assistant.core.matching.TextNormalizer
import com.nico.assistant.core.moteur.Oreille
import com.nico.assistant.core.moteur.Phrase

/** Temps de silence avant de considérer la phrase finie. */
enum class Reactivite(val titre: String, val silenceMs: Long?) {
    RAPIDE("Rapide", 700),
    NORMALE("Normale", 1_100),

    /** Le réglage d'origine : c'est le moteur vocal d'Android qui décide seul. */
    PATIENTE("Patiente", null);

    companion object {
        fun de(nom: String?): Reactivite = entries.firstOrNull { it.name == nom } ?: RAPIDE
    }
}

/**
 * Décide que l'utilisateur a fini de parler, sans attendre la longue marge du moteur vocal
 * d'Android (souvent 1,5 à 2 s) : plus aucun mot nouveau, et le niveau du micro est retombé
 * au bruit de fond. Logique pure : le temps est fourni par l'appelant.
 */
class FinDeParole(private val silenceMs: Long) {

    private var texte = ""
    private var explique = false
    private var dernierMot = 0L
    private var derniereVoix = 0L
    private var plancher = Float.NaN
    private var dernierNiveau = 0L
    private var dureeVoix = 0L

    /** Dernier instant où quelque chose a été dit : le point de départ du temps de réponse. */
    val finEstimee: Long get() = maxOf(dernierMot, derniereVoix)

    val dernierTexte: String get() = texte

    fun partiel(nouveau: String, t: Long) {
        if (nouveau.isNotBlank() && nouveau != texte) {
            // Une virgule ajoutée après coup n'est pas un mot de plus : elle ne fait pas attendre.
            val memesMots = Phrase.normer(nouveau) == Phrase.normer(texte)
            texte = nouveau
            if (memesMots) return
            explique = Compositeur.explique(nouveau)
            dernierMot = t
        }
    }

    fun niveau(rms: Float, t: Long) {
        if (!rms.isFinite()) return
        plancher = when {
            plancher.isNaN() || rms < plancher -> rms
            // Le bruit de fond peut monter : le plancher le suit doucement.
            else -> plancher + 0.01f * (rms - plancher)
        }
        if (rms > plancher + MARGE_DB) {
            derniereVoix = t
            dureeVoix += (t - dernierNiveau).coerceIn(0, 100)
        }
        dernierNiveau = t
    }

    fun estFinie(t: Long): Boolean {
        if (texte.isBlank()) return false
        // « Mets un minuteur de… » : il cherche ses mots. On lui laisse le temps de finir.
        // « Quand je te dis… » : il explique, avec des pauses.
        val attendu = if (explique || enSuspens(texte)) silenceMs * 5 / 2 else silenceMs
        // Dans le bruit, le niveau ne retombe jamais : les mots seuls finissent par trancher.
        if (t - dernierMot >= maxOf(silenceMs * 5 / 2, attendu * 3 / 2)) return true
        return t - finEstimee >= attendu
    }

    /** Du son est monté au-dessus du bruit assez longtemps pour être une phrase. */
    val aParle: Boolean get() = dureeVoix >= VOIX_MIN_MS

    /** Quelqu'un a parlé, puis s'est tu depuis [ms] : sans moteur vocal, c'est tout ce qu'on sait. */
    fun voixFinie(t: Long, ms: Long): Boolean = aParle && t - derniereVoix >= ms

    /** Quelqu'un a parlé puis s'est tu, et le moteur vocal n'a toujours pas donné un seul mot. */
    fun estSansReponse(t: Long): Boolean = texte.isBlank() && aParle && t - derniereVoix >= SANS_REPONSE_MS

    companion object {
        /** Aucune phrase ne finit par un de ces mots. Avec leurs accents : « à » attend une suite, « il y en a » non. */
        private val LIENS = setOf(
            "de", "d", "du", "des", "le", "la", "les", "l", "un", "une", "à", "au", "aux", "et", "ou", "pour", "dans", "sur", "avec", "par", "chez", "vers",
            "que", "qu", "en", "mon", "ma", "mes", "ton", "ta", "tes", "sa", "ses", "ce", "cette", "cet", "mais", "puis", "ensuite", "parce",
            "je", "j", "me", "m", "se", "s", "ne", "n", "euh", "heu", "est", "c", "quel", "quelle", "moins", "disant"
        )

        /** Des ordres qui attendent leur complément. « Monte », « baisse », « stop » se suffisent. */
        private val INCOMPLETS = Regex(
            "(?:r?appel(?:le|er)|telephoner?|(?:re)?met(?:s|tre)?|lancer?|ouvrir|ouvre|envo(?:ie|yer)|ecri(?:s|re)|dis|dire|demander?|previens|prevenir|reveiller?|chercher?|noter?|jouer?|" +
                "allumer?|etein(?:s|dre)|couper?|(?:des)?activer?|montrer?|expliquer?|ajouter?|supprimer?|annuler?|enlever?|emmener?)" +
                "(?: moi)?"
        )
        private val DEBUT = Regex("^(?:(?:talos|ok|hey|dis|est ce que|tu peux|tu pourrais|vas y|alors|bon|s il te plait) )+")

        /** La phrase s'arrête au milieu : « appelle », « mets un minuteur de », « envoie un message à ». */
        internal fun enSuspens(texte: String): Boolean {
            val dernier = texte.lowercase().split(Regex("[^\\p{L}\\d]+")).lastOrNull { it.isNotEmpty() } ?: return false
            if (dernier in LIENS) return true
            // « Talos… » : la demande arrive.
            if (Oreille.estTalos(texte.trim().trimEnd('.', '!', '?', ',', ' ').lowercase())) return true
            val n = TextNormalizer.stripAccents(texte.lowercase()).replace(Regex("[^a-z0-9]+"), " ").trim()
            return INCOMPLETS.matches(n.replace(DEBUT, ""))
        }

        private const val VOIX_MIN_MS = 300L
        private const val SANS_REPONSE_MS = 1_300L
        private const val MARGE_DB = 4f
    }
}
