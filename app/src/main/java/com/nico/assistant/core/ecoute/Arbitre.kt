package com.nico.assistant.core.ecoute

import com.nico.assistant.core.moteur.Phrase
import com.nico.assistant.core.noms.Phonetique

/** D'où vient une phrase écrite. */
enum class Ouie(val nom: String) {
    /** Google, en direct ou en réécoutant le son. */
    GOOGLE("Google"),

    /** Parakeet, sur le téléphone. */
    TELEPHONE("sur le téléphone"),

    /** Le moteur vocal d'Android, comme avant. */
    ANDROID("Android")
}

/** Ce qui a été entendu : la meilleure écriture, puis les autres. */
data class Entendu(val texte: String, val autres: List<String>, val oreille: Ouie)

/**
 * Choisit entre ce que les oreilles ont écrit. Google a presque toujours raison sur les mots ; le
 * téléphone, lui, connaît tout le carnet d'adresses. Fonctions pures.
 */
internal object Arbitre {

    /** @param noms les noms de ses contacts, pour reprendre ceux que seul le téléphone a reconnus */
    fun choisir(google: String?, telephone: List<String>, noms: Collection<String> = emptyList()): Entendu? {
        val tel = telephone.filter { it.isNotBlank() }
        val g = google?.takeIf { it.isNotBlank() } ?: return tel.firstOrNull()?.let { Entendu(it, autres(it, tel), Ouie.TELEPHONE) }
        val complete = tel.firstOrNull()?.let { reprendreLesNoms(g, it, noms) } ?: g
        return Entendu(complete, autres(complete, listOf(g) + tel), Ouie.GOOGLE)
    }

    private fun autres(choisie: String, toutes: List<String>): List<String> =
        toutes.distinctBy(Phrase::normer).filter { Phrase.normer(it) != Phrase.normer(choisie) }.take(AUTRES)

    /** « Appelle Maélis » : un nom est attendu là, et personne dans le carnet ne s'écrit comme ça. */
    fun nomInconnu(texte: String, noms: Collection<String>): Boolean {
        if (noms.isEmpty() || texte.isBlank()) return false
        val n = Phrase.normer(texte)
        val suite = DESTINATAIRE.find(n)?.let { n.substring(it.range.last + 1) } ?: return false
        val premier = suite.substringBefore(' ')
        if (premier.length < 3 || premier in PAS_UN_NOM || premier.any(Char::isDigit)) return false
        return noms.none { nom -> Phrase.normer(nom).let { it == premier || premier in it.split(' ', '-') || suite.startsWith("$it ") || suite == it } }
    }

    /**
     * « Appelle Élise » chez Google, « Appelle Maëlys » sur le téléphone, et Maëlys est dans le carnet :
     * c'est elle. Seulement là où un prénom a sa place, et s'il sonne comme ce que Google a écrit.
     */
    internal fun reprendreLesNoms(google: String, telephone: String, noms: Collection<String>): String {
        if (noms.isEmpty()) return google
        val connus = noms.flatMap { n -> n.split(' ', '-').filter { it.length >= 3 } + n }.associateBy(Phrase::normer)
        val a = Phrase.de(google)
        val mots = a.norme.split(' ')
        val autres = Phrase.normer(telephone).split(' ')
        if (mots.any { it in connus }) return google
        for (taille in 2 downTo 1) for (i in 0..autres.size - taille) {
            val nom = connus[autres.subList(i, i + taille).joinToString(" ")] ?: continue
            // Tout le reste de la phrase est pareil des deux côtés : seul le nom les départage.
            val debut = autres.take(i)
            val fin = autres.drop(i + taille)
            val jusque = mots.size - fin.size
            if (jusque - i !in 1..3 || mots.take(i) != debut || mots.drop(jusque) != fin) continue
            val ecrits = mots.subList(i, jusque)
            val de = debut.sumOf { it.length + 1 }
            val ecrit = a.sous(de until de + ecrits.sumOf { it.length + 1 } - 1).brut()
            val placeDUnNom = mots.getOrNull(i - 1) in AVANT_UN_NOM || i > 0 && ecrit.firstOrNull()?.isUpperCase() == true
            if (placeDUnNom && sonneComme(ecrits, nom)) return google.replaceFirst(ecrit, nom)
        }
        return google
    }

    private fun sonneComme(mots: List<String>, nom: String): Boolean {
        val x = mots.joinToString("") { Phonetique.code(it) }
        if (x.isEmpty()) return false
        return Phonetique.codesDuNom(nom).any { y -> Phonetique.distance(x, y) <= maxOf(x.length, y.length) * 3 / 5 }
    }

    private const val AUTRES = 4
    private val DESTINATAIRE = Regex("(?:^| )(?:r?appel(?:le|er)|telephoner? a|(?:re)?dis a|dire a|ecri(?:s|re) a|repond(?:s|re) a|previen(?:s|dre|ir)|prevenir|contacter?|(?:message|sms|texto|vocal|mot) (?:a|pour)) ")
    private val PAS_UN_NOM = "les des une mon mes son ses ton tes cet cette moi lui leur eux elle elles nous que qui quand est quelqu tout tous celui celle".split(' ').toSet()
    private val AVANT_UN_NOM = setOf("appelle", "rappelle", "a", "de", "pour", "avec", "previens", "contacte", "demande", "chez", "et", "que", "d")
}
