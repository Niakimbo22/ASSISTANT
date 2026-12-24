package com.nico.assistant.musique

import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import com.nico.assistant.apps.AppEntry
import com.nico.assistant.apps.AppRepository
import com.nico.assistant.prefs.Prefs

/**
 * L'appli de musique de l'utilisateur. Aucun paquet n'est écrit en dur : ce sont les applis
 * installées qui disent savoir jouer de la musique.
 */
object AppliMusique {

    /** Celle qu'il a choisie, si elle est toujours là. */
    fun choisie(context: Context): String? =
        Prefs(context).musicPackage?.takeIf { it.isNotBlank() && AppRepository(context).launchIntentFor(it) != null }

    /** La sienne, ou la seule possible ; `null` : il faut lui demander. */
    fun trouver(context: Context): String? = choisie(context) ?: candidates(context).singleOrNull()?.packageName

    fun nom(context: Context, paquet: String): String = context.packageManager.run {
        runCatching { getApplicationLabel(getApplicationInfo(paquet, 0)).toString() }.getOrDefault("ton appli de musique")
    }

    /** Les applis qui savent jouer de la musique, les plus probables d'abord. */
    fun candidates(context: Context): List<AppEntry> {
        val pm = context.packageManager
        fun ecrans(intent: Intent) = pm.queryIntentActivities(intent, 0).map { it.activityInfo.packageName }
        val surDemande = ecrans(Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH))
        val rangees = ecrans(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC))
        val lecteurs = pm.queryIntentServices(Intent(TelephoneAndroid.SERVICE_LECTEUR), 0).map { it.serviceInfo.packageName }
        val lancables = AppRepository(context).listLaunchableApps().associateBy { it.packageName }
        return (surDemande + rangees + lecteurs).distinct().filter { it != context.packageName }.mapNotNull { lancables[it] }
    }
}
