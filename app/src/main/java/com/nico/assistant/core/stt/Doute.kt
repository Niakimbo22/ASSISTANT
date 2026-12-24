package com.nico.assistant.core.stt

import com.nico.assistant.core.moteur.Phrase
import com.nico.assistant.core.noms.Phonetique
import kotlin.math.abs

/**
 * Le moteur vocal d'Android rend toujours un texte, même quand il n'a rien reconnu : « bouc
 * émissaire » devient trois mots qui n'ont rien à faire ensemble. Ici, les indices qu'il s'est
 * trompé. Fonctions pures : rien n'est envoyé, on décide seulement si la phrase mérite d'être
 * réécoutée.
 */
object Doute {

    enum class Raison {
        /** « Non, j'ai dit… » : il corrige Talos. */
        CORRIGE,

        /** Il redit presque la même chose. */
        REDIT,

        /** « Ça veut dire quoi, … » : on ne demande le sens que d'un mot rare. */
        MOT_RARE,

        /** Le moteur vocal hésite lui-même entre plusieurs textes. */
        HESITATION,

        /** Deux ou trois mots seuls : rien autour pour aider le moteur vocal à les deviner. */
        MOTS_SEULS
    }

    /**
     * @param autres les autres textes que le moteur vocal a envisagés
     * @param confiance sa note, de 0 à 1 ; `null` ou 0 : il n'en donne pas
     * @param suite la phrase continue une conversation : « et demain ? » y est normal
     * @param avant ce qu'il a dit juste avant, si c'était il y a peu
     */
    fun chercher(entendu: String, autres: List<String> = emptyList(), confiance: Float? = null, suite: Boolean = false, avant: String? = null): Raison? {
        val n = Phrase.normer(entendu)
        if (n.isEmpty()) return null
        return when {
            corrige(entendu) && (avant != null || n.startsWith("non")) -> Raison.CORRIGE
            avant != null && redit(avant, entendu) -> Raison.REDIT
            SENS.containsMatchIn(n) -> Raison.MOT_RARE
            hesite(n, autres.map(Phrase::normer), confiance) -> Raison.HESITATION
            !suite && motsSeuls(n) -> Raison.MOTS_SEULS
            else -> null
        }
    }

    fun corrige(entendu: String): Boolean = CORRIGE.containsMatchIn(Phrase.normer(entendu))

    /** « Non, j'ai dit bouc émissaire » → « bouc émissaire » ; `null` s'il ne redit rien. */
    fun apresCorrection(entendu: String): String? {
        val p = Phrase.de(entendu)
        val m = CORRIGE.find(p.norme) ?: return entendu
        return p.depuis(m.range.last + 1).takeIf { !it.vide }?.brut(ponctuation = true)
    }

    /** « C'est pas ce que j'ai dit », sans redire quoi : il n'y a rien à réécouter là-dedans. */
    fun corrigeSansRedire(entendu: String): Boolean = CORRIGE.replace(Phrase.normer(entendu), "").isBlank()

    /** Mal entendu deux fois, un même mot s'écrit rarement pareil : on compare les sons, pas les lettres. */
    internal fun redit(avant: String, maintenant: String): Boolean {
        val a = code(avant)
        val b = code(maintenant)
        if (minOf(a.length, b.length) < 4) return false
        return Phonetique.distance(a, b) <= maxOf(a.length, b.length) * 0.3f
    }

    /** Ces deux textes peuvent venir du même son. Sert à ne pas apprendre n'importe quoi. */
    fun plausible(entendu: String, juste: String): Boolean {
        val a = code(entendu)
        val b = code(juste)
        return a.isNotEmpty() && b.isNotEmpty() && Phonetique.distance(a, b) <= maxOf(a.length, b.length) * 0.5f
    }

    private fun code(t: String) = Phrase.normer(t).split(' ').joinToString("") { if (it.all(Char::isDigit)) it else Phonetique.code(it) }

    private fun hesite(n: String, autres: List<String>, confiance: Float?): Boolean {
        if (confiance != null && confiance > 0f && confiance < CONFIANCE_BASSE) return true
        val voisins = autres.filter { it.isNotEmpty() && it != n }.distinct().take(4)
        if (voisins.size < 2) return false
        val mots = n.split(' ').filter { it.length >= 3 && it !in COURANTS }
        if (mots.isEmpty()) return false
        val sons = voisins.map { v -> v.split(' ').map { Phonetique.code(it) }.toSet() }
        // « mets » ou « mais », « lève » ou « lèvent » se disent pareil : ce n'est pas une hésitation.
        fun pareil(a: String, b: String) = a == b || (minOf(a.length, b.length) >= 3 && abs(a.length - b.length) == 1 && (a.startsWith(b) || b.startsWith(a)))
        val contestes = mots.count { m -> val c = Phonetique.code(m); sons.count { v -> v.none { pareil(it, c) } } * 2 >= sons.size }
        return contestes * 2 >= mots.size
    }

    private fun motsSeuls(n: String): Boolean {
        val mots = n.split(' ')
        if (mots.size > 4 || n.length < 4 || mots.any { m -> m.all(Char::isDigit) }) return false
        return mots.none { it in COURANTS }
    }

    private const val CONFIANCE_BASSE = 0.5f

    private val CORRIGE = Regex(
        "^(?:(?:non|nan|mais|bah|talos|eh) )*(?:" +
            // « J'ai dit à ma mère que… » raconte autre chose.
            "(?:moi )?(?:j ai|je t ai) dit(?! (?:a|au|aux|la verite|oui|non)\\b)|je (?:disais|parlais de)|" +
            "(?:c est |c etait )?pas (?:du tout )?ce que j ai dit|" +
            "(?:tu (?:as|n as|m as|ne m as)|t as|t ) ?(?:mal|pas|rien|tres mal)(?: bien)? (?:compris|entendu)(?: ce que j ai dit)?)\\b(?: que\\b| c est\\b)?"
    )

    private val SENS = Regex("\\b(?:(?:ca |cela )?(?:veut|voulait|voudrait) dire|veulent dire|signifie|signification|definition|definis|synonymes?|comment (?:s ecrit|on ecrit|ca s ecrit|se prononce)|orthographe|etymologie)\\b")

    /**
     * Les mots de tous les jours, que le moteur vocal reconnaît bien et qui portent la phrase :
     * dès qu'il y en a un, ce ne sont plus des mots seuls.
     */
    private val COURANTS = (
        "je tu il elle on nous vous ils elles moi toi lui ca c ce cet cette ces j t m s l d qu n y " +
            "qui que quoi quel quelle quels quelles quand ou comment pourquoi combien est sont etait sera es suis ai as a ont avoir etre " +
            "oui non ok okay ouais nan merci bonjour bonsoir salut coucou hello bye stop continue encore suite suivant autre " +
            "dis dit dire raconte explique parle montre cherche trouve donne traduis calcule resume lis lire fais fait faire mets met " +
            "ouvre lance ferme coupe allume eteins monte baisse appelle envoie ecris ajoute annule supprime rappelle reveille " +
            "veux peux peut faut vais va vas aller sais connais aime pense penses crois voir " +
            "aujourd hui demain hier maintenant matin soir midi heure heures jour date meteo temps musique blague histoire " +
            "mais donc alors si pas plus moins tres bien mal bon beau super cool genial"
        ).split(' ').toSet()
}
