package com.nico.assistant.maj

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// Même système que les apps NCOS (Clock, Brume) : la CI publie, à côté de l'APK, un petit
// `version.json` dans la release roulante `latest-debug` du dépôt (public). L'appli le lit
// par son lien de téléchargement direct, sans passer par l'API GitHub (limitée à
// 60 requêtes par heure et par adresse sans jeton). Logique pure, testée.

/** Release roulante du dépôt, réécrite à chaque build de la branche par défaut. */
internal const val URL_RELEASE = "https://github.com/Niakimbo22/ASSISTANT/releases/download/latest-debug"

/** L'APK publié par le workflow. */
internal const val NOM_APK = "nicoassistant-debug.apk"

/** Fichier publié par la CI à côté de l'APK. */
internal const val NOM_VERSION = "version.json"

/** Contenu de `version.json`, écrit par `build.yml`. */
@Serializable
internal data class VersionPublique(
    @SerialName("numero-build") val numeroBuild: Long,
    val apk: String,
    val sha256: String,
    val taille: Long,
)

private val FormatVersion = Json { ignoreUnknownKeys = true }
private val Sha256 = Regex("[0-9a-f]{64}")

/**
 * `version.json` lu, ou `null` s'il est illisible ou incohérent : autre fichier que l'APK
 * attendu, numéro ou taille impossibles, empreinte mal formée. `null` ne mène jamais à une
 * installation.
 */
internal fun lireVersionPublique(texte: String, nomApk: String = NOM_APK): VersionPublique? {
    val version = try {
        FormatVersion.decodeFromString<VersionPublique>(texte)
    } catch (erreur: IllegalArgumentException) {
        // SerializationException en hérite.
        return null
    }
    val coherente = version.apk == nomApk &&
        version.numeroBuild > 0 &&
        version.taille > 0 &&
        Sha256.matches(version.sha256)
    return version.takeIf { coherente }
}

/** Ce que dit la release à un téléphone qui a le build [numeroInstalle]. */
internal fun resultatPublic(version: VersionPublique, numeroInstalle: Long): ResultatVerification =
    if (version.numeroBuild <= numeroInstalle) {
        ResultatVerification.Rien
    } else {
        ResultatVerification.Disponible(
            MiseAJourDisponible(
                numeroBuild = version.numeroBuild,
                urlApk = "$URL_RELEASE/${version.apk}",
                tailleOctets = version.taille,
                sha256 = version.sha256,
            ),
        )
    }
