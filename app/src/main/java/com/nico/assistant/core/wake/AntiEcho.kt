package com.nico.assistant.core.wake

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.AcousticEchoCanceler
import android.os.Build
import android.util.Log

/**
 * Quand la musique sort du téléphone, son haut-parleur couvre la voix : il est à deux centimètres du
 * micro, l'utilisateur à deux mètres. Android sait ce qu'il joue, et peut le retirer de ce qu'il
 * entend. On ne le lui demande que dans ce cas : au calme, ce traitement abîmerait la voix pour rien.
 */
internal class AntiEcho(context: Context, session: Int, permis: Boolean) : AutoCloseable {

    private val audio = context.getSystemService(AudioManager::class.java)
    private val effet: AcousticEchoCanceler? = if (!permis || refuse) null else runCatching {
        if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(session) else null
    }.getOrNull()
    private var actif = false

    init {
        // Certains téléphones le créent déjà allumé.
        effet?.let { runCatching { it.enabled = false } }
    }

    /** À appeler de temps en temps. @return vrai si le téléphone joue du son */
    fun suivre(): Boolean {
        val joue = runCatching { audio.isMusicActive }.getOrDefault(false)
        val voulu = joue && effet != null && !refuse && surLeTelephone()
        if (voulu != actif) {
            actif = voulu
            runCatching { effet?.enabled = voulu }.onFailure { Log.w(TAG, "Anti-écho refusé", it) }
            Log.i(TAG, if (voulu) "Musique sur le haut-parleur : je la retire du micro" else "Anti-écho éteint")
        }
        return joue
    }

    /** Le micro ne donne plus rien depuis que l'effet tourne : plus jamais. @return vrai si c'était lui */
    fun renoncer(): Boolean {
        if (!actif) return false
        Log.w(TAG, "Anti-écho : le micro devient muet, j'arrête de m'en servir")
        refuse = true
        close()
        return true
    }

    private fun surLeTelephone(): Boolean = runCatching {
        val sorties = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) audio.getAudioDevicesForAttributes(MUSIQUE).map { it.type }
        else audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }.let { t -> if (t.any { it in AILLEURS }) emptyList() else t }
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER in sorties
    }.getOrDefault(false)

    override fun close() {
        actif = false
        effet?.let { e ->
            runCatching { e.enabled = false }
            runCatching { e.release() }
        }
    }

    private companion object {
        const val TAG = "NICO_WAKE"

        @Volatile
        var refuse = false
        val MUSIQUE: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
        val AILLEURS = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET
        )
    }
}
