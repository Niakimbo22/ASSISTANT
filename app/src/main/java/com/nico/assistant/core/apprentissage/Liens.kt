package com.nico.assistant.core.apprentissage

import com.nico.assistant.core.moteur.ContactTel
import com.nico.assistant.core.moteur.Phrase

/**
 * « ma copine », « mon frère », « papa » : quelqu'un désigné par son lien avec l'utilisateur, et
 * pas par son nom.
 *
 * @param cle le lien, toujours écrit pareil (« meuf » et « petite amie » donnent « copine »)
 * @param dit pour le répéter à l'utilisateur : « ta copine »
 * @param nom ce qui suit le lien : « mon pote Lucas » → « lucas »
 */
data class Lien(val cle: String, val dit: String, val nom: String = "")

/** Reconnaît un lien, et cherche dans le carnet d'adresses qui il peut désigner. */
internal object Liens {

    private class Sens(val cle: String, vararg val mots: String, val amour: Boolean = false)

    private val SENS = listOf(
        Sens("copine", "copine", "petite amie", "petite copine", "meuf", "cherie", "amoureuse", "go", amour = true),
        Sens("copain", "copain", "petit ami", "petit copain", "mec", "cheri", "amoureux", amour = true),
        Sens("femme", "femme", "epouse", amour = true),
        Sens("mari", "mari", "epoux", amour = true),
        Sens("pere", "pere", "papa", "daron", "pater", "papounet"),
        Sens("mere", "mere", "maman", "daronne", "mamounette"),
        Sens("frere", "frere", "frerot", "frangin", "petit frere", "grand frere"),
        Sens("soeur", "soeur", "soeurette", "frangine", "petite soeur", "grande soeur"),
        Sens("grand pere", "grand pere", "papi", "papy", "pepe"),
        Sens("grand mere", "grand mere", "mamie", "mamy", "meme"),
        Sens("oncle", "oncle", "tonton"),
        Sens("tante", "tante", "tata", "tatie"),
        Sens("beau pere", "beau pere"), Sens("belle mere", "belle mere"),
        Sens("beau frere", "beau frere"), Sens("belle soeur", "belle soeur"),
        Sens("cousin", "cousin"), Sens("cousine", "cousine"),
        Sens("parrain", "parrain"), Sens("marraine", "marraine"),
        Sens("fils", "fils"), Sens("fille", "fille"), Sens("neveu", "neveu"), Sens("niece", "niece"),
        Sens("meilleur ami", "meilleur ami", "meilleur pote", "best", "bestah", "bro"),
        Sens("meilleure amie", "meilleure amie", "meilleure pote", "meilleure copine"),
        Sens("pote", "pote", "ami", "poto"), Sens("amie", "amie"),
        Sens("patron", "patron", "boss", "chef", "employeur"), Sens("patronne", "patronne", "cheffe"),
        Sens("tuteur", "tuteur", "maitre de stage", "maitre d apprentissage", "tuteur de stage"),
        Sens("tutrice", "tutrice", "tutrice de stage"),
        Sens("prof", "prof", "professeur", "prof principal", "professeur principal"),
        Sens("medecin", "medecin", "docteur", "medecin traitant"), Sens("dentiste", "dentiste"), Sens("kine", "kine"),
        Sens("coiffeur", "coiffeur"), Sens("coiffeuse", "coiffeuse"), Sens("garagiste", "garagiste"),
        Sens("voisin", "voisin"), Sens("voisine", "voisine"), Sens("coloc", "coloc", "colocataire"),
        Sens("proprietaire", "proprietaire", "proprio"), Sens("banquier", "banquier", "conseiller bancaire"),
        Sens("coach", "coach", "entraineur"), Sens("collegue", "collegue")
    )

    /** Se disent sans « mon » ni « ma ». */
    private val SEULS = setOf("papa", "maman", "papi", "papy", "mamie", "mamy", "tonton", "tata", "tatie")

    /** On en a souvent plusieurs : dire un nom ne veut pas dire « le seul ». */
    private val PLUSIEURS = setOf("pote", "amie", "cousin", "cousine", "oncle", "tante", "frere", "soeur", "collegue", "prof", "voisin", "voisine", "neveu", "niece", "fils", "fille")

    private val PAR_LONGUEUR = SENS.flatMap { s -> s.mots.map { it to s } }.sortedByDescending { it.first.length }

    /** @param nom normalisé ([Phrase.normer]) */
    fun lire(nom: String): Lien? {
        val possessif = Regex("^(mon|ma) ").find(nom)?.groupValues?.get(1)
        val reste = if (possessif == null) nom else nom.substring(possessif.length + 1)
        val (mot, sens) = PAR_LONGUEUR.firstOrNull { (m, _) -> reste == m || reste.startsWith("$m ") } ?: return null
        if (possessif == null && mot !in SEULS) return null
        val suite = reste.removePrefix(mot).trim()
        // « ma copine de classe », « mon pote qui… » : autre chose qu'un lien simple.
        if (Regex("^(?:de|du|des|d|qui|que|et|a|au|en|pour)\\b").containsMatchIn(suite)) return null
        val dit = if (possessif == null) mot else "${if (possessif == "mon") "ton" else "ta"} ${ACCENTS[mot] ?: mot}"
        return Lien(sens.cle, dit, suite)
    }

    /** Dire « ma copine Angelina » suffit à apprendre qui c'est ; « mon pote Lucas » n'apprend rien. */
    fun unique(cle: String): Boolean = cle !in PLUSIEURS

    /** « Sa copine s'appelle Angelina », « Théo est son frère » : le contact de ce nom, s'il n'y en a qu'un. */
    fun dansUnSouvenir(fait: String, contact: (String) -> ContactTel?): Repere? {
        val n = Phrase.normer(fait)
        val (qui, nom) = Regex("(?:sa|son) (.+?) (?:c est|est|s appelle|se nomme) (.+)").matchEntire(n)?.let { it.groupValues[1] to it.groupValues[2] }
            ?: Regex("(.+?) (?:c est|est) (?:sa|son) (.+)").matchEntire(n)?.let { it.groupValues[2] to it.groupValues[1] } ?: return null
        val lien = lire("ma $qui")?.takeIf { it.nom.isEmpty() } ?: return null
        return contact(nom)?.let { Repere(Sorte.PERSONNE, lien.cle, it.nom, it.cle) }
    }

    /**
     * Qui ça peut être, d'après le carnet et ce que Talos a retenu. Un cœur dans un nom désigne
     * l'amour, sauf pour la famille : « Maman ❤️ ».
     */
    fun candidats(cle: String, contacts: List<ContactTel>, souvenirs: List<String>): List<ContactTel> {
        val sens = SENS.first { it.cle == cle }
        val normes = contacts.map { it to Phrase.normer(it.nom) }
        val cites = souvenirs.map(Phrase::normer).filter { s -> sens.mots.any { Regex("\\b(?:sa|son|ma|mon) $it\\b").containsMatchIn(s) } }
        val nommes = normes.filter { (_, n) -> n.split(' ').firstOrNull().orEmpty().let { prenom -> prenom.length >= 3 && cites.any { Regex("\\b$prenom\\b").containsMatchIn(it) } } }
        val trouves = nommes.ifEmpty {
            if (!sens.amour) emptyList()
            else normes.filter { (c, n) -> COEURS.containsMatchIn(c.nom) && !famille(n) }
                .ifEmpty { normes.filter { (_, n) -> TENDRE.containsMatchIn(n) } }
        }
        return trouves.map { it.first }.distinctBy { it.cle }
    }

    private fun famille(n: String) = n.split(' ').any { mot -> SENS.any { !it.amour && mot in it.mots } }

    private val COEURS = Regex("[\\x{2764}\\x{2665}\\x{2763}\\x{1F493}-\\x{1F49F}\\x{1F5A4}\\x{1F90D}\\x{1F90E}\\x{1F9E1}\\x{1FA75}-\\x{1FA77}\\x{1F60D}\\x{1F618}\\x{1F970}\\x{1F48B}\\x{1F48D}\\x{1F48F}\\x{1F491}]")
    private val TENDRE = Regex("\\b(?:mon amour|amour|mon coeur|bebe|babe|baby|ma vie|love|doudou)\\b")

    private val ACCENTS = mapOf(
        "cherie" to "chérie", "cheri" to "chéri", "epouse" to "épouse", "epoux" to "époux", "pere" to "père", "mere" to "mère", "frere" to "frère",
        "frerot" to "frérot", "petit frere" to "petit frère", "grand frere" to "grand frère", "soeur" to "sœur", "soeurette" to "sœurette",
        "petite soeur" to "petite sœur", "grande soeur" to "grande sœur", "grand pere" to "grand-père", "grand mere" to "grand-mère", "pepe" to "pépé",
        "meme" to "mémé", "beau pere" to "beau-père", "belle mere" to "belle-mère", "beau frere" to "beau-frère", "belle soeur" to "belle-sœur",
        "niece" to "nièce", "maitre de stage" to "maître de stage", "maitre d apprentissage" to "maître d'apprentissage", "medecin" to "médecin",
        "medecin traitant" to "médecin traitant", "kine" to "kiné", "proprietaire" to "propriétaire", "entraineur" to "entraîneur", "collegue" to "collègue"
    )

    /** « Ta copine », pour les réglages. [cle] peut porter un nom : « pote lucas ». */
    fun titre(cle: String): String = (if (feminin(cle)) "Ta " else "Ton ") + nommer(cle)

    /** « ma copine », comme il le dirait. */
    fun aMoi(cle: String): String = (if (feminin(cle)) "ma " else "mon ") + nommer(cle)

    private fun sens(cle: String) = SENS.filter { cle == it.cle || cle.startsWith("${it.cle} ") }.maxByOrNull { it.cle.length }

    private fun feminin(cle: String) = sens(cle)?.cle in FEMININS

    private fun nommer(cle: String): String {
        val lien = sens(cle)?.cle ?: return cle
        val nom = cle.removePrefix(lien).trim()
        return (ACCENTS[lien] ?: lien) + if (nom.isEmpty()) "" else " ${nom.replaceFirstChar { it.uppercase() }}"
    }

    private val FEMININS = setOf(
        "copine", "femme", "mere", "soeur", "grand mere", "tante", "belle mere", "belle soeur", "cousine", "marraine", "fille", "niece",
        "patronne", "tutrice", "coiffeuse", "voisine"
    )
}
