package com.nico.assistant.core.moteur

import com.nico.assistant.core.noms.Phonetique

/**
 * La dictée écrit ce qu'elle entend, pas ce qu'on veut dire : « mais le son à 50 », « étaient la
 * lampe », « euh mets un minuteur ». Ici, une seconde lecture de la même phrase, essayée seulement
 * quand la première n'a rien donné. Fonctions pures.
 */
internal object Oreille {

    /** Ce qui ne porte jamais de sens, même au milieu d'un message. */
    private val HESITATION = Regex("(?i)(?<![\\p{L}\\d'’-])(?:euh+|heu+|hum+|hmm+|mmh+)(?![\\p{L}\\d'’-])[ ,.…]*")
    private val WHATSAPP = Regex("(?i)(?<![\\p{L}\\d])(?:what'?s ?app?|wat'?s ?app?|watt'?s ?app?|ouat'?s ?app?)(?![\\p{L}\\d])")

    fun nettoyer(texte: String): String =
        texte.replace(HESITATION, "").replace(WHATSAPP, "WhatsApp").trim().ifEmpty { texte }

    /**
     * Des mots qui sonnent comme un ordre, en tête de phrase. Le mot qui suit compte : « montre le
     * son » est « monte le son », mais « montre-moi une photo » reste ce que c'est.
     */
    private val VERBES = listOf(
        "(?:mais|mes|m est|mai|met|mett|mait|mette|mettent|mettez|mettre)" to "mets",
        "(?:etaient|etait|etaint|etant|et teint|et teins|et teindre|eteignent|etends)(?= (?:le|la|l|ma|mon) )" to "eteins",
        "(?:a lume|alume|allu me|a l heure|halume|allument)(?= (?:le|la|l|ma|mon) )" to "allume",
        "(?:montre|monde|mont|montent|mon te|monter)(?= (?:(?:un peu )?(?:le (?:son|volume)|la (?:musique|luminosite|sonnerie)|du son)))" to "monte",
        "(?:basse|baise|baisent|baissent|besse|bess|b s)(?= (?:(?:un peu )?(?:le (?:son|volume)|la (?:musique|luminosite|sonnerie)|du son)))" to "baisse",
        "(?:coup|coups|cou|coupent|couple|coute)(?= (?:le|la|l|mon) )" to "coupe",
        "(?:a pelle|a pele|appele|appellent|la pelle|pelle|rappele)" to "appelle",
        "(?:ouvert|ouverte|ouverts|ouvrez|ouvrent|louvre|ou vrai|overt)" to "ouvre",
        "(?:lens|lent|lancent|l anse|lancez|lense)" to "lance",
        "(?:actif|activent|actifs)(?= (?:le|la|l) )" to "active",
        "(?:desactif|des actives?|des activer|desactivent)(?= (?:le|la|l) )" to "desactive"
    ).map { (motif, verbe) -> Regex("^$motif(?= )") to verbe }

    /** « appelle papa vite », « il est quelle heure là » */
    private val FIN = Regex("(?:^| )(?:vite(?: fait)?|rapidement|direct|immediatement|la|quoi|ok|d accord|please|mec|bro|frero|gros|voir)$")
    private val VITE = Regex("^(\\S+) vite(?: fait)? (?=.)")
    private val TU = Regex("^tu (?=(?:mets|allumes|eteins|coupes|ouvres|lances|appelles|montes|baisses|actives|desactives|fais|reveilles) )")

    /** D'autres façons de lire [phrase], de la plus proche à la plus libre. */
    fun lectures(phrase: Phrase): List<Phrase> {
        val p = Politesse.sansDebut(phrase)
        val sures = listOfNotNull(p, sansFioritures(p)).distinctBy { it.norme }
        return (sures.drop(1) + sures.flatMap(::verbes)).distinctBy { it.norme }.filter { it.norme != phrase.norme }
    }

    private fun verbes(p: Phrase): List<Phrase> = VERBES.mapNotNull { (motif, verbe) ->
        motif.find(p.norme)?.let { m -> Phrase.de("$verbe ${p.depuis(m.range.last + 1).brut(ponctuation = true)}") }
    } + listOfNotNull(Regex("^mais (?=.)").find(p.norme)?.let { p.depuis(it.range.last + 1) })

    private fun sansFioritures(p: Phrase): Phrase? {
        var q = p
        TU.find(q.norme)?.let { q = q.depuis(it.range.last + 1) }
        while (true) {
            val m = FIN.find(q.norme) ?: break
            q = Politesse.sansFin(q.sous(0 until m.range.first))
        }
        VITE.find(q.norme)?.let { m -> q = Phrase.de("${m.groupValues[1]} ${q.depuis(m.range.last + 1).brut(ponctuation = true)}") }
        return q.takeIf { !it.vide && it.norme != p.norme }
    }

    /**
     * Deux écritures de la même voix : « mais du Werenoi » et « mets du Werenoi », « couple Wi-Fi » et
     * « coupe le Wi-Fi ». Un son sur quatre peut changer, sans compter les « e » qu'on avale.
     *
     * Mesuré sur 2 031 phrases de 55 vraies personnes : 1 937 n'étaient pas des ordres, aucune n'en devient
     * un à cause de cette tolérance. Au-delà d'un son sur trois, ça commence.
     */
    fun sonnePareil(a: String, b: String): Boolean {
        fun code(t: String) = Phrase.normer(t).split(' ').joinToString("") { m -> if (m.all(Char::isDigit)) m else Phonetique.code(m) }.replace(E_AVALE, "")
        val x = code(a)
        val y = code(b)
        if (x.isEmpty() || y.isEmpty()) return false
        return Phonetique.distance(x, y) * 4 <= maxOf(x.length, y.length)
    }

    private val E_AVALE = Regex("(?<=.)e(?=.)")

    /** Ce que la dictée écrit quand on dit « Talos » : « Thalos », « Tallos », « Talosse »… */
    private val TALOS = setOf("talo", "talos")
    private val PROCHES = setOf("talus", "palos", "thalys")

    fun estTalos(mot: String): Boolean = mot.length in 4..9 && mot.all { it.isLetter() } &&
        (Phonetique.code(mot) in TALOS || Phrase.normer(mot) in PROCHES)
}
