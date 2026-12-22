package com.nico.assistant.ia

import kotlinx.coroutines.CancellationException

/**
 * « Parle-moi un peu de toi » : une petite discussion où Talos pose une question à la fois, puis
 * un bilan de ce qu'il a compris. Il ne retient rien lui-même : la liste est à valider.
 *
 * Si le cerveau cale en route, des questions toutes prêtes prennent le relais.
 */
class Entretien(private val cerveaux: List<Cerveau>, private val nom: String, private val connus: List<String>) {

    private var session: SessionCerveau? = null
    private val echanges = mutableListOf<Pair<String, String>>()

    var question: String = "Et au fait, parle-moi un peu de toi${if (nom.isBlank()) "" else ", $nom"}. Tu fais quoi dans la vie ?"
        private set

    val numero: Int get() = echanges.size + 1
    val aDitQuelqueChose: Boolean get() = echanges.any { it.second.isNotBlank() }

    /**
     * @param reponse ce qu'il vient de dire, vide s'il a passé la question
     * @return la question suivante, ou `null` : c'est fini
     */
    suspend fun repondre(reponse: String): String? {
        echanges += question to reponse.trim()
        if (echanges.size >= QUESTIONS || (reponse.isNotBlank() && FINI.matches(reponse.lowercase().trim().trimEnd('.', '!')))) return null
        question = suivante(reponse) ?: SECOURS[(echanges.size - 1).coerceAtMost(SECOURS.lastIndex)]
        return question
    }

    private suspend fun suivante(reponse: String): String? {
        val cerveau = cerveaux.firstOrNull() ?: return null
        return tenter {
            val s = session ?: cerveau.ouvrir(CONSIGNE_DISCUSSION.format(nom.ifBlank { "l'utilisateur" }, connus.ifEmpty { listOf("rien encore") }.joinToString(" ; ")), emptyList()).also { session = it }
            val debut = if (echanges.size == 1) "Tu as demandé : « ${echanges.first().first} »\n" else ""
            val reste = QUESTIONS - echanges.size
            s.envoyer(debut + (reponse.ifBlank { "[Il préfère passer cette question.]" }) + if (reste == 1) "\n[Dernière question.]" else "")
                .texte.trim().takeIf { it.isNotEmpty() }
        }
    }

    /** @return les faits compris, prêts à relire ; `null` si aucun cerveau n'a pu répondre */
    suspend fun bilan(): List<String>? {
        fermer()
        if (!aDitQuelqueChose) return emptyList()
        val texte = echanges.filter { it.second.isNotBlank() }.joinToString("\n") { (q, r) -> "Talos : $q\nLui : $r" }
        for (cerveau in cerveaux) {
            val reponse = tenter {
                cerveau.ouvrir(CONSIGNE_BILAN.format(nom.ifBlank { "Il" }), emptyList()).use { it.envoyer(texte).texte }
            } ?: continue
            return lireFaits(reponse).filterNot { f -> connus.any { it.equals(f, ignoreCase = true) } }
        }
        return null
    }

    fun fermer() {
        session?.close()
        session = null
    }

    private suspend fun <T> tenter(bloc: suspend () -> T): T? = try {
        bloc()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        fermer()
        null
    }

    companion object {
        const val QUESTIONS = 6

        private val FINI = Regex("(?:non )?(?:c'est tout|c'est bon|stop|on arrête|on arrete|j'ai fini|rien d'autre|rien de plus|non rien)(?: merci)?")

        private val SECOURS = listOf(
            "Et les gens qui comptent pour toi, ils s'appellent comment ?",
            "Tu aimes quoi ? Musique, jeux, sport, autre chose ?",
            "À quoi ressemble une journée normale pour toi ?",
            "Tu as un projet en ce moment ?",
            "Autre chose que je devrais savoir ?"
        )

        private const val CONSIGNE_DISCUSSION =
            "Tu es Talos, l'assistant vocal personnel de %s, et vous faites connaissance. À chaque message, réagis en quelques mots chaleureux à ce qu'il vient de dire, " +
                "puis pose UNE seule question courte. Tutoie-le. Trente mots maximum, français parlé, sans émoji ni liste. " +
                "Couvre peu à peu : ses proches et leurs prénoms, ses goûts, ses journées, ses projets. Rebondis sur ce qu'il raconte. " +
                "Si un nom te paraît mal transcrit, demande comment il s'écrit. Ne demande jamais de mot de passe, d'adresse exacte, ni rien sur l'argent ou la santé. " +
                "Tu sais déjà : %s."

        private const val CONSIGNE_BILAN =
            "Voici une discussion orale transcrite automatiquement. Liste les faits durables et utiles que la personne a clairement dits sur elle (proches, goûts, habitudes, projets). " +
                "Un fait par ligne, commençant par « - », une phrase courte à la troisième personne, avec le sujet « %s ». Garde les prénoms tels quels. " +
                "N'invente rien, ne déduis rien, ignore ce qui est vague ou passager. Quinze lignes maximum. S'il n'y a rien, réponds « RIEN »."

        private val PUCE = Regex("^[-•*] ")

        internal fun lireFaits(texte: String): List<String> = texte.lines().map { it.trim() }
            .filter { PUCE.containsMatchIn(it) }
            .map { it.trimStart('-', '•', '*', ' ').replace("**", "").trimEnd('.', ' ') }
            .filter { it.length in 4..200 }.distinct().take(15)
    }
}
