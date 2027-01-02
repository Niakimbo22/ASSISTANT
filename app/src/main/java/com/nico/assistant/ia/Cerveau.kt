package com.nico.assistant.ia

/**
 * Un cerveau = un modèle de langage qui sait appeler des outils. Gemini (en ligne) et Gemma
 * (sur le téléphone) offrent la même interface : Talos ne sait pas lequel lui répond.
 */
interface Cerveau {
    /** Nom montré à l'écran (« Gemini », « Gemma »). */
    val nom: String

    /** Ce qu'il peut lire d'un coup : au-delà, il ne répond pas du tout. */
    val carrure: Carrure get() = Carrure.GRANDE

    /** Ouvre une conversation : [systeme] fixe la personnalité, [outils] ce que l'IA peut faire. */
    suspend fun ouvrir(systeme: String, outils: List<OutilIa>): SessionCerveau

    /** Le même, quand la réponse compte plus que la vitesse : il prend le temps de réfléchir. */
    fun approfondi(): Cerveau = this

    /** Le même, quand quelqu'un attend la réponse à voix haute : le plus rapide, avec un peu de réflexion. */
    fun vif(): Cerveau = this

    /** Prépare ce qui peut l'être pendant que l'utilisateur parle (connexion…). Ne lève jamais. */
    suspend fun prechauffer() = Unit
}

enum class Carrure {
    /** Toute la personnalité, tous les outils. */
    GRANDE,

    /** L'IA du téléphone : une consigne courte et les outils utiles, sinon tout déborde. Voir [CatalogueOutils.alleger]. */
    PETITE,

    /** Le second essai, quand même ça n'est pas passé : répondre, sans outil ni souvenir de la discussion. */
    MINIMALE
}

/** Une conversation en cours. Elle garde son historique : c'est ce qui donne le fil. */
interface SessionCerveau : AutoCloseable {
    /** La demande qui suit se calcule ou se compare : elle mérite un peu de réflexion. Le reste doit partir tout de suite. */
    fun exigeante(oui: Boolean) = Unit

    /**
     * Les outils ont fait ce qu'il fallait, et Talos conclut lui-même : inutile de redemander au cerveau
     * quoi dire. L'échange entre dans le fil comme si le cerveau l'avait dit.
     * @return faux si cette session ne sait pas faire sans [rendre]
     */
    fun conclure(resultats: List<ResultatOutil>, texte: String): Boolean = false

    /** Ce que l'utilisateur vient de dire. */
    suspend fun envoyer(texte: String): Reponse

    /** Les résultats des outils que l'IA a demandés au tour précédent. */
    suspend fun rendre(resultats: List<ResultatOutil>): Reponse

    /**
     * Comme [envoyer], en livrant le texte au fil de l'eau à [surTexte] : la première phrase peut
     * être dite pendant que la suite s'écrit. Par défaut, tout arrive d'un bloc.
     */
    suspend fun envoyer(texte: String, surTexte: (String) -> Unit): Reponse =
        envoyer(texte).also { if (it.texte.isNotBlank()) surTexte(it.texte) }

    suspend fun rendre(resultats: List<ResultatOutil>, surTexte: (String) -> Unit): Reponse =
        rendre(resultats).also { if (it.texte.isNotBlank()) surTexte(it.texte) }

    override fun close() = Unit
}

/** Réponse d'un tour : du texte à dire, et/ou des outils à lancer avant de conclure. */
data class Reponse(val texte: String, val appels: List<AppelOutil> = emptyList())

data class AppelOutil(
    val nom: String,
    val arguments: Map<String, Any?> = emptyMap(),
    /** Identifiant fourni par certains modèles, à renvoyer avec le résultat. */
    val id: String? = null
)

data class ResultatOutil(
    val appel: AppelOutil,
    val ok: Boolean,
    val message: String,
    /** Dit par Talos lui-même, sans passer par le cerveau : le contenu de messages privés. */
    val aDire: String? = null
) {
    /** Ce qu'on renvoie au modèle : court, et sans ambiguïté sur la réussite. */
    fun enDonnees(): Map<String, Any> =
        if (ok) mapOf("ok" to true, "resultat" to message.ifBlank { "fait" })
        else mapOf("ok" to false, "erreur" to message)
}

/** Pourquoi un cerveau n'a pas pu répondre : décide du repli et du message affiché. */
class ErreurCerveau(message: String, val type: Type, cause: Throwable? = null) : Exception(message, cause) {
    enum class Type {
        /** Pas d'Internet, délai dépassé : le cerveau local peut prendre le relais. */
        RESEAU,

        /** Quota gratuit épuisé : idem. */
        QUOTA,

        /** Clé refusée : à corriger dans les réglages. */
        CLE,

        /** Modèle introuvable ou pas encore téléchargé. */
        MODELE,

        /** Erreur imprévue (réponse illisible, moteur local qui cale) : l'autre cerveau, ou le même en plus léger, peut essayer. */
        PANNE,
        AUTRE
    }

    /** Vrai si l'autre cerveau a une chance de faire mieux. */
    val repliPossible: Boolean get() = type == Type.RESEAU || type == Type.QUOTA || type == Type.MODELE || type == Type.PANNE
}
