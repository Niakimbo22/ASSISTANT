package com.nico.assistant.maj

import java.io.File
import java.io.IOException

/** Ce qui a fait échouer une mise à jour : chaque cause appelle un geste différent. */
internal enum class MotifEchec(val message: String) {
    PAS_DE_RESEAU("Pas de réseau. Réessaie une fois connecté."),
    EN_PUBLICATION("La nouvelle version est en cours de publication, réessaie dans une minute."),
    STOCKAGE("Pas assez de place sur le téléphone. Libère de l'espace puis réessaie."),
    COUPURE("Le téléchargement a été coupé en route. Réessaie."),
    ECRITURE("Impossible d'enregistrer la mise à jour sur le téléphone."),
    SERVEUR("GitHub ne répond pas correctement. Réessaie dans quelques minutes."),
}

internal class EchecMiseAJour(val motif: MotifEchec, cause: Throwable? = null) : IOException(motif.message, cause) {
    companion object {
        /** La réponse d'un serveur qui n'a pas donné le fichier. */
        fun deCode(code: Int) = EchecMiseAJour(if (code == 404) MotifEchec.EN_PUBLICATION else MotifEchec.SERVEUR)
    }
}

/** En dessous, plus rien ne s'écrit sur le téléphone. */
private const val ESPACE_MINIMUM = 1024L * 1024

/** Android ne dit « disque plein » que dans le texte de l'erreur. */
internal fun disquePlein(erreur: IOException, dossier: File): Boolean {
    val texte = erreur.message.orEmpty()
    return "ENOSPC" in texte || "No space left" in texte || "allocat" in texte ||
        (dossier.exists() && dossier.usableSpace < ESPACE_MINIMUM)
}
