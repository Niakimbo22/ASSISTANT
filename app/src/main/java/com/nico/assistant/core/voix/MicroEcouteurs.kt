package com.nico.assistant.core.voix

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.util.Log
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Le micro des écouteurs sans fil. Sans rien demander, Android donne toujours celui du téléphone :
 * au fond d'une poche, il n'entend rien. Le prendre met les écouteurs en mode appel (son de la
 * musique dégradé, batterie qui descend) : on le garde donc le moins longtemps possible.
 */
object MicroEcouteurs {
    private const val TAG = "NICO_MICRO"
    private const val ATTENTE_MS = 2_500L

    /** Le micro des écouteurs est à nous. */
    @Volatile
    var tenu = false
        private set

    /** Le même appareil, côté micro : sans le demander, Android peut garder celui du téléphone. */
    @Volatile
    var entree: AudioDeviceInfo? = null
        private set

    private fun audio(context: Context) = context.getSystemService(AudioManager::class.java)

    private fun appareil(context: Context): AudioDeviceInfo? =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) null
        else runCatching { audio(context).availableCommunicationDevices }.getOrDefault(emptyList())
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }

    fun branches(context: Context): Boolean = appareil(context) != null

    /** @return faux si les écouteurs n'ont pas répondu : on écoute alors avec le téléphone */
    @SuppressLint("NewApi") // appareil() rend null avant Android 12.
    suspend fun prendre(context: Context): Boolean {
        val voulu = appareil(context) ?: return false.also { rendre(context) }
        val audio = audio(context)
        if (tenu && audio.communicationDevice?.id == voulu.id) return true
        if (!runCatching { audio.setCommunicationDevice(voulu) }.getOrDefault(false)) return false
        tenu = true
        entree = runCatching { audio.getDevices(AudioManager.GET_DEVICES_INPUTS) }.getOrNull()?.firstOrNull { it.type == voulu.type }
        try {
            var t = 0L
            while (t < ATTENTE_MS) {
                if (audio.communicationDevice?.id == voulu.id) {
                    // La liaison s'annonce prête un peu avant de laisser passer la voix.
                    delay(350)
                    Log.i(TAG, "Micro des écouteurs prêt")
                    return true
                }
                delay(80)
                t += 80
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            withContext(NonCancellable) { rendre(context) }
            throw e
        }
        Log.w(TAG, "Les écouteurs n'ont pas donné leur micro")
        rendre(context)
        return false
    }

    fun rendre(context: Context) {
        if (!tenu) return
        tenu = false
        entree = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) runCatching { audio(context).clearCommunicationDevice() }
    }

    /** « À toi » dans l'oreille : téléphone en poche, on ne voit pas la carte. */
    suspend fun bip() {
        val son = runCatching { ToneGenerator(AudioManager.STREAM_VOICE_CALL, 60) }.getOrNull() ?: return
        try {
            son.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
            delay(160)
        } finally {
            son.release()
        }
    }
}
