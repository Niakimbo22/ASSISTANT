package com.nico.assistant.propositions

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Remarque ce qui arrive au téléphone (mode avion, casque, batterie, chargeur) et le dit à
 * [Propositions].
 *
 * Depuis Android 8, ces événements n'arrivent qu'à une appli déjà en vie. Deux services de Talos
 * le sont en permanence et servent d'hôte, sans notification de plus : l'écoute du mot
 * d'activation, et l'accessibilité. Un seul suffit ; les deux ensemble ne doublent rien.
 */
object Guetteur {

    private const val TAG = "NICO_PROP"
    private val hotes = mutableSetOf<Any>()
    private var contexte: Context? = null

    private val _enVie = MutableStateFlow(false)

    /** Au moins un service tient Talos éveillé : les propositions peuvent arriver. */
    val enVie: StateFlow<Boolean> = _enVie.asStateFlow()

    private var niveau: Int? = null
    private val casques = mutableSetOf<Int>()
    val casqueBranche: Boolean get() = casques.isNotEmpty()

    @Synchronized
    fun brancher(context: Context, hote: Any) {
        if (!hotes.add(hote) || contexte != null) return
        val app = context.applicationContext
        contexte = app
        Propositions.init(app)
        niveau = null
        casques.clear()
        val filtre = IntentFilter().apply {
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(app, evenements, filtre, ContextCompat.RECEIVER_NOT_EXPORTED)
        val audio = app.getSystemService(AudioManager::class.java)
        // Android annonce tout de suite ce qui est déjà branché : ça ne compte pas.
        casques += audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter(::estCasque).map { it.id }
        audio.registerAudioDeviceCallback(sorties, Handler(Looper.getMainLooper()))
        _enVie.value = true
        Log.i(TAG, "Guetteur en place")
    }

    @Synchronized
    fun debrancher(hote: Any) {
        if (!hotes.remove(hote) || hotes.isNotEmpty()) return
        contexte?.let { app ->
            runCatching { app.unregisterReceiver(evenements) }
            app.getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(sorties)
        }
        contexte = null
        _enVie.value = false
    }

    fun enCharge(context: Context): Boolean =
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let(::branche) ?: false

    private fun branche(intent: Intent) = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0

    private val evenements = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_AIRPLANE_MODE_CHANGED -> Propositions.avion(Effets.avion(context))
                Intent.ACTION_POWER_CONNECTED -> Propositions.charge(true)
                Intent.ACTION_POWER_DISCONNECTED -> Propositions.charge(false)
                Intent.ACTION_USER_PRESENT -> Propositions.deverrouille()
                Intent.ACTION_BATTERY_CHANGED -> {
                    val maximum = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                    val brut = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    if (brut < 0) return
                    val lu = brut * 100 / maximum
                    val avant = niveau
                    niveau = lu
                    if (lu != avant) Propositions.batterie(avant, lu, branche(intent))
                }
            }
        }
    }

    private val sorties = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(ajoutes: Array<out AudioDeviceInfo>) {
            val deja = casqueBranche
            val nouveau = ajoutes.filter(::estCasque).map { casques.add(it.id) }.any { it }
            // Des écouteurs sans fil s'annoncent sous plusieurs profils : une seule proposition.
            if (nouveau && !deja) Propositions.casque(true)
        }

        override fun onAudioDevicesRemoved(retires: Array<out AudioDeviceInfo>) {
            val avant = casqueBranche
            casques -= retires.map { it.id }.toSet()
            if (avant && !casqueBranche) Propositions.casque(false)
        }
    }

    private fun estCasque(appareil: AudioDeviceInfo): Boolean = appareil.isSink && when (appareil.type) {
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET -> true
        else -> false
    }
}
