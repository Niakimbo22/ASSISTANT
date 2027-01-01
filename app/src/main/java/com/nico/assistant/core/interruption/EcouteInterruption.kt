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
import com.nico.assistant.core.voix.QuiParle
import com.nico.assistant.ia.ModeInterruption
import com.nico.assistant.ia.ReglagesIa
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
class EcouteInterruption(
    private val context: Context,
    /** Il vient de s'arrêter pour rien : il lui en faut un peu plus pour recommencer. */
    private val exigence: Float = 0f
) {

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

    /**
     * Quelqu'un parle par-dessus Talos : il se tait au quart de tour, écoute encore un instant, et ne
     * rend la parole que s'il est assez sûr que c'est l'utilisateur. Sinon il reprend au même mot.
     */
    private suspend fun guetterVoix(micro: AudioRecord, tts: TtsManager, actif: () -> Boolean): Boolean =
        DetecteurVoix(context).use { voix ->
            val reglages = ReglagesIa(context)
            val taux = (reglages.confianceCoupure + exigence).coerceAtMost(ConfianceCoupure.MAX)
            val connue = QuiParle.existe(context) && Prefs(context).knowMe
            if (connue) QuiParle.prechauffer(context)
            val echo = DetecteurEcho()
            val volumes = DetecteurInterruption()
            val brut = ShortArray(DetecteurEcho.TRAME)
            val joue = FloatArray(DetecteurEcho.TRAME)
            val derniers = ArrayDeque<ShortArray>()
            var juge: JugeCoupure? = null
            var refus = 0
            /** Trames pendant lesquelles quelqu'un d'autre, à peine écarté, finit sans doute sa phrase. */
            var autre = 0
            var coupe = false
            try {
                while (actif()) {
                    if (!lire(micro, brut, actif)) return false
                    val trame = FloatArray(brut.size) { brut[it] / 32768f }
                    val p = voix.probabilite(trame)
                    derniers.addLast(brut.copyOf())
                    if (derniers.size > DEBUT) derniers.removeFirst()
                    if (!tts.sonJoue(joue)) {
                        // La voix d'Android ne dit pas ce qu'elle joue et ne sait pas se mettre en pause :
                        // il faut parler nettement plus fort qu'elle.
                        val volume = sqrt(trame.fold(0f) { s, x -> s + x * x } / trame.size)
                        if (juge == null && volumes.trame(volume, tts.volumeJoue(), p)) {
                            debut = coller(derniers)
                            coupe = true
                            return true
                        }
                        continue
                    }
                    val parle = echo.trame(trame, joue, p)
                    if (autre > 0) autre--
                    val j = juge
                    if (j == null) {
                        if (!parle) continue
                        tts.pauser(true)
                        juge = JugeCoupure(derniers.toList(), connue, echo.depassement)
                        continue
                    }
                    if (!j.trame(brut.copyOf(), p, echo.niveau, echo.depassement)) continue
                    val confiance = (if (j.reconnaissable) QuiParle.ressemblance(context, j.parole())?.let { ConfianceCoupure.parLaVoix(it, j.secondes) } else null)
                        ?: if (autre > 0) 0f else j.parLeVolume()
                    Log.i(TAG, "Coupure : ${(confiance * 100).toInt()} % sur ${"%.1f".format(j.secondes)} s (il faut ${(taux * 100).toInt()} %)")
                    if (confiance >= taux) {
                        JournalCoupures.noter(reglages, confiance, coupe = true)
                        debut = j.tout()
                        coupe = true
                        return true
                    }
                    j.meilleure = maxOf(j.meilleure, confiance)
                    if (j.fini) {
                        JournalCoupures.noter(reglages, j.meilleure, coupe = false)
                        if (j.reconnaissable) autre = AUTRE
                        juge = null
                        // Au milieu d'une foule, il ne bégaie pas.
                        if (++refus % 2 == 0) echo.reapprendre() else echo.oublier()
                        tts.pauser(false)
                    }
                }
                false
            } finally {
                // Micro perdu ou écoute refermée : sa phrase ne reste pas en suspens.
                if (!coupe) tts.pauser(false)
            }
        }

    private fun coller(l: Collection<ShortArray>) = ShortArray(l.sumOf { it.size }).also { t ->
        var i = 0
        l.forEach { it.copyInto(t, i); i += it.size }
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
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, FREQUENCE * 2)
            // Une seconde de marge : reconnaître une voix prend un instant, rien ne doit se perdre.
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

        /** ~300 ms : le temps qu'il a fallu pour s'apercevoir que quelqu'un parlait. */
        const val DEBUT = 9

        /** Trois secondes. */
        const val AUTRE = 94
    }
}
