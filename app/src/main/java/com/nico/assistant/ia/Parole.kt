package com.nico.assistant.ia

/** Où vont les phrases de l'IA, dès qu'elles sont prêtes. */
interface Parole {
    /** Une phrase complète et nettoyée, à dire à la suite des précédentes. */
    fun phrase(texte: String)

    /** La même phrase telle qu'écrite, avec ses mots importants et ses puces : pour l'écran. Appelée juste avant. */
    fun affiche(brut: String) = Unit

    /** Le cerveau a calé en pleine réponse : ce qui a commencé ne compte plus. */
    fun annuler()

    companion object {
        val MUETTE = object : Parole {
            override fun phrase(texte: String) = Unit
            override fun annuler() = Unit
        }
    }
}

/**
 * Transforme un texte qui arrive par petits bouts en phrases entières. La première sort dès
 * que possible, quitte à s'arrêter à une virgule si elle est longue : c'est elle qui fixe le
 * temps de réaction de Talos.
 */
class DecoupeurPhrases(private val surBrut: (String) -> Unit = {}, private val surPhrase: (String) -> Unit) {

    private val tampon = StringBuilder()
    private var premiere = true

    fun ajouter(morceau: String) {
        tampon.append(morceau)
        while (true) {
            val fin = coupure() ?: return
            sortir(fin)
        }
    }

    /** Fin de la réponse : dit ce qui reste. */
    fun terminer() = sortir(tampon.length)

    private fun sortir(fin: Int) {
        val brut = tampon.substring(0, fin)
        val phrase = TalosIa.nettoyer(brut)
        tampon.delete(0, fin)
        if (phrase.none { it.isLetterOrDigit() }) return
        premiere = false
        surBrut(brut)
        surPhrase(phrase)
    }

    private fun coupure(): Int? {
        for (i in tampon.indices) {
            val c = tampon[i]
            if (c == '\n' && i > 0) return i + 1
            // Il faut voir la suite : « 3.5 » ou « 14 h. » ne finissent pas une phrase.
            val suivant = tampon.getOrNull(i + 1) ?: return null
            if (c in FINS && suivant.isWhitespace() && !abreviation(i)) return i + 1
            if (premiere && i >= LONGUE && c in PAUSES && suivant.isWhitespace()) return i + 1
        }
        return null
    }

    /** « M. Dupont », « J. K. Rowling » : un point après une ou deux lettres n'est pas une fin. */
    private fun abreviation(point: Int): Boolean {
        if (tampon[point] != '.') return false
        val mot = tampon.substring(0, point).takeLastWhile { !it.isWhitespace() }
        // « 1. Épluche les pommes de terre » : le numéro d'une étape, en début de ligne.
        if (mot.length in 1..2 && mot.all(Char::isDigit) && tampon.substring(0, point - mot.length).isBlank()) return true
        return mot in ABREVIATIONS || (mot.length == 1 && mot[0].isUpperCase())
    }

    private companion object {
        const val FINS = ".!?…"
        const val PAUSES = ",;:"
        const val LONGUE = 45
        val ABREVIATIONS = setOf("MM", "Mme", "Mlle", "Dr", "St", "Ste", "av", "bd", "env", "ex")
    }
}
