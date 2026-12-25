package com.nico.assistant.core.appareils

import com.nico.assistant.core.matching.FuzzyMatcher
import com.nico.assistant.core.moteur.Phrase

/** Ce qu'est un appareil Bluetooth, et comment on l'appelle en parlant. */
enum class Genre(val nom: String, val dit: String, internal val mots: String) {
    ECOUTEURS("écouteurs", "tes écouteurs", "ecouteurs?|oreillettes?|casques?(?: audio)?|airpods?|earbuds"),
    ENCEINTE("enceinte", "ton enceinte", "enceintes?|hauts? parleurs?|barre de son"),
    VOITURE("voiture", "ta voiture", "voiture|auto ?radio"),

    /** Du son, sans plus de précision. */
    SON("appareil audio", "ton appareil audio", "")
}

/** @param genre `null` : ni écouteurs ni enceinte (une montre, une manette) */
data class Appareil(val nom: String, val genre: Genre?)

/** « mes écouteurs Nothing Ear » : quel appareil est-ce ? Fonctions pures. */
object Appareils {

    /** @param nom tel qu'il a été dit, `null` pour « mes écouteurs » tout court */
    class Voulu(val genre: Genre?, val nom: String?) {
        /** Ce qu'on garde dans l'action. */
        val texte: String get() = listOfNotNull(genre?.nom, nom).joinToString(" ")
    }

    private val ARTICLES = Regex("^(?:(?:l|le|la|les|mon|ma|mes|ton|ta|tes|un|une) )+")
    private val GENRES = Genre.entries.filter { it.mots.isNotEmpty() }.map { it to Regex("^(?:${it.mots})(?= |$)") }
    private val APPELE = Regex("^(?:bluetooth )?(?:(?:appelee?s?|nommee?s?|qui s appel(?:le|lent)) )?")

    fun lire(dit: String): Voulu = lire(Phrase.de(dit))

    fun lire(dit: Phrase): Voulu {
        val p = ARTICLES.find(dit.norme)?.let { dit.depuis(it.range.last + 1) } ?: dit
        val (genre, m) = GENRES.firstNotNullOfOrNull { (g, r) -> r.find(p.norme)?.let { g to it } } ?: return Voulu(null, p.brut().ifEmpty { null })
        val reste = p.depuis(m.range.last + 1).let { r -> if (r.norme == "bluetooth") r.sous(IntRange.EMPTY) else r.depuis(APPELE.find(r.norme)?.value?.length ?: 0) }
        return Voulu(genre, reste.brut().ifEmpty { null })
    }

    /** « je connecte tes écouteurs Nothing Ear » */
    fun dire(appareil: String?): String {
        val voulu = lire(appareil.orEmpty())
        return listOfNotNull(voulu.genre?.dit, voulu.nom).joinToString(" ").ifEmpty { Genre.ECOUTEURS.dit }
    }

    /** L'appareil qui porte ce nom, écrit ou entendu d'un peu loin (« nothing hear »). */
    fun parNom(nom: String, tous: List<Appareil>): List<Appareil> {
        val voulu = Phrase.normer(nom)
        if (voulu.length < 2) return emptyList()
        fun colle(s: String) = s.replace(" ", "")
        val normes = tous.map { Phrase.normer(it.nom) to it }.filter { it.first.isNotEmpty() }
        fun garder(ok: (String) -> Boolean) = normes.filter { ok(it.first) }.map { it.second }
        return garder { it == voulu || colle(it) == colle(voulu) }
            .ifEmpty { garder { " $voulu " in " $it " } }
            .ifEmpty { garder { du -> du.split(' ').let { mots -> voulu.split(' ').all { it in mots } } } }
            .ifEmpty { garder { " $it " in " $voulu " && it.length >= 3 } }
            .ifEmpty { garder { voulu.length >= 5 && FuzzyMatcher.similarity(colle(it), colle(voulu)) >= 0.8f } }
    }

    /**
     * Les appareils possibles pour cette demande : un seul, plusieurs entre lesquels il faut
     * choisir, ou aucun. Un nom introuvable se rattrape par le genre : « mes écouteurs Nothing »
     * sont ses écouteurs, même enregistrés « Ear (3) ».
     */
    fun choisir(dit: String, tous: List<Appareil>): List<Appareil> {
        parNom(dit, tous).ifEmpty { null }?.let { return it }
        val voulu = lire(dit)
        voulu.nom?.let { parNom(it, tous) }?.ifEmpty { null }?.let { return it }
        val genre = voulu.genre ?: if (voulu.nom == null) Genre.ECOUTEURS else return emptyList()
        // Beaucoup d'appareils se disent seulement « audio ».
        return tous.filter { it.genre == genre }.ifEmpty { tous.filter { it.genre == Genre.SON } }
    }

    private val NOMS_D_ECOUTEURS = setOf("ear", "ears", "buds", "bud", "airpods", "earbuds", "earphones", "headphones", "headphone", "headset", "casque", "ecouteurs", "freebuds")

    /** Le nom en dit souvent plus que ce que l'appareil annonce de lui-même. */
    fun genre(nom: String, annonce: Genre?): Genre? =
        if (Phrase.normer(nom).split(' ').any { it in NOMS_D_ECOUTEURS }) Genre.ECOUTEURS else annonce
}
