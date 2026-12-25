package com.nico.assistant.action.impl

import android.app.NotificationManager
import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.nico.assistant.a11y.Interrupteurs
import com.nico.assistant.a11y.MusicAccessibilityService
import com.nico.assistant.action.Action
import com.nico.assistant.action.ActionCategory
import com.nico.assistant.action.ActionResult
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.Backend
import com.nico.assistant.action.ParamSpec
import com.nico.assistant.action.ParamType
import com.nico.assistant.core.executor.ExecutionContext
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Vocabulaire commun des bascules système : on / off / toggle. */
internal object ToggleParam {
    const val KEY = "state"
    const val ON = "on"
    const val OFF = "off"
    const val TOGGLE = "toggle"

    fun spec(label: String = "État") = ParamSpec(
        key = KEY,
        label = label,
        type = ParamType.TOGGLE,
        default = ON
    )

    /** @param current l'état réel, nécessaire pour « bascule ». Inconnu → on suppose éteint. */
    fun resolve(params: Map<String, String>, current: Boolean?): Boolean =
        when (params[KEY]?.trim()?.lowercase()) {
            OFF, "false", "0" -> false
            TOGGLE -> !(current ?: false)
            else -> true
        }
}

/** Base des actions système : Shizuku s'il est là, sinon Talos touche l'interrupteur, sinon l'écran s'ouvre. */
abstract class SystemToggleAction : Action {

    override val backend = Backend.SHIZUKU
    override val category = ActionCategory.SYSTEME
    override val hasFallback = true
    override val paramsSchema = listOf(ToggleParam.spec())

    /** La commande shell à exécuter via Shizuku. */
    protected abstract fun command(enabled: Boolean): String

    /** L'état courant, pour la valeur « bascule ». */
    protected open fun current(context: Context): Boolean? = null

    /** L'interrupteur que Talos peut toucher lui-même, s'il a le pilotage de l'écran. */
    protected open val interrupteur: Interrupteurs.Cible? = null

    // Le temps d'ouvrir l'écran, de toucher et de vérifier.
    override fun timeoutMs(params: Map<String, String>): Long = 26_000L

    /** Un moyen plus direct que l'écran des réglages, quand Android en a un. */
    protected open suspend fun directement(context: Context, enabled: Boolean): Boolean = false

    /** Ce qu'on fait sans Shizuku : en général, ouvrir le bon écran de réglages. */
    protected abstract suspend fun fallback(ctx: ExecutionContext, enabled: Boolean): ActionResult

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        val enabled = ToggleParam.resolve(params, runCatching { current(ctx.context) }.getOrNull())

        if (ctx.shizuku.isReady()) {
            val result = ctx.shizuku.exec(command(enabled))
            if (result.isSuccess) return ActionResult.Success(describe(enabled))
        }
        if (runCatching { current(ctx.context) }.getOrNull() == enabled) return ActionResult.Success("$label déjà ${if (enabled) "activé" else "désactivé"}")
        if (directement(ctx.context, enabled)) return ActionResult.Success(describe(enabled))
        val cible = interrupteur
        if (cible != null && Interrupteurs.basculer(ctx.context, cible, enabled) { runCatching { current(ctx.context) }.getOrNull() }) {
            return ActionResult.Success(describe(enabled))
        }
        return fallback(ctx, enabled)
    }

    protected open fun describe(enabled: Boolean): String =
        "$label ${if (enabled) "activé" else "désactivé"}"
}

class ToggleWifiAction : SystemToggleAction() {
    override val type = ActionType.TOGGLE_WIFI
    override val label = "Wifi"
    override val description = "Talos touche l'interrupteur, ou t'ouvre l'écran"
    override val interrupteur = Interrupteurs.Cible.WIFI

    override fun command(enabled: Boolean) = if (enabled) "svc wifi enable" else "svc wifi disable"

    override fun current(context: Context): Boolean? =
        (context.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.isWifiEnabled

    override suspend fun fallback(ctx: ExecutionContext, enabled: Boolean): ActionResult =
        // Le petit panneau, par-dessus l'appli en cours : un seul toucher.
        ctx.launch(Intent(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS), "Panneau Wifi ouvert")
}

class ToggleBluetoothAction : SystemToggleAction() {
    override val type = ActionType.TOGGLE_BLUETOOTH
    override val label = "Bluetooth"
    override val description = "Talos touche l'interrupteur, ou t'ouvre l'écran"
    override val interrupteur = Interrupteurs.Cible.BLUETOOTH

    override fun command(enabled: Boolean) =
        if (enabled) "svc bluetooth enable" else "svc bluetooth disable"

    override fun current(context: Context): Boolean? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.isEnabled

    override suspend fun fallback(ctx: ExecutionContext, enabled: Boolean): ActionResult =
        if (ctx.peutOuvrir() && demander(ctx.context, enabled)) {
            // Celle-ci attend l'utilisateur. Une fenêtre acceptée par Talos, ou pour couper, ne compte pas.
            if (enabled) demandeLe = SystemClock.elapsedRealtime()
            ActionResult.Success("Fenêtre Bluetooth ouverte")
        }
        else ctx.launch(Intent(Settings.ACTION_BLUETOOTH_SETTINGS), "Réglages Bluetooth ouverts")

    /** Avec le pilotage de l'écran, Talos accepte lui-même la fenêtre d'Android. */
    override suspend fun directement(context: Context, enabled: Boolean): Boolean =
        MusicAccessibilityService.isRunning() && demander(context, enabled) &&
            Interrupteurs.accepter({ runCatching { current(context) }.getOrNull() }, enabled)

    /** La petite fenêtre d'Android « Autoriser à activer (ou désactiver) le Bluetooth ? » : un seul toucher. */
    private fun demander(context: Context, enabled: Boolean): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) return false
        // Désactiver : même fenêtre, depuis Android 13. Son nom n'est pas dans le kit public.
        val demande = if (enabled) BluetoothAdapter.ACTION_REQUEST_ENABLE else "android.bluetooth.adapter.action.REQUEST_DISABLE"
        return runCatching { context.startActivity(Intent(demande).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    companion object {
        @Volatile private var demandeLe = Long.MIN_VALUE / 2

        /** La fenêtre pour allumer le Bluetooth est sans doute encore ouverte, devant l'utilisateur. */
        fun vientDeDemander(): Boolean = SystemClock.elapsedRealtime() - demandeLe < 10_000L
    }
}

class ToggleAirplaneAction : SystemToggleAction() {
    override val type = ActionType.TOGGLE_AIRPLANE
    override val label = "Mode avion"
    override val interrupteur = Interrupteurs.Cible.AVION

    override fun command(enabled: Boolean) =
        "cmd connectivity airplane-mode ${if (enabled) "enable" else "disable"}"

    override fun current(context: Context): Boolean? = runCatching {
        Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON) == 1
    }.getOrNull()

    override suspend fun fallback(ctx: ExecutionContext, enabled: Boolean): ActionResult =
        ctx.launch(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS), "Réglages du mode avion ouverts")
}

/**
 * Ne pas déranger. Le repli est réel ici : `NotificationManager` suffit dès que
 * l'utilisateur a accordé l'accès à la politique de notifications.
 */
class ToggleDndAction : SystemToggleAction() {
    override val type = ActionType.TOGGLE_DND
    override val label = "Ne pas déranger"
    override val description = "Demande l'accès à « Ne pas déranger »"

    override fun command(enabled: Boolean) =
        if (enabled) "cmd notification set_dnd priority" else "cmd notification set_dnd off"

    override fun current(context: Context): Boolean? =
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
            ?.currentInterruptionFilter
            ?.let { it != NotificationManager.INTERRUPTION_FILTER_ALL }

    override suspend fun fallback(ctx: ExecutionContext, enabled: Boolean): ActionResult {
        val manager = ctx.context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return ActionResult.Failure("Service de notifications indisponible")

        if (!manager.isNotificationPolicyAccessGranted) {
            return ctx.launch(
                Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS),
                "Autorise l'accès Ne pas déranger"
            )
        }
        runCatching {
            manager.setInterruptionFilter(
                if (enabled) NotificationManager.INTERRUPTION_FILTER_PRIORITY
                else NotificationManager.INTERRUPTION_FILTER_ALL
            )
        }.getOrElse { return ActionResult.Failure("Ne pas déranger inaccessible") }
        // Depuis Android 15, une appli ne coupe que son propre mode : on relit avant de l'annoncer.
        repeat(10) {
            if (current(ctx.context) == enabled) return ActionResult.Success(describe(enabled))
            delay(100)
        }
        if (current(ctx.context) == enabled) return ActionResult.Success(describe(enabled))
        // « Réglages » en tête : le pipeline dit alors qu'il reste un interrupteur à toucher.
        val message = "Réglages Ne pas déranger ouverts"
        val ecran = ctx.launch(Intent("android.settings.ZEN_MODE_SETTINGS"), message)
        return if (ecran is ActionResult.Success) ecran else ctx.launch(Intent(Settings.ACTION_SOUND_SETTINGS), message)
    }
}

/** Rotation automatique. Sans Shizuku, WRITE_SETTINGS suffit. */
class ToggleRotationAction : SystemToggleAction() {
    override val type = ActionType.TOGGLE_ROTATION
    override val label = "Rotation automatique"

    override fun command(enabled: Boolean) =
        "settings put system accelerometer_rotation ${if (enabled) 1 else 0}"

    override fun current(context: Context): Boolean? = runCatching {
        Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION) == 1
    }.getOrNull()

    override suspend fun fallback(ctx: ExecutionContext, enabled: Boolean): ActionResult =
        writeSystemSetting(ctx, Settings.System.ACCELEROMETER_ROTATION, if (enabled) 1 else 0) {
            describe(enabled)
        }
}

/** Luminosité, de 0 à 100 côté utilisateur, 0 à 255 côté système. */
class SetBrightnessAction : Action {

    override val type = ActionType.SET_BRIGHTNESS
    override val backend = Backend.SHIZUKU
    override val label = "Luminosité"
    override val category = ActionCategory.SYSTEME
    override val hasFallback = true
    override val description = "Demande l'autorisation « Modifier les réglages »"

    override val paramsSchema = listOf(
        ParamSpec(
            key = PARAM_LEVEL,
            label = "Niveau (0-100)",
            type = ParamType.NUMBER,
            default = "50",
            hint = "Accepte un {slot}"
        )
    )

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        val change = params[PARAM_CHANGE]?.trim()?.toIntOrNull()
        val percent = (if (change != null) current(ctx.context) + change else params[PARAM_LEVEL]?.trim()?.toIntOrNull())
            ?.coerceIn(0, 100)
            ?: return ActionResult.Failure("Niveau de luminosité invalide")
        val raw = (percent * 255 / 100).coerceIn(1, 255)

        // En mode automatique, Android reprendrait la main aussitôt.
        if (ctx.shizuku.isReady()) {
            ctx.shizuku.exec("settings put system screen_brightness_mode ${Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL}")
            val result = ctx.shizuku.exec("settings put system screen_brightness $raw")
            if (result.isSuccess) return ActionResult.Success("Luminosité à $percent %")
        }
        if (Settings.System.canWrite(ctx.context)) runCatching {
            Settings.System.putInt(ctx.context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        }
        return writeSystemSetting(ctx, Settings.System.SCREEN_BRIGHTNESS, raw) {
            "Luminosité à $percent %"
        }
    }

    private fun current(context: Context): Int = runCatching {
        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) * 100 / 255
    }.getOrDefault(50)

    companion object {
        const val PARAM_LEVEL = "level"

        /** Écart par rapport au niveau actuel (« +25 »), réservé au moteur interne. Prioritaire. */
        const val PARAM_CHANGE = "change"
    }
}

/** Volume. N'a en réalité pas besoin de Shizuku : `AudioManager` suffit (spec §6.5). */
class SetVolumeAction : Action {

    override val type = ActionType.SET_VOLUME
    override val backend = Backend.INTERNAL
    override val label = "Volume"
    override val category = ActionCategory.SYSTEME

    override val paramsSchema = listOf(
        ParamSpec(
            key = PARAM_STREAM,
            label = "Sortie",
            type = ParamType.ENUM,
            default = STREAM_MUSIC,
            options = listOf(
                STREAM_MUSIC to "Musique",
                STREAM_RING to "Sonnerie",
                STREAM_ALARM to "Alarme",
                STREAM_NOTIFICATION to "Notifications"
            )
        ),
        ParamSpec(
            key = PARAM_LEVEL,
            label = "Niveau (0-100)",
            type = ParamType.NUMBER,
            default = "50",
            hint = "Accepte un {slot} : « monte le volume à {niveau} »"
        )
    )

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        val change = params[PARAM_CHANGE]?.trim()
        val percent = params[PARAM_LEVEL]?.trim()?.toIntOrNull()?.coerceIn(0, 100)
        if (percent == null && change == null) return ActionResult.Failure("Niveau de volume invalide")
        val stream = STREAMS[params[PARAM_STREAM]?.trim()?.lowercase()] ?: AudioManager.STREAM_MUSIC

        val audio = ctx.context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return ActionResult.Failure("Service audio indisponible")

        return runCatching {
            val max = audio.getStreamMaxVolume(stream)
            when (change) {
                null -> {
                    // « Au minimum » reste audible : les sorties n'ont que 7 à 15 crans.
                    val crans = (percent!! * max / 100f).roundToInt().coerceAtLeast(if (percent > 0) 1 else 0)
                    audio.setStreamVolume(stream, crans, 0)
                    ActionResult.Success("Volume à $percent %")
                }
                MUTE -> {
                    audio.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, 0)
                    ActionResult.Success("Son coupé")
                }
                UNMUTE -> {
                    audio.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0)
                    // Descendu à zéro autrement que par « coupe le son » : on remet un niveau audible.
                    if (audio.getStreamVolume(stream) == 0) audio.setStreamVolume(stream, max * 2 / 5, 0)
                    ActionResult.Success("Son remis")
                }
                else -> {
                    val ecart = change.toIntOrNull() ?: return ActionResult.Failure("Niveau de volume invalide")
                    // Au moins un cran, même sur les sorties qui n'en ont que quelques-uns.
                    val crans = (ecart * max / 100f).roundToInt().let { if (it == 0) (if (ecart < 0) -1 else 1) else it }
                    val niveau = (audio.getStreamVolume(stream) + crans).coerceIn(0, max)
                    audio.setStreamVolume(stream, niveau, 0)
                    ActionResult.Success("Volume à ${niveau * 100 / max} %")
                }
            }
        }.getOrElse {
            // Couper la sonnerie exige l'accès Ne pas déranger sur Android récent.
            ActionResult.Failure("Volume inaccessible")
        }
    }

    companion object {
        const val PARAM_STREAM = "stream"
        const val PARAM_LEVEL = "level"

        /** « +15 », « -15 », [MUTE] ou [UNMUTE], réservé au moteur interne. Prioritaire sur le niveau. */
        const val PARAM_CHANGE = "change"
        const val MUTE = "mute"
        const val UNMUTE = "unmute"
        const val STREAM_MUSIC = "music"
        const val STREAM_RING = "ring"
        const val STREAM_ALARM = "alarm"
        const val STREAM_NOTIFICATION = "notification"

        private val STREAMS = mapOf(
            STREAM_MUSIC to AudioManager.STREAM_MUSIC,
            STREAM_RING to AudioManager.STREAM_RING,
            STREAM_ALARM to AudioManager.STREAM_ALARM,
            STREAM_NOTIFICATION to AudioManager.STREAM_NOTIFICATION
        )
    }
}

/** Mode expert : commande shell arbitraire. Sans Shizuku, il n'y a pas de repli possible. */
class RunShellAction : Action {

    override val type = ActionType.RUN_SHELL
    override val backend = Backend.SHIZUKU
    override val label = "Commande shell"
    override val category = ActionCategory.SYSTEME
    override val description = "Mode expert — exécutée avec les droits ADB"

    override val paramsSchema = listOf(
        ParamSpec(
            key = PARAM_COMMAND,
            label = "Commande",
            type = ParamType.TEXT,
            hint = "Accepte les {slots}"
        )
    )

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        val command = params.required(PARAM_COMMAND) ?: return ActionResult.Failure("Commande vide")
        if (!ctx.shizuku.isReady()) return ActionResult.Failure("Shizuku n'est pas lancé.")

        return ctx.shizuku.exec(command).fold(
            onSuccess = { ActionResult.Success(it.trim().take(200).ifBlank { "Commande exécutée" }) },
            onFailure = { ActionResult.Failure("Le téléphone a refusé la commande.") }
        )
    }

    companion object {
        const val PARAM_COMMAND = "command"
    }
}

/**
 * Écrit un réglage système, ou envoie l'utilisateur accorder l'autorisation
 * « Modifier les réglages du système » si elle manque.
 */
internal suspend fun writeSystemSetting(
    ctx: ExecutionContext,
    key: String,
    value: Int,
    message: () -> String
): ActionResult {
    if (!Settings.System.canWrite(ctx.context)) {
        return ctx.launch(
            Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).setData(
                android.net.Uri.parse("package:${ctx.context.packageName}")
            ),
            "Autorise « Modifier les réglages »"
        )
    }
    return runCatching {
        Settings.System.putInt(ctx.context.contentResolver, key, value)
        ActionResult.Success(message())
    }.getOrElse { ActionResult.Failure("Réglage inaccessible") }
}
