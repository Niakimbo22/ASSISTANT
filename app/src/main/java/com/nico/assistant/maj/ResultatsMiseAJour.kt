package com.nico.assistant.maj

/** Ce qu'on retient d'une release : de quoi décider, télécharger et vérifier. */
data class MiseAJourDisponible(
    val numeroBuild: Long,
    /** Lien de téléchargement direct de l'APK (dépôt public, sans jeton). */
    val urlApk: String,
    val tailleOctets: Long,
    /** Empreinte SHA-256 (hexadécimal) annoncée par `version.json`. */
    val sha256: String?,
)

/** Issue d'une vérification. */
internal sealed interface ResultatVerification {
    data class Disponible(val miseAJour: MiseAJourDisponible) : ResultatVerification

    /** À jour, ou release inexploitable : rien à dire. */
    data object Rien : ResultatVerification

    /** Pas de réseau, GitHub indisponible : silence aussi. */
    data object HorsLigne : ResultatVerification
}
