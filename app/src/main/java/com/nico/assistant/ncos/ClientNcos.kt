package com.nico.assistant.ncos

import com.nico.assistant.ia.savoir.Carte
import com.nico.assistant.ia.savoir.Cartes
import com.nico.assistant.ia.savoir.DonneesMeteo
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import com.nico.assistant.prefs.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Les applis de la suite NC.OS que Talos sait piloter. */
enum class AppNcos(val titre: String, val paquet: String, val autorite: String, val exemples: String) {
    DIAL("Dial", "fr.niakimbo.ncos", "fr.niakimbo.ncos.talos", "«\u00A0Décroche\u00A0», «\u00A0Qui m'a appelé\u00A0?\u00A0»"),
    PING("Ping", "fr.niakimbo.ncos.ping", "fr.niakimbo.ncos.ping.talos", "«\u00A0Lis mes messages\u00A0», «\u00A0Appelle maman en vidéo\u00A0»"),
    BRUME("Brume", "fr.niakimbo.ncos.brume", "fr.niakimbo.ncos.brume.talos", "«\u00A0Il va pleuvoir demain\u00A0?\u00A0»"),
    CLOCK("Clock", "fr.niakimbo.ncos.clock", "fr.niakimbo.ncos.clock.talos", "«\u00A0Annule mon réveil de 7\u00A0h\u00A0»")
}

enum class EtatNcos { ABSENTE, A_METTRE_A_JOUR, A_AUTORISER, PRETE }

/** Ce que devient une demande. */
sealed interface RetourNcos {
    /** L'appli a répondu ; [texte] se dit tel quel. */
    data class Reponse(val ok: Boolean, val texte: String) : RetourNcos

    /** Rien n'est parti : appli absente, trop ancienne ou pas autorisée. */
    data class Impossible(val raison: String) : RetourNcos

    /** Partie sans réponse à temps : impossible de savoir si c'est fait. */
    data object SansReponse : RetourNcos
}

/**
 * Parle aux applis NC.OS par leur « pont Talos » (dépôt NC.OS, `design/pont/ContratTalos.kt`,
 * dont les noms sont recopiés ici). Chaque appli vérifie que c'est bien Talos, et ne répond
 * qu'après l'accord donné chez elle.
 */
object ClientNcos {

    const val NUMERO = "numero"
    const val NOM = "nom"
    const val MESSAGE = "message"
    const val ACTIF = "actif"
    const val QUAND = "quand"
    const val VILLE = "ville"
    const val HEURE = "heure"
    const val MINUTE = "minute"

    private const val TAG = "NICO_NCOS"
    private const val ETAT = "etat"
    private const val RETIRER = "retirer"
    private const val AUTORISER = "fr.niakimbo.ncos.action.AUTORISER_TALOS"
    private const val CLE_PRETES = "ncos_pretes"
    private const val DELAI_MS = 14_000L

    /** L'appel ne s'interrompt pas : il finit à part, même si on ne l'attend plus. */
    private val appels = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun installee(context: Context, app: AppNcos): Boolean =
        runCatching { context.packageManager.getPackageInfo(app.paquet, 0) }.isSuccess

    fun installees(context: Context): Set<AppNcos> = AppNcos.entries.filter { installee(context, it) }.toSet()

    /**
     * Les applis prêtes, telles que vues la dernière fois. Lu à chaque phrase : interroger les
     * applis elles-mêmes les réveillerait toutes les quatre pour rien.
     */
    fun pretes(context: Context): Set<AppNcos> = prefs(context).getStringSet(CLE_PRETES, emptySet()).orEmpty()
        .mapNotNull { nom -> AppNcos.entries.firstOrNull { it.name == nom } }.toSet()

    private fun retenir(context: Context, app: AppNcos, prete: Boolean) {
        val avant = pretes(context)
        val apres = if (prete) avant + app else avant - app
        if (apres != avant) prefs(context).edit().putStringSet(CLE_PRETES, apres.map { it.name }.toSet()).apply()
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)

    /** L'état réel, demandé à l'appli. */
    suspend fun etat(context: Context, app: AppNcos): EtatNcos = withContext(Dispatchers.IO) {
        val etat = when {
            !installee(context, app) -> EtatNcos.ABSENTE
            else -> {
                val reponse = runCatching { appeler(context, app, ETAT, null) }.getOrNull()
                when {
                    reponse == null -> EtatNcos.A_METTRE_A_JOUR
                    reponse.getBoolean("autorise") -> EtatNcos.PRETE
                    else -> EtatNcos.A_AUTORISER
                }
            }
        }
        retenir(context, app, etat == EtatNcos.PRETE)
        etat
    }

    /** Ouvre l'écran d'accord de l'appli : c'est là que ça se décide, pas chez Talos. */
    fun autoriser(context: Context, app: AppNcos): Boolean = runCatching {
        context.startActivity(Intent(AUTORISER).setPackage(app.paquet).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess

    suspend fun retirer(context: Context, app: AppNcos) {
        withContext(Dispatchers.IO) { runCatching { appeler(context, app, RETIRER, null) } }
        retenir(context, app, false)
    }

    suspend fun demander(context: Context, app: AppNcos, demande: String, parametres: Bundle = Bundle()): RetourNcos {
        val travail = appels.async {
            runCatching { appeler(context, app, demande, parametres) }
        }
        val resultat = withTimeoutOrNull(DELAI_MS) { travail.await() } ?: return RetourNcos.SansReponse
        val erreur = resultat.exceptionOrNull()
        if (erreur != null) {
            Log.w(TAG, "${app.titre} injoignable", erreur)
            // L'appli s'est arrêtée en cours de route : la demande a pu aboutir.
            if (erreur !is IllegalArgumentException && erreur !is SecurityException) return RetourNcos.SansReponse
            retenir(context, app, false)
            return RetourNcos.Impossible(if (installee(context, app)) "Mets ${app.titre} à jour pour que je puisse m'en servir." else "${app.titre} n'est pas installée.")
        }
        val reponse = resultat.getOrNull() ?: return RetourNcos.Impossible("Mets ${app.titre} à jour pour que je puisse faire ça.")
        if (!reponse.getBoolean("autorise")) {
            retenir(context, app, false)
            return RetourNcos.Impossible("Autorise-moi d'abord dans mes réglages, Applis NC.OS, ${app.titre}.")
        }
        // Elle a pu être en pleine mise à jour la dernière fois : la revoilà.
        retenir(context, app, true)
        val ok = reponse.getBoolean("ok")
        if (ok) ecran(reponse)?.let { if (!ouvrir(context, it)) return RetourNcos.Reponse(false, "Android m'empêche d'ouvrir ${app.titre} d'ici.") }
        if (ok && app == AppNcos.BRUME) {
            val meteo = reponse.getString("carte")?.let(DonneesMeteo::deBrume)
                ?: DonneesMeteo.dePhrase(reponse.getString("texte").orEmpty(), java.time.LocalTime.now().hour)
            meteo?.let { Cartes.montrer(Carte.Meteo(it)) }
        }
        return RetourNcos.Reponse(ok, reponse.getString("texte").orEmpty())
    }

    private fun appeler(context: Context, app: AppNcos, demande: String, parametres: Bundle?): Bundle? =
        context.contentResolver.call(Uri.parse("content://${app.autorite}"), demande, null, parametres)

    private fun ecran(reponse: Bundle): PendingIntent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) reponse.getParcelable("ecran", PendingIntent::class.java)
        else @Suppress("DEPRECATION") reponse.getParcelable("ecran")

    /** Depuis Android 14, celui qui envoie doit dire qu'il prête son droit d'ouvrir un écran. */
    private fun ouvrir(context: Context, ecran: PendingIntent): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val options = ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            ecran.send(context, 0, null, null, null, null, options.toBundle())
        } else {
            ecran.send()
        }
    }.isSuccess
}
