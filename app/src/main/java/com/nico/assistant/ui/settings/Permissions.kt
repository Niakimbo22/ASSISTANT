package com.nico.assistant.ui.settings

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ComponentName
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
import com.nico.assistant.core.position.Localisateur

/**
 * Les autorisations dont Talos a besoin, chacune dite simplement, avec l'écran système où
 * l'accorder. Lues à chaque retour dans l'app : l'utilisateur a pu les changer entre-temps.
 */
enum class Permission(val title: String, val why: String) {
    MICRO("Micro", "Pour t'entendre."),
    NOTIFICATIONS("Notifications", "Pour montrer que Talos écoute et te prévenir s'il s'arrête."),
    OVERLAY("S'afficher par-dessus les applis", "Pour les bordures lumineuses et la carte quand tu l'appelles, et pour ouvrir des applis à la voix."),
    BATTERY("Pas de limite de batterie", "Pour qu'Android ne coupe pas l'écoute au bout d'un moment."),
    TELEPHONE("Contacts, appels et SMS", "Pour « appelle papa » et les messages dictés, sans Internet."),
    HISTORIQUE("Historique d'appels", "Pour « rappelle le dernier numéro » et « qui m'a appelé »."),
    POSITION("Position", "Pour trouver ce qui est près de toi. Lue seulement quand tu cherches un endroit ou la météo."),
    BLUETOOTH("Bluetooth", "Pour l'allumer ou le couper."),
    SILENCE("Couper le son", "Pour le silencieux et « Ne pas déranger »."),
    REGLAGES("Luminosité et rotation", "Pour baisser l'écran ou bloquer la rotation."),
    ACCESSIBILITY("Pilotage de l'écran", "Pour changer les réglages tout seul (Wi-Fi, économie d'énergie, mode sombre…) et faire des captures.");

    fun isGranted(context: Context): Boolean = when (this) {
        MICRO -> granted(context, Manifest.permission.RECORD_AUDIO)
        NOTIFICATIONS -> Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            granted(context, Manifest.permission.POST_NOTIFICATIONS)
        OVERLAY -> Settings.canDrawOverlays(context)
        BATTERY -> context.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(context.packageName) == true
        TELEPHONE, HISTORIQUE, BLUETOOTH -> runtimePermissions.all { granted(context, it) }
        POSITION -> Localisateur.permise(context)
        SILENCE -> context.getSystemService(android.app.NotificationManager::class.java)?.isNotificationPolicyAccessGranted == true
        REGLAGES -> Settings.System.canWrite(context)
        ACCESSIBILITY -> MusicAccessibilityService.isEnabled(context)
    }

    /** Permissions « runtime » demandées par une boîte de dialogue Android ; vide si ça se règle ailleurs. */
    val runtimePermissions: List<String>
        get() = when (this) {
            MICRO -> listOf(Manifest.permission.RECORD_AUDIO)
            NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()
            TELEPHONE -> listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE, Manifest.permission.SEND_SMS)
            HISTORIQUE -> listOf(Manifest.permission.READ_CALL_LOG)
            POSITION -> Localisateur.PERMISSIONS
            BLUETOOTH -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) listOf(Manifest.permission.BLUETOOTH_CONNECT) else emptyList()
            else -> emptyList()
        }

    /** Ouvre l'écran système où accorder l'autorisation, au plus près de l'app. */
    @SuppressLint("BatteryLife") // Assistant vocal permanent : c'est précisément le cas prévu.
    fun openSettings(context: Context) {
        val pkg = Uri.parse("package:${context.packageName}")
        val intent = when (this) {
            MICRO, TELEPHONE, HISTORIQUE, POSITION, BLUETOOTH -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
            NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            } else {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
            }
            OVERLAY -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg)
            BATTERY -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)
            SILENCE ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Intent("android.settings.NOTIFICATION_POLICY_ACCESS_DETAIL_SETTINGS", pkg)
                else Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            REGLAGES -> Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, pkg)
            // Talos surligné dans la liste, quand le téléphone le permet.
            ACCESSIBILITY -> ComponentName(context, MusicAccessibilityService::class.java).flattenToString().let { service ->
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).putExtra(CLE_SURLIGNER, service)
                    .putExtra(":settings:show_fragment_args", android.os.Bundle().apply { putString(CLE_SURLIGNER, service) })
            }
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (error: Exception) {
            // Écran direct absent ou fermé aux applis sur ce téléphone : la liste, sinon la fiche de l'appli.
            val repli = if (this == SILENCE) Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS) else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
            runCatching { context.startActivity(repli.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    companion object {
        private const val CLE_SURLIGNER = ":settings:fragment_args_key"

        /** L'essentiel, demandé l'un après l'autre. Le pilotage de l'écran reste à part : il est facultatif. */
        val essentielles = listOf(MICRO, NOTIFICATIONS, TELEPHONE, HISTORIQUE, POSITION, BLUETOOTH, OVERLAY, BATTERY, SILENCE, REGLAGES)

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

/**
 * Talos comme assistant par défaut du téléphone : l'appui long sur le bouton power ouvre sa
 * carte d'écoute ([com.nico.assistant.ui.assist.AssistActivity]), sans aucune écoute en
 * arrière-plan. Android ne laisse pas une appli se nommer elle-même : on ouvre le bon écran.
 */
object DefaultAssistant {

    fun isHeld(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roles = context.getSystemService(android.app.role.RoleManager::class.java)
            if (roles != null && roles.isRoleAvailable(android.app.role.RoleManager.ROLE_ASSISTANT)) {
                return roles.isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT)
            }
        }
        val current = Settings.Secure.getString(context.contentResolver, "assistant").orEmpty()
        return current.startsWith(context.packageName + "/")
    }

    /** Écran « Applis par défaut » (où se trouve « Assistant numérique »). */
    fun openSettings(context: Context) {
        val candidates = listOf(
            Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
            Intent(Settings.ACTION_VOICE_INPUT_SETTINGS),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in candidates) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (error: ActivityNotFoundException) {
                // Écran absent sur ce téléphone : on essaie le suivant.
            }
        }
    }
}
