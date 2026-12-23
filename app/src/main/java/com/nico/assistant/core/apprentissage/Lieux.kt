package com.nico.assistant.core.apprentissage

/**
 * Un endroit désigné autrement que par son adresse.
 *
 * @param question « C'est à quelle adresse, chez toi ? »
 * @param dit pour en parler sans dire l'adresse tout haut : « ton travail » ; vide si ça sonne mal
 */
data class Lieu(val cle: String, val question: String, val dit: String = "")

/** « à la maison », « au boulot », « chez ma copine ». */
internal object Lieux {

    private class Sens(val cle: String, val motif: Regex, val dit: String) {
        /** « ton travail » → « mon travail » */
        val aMoi = if (cle == "maison") "la maison" else dit.replaceFirst("t", "m")
    }

    private val SENS = listOf(
        Sens("maison", Regex("(?:(?:la|ma) )?maison|chez (?:moi|nous)|(?:mon )?(?:domicile|appart|appartement)"), "chez toi"),
        Sens("travail", Regex("(?:(?:le|mon|l) )?(?:travail|boulot|taf|bureau|job|entreprise|boite)"), "ton travail"),
        Sens("stage", Regex("(?:(?:le|mon) )?(?:lieu de )?stage"), "ton stage"),
        Sens("lycee", Regex("(?:(?:le|mon) )?(?:lycee|bahut)"), "ton lycée"),
        Sens("ecole", Regex("(?:(?:l|mon) )?ecole"), "ton école"),
        Sens("fac", Regex("(?:(?:la|ma) )?(?:fac|universite)"), "ta fac"),
        Sens("salle", Regex("(?:(?:la|ma) )?(?:salle(?: de sport)?|gym)"), "ta salle de sport")
    )

    /** @param n l'endroit, normalisé, sans « à » ni « au » */
    fun lire(n: String): Lieu? {
        SENS.firstOrNull { it.motif.matches(n) }?.let { return Lieu(it.cle, "C'est à quelle adresse, ${it.dit} ?", it.dit.takeUnless { d -> d.startsWith("chez") }.orEmpty()) }
        val qui = Regex("chez (.+)").matchEntire(n)?.groupValues?.get(1) ?: return null
        val lien = Liens.lire(qui) ?: return null
        // « chez mon pote Lucas » : son nom suffit à le distinguer.
        return Lieu("chez ${lien.cle}${if (lien.nom.isEmpty()) "" else " ${lien.nom}"}", "C'est à quelle adresse, chez ${lien.dit}${if (lien.nom.isEmpty()) "" else " ${lien.nom.replaceFirstChar { it.uppercase() }}"} ?")
    }

    /** « j'habite au 12 rue Félix Viallet à Grenoble », déjà raconté à Talos. */
    fun adresseConnue(souvenirs: List<String>): String? = souvenirs.firstNotNullOfOrNull { s ->
        Regex("(?:habite|vit|loge)s? (?:au |à |dans )?(\\d.+)", RegexOption.IGNORE_CASE).find(s)?.groupValues?.get(1)?.trim()?.trimEnd('.')
    }

    /** Une réponse qui ressemble à un endroit : un numéro, une voie, ou au moins une ville. */
    fun adresse(dit: String, n: String): String? {
        val propre = dit.trim().trimEnd('.', '!').replace(Regex("^(?:c'est |euh |alors |à |au |chez )+(?=\\S)", RegexOption.IGNORE_CASE), "").trim()
        val voie = Regex("\\b(?:rue|avenue|av|boulevard|place|chemin|allee|route|impasse|quai|cours|square|lotissement|residence|zone|zac)\\b").containsMatchIn(n)
        return propre.takeIf { it.length >= 3 && (voie || n.any(Char::isDigit) || n.split(' ').size in 1..4 && !PAS_UN_LIEU.containsMatchIn(n)) }
    }

    private val PAS_UN_LIEU = Regex("^(?:oui|non|ouais|nan|rien|annule|stop|laisse|je|tu|il|on|pourquoi|comment|quoi|ok|merci|attends|appelle|mets|ouvre|sais)\\b|\\bsais\\b")

    /** « la maison », « mon travail », « chez ma copine » */
    fun aMoi(cle: String): String = SENS.firstOrNull { it.cle == cle }?.aMoi ?: "chez ${Liens.aMoi(cle.removePrefix("chez "))}"

    fun titre(cle: String): String = SENS.firstOrNull { it.cle == cle }?.dit?.replaceFirstChar { it.uppercase() }
        ?: "Chez ${Liens.titre(cle.removePrefix("chez ")).replaceFirstChar { it.lowercase() }}"
}
