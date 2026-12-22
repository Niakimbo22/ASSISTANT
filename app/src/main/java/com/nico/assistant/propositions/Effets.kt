package com.nico.assistant.propositions

import android.app.AlarmManager
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import com.nico.assistant.a11y.Interrupteurs
import com.nico.assistant.action.ActionRegistry
import com.nico.assistant.action.ActionResult
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.impl.MediaControlAction
import com.nico.assistant.action.impl.SetAlarmAction
import com.nico.assistant.action.impl.SetBrightnessAction
import com.nico.assistant.action.impl.SetVolumeAction
import com.nico.assistant.apps.AppRepository
import com.nico.assistant.core.executor.ExecutionContext
import com.nico.assistant.core.executor.Speaker
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.shizuku.ShizukuManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Calendar
import kotlin.math.abs

/**
 * Applique les gestes sur le téléphone, et sait les défaire. Passe par les mêmes actions que
 * les raccourcis ([ActionRegistry]) : Shizuku quand il est là, sinon leur repli.
 */
class Effets(context: Context) {

    private val context = context.applicationContext
    private val shizuku = ShizukuManager.shared()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)

    /** Rien à proposer : c'est déjà comme ça (ou ça gênerait). */
    fun inutile(geste: Geste, details: Details): Boolean = runCatching {
        dejaFait(geste, details) || (geste == Geste.BLUETOOTH && ecouteBluetooth())
    }.getOrDefault(false)

    private fun dejaFait(geste: Geste, details: Details): Boolean = when (geste) {
        Geste.SILENCIEUX -> audio.ringerMode == AudioManager.RINGER_MODE_SILENT
        Geste.NE_PAS_DERANGER -> notifications.currentInterruptionFilter.let {
            it != NotificationManager.INTERRUPTION_FILTER_ALL && it != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        }
        Geste.LUMINOSITE -> !luminositeAuto() && luminosite() <= brute(details.luminosite) + 3
        Geste.ECONOMISEUR -> context.getSystemService(PowerManager::class.java).isPowerSaveMode
        Geste.BLUETOOTH -> context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled != true
        Geste.WIFI -> !context.getSystemService(WifiManager::class.java).isWifiEnabled
        Geste.VOLUME -> abs(volume(AudioManager.STREAM_MUSIC) - details.volume) < 5
        Geste.MUSIQUE -> audio.isMusicActive
        Geste.REVEIL -> prochainReveil() != null
        Geste.MODE_AVION -> avion(context)
    }

    /** Faux : le geste ne peut qu'ouvrir un écran de réglages, impossible à faire tout seul. */
    fun faisableSeul(geste: Geste): Boolean = when (geste) {
        Geste.SILENCIEUX, Geste.NE_PAS_DERANGER -> notifications.isNotificationPolicyAccessGranted || shizuku.isReady()
        Geste.LUMINOSITE -> Settings.System.canWrite(context) || shizuku.isReady()
        Geste.ECONOMISEUR, Geste.BLUETOOTH, Geste.WIFI, Geste.MODE_AVION -> shizuku.isReady()
        Geste.VOLUME, Geste.MUSIQUE, Geste.REVEIL -> true
    }

    /** Le réveil déjà prévu d'ici demain midi, en millisecondes ; `null` s'il n'y en a pas. */
    fun prochainReveil(): Long? {
        val prochain = context.getSystemService(AlarmManager::class.java).nextAlarmClock?.triggerTime ?: return null
        val limite = Calendar.getInstance().apply {
            // Après minuit, « demain midi » est midi d'aujourd'hui.
            if (get(Calendar.HOUR_OF_DAY) >= 12) add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, 12)
            set(Calendar.MINUTE, 0)
        }.timeInMillis
        return prochain.takeIf { it <= limite }
    }

    /** Ce qu'il faudra remettre après [geste], sous forme d'un seul nombre. */
    fun photo(geste: Geste): Int = when (geste) {
        // Le mode dit s'il sonnait ou vibrait ; le volume, à combien.
        Geste.SILENCIEUX -> audio.ringerMode * 1000 + audio.getStreamVolume(AudioManager.STREAM_RING)
        Geste.LUMINOSITE -> (if (luminositeAuto()) 1000 else 0) + luminosite()
        else -> 1
    }

    suspend fun faire(geste: Geste, details: Details): Boolean = when (geste) {
        Geste.SILENCIEUX -> {
            autoriserSonnerie()
            action(ActionType.SET_VOLUME, SetVolumeAction.PARAM_STREAM to SetVolumeAction.STREAM_RING, SetVolumeAction.PARAM_CHANGE to SetVolumeAction.MUTE)
        }
        Geste.NE_PAS_DERANGER -> action(ActionType.TOGGLE_DND, "state" to "on")
        Geste.LUMINOSITE -> {
            reglageSysteme(Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            action(ActionType.SET_BRIGHTNESS, SetBrightnessAction.PARAM_LEVEL to details.luminosite.toString())
        }
        Geste.ECONOMISEUR -> economiseur(true)
        Geste.BLUETOOTH -> action(ActionType.TOGGLE_BLUETOOTH, "state" to "off")
        Geste.WIFI -> action(ActionType.TOGGLE_WIFI, "state" to "off")
        Geste.VOLUME -> action(
            ActionType.SET_VOLUME,
            SetVolumeAction.PARAM_STREAM to SetVolumeAction.STREAM_MUSIC, SetVolumeAction.PARAM_LEVEL to details.volume.toString()
        )
        Geste.MUSIQUE -> musique()
        Geste.REVEIL -> action(
            ActionType.SET_ALARM,
            SetAlarmAction.PARAM_TIME to "%02d:%02d".format(details.heure, details.minute),
            SetAlarmAction.PARAM_DAYS to details.jours.sorted().joinToString(",")
        )
        Geste.MODE_AVION -> action(ActionType.TOGGLE_AIRPLANE, "state" to "on")
    }

    /** Remet [geste] comme sur la [photo], sauf si Nico y a retouché entre-temps. */
    suspend fun defaire(geste: Geste, photo: Int, details: Details): Boolean {
        if (!runCatching { dejaFait(geste, details) }.getOrDefault(true)) return true
        return when (geste) {
            Geste.SILENCIEUX -> runCatching {
                autoriserSonnerie()
                when (photo / 1000) {
                    AudioManager.RINGER_MODE_NORMAL -> {
                        audio.adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_UNMUTE, 0)
                        audio.setStreamVolume(AudioManager.STREAM_RING, (photo % 1000).coerceAtLeast(1), 0)
                    }
                    AudioManager.RINGER_MODE_VIBRATE -> audio.ringerMode = AudioManager.RINGER_MODE_VIBRATE
                }
            }.onFailure { Log.w(TAG, "Son pas remis", it) }.isSuccess
            Geste.NE_PAS_DERANGER -> action(ActionType.TOGGLE_DND, "state" to "off")
            Geste.LUMINOSITE -> {
                val niveau = reglageSysteme(Settings.System.SCREEN_BRIGHTNESS, photo % 1000)
                if (photo >= 1000) reglageSysteme(Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC) else niveau
            }
            Geste.ECONOMISEUR -> economiseur(false)
            Geste.BLUETOOTH -> action(ActionType.TOGGLE_BLUETOOTH, "state" to "on")
            Geste.WIFI -> action(ActionType.TOGGLE_WIFI, "state" to "on")
            Geste.MODE_AVION -> action(ActionType.TOGGLE_AIRPLANE, "state" to "off")
            Geste.VOLUME, Geste.MUSIQUE, Geste.REVEIL -> true
        }
    }

    /** Vrai si [geste] tient encore : sinon il n'y a plus rien à remettre. */
    fun tientEncore(geste: Geste, details: Details): Boolean = runCatching { dejaFait(geste, details) }.getOrDefault(false)

    private suspend fun action(type: ActionType, vararg params: Pair<String, String>): Boolean {
        val ctx = ExecutionContext(context, emptyMap(), Speaker.SILENT, shizuku)
        val resultat = withTimeoutOrNull(DELAI_MS) {
            runCatching { ActionRegistry.get(type).execute(ctx, params.toMap()) }.getOrElse { ActionResult.Failure(it.message ?: "Erreur") }
        }
        if (resultat !is ActionResult.Success) Log.w(TAG, "$type : $resultat")
        return resultat is ActionResult.Success
    }

    /** Couper la sonnerie touche au mode Ne pas déranger : Shizuku peut accorder l'accès d'un coup. */
    private suspend fun autoriserSonnerie() {
        if (!notifications.isNotificationPolicyAccessGranted && shizuku.isReady()) {
            shizuku.exec("cmd notification allow_dnd ${context.packageName}")
        }
    }

    private suspend fun economiseur(oui: Boolean): Boolean {
        if (shizuku.isReady() && shizuku.exec("cmd power set-mode ${if (oui) 1 else 0}").isSuccess) return true
        val batterie = context.getSystemService(PowerManager::class.java)
        if (Interrupteurs.basculer(context, Interrupteurs.Cible.ECONOMISEUR, oui) { batterie.isPowerSaveMode }) return true
        return ouvrir(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
    }

    private suspend fun reglageSysteme(cle: String, valeur: Int): Boolean =
        if (Settings.System.canWrite(context)) runCatching { Settings.System.putInt(context.contentResolver, cle, valeur) }.getOrDefault(false)
        else shizuku.isReady() && shizuku.exec("settings put system $cle $valeur").isSuccess

    /** « Lecture » réveille la dernière appli musique ; si rien ne part, on ouvre la sienne d'abord. */
    private suspend fun musique(): Boolean {
        val lecture = MediaControlAction.PARAM_COMMAND to MediaControlAction.COMMAND_PLAY
        action(ActionType.MEDIA_CONTROL, lecture)
        if (attendreMusique()) return true
        val appli = Prefs(context).musicPackage ?: return false
        val intent = AppRepository(context).launchIntentFor(appli) ?: return false
        if (!ouvrir(intent)) return false
        delay(2_500)
        if (audio.isMusicActive) return true
        action(ActionType.MEDIA_CONTROL, lecture)
        return true
    }

    private suspend fun attendreMusique(): Boolean {
        repeat(8) {
            delay(250)
            if (audio.isMusicActive) return true
        }
        return false
    }

    private fun ouvrir(intent: Intent): Boolean =
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess

    private fun luminosite(): Int = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
    private fun luminositeAuto(): Boolean =
        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, 0) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC

    private fun brute(pourcent: Int) = pourcent * 255 / 100
    private fun volume(flux: Int) = audio.getStreamVolume(flux) * 100 / audio.getStreamMaxVolume(flux)

    private fun ecouteBluetooth() = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
    }

    companion object {
        private const val TAG = "NICO_PROP"
        private const val DELAI_MS = 17_000L

        fun avion(context: Context): Boolean = Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
    }
}
