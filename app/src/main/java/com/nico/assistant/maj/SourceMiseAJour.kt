package com.nico.assistant.maj

import android.util.Log
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

private const val ETIQUETTE = "NICO_MAJ"

internal const val DELAI_RESEAU_MS = 10_000

/** `version.json` fait quelques dizaines d'octets : au-delà, ce n'est pas lui. */
private const val TAILLE_MAX_VERSION = 16 * 1024

/** Délais et en-têtes communs (GitHub refuse les appels sans User-Agent). */
internal fun HttpURLConnection.preparer(accept: String) {
    connectTimeout = DELAI_RESEAU_MS
    readTimeout = DELAI_RESEAU_MS
    useCaches = false
    setRequestProperty("User-Agent", "NicoAssistant")
    setRequestProperty("Accept", accept)
}

/**
 * Dit si un build plus récent que [numeroInstalle] est publié. Appel bloquant, à faire hors
 * du thread principal. Ne lève rien.
 */
internal fun chercherMiseAJour(numeroInstalle: Long): ResultatVerification {
    val texte = try {
        lireTexte("$URL_RELEASE/$NOM_VERSION")
    } catch (erreur: IOException) {
        Log.i(ETIQUETTE, "Release injoignable : ${erreur.message}")
        return ResultatVerification.HorsLigne
    } catch (erreur: SecurityException) {
        Log.w(ETIQUETTE, "Accès réseau refusé", erreur)
        return ResultatVerification.HorsLigne
    } ?: return ResultatVerification.HorsLigne
    val version = lireVersionPublique(texte)
    if (version == null) {
        Log.w(ETIQUETTE, "$NOM_VERSION illisible ou incohérent, ignoré")
        return ResultatVerification.Rien
    }
    val resultat = resultatPublic(version, numeroInstalle)
    Log.i(ETIQUETTE, "Vérification : $resultat (installé $numeroInstalle, publié ${version.numeroBuild})")
    return resultat
}

/** Corps d'une réponse 200 (redirections suivies), `null` pour tout autre code. */
private fun lireTexte(url: String): String? {
    val connexion = URL(url).openConnection() as HttpURLConnection
    try {
        connexion.preparer("application/octet-stream")
        val code = connexion.responseCode
        if (code != HttpURLConnection.HTTP_OK) {
            Log.i(ETIQUETTE, "Release : code $code")
            return null
        }
        // Lecture bornée (`readNBytes` n'existe qu'à partir d'Android 13).
        val tampon = ByteArray(TAILLE_MAX_VERSION + 1)
        var lus = 0
        connexion.inputStream.use { entree ->
            while (lus < tampon.size) {
                val n = entree.read(tampon, lus, tampon.size - lus)
                if (n < 0) break
                lus += n
            }
        }
        if (lus > TAILLE_MAX_VERSION) return null
        return String(tampon, 0, lus, Charsets.UTF_8)
    } finally {
        connexion.disconnect()
    }
}
