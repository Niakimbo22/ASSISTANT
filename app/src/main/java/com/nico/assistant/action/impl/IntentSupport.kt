package com.nico.assistant.action.impl

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import com.nico.assistant.MainActivity
import com.nico.assistant.a11y.MusicAccessibilityService
import com.nico.assistant.action.ActionResult
import com.nico.assistant.core.executor.ExecutionContext
import com.nico.assistant.ui.assist.AssistActivity

/**
 * Lance un intent hors pile d'activité et transforme l'absence d'application capable
 * de le traiter en échec propre plutôt qu'en crash.
 */
internal fun ExecutionContext.launch(intent: Intent, message: String? = null): ActionResult {
    // Android bloque en silence : sans ce contrôle, Talos annoncerait un écran jamais ouvert.
    if (context !is Activity && !peutOuvrir()) return ActionResult.Failure(OUVERTURE_BLOQUEE)
    return try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        ActionResult.Success(message)
    } catch (error: Exception) {
        Log.w("NICO_EXEC", "Ouverture impossible", error)
        ActionResult.Failure("Aucune application ne sait ouvrir ça")
    }
}

internal const val OUVERTURE_BLOQUEE =
    "Autorise-moi à m'afficher par-dessus les autres applis, dans mes réglages, pour ouvrir quelque chose écran fermé."

/** Ce qu'Android exige pour ouvrir un écran depuis l'arrière-plan. */
internal fun peutOuvrirDepuisLeFond(context: Context): Boolean =
    MainActivity.visible || AssistActivity.visible || Settings.canDrawOverlays(context) || MusicAccessibilityService.isRunning()

internal fun Context.hasPermission(permission: String): Boolean =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

/** Paramètre obligatoire, nettoyé ; `null` s'il est absent ou vide. */
internal fun Map<String, String>.required(key: String): String? =
    this[key]?.trim()?.takeIf { it.isNotEmpty() }
