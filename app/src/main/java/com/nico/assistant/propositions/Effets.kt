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
import com.nico.assistant.a11y.MusicAccessibilityService
import com.nico.assistant.action.ActionRegistry
import com.nico.assistant.action.ActionResult
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.impl.MediaControlAction
import com.nico.assistant.action.impl.SetAlarmAction
import com.nico.assistant.action.impl.SetBrightnessAction
import com.nico.assistant.action.impl.SetVolumeAction
import com.nico.assistant.action.impl.peutOuvrirDepuisLeFond
import com.nico.assistant.apps.AppRepository
import com.nico.assistant.core.executor.ExecutionContext
import com.nico.assistant.core.executor.Speaker
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.shizuku.ShizukuManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Calendar
import kotlin.math.abs

/** Ce qu'a donné un geste, d'après le téléphone. [ECRAN] : seul un écran a été ouvert, à l'utilisateur de toucher. */
enum class Issue { FAIT, ECRAN, RATE }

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
        // En vibreur, le téléphone ne sonne déjà plus.
        Geste.SILENCIEUX -> audio.ringerMode != AudioManager.RINGER_MODE_NORMAL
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

    /** Talos peut l'enchaîner avec d'autres : seul, ou en touchant l'interrupteur puis en revenant. */
    fun enchaine(geste: Geste): Boolean =
        faisableSeul(geste) || geste in PAR_INTERRUPTEUR && MusicAccessibilityService.isRunning()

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

    suspend fun faire(geste: Geste, details: Details): Issue = when (geste) {
        Geste.SILENCIEUX -> {
            autoriserSonnerie()
            val resultat = action(ActionType.SET_VOLUME, SetVolumeAction.PARAM_STREAM to SetVolumeAction.STREAM_RING, SetVolumeAction.PARAM_CHANGE to SetVolumeAction.MUTE)
            issue(resultat) {
                audio.ringerMode != AudioManager.RINGER_MODE_NORMAL || audio.isStreamMute(AudioManager.STREAM_RING) ||
                    audio.getStreamVolume(AudioManager.STREAM_RING) == 0
            }
        }
        Geste.NE_PAS_DERANGER -> bascule(geste, details, ActionType.TOGGLE_DND, "on")
        Geste.LUMINOSITE -> issue(action(ActionType.SET_BRIGHTNESS, SetBrightnessAction.PARAM_LEVEL to details.luminosite.toString())) {
            dejaFait(geste, details)
        }
        Geste.ECONOMISEUR -> economiseur(true)
        Geste.BLUETOOTH -> bascule(geste, details, ActionType.TOGGLE_BLUETOOTH, "off")
        Geste.WIFI -> bascule(geste, details, ActionType.TOGGLE_WIFI, "off")
        Geste.VOLUME -> issue(
            action(
                ActionType.SET_VOLUME,
                SetVolumeAction.PARAM_STREAM to SetVolumeAction.STREAM_MUSIC, SetVolumeAction.PARAM_LEVEL to details.volume.toString()
            )
        )
        Geste.MUSIQUE -> musique()
        Geste.REVEIL -> issue(
            action(
                ActionType.SET_ALARM,
                SetAlarmAction.PARAM_TIME to "%02d:%02d".format(details.heure, details.minute),
                SetAlarmAction.PARAM_DAYS to details.jours.sorted().joinToString(",")
            )
        )
        Geste.MODE_AVION -> bascule(geste, details, ActionType.TOGGLE_AIRPLANE, "on")
    }

    /** Remet [geste] comme sur la [photo], sauf si Nico y a retouché entre-temps. */
    suspend fun defaire(geste: Geste, photo: Int, details: Details): Issue {
        if (!runCatching { dejaFait(geste, details) }.getOrDefault(true)) return Issue.FAIT
        return when (geste) {
            Geste.SILENCIEUX -> {
                val remis = runCatching {
                    autoriserSonnerie()
                    when (photo / 1000) {
                        AudioManager.RINGER_MODE_NORMAL -> {
                            audio.adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_UNMUTE, 0)
                            audio.setStreamVolume(AudioManager.STREAM_RING, (photo % 1000).coerceAtLeast(1), 0)
                        }
                        AudioManager.RINGER_MODE_VIBRATE -> audio.ringerMode = AudioManager.RINGER_MODE_VIBRATE
                    }
                }.onFailure { Log.w(TAG, "Son pas remis", it) }.isSuccess
                issue(ActionResult.Success().takeIf { remis }) { audio.ringerMode == photo / 1000 }
            }
            Geste.NE_PAS_DERANGER -> bascule(geste, details, ActionType.TOGGLE_DND, "off", annule = true)
            Geste.LUMINOSITE -> {
                var remis = reglageSysteme(Settings.System.SCREEN_BRIGHTNESS, photo % 1000)
                if (photo >= 1000) remis = reglageSysteme(Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
                if (remis) Issue.FAIT else Issue.RATE
            }
            Geste.ECONOMISEUR -> economiseur(false)
            Geste.BLUETOOTH -> bascule(geste, details, ActionType.TOGGLE_BLUETOOTH, "on", annule = true)
            Geste.WIFI -> bascule(geste, details, ActionType.TOGGLE_WIFI, "on", annule = true)
            Geste.MODE_AVION -> bascule(geste, details, ActionType.TOGGLE_AIRPLANE, "off", annule = true)
            Geste.VOLUME, Geste.MUSIQUE, Geste.REVEIL -> Issue.FAIT
        }
    }

    /** Vrai si [geste] tient encore : sinon il n'y a plus rien à remettre. */
    fun tientEncore(geste: Geste, details: Details): Boolean = runCatching { dejaFait(geste, details) }.getOrDefault(false)

    private suspend fun action(type: ActionType, vararg params: Pair<String, String>): ActionResult? {
        val ctx = ExecutionContext(context, emptyMap(), Speaker.SILENT, shizuku, peutOuvrir = { peutOuvrirDepuisLeFond(context) })
        val resultat = withTimeoutOrNull(DELAI_MS) {
            runCatching { ActionRegistry.get(type).execute(ctx, params.toMap()) }
                .onFailure { Log.w(TAG, "$type a échoué", it) }
                .getOrElse { ActionResult.Failure("Ça n'a pas marché.") }
        }
        if (resultat !is ActionResult.Success) Log.w(TAG, "$type : $resultat")
        return resultat
    }

    private suspend fun bascule(geste: Geste, details: Details, type: ActionType, etat: String, annule: Boolean = false): Issue =
        issue(action(type, "state" to etat)) { dejaFait(geste, details) != annule }

    /** « Réussie » ne suffit pas : une action sans Shizuku peut n'avoir ouvert qu'un écran. */
    private suspend fun issue(resultat: ActionResult?, atteint: (() -> Boolean)? = null): Issue {
        if (resultat !is ActionResult.Success) return Issue.RATE
        if (atteint == null) return Issue.FAIT
        // Le Wi-Fi ou le Bluetooth mettent un moment à changer d'état.
        repeat(12) {
            if (runCatching(atteint).getOrDefault(false)) return Issue.FAIT
            delay(250)
        }
        val ecran = resultat.message?.let { m -> DEBUTS_ECRAN.any { m.startsWith(it) } } == true
        return if (ecran) Issue.ECRAN else Issue.RATE
    }

    /** Couper la sonnerie touche au mode Ne pas déranger : Shizuku peut accorder l'accès d'un coup. */
    private suspend fun autoriserSonnerie() {
        if (!notifications.isNotificationPolicyAccessGranted && shizuku.isReady()) {
            shizuku.exec("cmd notification allow_dnd ${context.packageName}")
        }
    }

    private suspend fun economiseur(oui: Boolean): Issue {
        val batterie = context.getSystemService(PowerManager::class.java)
        if (shizuku.isReady() && shizuku.exec("cmd power set-mode ${if (oui) 1 else 0}").isSuccess) {
            return issue(ActionResult.Success()) { batterie.isPowerSaveMode == oui }
        }
        if (Interrupteurs.basculer(context, Interrupteurs.Cible.ECONOMISEUR, oui) { batterie.isPowerSaveMode }) return Issue.FAIT
        return if (ouvrir(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))) Issue.ECRAN else Issue.RATE
    }

    private suspend fun reglageSysteme(cle: String, valeur: Int): Boolean =
        if (Settings.System.canWrite(context)) runCatching { Settings.System.putInt(context.contentResolver, cle, valeur) }.getOrDefault(false)
        else shizuku.isReady() && shizuku.exec("settings put system $cle $valeur").isSuccess

    /** « Lecture » réveille la dernière appli musique ; si rien ne part, on ouvre la sienne d'abord. */
    private suspend fun musique(): Issue {
        val lecture = MediaControlAction.PARAM_COMMAND to MediaControlAction.COMMAND_PLAY
        action(ActionType.MEDIA_CONTROL, lecture)
        if (attendreMusique()) return Issue.FAIT
        val appli = Prefs(context).musicPackage ?: return Issue.RATE
        val intent = AppRepository(context).launchIntentFor(appli) ?: return Issue.RATE
        if (!ouvrir(intent)) return Issue.RATE
        delay(2_500)
        if (audio.isMusicActive) return Issue.FAIT
        action(ActionType.MEDIA_CONTROL, lecture)
        return if (attendreMusique()) Issue.FAIT else Issue.ECRAN
    }

    private suspend fun attendreMusique(): Boolean {
        repeat(8) {
            delay(250)
            if (audio.isMusicActive) return true
        }
        return false
    }

    private fun ouvrir(intent: Intent): Boolean = peutOuvrirDepuisLeFond(context) &&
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
        private const val DELAI_MS = 26_000L

        /** Messages des actions qui n'ont fait qu'ouvrir un écran (voir SystemActions). */
        private val DEBUTS_ECRAN = listOf("Panneau ", "Réglages ", "Fenêtre ", "Autorise ")
        private val PAR_INTERRUPTEUR = setOf(Geste.WIFI, Geste.BLUETOOTH, Geste.MODE_AVION, Geste.ECONOMISEUR)

        fun avion(context: Context): Boolean = Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
    }
}
