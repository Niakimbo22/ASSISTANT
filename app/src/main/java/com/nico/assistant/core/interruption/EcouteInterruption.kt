package com.nico.assistant.core.interruption

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import com.nico.assistant.core.wake.WakeEngine
import com.nico.assistant.core.wake.WakePipeline
import com.nico.assistant.core.wake.WakeWord
import com.nico.assistant.ia.ModeInterruption
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.tts.TtsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

/**
 * Le micro pendant que Talos parle : il ne sert qu'à savoir s'il faut se taire. Rien n'est
 * enregistré ni transcrit. Le micro est toujours rendu avant de rouvrir l'écoute.
 */
class EcouteInterruption(private val context: Context) {

    /** Le début de la phrase dite par-dessus Talos, pour ne pas le perdre. */
    @Volatile
    var debut = ShortArray(0)
        private set

    /** Suspend jusqu'à ce que l'utilisateur coupe la parole à Talos. À annuler quand Talos a fini. */
    suspend fun attendre(mode: ModeInterruption, tts: TtsManager) {
        if (mode == ModeInterruption.TOUCHER) awaitCancellation()
        val coupe = withContext(Dispatchers.Default) {
            try {
                ecouter(mode, tts)
            } catch (e: SecurityException) {
                false
            } catch (e: Exception) {
                if (!isActive) throw e
                Log.w(TAG, "Coupure à la voix indisponible", e)
                false
            }
        }
        // Micro indisponible : il reste le toucher, Talos finit sa phrase normalement.
        if (!coupe) awaitCancellation()
    }

    private suspend fun ecouter(mode: ModeInterruption, tts: TtsManager): Boolean = withContext(Dispatchers.Default) {
        val micro = ouvrir() ?: return@withContext false
        val effets = listOfNotNull(
            if (AcousticEchoCanceler.isAvailable()) runCatching { AcousticEchoCanceler.create(micro.audioSessionId)?.apply { enabled = true } }.getOrNull() else null,
            if (NoiseSuppressor.isAvailable()) runCatching { NoiseSuppressor.create(micro.audioSessionId)?.apply { enabled = true } }.getOrNull() else null
        )
        try {
            micro.startRecording()
            if (micro.recordingState != AudioRecord.RECORDSTATE_RECORDING) return@withContext false
            if (mode == ModeInterruption.MOT) guetterMot(micro) { isActive } else guetterVoix(micro, tts) { isActive }
        } finally {
            effets.forEach { runCatching { it.release() } }
            runCatching { micro.stop() }
            micro.release()
        }
    }

    private fun guetterVoix(micro: AudioRecord, tts: TtsManager, actif: () -> Boolean): Boolean =
        DetecteurVoix(context).use { voix ->
            val detecteur = DetecteurInterruption()
            val brut = ShortArray(DetecteurInterruption.TRAME)
            val derniers = ArrayDeque<ShortArray>()
            while (actif()) {
                if (!lire(micro, brut, actif)) return false
                derniers.addLast(brut.copyOf())
                if (derniers.size > DEBUT) derniers.removeFirst()
                val trame = FloatArray(brut.size) { brut[it] / 32768f }
                val volume = sqrt(trame.fold(0f) { s, x -> s + x * x } / trame.size)
                if (detecteur.trame(volume, tts.volumeJoue(), voix.probabilite(trame))) {
                    Log.i(TAG, "Coupé à la voix")
                    debut = ShortArray(derniers.size * brut.size) { derniers[it / brut.size][it % brut.size] }
                    return true
                }
            }
            false
        }

    private fun guetterMot(micro: AudioRecord, actif: () -> Boolean): Boolean {
        val prefs = Prefs(context)
        val choisi = WakeWord.from(prefs.wakeWord)
        val decision = WakeEngine.decision(context, choisi, prefs)
        return WakePipeline.load(context, choisi).use { mot ->
            val bloc = ShortArray(WakePipeline.CHUNK)
            while (actif()) {
                if (!lire(micro, bloc, actif)) return false
                if (decision.trame(mot.push(bloc), mot::fenetre)) {
                    Log.i(TAG, "Coupé par son nom")
                    return true
                }
            }
            false
        }
    }

    private fun lire(micro: AudioRecord, tampon: ShortArray, actif: () -> Boolean): Boolean {
        var lus = 0
        while (lus < tampon.size && actif()) {
            val n = micro.read(tampon, lus, tampon.size - lus)
            if (n <= 0) return false
            lus += n
        }
        return lus == tampon.size
    }

    @SuppressLint("MissingPermission") // Une SecurityException est gérée par l'appelant.
    private fun ouvrir(): AudioRecord? {
        val min = AudioRecord.getMinBufferSize(FREQUENCE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return null
        // VOICE_COMMUNICATION : la source que les téléphones branchent sur leur annulation d'écho.
        val micro = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION, FREQUENCE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, FREQUENCE / 4)
        )
        if (micro.state != AudioRecord.STATE_INITIALIZED) {
            micro.release()
            return null
        }
        return micro
    }

    private companion object {
        const val TAG = "NICO_COUPURE"
        const val FREQUENCE = 16_000

        /** ~450 ms : le temps qu'il a fallu pour être sûr que quelqu'un parlait. */
        const val DEBUT = 14
    }
}
