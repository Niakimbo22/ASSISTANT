package com.nico.assistant.ui.settings

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Envoyer Talos à quelqu'un, de deux façons : l'appli elle-même (le fichier installé ici, sans
 * site ni Internet), ou un lien vers la dernière version publiée.
 */
object Partage {

    /**
     * GitHub renvoie vers la dernière version **entièrement** publiée. Le lien d'avant
     * (`latest-debug`) était mort le temps que chaque mise à jour remplace le fichier.
     */
    const val LIEN = "https://github.com/Niakimbo22/ASSISTANT/releases/latest/download/Talos.apk"
    const val MESSAGE_LIEN = "Talos, un assistant vocal pour Android. Ouvre ce lien dans Chrome pour le télécharger : $LIEN"
    const val MESSAGE_FICHIER = "Talos, un assistant vocal pour Android. Ouvre le fichier pour l'installer."
    private const val TYPE_APK = "application/vnd.android.package-archive"

    fun intentionLien(): Intent = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, "Talos")
        .putExtra(Intent.EXTRA_TEXT, MESSAGE_LIEN)

    fun intentionFichier(uri: Uri): Intent = Intent(Intent.ACTION_SEND)
        .setType(TYPE_APK)
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_SUBJECT, "Talos")
        .putExtra(Intent.EXTRA_TEXT, MESSAGE_FICHIER)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // Sans ça, la feuille de partage n'a pas le droit de lire le fichier.
        .apply { clipData = ClipData.newRawUri("Talos", uri) }

    /** Une copie de l'appli installée, sous un nom que les gens reconnaissent. */
    internal fun copier(source: File, dossier: File): File {
        dossier.mkdirs()
        val copie = File(dossier, "Talos.apk")
        if (copie.length() == source.length() && copie.lastModified() >= source.lastModified()) return copie
        val enCours = File(dossier, "Talos.tmp")
        source.copyTo(enCours, overwrite = true)
        copie.delete()
        check(enCours.renameTo(copie)) { "copie impossible" }
        return copie
    }

    fun ouvrirLien(context: Context): Boolean = choisir(context, intentionLien())

    /** @return faux si le fichier n'a pas pu être préparé (plus de place, par exemple) */
    suspend fun ouvrirFichier(context: Context): Boolean {
        val uri = try {
            withContext(Dispatchers.IO) {
                val apk = copier(File(context.applicationInfo.sourceDir), File(context.cacheDir, "partage"))
                FileProvider.getUriForFile(context, "${context.packageName}.partage", apk)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("NICO_PARTAGE", "Fichier pas prêt", e)
            return false
        }
        return choisir(context, intentionFichier(uri))
    }

    private fun choisir(context: Context, intention: Intent): Boolean = runCatching {
        context.startActivity(Intent.createChooser(intention, "Partager Talos").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }.isSuccess
}
