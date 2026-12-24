package com.nico.assistant.maj

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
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
 * Une coupure laisse un fichier `.part` : l'essai suivant le complète, à condition
 * de viser la même empreinte [sha256Visee] et que le serveur accepte `Range`.
 *
 * Lien de téléchargement direct du dépôt public : GitHub redirige vers une URL signée
 * temporaire, suivie à la main.
 *
 * @throws EchecMiseAJour avec la raison à montrer.
 */
internal suspend fun telechargerApk(
    url: String,
    destination: File,
    sha256Visee: String?,
    surProgression: (Int?) -> Unit,
): String = withContext(Dispatchers.IO) {
    val dossier = destination.absoluteFile.parentFile!!.apply { mkdirs() }
    destination.delete()
    val partiel = File("${destination.path}.part")
    val visee = File("${destination.path}.part.sha")
    val reprise = sha256Visee != null && partiel.length() > 0 &&
        runCatching { visee.readText() }.getOrNull() == sha256Visee
    enregistrer(dossier) {
        if (!reprise) partiel.delete()
        if (sha256Visee != null) visee.writeText(sha256Visee) else visee.delete()
    }

    val (connexion, depuis) = ouvrirDepuis(url, partiel.length())
    try {
        val reste = connexion.contentLengthLong
        val total = if (reste > 0) depuis + reste else -1L
        if (reste > dossier.usableSpace) throw EchecMiseAJour(MotifEchec.STOCKAGE)

        val empreinte = MessageDigest.getInstance("SHA-256")
        if (depuis > 0) enregistrer(dossier) { partiel.inputStream().use { empreinte.avaler(it) } }
        var recus = depuis
        var dernierPourcentage: Int? = -1

        val entree = recevoir { connexion.inputStream }
        entree.use {
            enregistrer(dossier) { FileOutputStream(partiel, depuis > 0) }.use { sortie ->
                val tampon = ByteArray(64 * 1024)
                while (true) {
                    ensureActive()
                    val lus = recevoir { entree.read(tampon) }
                    // Une mise à jour écartée pendant la lecture ne doit plus rien écrire.
                    ensureActive()
                    if (lus < 0) break
                    enregistrer(dossier) { sortie.write(tampon, 0, lus) }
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
        if (total > 0 && recus < total) throw EchecMiseAJour(MotifEchec.COUPURE)
        if (!partiel.renameTo(destination)) throw EchecMiseAJour(MotifEchec.ECRITURE)
        visee.delete()
        empreinte.hexadecimal()
    } finally {
        connexion.disconnect()
    }
}

/** Toute panne pendant la réception est une coupure. */
private fun <T> recevoir(bloc: () -> T): T = try {
    bloc()
} catch (erreur: IOException) {
    throw EchecMiseAJour(MotifEchec.COUPURE, erreur)
}

/** Toute panne pendant l'écriture : disque plein, ou fichier impossible à écrire. */
private fun <T> enregistrer(dossier: File, bloc: () -> T): T = try {
    bloc()
} catch (erreur: IOException) {
    throw EchecMiseAJour(if (disquePlein(erreur, dossier)) MotifEchec.STOCKAGE else MotifEchec.ECRITURE, erreur)
}

/**
 * La connexion et l'octet où elle reprend : [depuis] si le serveur accepte, 0 s'il
 * renvoie tout le fichier. Une reprise refusée repart de zéro.
 */
private fun ouvrirDepuis(url: String, depuis: Long): Pair<HttpURLConnection, Long> {
    val connexion = try {
        ouvrirAsset(url, depuis)
    } catch (erreur: EchecMiseAJour) {
        throw erreur
    } catch (erreur: IOException) {
        throw EchecMiseAJour(MotifEchec.PAS_DE_RESEAU, erreur)
    }
    val code = connexion.responseCode
    return when {
        code == HttpURLConnection.HTTP_OK -> connexion to 0L
        code == HttpURLConnection.HTTP_PARTIAL &&
            connexion.getHeaderField("Content-Range").orEmpty().startsWith("bytes $depuis-") -> connexion to depuis
        else -> {
            connexion.disconnect()
            if (depuis == 0L) throw EchecMiseAJour.deCode(code)
            ouvrirDepuis(url, 0L)
        }
    }
}

/** Ouvre l'asset et suit les redirections ; renvoie une connexion en 200, 206 ou 416. */
private fun ouvrirAsset(url: String, depuis: Long): HttpURLConnection {
    var adresse = URL(url)
    repeat(REDIRECTIONS_MAX + 1) {
        val connexion = (adresse.openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            preparer("application/octet-stream")
            // Sans compression, pour que les positions de `Range` restent celles du fichier.
            setRequestProperty("Accept-Encoding", "identity")
            if (depuis > 0) setRequestProperty("Range", "bytes=$depuis-")
        }
        val code = connexion.responseCode
        if (code == HttpURLConnection.HTTP_OK || code == HttpURLConnection.HTTP_PARTIAL || code == 416) return connexion
        val cible = connexion.getHeaderField("Location")
        connexion.disconnect()
        if (code !in 300..399 || cible.isNullOrBlank()) throw EchecMiseAJour.deCode(code)
        adresse = URL(adresse, cible)
    }
    throw EchecMiseAJour(MotifEchec.SERVEUR)
}

private fun MessageDigest.avaler(entree: InputStream) {
    val tampon = ByteArray(64 * 1024)
    while (true) {
        val lus = entree.read(tampon)
        if (lus < 0) break
        update(tampon, 0, lus)
    }
}

private fun MessageDigest.hexadecimal(): String = digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }

/** Empreinte SHA-256 d'un fichier déjà présent, pour réutiliser un APK déjà téléchargé. */
internal suspend fun empreinteSha256(fichier: File): String = withContext(Dispatchers.IO) {
    val empreinte = MessageDigest.getInstance("SHA-256")
    fichier.inputStream().use { empreinte.avaler(it) }
    empreinte.hexadecimal()
}

/**
 * Vérifie l'APK téléchargé avant de le confier à Android. Renvoie `null` si
 * tout va bien, sinon une raison lisible.
 *
 * - même appli, et bien le build annoncé par la release (sinon, la release
 *   est probablement en train d'être republiée : APK et numéro décalés) ;
 * - même clé de signature que l'appli installée, ou une clé qui prouve lui
 *   succéder : sans quoi Android refuserait la mise à jour, et mieux vaut
 *   le dire clairement.
 */
@Suppress("DEPRECATION") // Variantes à `Int` : les seules disponibles avant l'API 33.
internal fun verifierApk(contexte: Context, apk: File, numeroAttendu: Long): String? {
    val gestionnaire = contexte.packageManager
    val archive = gestionnaire.getPackageArchiveInfo(apk.path, drapeauxSignature())
        ?: return "Le fichier téléchargé est illisible."
    if (archive.packageName != contexte.packageName) {
        return "Le fichier téléchargé n'est pas Talos."
    }
    if (PackageInfoCompat.getLongVersionCode(archive) != numeroAttendu) {
        return "La mise à jour est en cours de publication. Réessaie dans quelques minutes."
    }

    val installe = try {
        gestionnaire.getPackageInfo(contexte.packageName, drapeauxSignature())
    } catch (erreur: PackageManager.NameNotFoundException) {
        return "Version installée illisible."
    }
    if (!cleAcceptee(signataires(installe), signataires(archive), clesPassees(archive))) {
        return "Cet APK n'est pas signé avec la même clé que Talos installé : Android refuserait la mise à jour."
    }
    return null
}

/** [passees] : les clés que l'APK prouve avoir eues avant la sienne. Le dernier mot reste à Android. */
internal fun <T> cleAcceptee(installees: Set<T>, nouvelles: Set<T>, passees: Set<T>): Boolean =
    installees.isNotEmpty() && nouvelles.isNotEmpty() && (nouvelles == installees || passees.containsAll(installees))

private fun clesPassees(archive: PackageInfo): Set<Signature> =
    archive.signingInfo?.takeIf { it.hasPastSigningCertificates() }?.signingCertificateHistory.orEmpty().toSet()

/** `signingInfo` n'existe que depuis Android 9. L'ancien drapeau reste demandé : certaines versions ne remplissent que lui pour un fichier APK. */
@Suppress("DEPRECATION")
private fun drapeauxSignature(): Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
    } else {
        PackageManager.GET_SIGNATURES
    }

@Suppress("DEPRECATION")
internal fun signataires(paquet: PackageInfo): Set<Signature> {
    val recents = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) paquet.signingInfo?.apkContentsSigners else null
    return recents?.toSet()?.takeIf { it.isNotEmpty() } ?: paquet.signatures.orEmpty().filterNotNull().toSet()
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
            session.openWrite("talos.apk", 0, apk.length()).use { sortie ->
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
 * Vrai si Talos peut installer des applis (réglage « Installer des applis
 * inconnues », accordé appli par appli depuis Android 8).
 */
internal fun peutInstaller(contexte: Context): Boolean =
    contexte.packageManager.canRequestPackageInstalls()

/** L'écran de réglages où accorder cette autorisation, directement sur Talos. */
internal fun intentReglageInstallation(contexte: Context): Intent =
    Intent(
        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.parse("package:${contexte.packageName}"),
    )
