package com.nico.assistant.core.creation

import com.nico.assistant.action.ActionType
import com.nico.assistant.action.impl.SetVolumeAction
import com.nico.assistant.action.impl.SpeakAction
import com.nico.assistant.core.moteur.Commande
import com.nico.assistant.core.moteur.Phrase
import com.nico.assistant.core.condition.Condition
import com.nico.assistant.data.model.ActionSpec

/**
 * Un raccourci tel que Talos l'a compris.
 *
 * @param phrase ce qu'on dira pour le lancer ; `null` si elle n'a pas été dite
 * @param incompris les bouts de demande qu'il n'a pas su traduire
 * @param question ce qu'il doit savoir avant de pouvoir finir
 */
data class Idee(
    val phrase: String?, val actions: List<ActionSpec>, val incompris: List<String> = emptyList(),
    val conditions: List<Condition> = emptyList(), val question: String? = null
) {
    val complete: Boolean get() = actions.isNotEmpty() && incompris.isEmpty() && question == null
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
        // « "bonne nuit" : coupe le son »
        p.citation()?.let { (dit, suite) -> if (!dit.vide && !suite.vide) return demande(suite).copy(phrase = declencheur(dit)) }
        // « Dire "go" : ouvre Deezer »
        if (p.norme.startsWith("dire ")) p.depuis("dire ".length).citation()?.let { (dit, suite) -> if (!dit.vide && !suite.vide) return demande(suite).copy(phrase = declencheur(dit)) }
        DEBUT.find(p.norme)?.let { m -> return couper(p.depuis(m.range.last + 1)) }
        FIN.find(p.norme)?.let { m ->
            val dit = p.sous(m.groups[1]!!.range)
            return demande(p.sous(0 until m.range.first)).copy(phrase = declencheur(dit.citation()?.first?.takeIf { !it.vide } ?: dit))
        }
        return demande(p)
    }

    /**
     * Où finit la phrase à dire, où commence la demande ? Des guillemets le disent à coup sûr.
     * Sinon une virgule, ou « tu », « alors ». À la dictée il n'y a parfois rien : c'est le premier
     * verbe à partir duquel toute la suite est comprise.
     */
    private fun couper(p: Phrase): Idee {
        p.citation()?.let { (dit, suite) -> if (!dit.vide && !suite.vide) return demande(suite).copy(phrase = declencheur(dit)) }

        // Au-delà de la première virgule, c'est déjà la demande.
        val virgule = p.virgules().firstOrNull()
        val annonce = SUITE.find(p.norme)?.range?.first?.takeIf { virgule == null || it < virgule }
        val verbes = VERBE.findAll(p.norme).map { it.range.first }.filter { (virgule == null || it < virgule) && (annonce == null || it < annonce) }
            // « on mets » : le verbe appartient encore à ce qu'il dira.
            .filter { p.norme.substring(0, it).substringAfterLast(' ') !in INACHEVE }
        fun a(i: Int) = declencheur(p.sous(0 until i)) to p.depuis(i + 1)
        fun essayer(i: Int): Idee? {
            val (dit, suite) = a(i)
            if (dit == null || mots(dit) > PHRASE_MAX) return null
            return demande(suite).takeIf { it.complete }?.copy(phrase = dit)
        }
        (listOfNotNull(annonce) + verbes + listOfNotNull(virgule)).distinct().forEach { i -> essayer(i)?.let { return it } }
        // Un verbe inattendu : n'importe où, mais jamais en laissant un bout de demande dans la phrase à dire.
        if (annonce == null) p.norme.indices.filter { p.norme[it] == ' ' && (virgule == null || it < virgule) && !VERBE.containsMatchIn(p.norme.substring(0, it) + " ") }
            .forEach { i -> essayer(i)?.let { return it } }

        val (dit, suite) = listOfNotNull(annonce, virgule).map(::a).firstOrNull { (dit, _) -> dit != null && mots(dit) <= PHRASE_MAX }
            ?: return Idee(null, emptyList(), listOf(p.brut()))
        return demande(suite).copy(phrase = dit)
    }

    private fun declencheur(p: Phrase): String? =
        p.brut().trim(' ', ',', '«', '»', '"', '“', '”', '.', ':').replace(Regex("^(?:que |qu['’])", RegexOption.IGNORE_CASE), "").takeIf { it.isNotBlank() }?.lowercase()

    private fun demande(p: Phrase): Idee {
        val q = sansSujet(p)
        val morceaux = morceaux(q)
        val actions = mutableListOf<ActionSpec>()
        val incompris = mutableListOf<String>()
        var i = 0
        while (i < morceaux.size) {
            // Le plus long d'abord : « envoie j'arrive et à tout de suite à papa » est une seule demande.
            val pris = (morceaux.size downTo i + 1).firstNotNullOfOrNull { fin ->
                entiere(q.sous(morceaux[i].first..morceaux[fin - 1].last))?.let { fin to it }
            }
            if (pris == null) incompris += q.sous(morceaux[i++]).brut() else {
                actions += pris.second
                i = pris.first
            }
        }
        return Idee(null, actions, incompris)
    }

    /** Où commence et finit chaque demande : à une virgule, à « et », ou au verbe suivant quand on dicte sans pause. */
    private fun morceaux(p: Phrase): List<IntRange> {
        val ordres = (SUITE.findAll(p.norme) + VERBE.findAll(p.norme)).map { it.range.first }.filter { p.norme.substring(0, it).substringAfterLast(' ') !in INACHEVE + SUJETS }
        val coupes = (LIAISONS.findAll(p.norme).map { it.range } + p.virgules().map { it..it } + ordres.map { it..it }).sortedWith(compareBy({ it.first }, { -it.last }))
        var debut = 0
        val liste = mutableListOf<IntRange>()
        for (c in coupes) {
            if (c.first < debut) continue
            liste += debut until c.first
            debut = c.last + 1
        }
        return (liste + listOf(debut until p.norme.length)).filterNot { it.isEmpty() }
    }

    /** Les actions de [p], ou `null` s'il en manque un bout. */
    private fun entiere(p: Phrase): List<ActionSpec>? {
        val q = sansSujet(p)
        if (q.vide) return null
        DIRE.matchEntire(q.norme)?.let { m ->
            // « dis bonne nuit et coupe le son » : la suite est une autre demande.
            val quoi = q.sous(m.groups[1]!!.range)
            // « dis "bonjour" ouvre Deezer » : seul ce qui est entre guillemets se dit.
            quoi.citation()?.let { (cite, reste) -> return if (cite.vide || !reste.vide) null else listOf(parler(cite.brut(ponctuation = true).replaceFirstChar { it.uppercase() })) }
            return if (LIAISONS.containsMatchIn(quoi.norme) || quoi.virgules().isNotEmpty()) null else listOf(parler(quoi.brut(ponctuation = true).replaceFirstChar { it.uppercase() }))
        }
        val dit = q.brut(ponctuation = true)
        // « tu donnes l'heure » vaut « donne l'heure ».
        val commandes = comprendre(dit) ?: PRESENT.find(dit)?.let { comprendre(dit.removeRange(it.groups[1]!!.range)) } ?: return null
        return commandes.flatMap { c -> traduire(c) ?: return null }.takeIf { it.isNotEmpty() }
    }

    private fun traduire(c: Commande): List<ActionSpec>? = when {
        // « un minuteur jusqu'à 21 h » : la durée dépend du jour où il le dira.
        c.duMoment -> null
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
    private fun sansSujet(p: Phrase): Phrase = (POUR_MOI.find(p.norme) ?: SUJET.find(p.norme))?.let { p.depuis(it.range.last + 1) } ?: p

    companion object {
        private const val QUAND = "(?:quand|lorsque|si|des que|(?:a )?chaque fois que)"
        private const val JE_DIS = "(?:je|j)(?: (?:te|t))? (?:dis|dit|dirai|dirais|lance|demande)(?: juste| simplement)?"

        /** Ce qu'on dit avant d'expliquer : « Talos, je voudrais que quand… ». */
        private const val AVANT = "(?:(?:talos|alors|ok|bon|euh|donc|et|maintenant|desormais|a partir de maintenant|la prochaine fois(?: que)?|(?:retiens|note|sache|apprends|j aimerais|je voudrais|je veux|il faut|faut) que) )*"
        private val DEBUT = Regex("^$AVANT(?:.{0,40}?\\b(?:reflexe|raccourci|routine|automatisation|action)(?: pour que| qui fait que| ou)? )?(?:et )?$QUAND $JE_DIS (?:que )?")
        private val FIN = Regex(" $QUAND $JE_DIS (?:que )?(.+)$")

        private const val TU = "(?:tu (?:vas|dois|devras|peux|pourrais)|(?:je (?:veux|voudrais)|j aimerais|il faut|faut|faudrait|il faudrait)(?: que)? tu(?: me)?(?= )|tu)"
        private val SUITE = Regex(" (?:alors|$TU|que tu)(?= )")
        private val SUJET = Regex("^(?:(?:alors|et|puis|ensuite|apres|aussi|que|$TU)(?: |$))+(?!me |m |nous )")

        /** « tu me donnes l'heure », « tu m'ouvres Deezer » : un ordre. « tu m'appelles » parle de lui. */
        private val POUR_MOI = Regex("^(?:(?:et|que|alors) )*tu (?:me |m )(?=(?:donn|dis|dit|lis|lit|ouvr|lanc|montr|mont|met|allum|eteins|coup|baiss|jou|connect)\\w* )")

        /** Le « s » de « tu donnes », absent de l'impératif. */
        private val PRESENT = Regex("^\\p{L}+e(s) ")

        /** Un ordre qui commence, à l'impératif ou après « tu ». */
        private val VERBE = Regex(
            " (?=(?:(?:re)?(?:mets?|coup(?:e|es)|activ(?:e|es)|desactiv(?:e|es)|allum(?:e|es)|etein(?:s|t)|lanc(?:e|es)|ouvr(?:e|es)|ferm(?:e|es)|mont(?:e|es)|baiss(?:e|es)|augment(?:e|es)|diminu(?:e|es)|" +
                "connect(?:e|es)|envo(?:ie|ies)|ecris|appell(?:e|es)|jou(?:e|es)|arret(?:e|es)|enlev(?:e|es)|regl(?:e|es)|programm(?:e|es)|verrouill(?:e|es)|dis|donn(?:e|es)|prends?|fais)) )"
        )

        /** Après ces mots, la phrase à dire n'est pas finie. */
        private val INACHEVE = setOf("on", "je", "j", "il", "elle", "ils", "elles", "nous", "vous", "te", "t", "me", "m", "se", "s", "le", "la", "les", "l", "un", "une", "des", "du", "de", "d", "a", "au", "et", "que", "qu", "ne", "n", "mon", "ma", "mes", "en", "y")

        /** Le verbe qui suit est déjà le leur. */
        private val SUJETS = setOf("tu", "alors", "vas", "dois", "devras", "peux", "pourrais", "faut", "faudrait", "veux", "voudrais")

        private val LIAISONS = Regex(" (?:et puis|et ensuite|et apres|puis|ensuite|et) ")
        private val DIRE = Regex("(?:dis|dit|di|repond(?:s|re)?|dire)(?: moi)? (.+)")

        /** Un raccourci se lance à la voix. Ces moments-là sont le travail des propositions. */
        private val MOMENT = Regex("^$QUAND (?:je |j |mon |mes |le |la |les |il |ma |on )")

        /** Au-delà, personne ne redira cette phrase. */
        private const val PHRASE_MAX = 8

        private fun mots(texte: String) = Phrase.normer(texte).split(' ').size

        /** Un choix, une condition, une question, un calcul : les règles du téléphone en rateraient la moitié. */
        private val NUANCE = Regex(
            "\\b(?:si|sinon|selon|fonction|depend|sauf|seulement|uniquement|ou|soit|demande|demander|demandes|question|repond|reponds|propose|verifie|regarde|" +
                "sache|d abord|avant|apres|jusqu|tant que|pendant|toutes les|tous les|chaque|plus tot|plus tard|pareil|sauf si|a moins)\\b"
        )

        /**
         * Assez simple pour les règles du téléphone, tout de suite et sans Internet : « quand je dis
         * bonne nuit, coupe le son ». Le reste mérite que l'IA y réfléchisse.
         */
        fun estSimple(texte: String): Boolean {
            val p = Phrase.de(texte.trim())
            val reste = DEBUT.find(p.norme)?.let { p.norme.substring(it.range.last + 1) } ?: FIN.find(p.norme)?.let { p.norme.substring(0, it.range.first) } ?: p.norme
            return reste.split(' ').size <= 25 && !NUANCE.containsMatchIn(reste)
        }

        private val EXPLIQUE = Regex("^$AVANT$QUAND (?:je|j)(?: (?:te|t))? (?:dis|dit|dirai|dirais)(?: juste| simplement)? .+ .+")

        /** « Ouvre Deezer quand je te dis go » : l'ordre d'abord. */
        private val EXPLIQUE_APRES = Regex("^(?:talos )?(?!.*\\b(?:quoi|comment|pourquoi|quel|quelle)\\b)${VERBE.pattern.trim()}.+ $QUAND je (?:te )?dis .+")
        private val VEUT_UN_RACCOURCI = Regex(
            "^(?:.{0,30} )?(?:(?:cree|creer|ajoute|ajouter|programme|programmer|enregistre|enregistrer)(?: moi)? (?:un |une )?(?:nouveau |nouvelle )?(?:reflexe|raccourci|routine|automatisation|action)|" +
                // « Faire une action », « une routine sportive » : souvent tout autre chose.
                "(?:fais|faire|prepare|preparer|apprends|apprendre)(?: moi| toi)? (?:un |une )?(?:nouveau |nouvelle )?(?:reflexe|raccourci|automatisation))\\b(.*)"
        )

        /** « On peut créer un réflexe ? » : il n'a encore rien expliqué, il n'y a rien à réfléchir. */
        fun annonce(texte: String): Boolean {
            val m = VEUT_UN_RACCOURCI.matchEntire(Phrase.normer(texte)) ?: return false
            return m.groupValues[1].split(' ').none { it.isNotEmpty() && it !in FORMULES }
        }

        private val FORMULES = setOf("s", "il", "te", "plait", "stp", "talos", "ensemble", "maintenant", "la", "avec", "moi", "toi", "vocal", "merci", "ou", "pas", "hein", "personnalise", "pour")

        /** « Quand je te dis bonne nuit, coupe le son » : il explique, il ne commande pas. */
        fun explique(texte: String): Boolean = Phrase.normer(texte).let { EXPLIQUE.matches(it) || EXPLIQUE_APRES.matches(it) || VEUT_UN_RACCOURCI.matches(it) }

        /** « Quand je branche mon casque, mets ma musique » : pas un raccourci vocal. */
        fun estUnMoment(texte: String): Boolean = Phrase.normer(texte).let { MOMENT.containsMatchIn(it) && !DEBUT.containsMatchIn(it) }
    }
}
