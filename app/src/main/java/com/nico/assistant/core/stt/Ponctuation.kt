package com.nico.assistant.core.stt

/**
 * La ponctuation d'un message dicté, quand le moteur vocal n'en a pas mis. Des règles prudentes :
 * mieux vaut une virgule qui manque qu'une phrase coupée au mauvais endroit. Fonctions pures, sur
 * le téléphone : un message n'a pas à passer par Internet pour ça.
 */
object Ponctuation {

    /** Les mots ne changent jamais, seulement ce qu'il y a entre eux. */
    fun mettre(texte: String): String {
        val t = texte.trim().replace(Regex("\\s+"), " ")
        if (t.isEmpty()) return t
        // Le moteur vocal a déjà fait le travail.
        if (Regex("[.,;:!?…](?=\\s|$)").containsMatchIn(t)) return majuscules(t)
        var s = SALUT.replace(t) { "${it.groupValues[1]}, " }
        s = AVANT_QUESTION.replace(s) { "${it.groupValues[1]}. " }
        s = s.replace(LIAISON, ", ")
        val phrases = s.split(Regex("(?<=\\.) "))
        return majuscules(phrases.joinToString(" ") { if (estQuestion(it)) "${it.trimEnd('.')} ?" else it })
    }

    internal fun estQuestion(phrase: String): Boolean {
        // « Coucou, tu viens ce soir » : la question commence après le bonjour.
        val p = phrase.lowercase().replace('’', '\'').trimEnd('.', ' ').replace(DEBUT_NEUTRE, "")
        return DEBUT_QUESTION.containsMatchIn(p) || FIN_QUESTION.containsMatchIn(p) || INVERSION.containsMatchIn(p)
    }

    private fun majuscules(t: String): String =
        Regex("(^|[.!?…]\\s+)(\\p{Ll})").replace(t) { it.groupValues[1] + it.groupValues[2].uppercase() }

    private val SALUT = Regex("^((?:salut|coucou|bonjour|bonsoir|hello|hey|wesh|cc|ok|d'accord|oui|ouais|non|désolée?|pardon|merci)(?: (?:maman|papa|mamie|papi|mon amour|mon cœur|bébé|chérie?|tout le monde|les gars|frérot|frère|mec|gros))?) (?=(?:je |j['’]|tu |t['’]|on |il |elle |c['’]|ça |est-ce|qu['’]est|vous |nous |n['’]oublie|appelle|rappelle|dis |peux|as-|es-|comment|merci))", RegexOption.IGNORE_CASE)

    /** « j'arrive dans dix minutes est-ce que tu peux… » : deux phrases. Pas « quand est-ce que ». */
    private val AVANT_QUESTION = Regex("(?<=\\s)((?!(?:que|quand|où|pourquoi|comment|combien|qui|quoi|et|mais|ou|heure|demande|sais|savoir)\\b)[\\p{L}'’-]+) (?=(?:est-ce qu|qu['’]est-ce qu))", RegexOption.IGNORE_CASE)

    private val LIAISON = Regex(" (?=(?:mais|donc|sinon|par contre|du coup) (?!que\\b))", RegexOption.IGNORE_CASE)

    private val DEBUT_NEUTRE = Regex("^(?:(?:salut|coucou|bonjour|bonsoir|hello|hey|ok|et|mais|du coup|sinon|donc|dis|au fait)(?: (?:maman|papa|mamie|papi|mon amour|mon cœur|bébé|chérie?))?,? )+")
    private val DEBUT_QUESTION = Regex("^(?:(?:quand |où |pourquoi |comment |combien |à quelle heure )?est-ce qu|qu'est-ce qu|c'est (?:quoi|quand|où|qui)\\b|pourquoi (?!pas$)|quel(?:le)?s? |à quelle heure|t'es où|tu es où|tu (?:peux|veux|pourrais|viens|rentres|sais) |t'as |ça va$|ça te (?:dit|va)|on se (?:voit|retrouve|rejoint) (?:quand|où|à quelle))")
    private val FIN_QUESTION = Regex(" (?:quand|où|quoi|comment|combien|qui|pourquoi|à quelle heure|ou pas|n'est-ce pas|hein)$")
    private val INVERSION = Regex("^(?:\\S+ ){0,3}(?!rendez-)\\p{L}+-(?:t-)?(?:tu|vous|il|elle|on|ils|elles)\\b")
}
