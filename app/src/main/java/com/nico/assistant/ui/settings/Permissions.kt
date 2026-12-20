package com.nico.assistant.ui.settings

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.nico.assistant.a11y.MusicAccessibilityService

/**
 * Les autorisations dont Talos a besoin, chacune dite simplement, avec l'écran système où
 * l'accorder. Lues à chaque retour dans l'app : l'utilisateur a pu les changer entre-temps.
 */
enum class Permission(val title: String, val why: String) {
    MICRO("Micro", "Pour t'entendre."),
    NOTIFICATIONS("Notifications", "Pour montrer que Talos écoute et te prévenir s'il s'arrête."),
    OVERLAY("Ouvrir des applis à la voix", "Sans ça, Android empêche Talos d'ouvrir une appli quand il est en arrière-plan."),
    BATTERY("Pas de limite de batterie", "Pour qu'Android ne coupe pas l'écoute au bout d'un moment."),
    ACCESSIBILITY("Pilotage de l'écran", "Pour les captures, les gestes, toucher et écrire à ta place.");

    fun isGranted(context: Context): Boolean = when (this) {
        MICRO -> granted(context, Manifest.permission.RECORD_AUDIO)
        NOTIFICATIONS -> Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            granted(context, Manifest.permission.POST_NOTIFICATIONS)
        OVERLAY -> Settings.canDrawOverlays(context)
        BATTERY -> context.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(context.packageName) == true
        ACCESSIBILITY -> MusicAccessibilityService.isEnabled(context)
    }

    /** Permission « runtime » demandée par une boîte de dialogue Android, si c'en est une. */
    val runtimePermission: String?
        get() = when (this) {
            MICRO -> Manifest.permission.RECORD_AUDIO
            NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.POST_NOTIFICATIONS else null
            else -> null
        }

    /** Ouvre l'écran système où accorder l'autorisation, au plus près de l'app. */
    @SuppressLint("BatteryLife") // Assistant vocal permanent : c'est précisément le cas prévu.
    fun openSettings(context: Context) {
        val pkg = Uri.parse("package:${context.packageName}")
        val intent = when (this) {
            MICRO -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
            NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            } else {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
            }
            OVERLAY -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg)
            BATTERY -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)
            ACCESSIBILITY -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (error: ActivityNotFoundException) {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    companion object {
        /** Ce qu'il faut pour que l'écoute permanente marche bien, dans l'ordre où le demander. */
        val forTalos = listOf(MICRO, NOTIFICATIONS, OVERLAY, BATTERY)

        private fun granted(context: Context, permission: String) =
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }
}

/** Ouvre une page web dans le navigateur. */
fun openUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/**
 * Compteur incrémenté à chaque retour au premier plan : les écrans qui affichent l'état
 * d'une autorisation le relisent quand l'utilisateur revient des réglages Android.
 */
@androidx.compose.runtime.Composable
fun rememberResumeCount(): Int {
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val state by owner.lifecycle.currentStateFlow.collectAsState()
    var count by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(state) {
        if (state == androidx.lifecycle.Lifecycle.State.RESUMED) count++
    }
    return count
}
