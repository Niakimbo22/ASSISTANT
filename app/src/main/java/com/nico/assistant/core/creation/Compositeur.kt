package com.nico.assistant.core.creation

import com.nico.assistant.action.ActionType
import com.nico.assistant.action.impl.SetVolumeAction
import com.nico.assistant.action.impl.SpeakAction
import com.nico.assistant.core.moteur.Commande
import com.nico.assistant.core.moteur.Phrase
import com.nico.assistant.data.model.ActionSpec

/**
 * Un raccourci tel que Talos l'a compris.
 *
 * @param phrase ce qu'on dira pour le lancer ; `null` si elle n'a pas été dite
 * @param incompris les bouts de demande qu'il n'a pas su traduire
 */
data class Idee(val phrase: String?, val actions: List<ActionSpec>, val incompris: List<String> = emptyList()) {
    val complete: Boolean get() = actions.isNotEmpty() && incompris.isEmpty()
}

/**
 * « Quand je dis bonne nuit, coupe le son et mets un réveil à 7 h » → un raccourci.
 *
 * Tout se fait sur le téléphone, avec les règles du moteur interne ; ce qui lui échappe est rendu
 * dans [Idee.incompris], pour l'IA.
 *
 * @param comprendre une demande simple → ses commandes, ou `null` si elle n'est pas comprise en entier
 */
class Compositeur(private val comprendre: (String) -> List<Commande>?) {

    fun composer(texte: String): Idee {
        val p = Phrase.de(texte.trim())
        DEBUT.find(p.norme)?.let { m -> return couper(p.depuis(m.range.last + 1)) }
        FIN.find(p.norme)?.let { m ->
            return demande(p.sous(0 until m.range.first)).copy(phrase = declencheur(p.sous(m.groups[1]!!.range)))
        }
        return demande(p)
    }

    /**
     * Où finit la phrase à dire, où commence la demande ? Une virgule ou « alors » le dit. À la
     * dictée il n'y a rien : c'est là où la suite devient une demande comprise.
     */
    private fun couper(p: Phrase): Idee {
        val nettes = (SUITE.findAll(p.norme).map { it.range.first } + p.virgules()).sorted().toList()
        val espaces = p.norme.indices.filter { p.norme[it] == ' ' }
        fun a(i: Int) = declencheur(p.sous(0 until i)) to p.depuis(i + 1)
        val essais = (nettes + espaces).distinct().asSequence().map(::a).filter { it.first != null }
        // Tout compris d'un coup, sinon le premier découpage net, sinon rien n'est compris.
        essais.forEach { (dit, suite) -> demande(suite).takeIf { it.complete }?.let { return it.copy(phrase = dit) } }
        val (dit, suite) = nettes.map(::a).firstOrNull { it.first != null }
            ?: return Idee(null, emptyList(), listOf(p.brut()))
        return demande(suite).copy(phrase = dit)
    }

    private fun declencheur(p: Phrase): String? =
        p.brut().trim(' ', ',', '«', '»', '"', '“', '”', '.', ':').takeIf { it.isNotBlank() }?.lowercase()

    private fun demande(p: Phrase): Idee {
        val morceaux = morceaux(sansSujet(p))
        val actions = mutableListOf<ActionSpec>()
        val incompris = mutableListOf<String>()
        var i = 0
        while (i < morceaux.size) {
            // Le plus long d'abord : « envoie j'arrive et à tout de suite à papa » est une seule demande.
            val pris = (morceaux.size downTo i + 1).firstNotNullOfOrNull { fin ->
                entiere(morceaux.subList(i, fin).joinToString(" et ") { it.brut(ponctuation = true) }.let(Phrase::de))?.let { fin to it }
            }
            if (pris == null) incompris += morceaux[i++].brut() else {
                actions += pris.second
                i = pris.first
            }
        }
        return Idee(null, actions, incompris)
    }

    private fun morceaux(p: Phrase): List<Phrase> {
        val coupes = (LIAISONS.findAll(p.norme).map { it.range } + p.virgules().map { it..it }).sortedBy { it.first }
        var debut = 0
        val liste = mutableListOf<Phrase>()
        for (c in coupes) {
            if (c.first < debut) continue
            liste += p.sous(debut until c.first)
            debut = c.last + 1
        }
        return (liste + p.depuis(debut)).filterNot { it.vide }
    }

    /** Les actions de [p], ou `null` s'il en manque un bout. */
    private fun entiere(p: Phrase): List<ActionSpec>? {
        val q = sansSujet(p)
        if (q.vide) return null
        DIRE.matchEntire(q.norme)?.let { m ->
            // « dis bonne nuit et coupe le son » : la suite est une autre demande.
            val quoi = q.sous(m.groups[1]!!.range)
            return if (LIAISONS.containsMatchIn(quoi.norme)) null else listOf(parler(quoi.brut(ponctuation = true).replaceFirstChar { it.uppercase() }))
        }
        val commandes = comprendre(q.brut(ponctuation = true)) ?: return null
        return commandes.flatMap { c -> traduire(c) ?: return null }.takeIf { it.isNotEmpty() }
    }

    private fun traduire(c: Commande): List<ActionSpec>? = when {
        c.actions.isNotEmpty() -> c.actions.map(::fixer)
        // La réponse est celle de maintenant ; dans un raccourci, elle doit se recalculer.
        c.libelle == "Heure" -> listOf(parler("Il est {heure}"))
        c.libelle == "Date" -> listOf(parler("On est le {date}"))
        c.libelle == "Batterie" -> listOf(parler("Batterie à {batterie} %"))
        else -> null
    }

    /**
     * « baisse la luminosité », « coupe le son » : dans un raccourci, un niveau net se relit et se
     * modifie, et donne la même chose à chaque fois. Seul « monte le son » reste un écart.
     */
    private fun fixer(a: ActionSpec): ActionSpec {
        val change = a.params[SetVolumeAction.PARAM_CHANGE] ?: return a
        val niveau = when {
            a.type == ActionType.SET_BRIGHTNESS -> if (change.startsWith("-")) "15" else "90"
            change == SetVolumeAction.MUTE -> "0"
            change == SetVolumeAction.UNMUTE -> "50"
            else -> return a
        }
        return a.copy(params = a.params - SetVolumeAction.PARAM_CHANGE + (SetVolumeAction.PARAM_LEVEL to niveau))
    }

    private fun parler(texte: String) = ActionSpec(type = ActionType.SPEAK, params = mapOf(SpeakAction.PARAM_TEXT to texte))

    /** « alors tu coupes le son » → « coupes le son ». */
    private fun sansSujet(p: Phrase): Phrase = SUJET.find(p.norme)?.let { p.depuis(it.range.last + 1) } ?: p

    companion object {
        private const val QUAND = "(?:quand|lorsque|si|des que|chaque fois que|a chaque fois que)"
        private const val JE_DIS = "(?:je|j)(?: (?:te|t))? (?:dis|dit|dirai|dirais|lance|demande)(?: juste| simplement)?"
        private val DEBUT = Regex("^(?:.{0,40}?\\braccourci(?: pour que| qui fait que| ou)? )?(?:et )?$QUAND $JE_DIS ")
        private val FIN = Regex(" $QUAND $JE_DIS (.+)$")
        private val SUITE = Regex(" (?=(?:alors|tu|je veux que tu|il faut que tu|fais) )")
        private val SUJET = Regex("^(?:(?:alors|et|que|tu|je veux que tu|il faut que tu)(?: |$))+(?!me |m |nous )")
        private val LIAISONS = Regex(" (?:et puis|et ensuite|et apres|puis|ensuite|et) ")
        private val DIRE = Regex("(?:dis|dit|di|repond(?:s|re)?|dire)(?: moi)? (.+)")

        /** Un raccourci se lance à la voix. Ces moments-là sont le travail des propositions. */
        private val MOMENT = Regex("^$QUAND (?:je |j |mon |mes |le |la |les |il |ma |on )")

        /** « Quand je branche mon casque, mets ma musique » : pas un raccourci vocal. */
        fun estUnMoment(texte: String): Boolean = Phrase.normer(texte).let { MOMENT.containsMatchIn(it) && !DEBUT.containsMatchIn(it) }
    }
}
