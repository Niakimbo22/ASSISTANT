package com.nico.assistant.ia

/**
 * Talos répond en une ou deux secondes, avec un modèle rapide. Derrière, un plus malin relit sa réponse, et
 * Talos se corrige s'il s'est trompé (choix de Nico, 02/01/2027). Fonctions pures.
 */
object Relecture {

    fun consigne(aujourdhui: String): String =
        "Tu relis ce qu'un assistant vocal français vient de répondre, très vite, à une question. Nous sommes le $aujourdhui.\n" +
            "Écris seulement « OK » si sa réponse est juste, même courte, arrondie ou incomplète, si c'est un avis ou un conseil raisonnable, ou au moindre doute de ta part. " +
            "Écris aussi « OK » pour l'actualité, un prix, un score, un titulaire ou tout ce qui a pu changer depuis peu : il a pu chercher sur Internet, pas toi.\n" +
            "Seulement si tu es certain qu'elle contient une erreur qui le tromperait (mauvais fait, mauvais nom, mauvais calcul, question comprise de travers), " +
            "ou s'il a dit ne pas savoir alors que tu es certain de la réponse, écris « FAUX : » suivi de la bonne réponse, en une ou deux phrases courtes à dire à voix haute. Ni excuse, ni explication sur l'erreur."

    /** @param avant l'échange précédent : « et elle mesure combien ? » ne veut rien dire tout seul */
    fun demande(question: String, reponse: String, avant: Pair<String, String>?): String = buildString {
        avant?.let { (lui, toi) -> appendLine("Juste avant, il avait demandé « ${lui.take(RAPPEL)} », et l'assistant avait répondu « ${toi.take(RAPPEL)} ».") }
        appendLine("Sa question, telle que la dictée l'a écrite : « $question »")
        append("La réponse de l'assistant : « $reponse »")
    }

    /** @return la bonne réponse, ou `null` s'il n'y a rien à corriger */
    fun lire(avis: String?): String? = FAUX.find(avis.orEmpty().trim().trim('«', '»', '*', '"', ' '))
        ?.let { TalosIa.nettoyer(it.groupValues[1]).trim('«', '»', '"', ' ', '\u00a0') }?.takeIf { it.length in 2..MAX }

    /** Ce que Talos dit. @param donnee la réponse qu'il avait faite */
    fun dire(donnee: String, juste: String): String =
        (if (IGNORANCE.containsMatchIn(donnee)) "Finalement, j'ai la réponse. " else "Je me corrige. ") + juste.replaceFirstChar { it.uppercase() }

    private const val RAPPEL = 300

    /** Au-delà, ce n'est plus une correction, c'est un cours. */
    private const val MAX = 400
    private val FAUX = Regex("^FAUX\\**\\s*[:.,–-]*\\s*(.+)$", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val IGNORANCE = Regex("(?i)\\b(?:(?:ne |n')?(?:sais|connais|trouve) pas|aucune idée|pas (?:pu|réussi à) (?:trouver|vérifier)|pas (?:trouvé|sûr|certain))")
}
