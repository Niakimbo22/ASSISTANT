package com.nico.assistant.maj

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Nombre maximal de redirections suivies (GitHub n'en fait qu'une). */
private const val REDIRECTIONS_MAX = 5

/**
 * Télécharge l'APK dans [destination] et renvoie son empreinte SHA-256
 * (hexadécimal). [surProgression] reçoit le pourcentage, ou `null` tant que
 * la taille est inconnue. Annulable.
 *
 * Lien de téléchargement direct du dépôt public : GitHub redirige vers une URL signée
 * temporaire, suivie à la main.
 *
 * @throws IOException pas de réseau, ou panne passagère.
 */
internal suspend fun telechargerApk(
    url: String,
    destination: File,
    surProgression: (Int?) -> Unit,
): String = withContext(Dispatchers.IO) {
    destination.parentFile?.mkdirs()
    destination.delete()

    val connexion = ouvrirAsset(url)
    try {
        val total = connexion.contentLengthLong
        val empreinte = MessageDigest.getInstance("SHA-256")
        var recus = 0L
        var dernierPourcentage: Int? = -1

        connexion.inputStream.use { entree ->
            destination.outputStream().use { sortie ->
                val tampon = ByteArray(64 * 1024)
                while (true) {
                    ensureActive()
                    val lus = entree.read(tampon)
                    if (lus < 0) break
                    sortie.write(tampon, 0, lus)
                    empreinte.update(tampon, 0, lus)
                    recus += lus
                    val pourcentage = if (total > 0) ((recus * 100) / total).toInt() else null
                    if (pourcentage != dernierPourcentage) {
                        dernierPourcentage = pourcentage
                        withContext(Dispatchers.Main) { surProgression(pourcentage) }
                    }
                }
            }
        }
        empreinte.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    } finally {
        connexion.disconnect()
    }
}

/** Ouvre l'asset et suit les redirections ; renvoie une connexion en 200. */
private fun ouvrirAsset(url: String): HttpURLConnection {
    var connexion = (URL(url).openConnection() as HttpURLConnection).apply {
        instanceFollowRedirects = false
        preparer("application/octet-stream")
    }
    repeat(REDIRECTIONS_MAX) {
        val code = connexion.responseCode
        if (code == HttpURLConnection.HTTP_OK) return connexion
        val cible = connexion.getHeaderField("Location")
        connexion.disconnect()
        if (code !in 300..399 || cible.isNullOrBlank()) throw IOException("code HTTP $code")

        connexion = (URL(connexion.url, cible).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = DELAI_RESEAU_MS
            readTimeout = DELAI_RESEAU_MS
            setRequestProperty("User-Agent", "NicoAssistant")
        }
    }
    connexion.disconnect()
    throw IOException("trop de redirections")
}

/** Empreinte SHA-256 d'un fichier déjà présent, pour réutiliser un APK déjà téléchargé. */
internal suspend fun empreinteSha256(fichier: File): String = withContext(Dispatchers.IO) {
    val empreinte = MessageDigest.getInstance("SHA-256")
    fichier.inputStream().use { entree ->
        val tampon = ByteArray(64 * 1024)
        while (true) {
            val lus = entree.read(tampon)
            if (lus < 0) break
            empreinte.update(tampon, 0, lus)
        }
    }
    empreinte.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

/**
 * Vérifie l'APK téléchargé avant de le confier à Android. Renvoie `null` si
 * tout va bien, sinon une raison lisible.
 *
 * - même appli, et bien le build annoncé par la release (sinon, la release
 *   est probablement en train d'être republiée : APK et numéro décalés) ;
 * - même clé de signature que l'appli installée : sans quoi Android
 *   refuserait la mise à jour, et mieux vaut le dire clairement.
 */
@Suppress("DEPRECATION") // Variantes à `Int` : les seules disponibles avant l'API 33.
internal fun verifierApk(contexte: Context, apk: File, numeroAttendu: Long): String? {
    val gestionnaire = contexte.packageManager
    val archive = gestionnaire.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES)
        ?: return "Le fichier téléchargé est illisible."
    if (archive.packageName != contexte.packageName) {
        return "Le fichier téléchargé n'est pas NicoAssistant."
    }
    if (archive.longVersionCode != numeroAttendu) {
        return "La mise à jour est en cours de publication. Réessaie dans quelques minutes."
    }

    val installe = try {
        gestionnaire.getPackageInfo(contexte.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
    } catch (erreur: PackageManager.NameNotFoundException) {
        return "Version installée illisible."
    }
    val signatairesApk = archive.signingInfo?.apkContentsSigners?.toSet()
    val signatairesInstalles = installe.signingInfo?.apkContentsSigners?.toSet()
    if (signatairesApk.isNullOrEmpty() || signatairesApk != signatairesInstalles) {
        return "Cet APK n'est pas signé avec la même clé que NicoAssistant installé : Android refuserait la mise à jour."
    }
    return null
}

/**
 * Confie l'APK à l'installateur système par une session [PackageInstaller].
 * Android répond via [RecepteurInstallation] — d'abord pour demander la
 * confirmation de l'utilisateur, ensuite pour donner le résultat.
 */
internal fun confierAInstallateur(contexte: Context, apk: File) {
    val installateur = contexte.packageManager.packageInstaller
    val parametres = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
        setAppPackageName(contexte.packageName)
        setSize(apk.length())
    }
    val idSession = installateur.createSession(parametres)
    try {
        installateur.openSession(idSession).use { session ->
            session.openWrite("nicoassistant.apk", 0, apk.length()).use { sortie ->
                apk.inputStream().use { it.copyTo(sortie) }
                session.fsync(sortie)
            }
            // Mutable : Android y ajoute le statut et l'intent de confirmation.
            // Explicite (classe nommée), comme l'exige Android 14 pour un
            // PendingIntent mutable.
            val retour = PendingIntent.getBroadcast(
                contexte,
                idSession,
                Intent(contexte, RecepteurInstallation::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(retour.intentSender)
        }
    } catch (erreur: Exception) {
        installateur.abandonSession(idSession)
        throw erreur
    }
}

/**
 * Vrai si NicoAssistant peut installer des applis (réglage « Installer des applis
 * inconnues », accordé appli par appli depuis Android 8).
 */
internal fun peutInstaller(contexte: Context): Boolean =
    contexte.packageManager.canRequestPackageInstalls()

/** L'écran de réglages où accorder cette autorisation, directement sur NicoAssistant. */
internal fun intentReglageInstallation(contexte: Context): Intent =
    Intent(
        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.parse("package:${contexte.packageName}"),
    )
