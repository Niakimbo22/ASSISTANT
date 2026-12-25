package com.nico.assistant.core.appareils

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.core.content.ContextCompat

/** Les appareils déjà associés à ce téléphone. */
class AppareilsBluetooth(private val context: Context) {

    private val adaptateur get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    val allume: Boolean get() = runCatching { adaptateur?.isEnabled }.getOrNull() == true

    /** `null` : Talos n'a pas le droit de les lire, ou le Bluetooth est coupé (Android rend alors une liste vide). */
    @SuppressLint("MissingPermission")
    private fun associes(): Set<BluetoothDevice>? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) return null
        if (!allume) return null
        return runCatching { adaptateur?.bondedDevices }.getOrNull()
    }

    fun lister(): List<Appareil>? = associes()?.mapNotNull { d ->
        val nom = noms(d).firstOrNull() ?: return@mapNotNull null
        Appareil(nom, Appareils.genre(nom, annonce(d)))
    }

    /** Le nom choisi par l'utilisateur d'abord : c'est lui que les réglages affichent. */
    @SuppressLint("MissingPermission")
    private fun noms(d: BluetoothDevice): List<String> = listOfNotNull(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) runCatching { d.alias }.getOrNull() else null,
        runCatching { d.name }.getOrNull()
    ).filter { it.isNotBlank() }.distinct()

    /** Tous les noms sous lesquels il peut apparaître à l'écran. */
    fun autresNoms(nom: String): List<String> = associes().orEmpty().map(::noms).firstOrNull { nom in it } ?: listOf(nom)

    @SuppressLint("MissingPermission")
    private fun annonce(d: BluetoothDevice): Genre? {
        val classe = runCatching { d.bluetoothClass }.getOrNull() ?: return null
        return when (classe.deviceClass) {
            BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET, BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES, BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE -> Genre.ECOUTEURS
            BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER, BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO, BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO -> Genre.ENCEINTE
            BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO -> Genre.VOITURE
            else -> Genre.SON.takeIf { classe.majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO }
        }
    }

    /** Vraiment relié, pas seulement connu du téléphone. */
    fun estConnecte(nom: String): Boolean {
        val siens = autresNoms(nom)
        val audio = context.getSystemService(AudioManager::class.java)?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
        if (audio.any { it.type in SORTIES && it.productName?.toString() in siens }) return true
        // Une montre ou une manette n'est pas une sortie audio. Android ne publie pas cette question, mais y répond.
        return associes().orEmpty().any { d ->
            nom in noms(d) && runCatching { BluetoothDevice::class.java.getMethod("isConnected").invoke(d) as? Boolean }.getOrNull() == true
        }
    }

    private companion object {
        val SORTIES = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER)

        fun Array<AudioDeviceInfo>?.orEmpty(): Array<AudioDeviceInfo> = this ?: emptyArray()
    }
}
