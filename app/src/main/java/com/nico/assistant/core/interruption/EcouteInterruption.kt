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

    /**
     * Quelqu'un parle par-dessus Talos : il baisse le son (on l'entend réagir, et l'écho gêne
     * moins), écoute encore un peu, et ne se tait que s'il est assez sûr que c'est l'utilisateur.
     * Sinon il reprend sa phrase à son volume.
     */
    private suspend fun guetterVoix(micro: AudioRecord, tts: TtsManager, actif: () -> Boolean): Boolean =
        DetecteurVoix(context).use { voix ->
            val reglages = ReglagesIa(context)
            val taux = reglages.confianceCoupure
            val connue = QuiParle.existe(context) && Prefs(context).knowMe
            if (connue) QuiParle.prechauffer(context)
            val detecteur = DetecteurInterruption()
            val brut = ShortArray(DetecteurInterruption.TRAME)
            val derniers = ArrayDeque<ShortArray>()
            var essai: Essai? = null
            var refus = 0
            try {
                while (actif()) {
                    if (!lire(micro, brut, actif)) return false
                    val trame = FloatArray(brut.size) { brut[it] / 32768f }
                    val volume = sqrt(trame.fold(0f) { s, x -> s + x * x } / trame.size)
                    val p = voix.probabilite(trame)
                    val parle = detecteur.trame(volume, tts.volumeJoue(), p)
                    val e = essai
                    if (e == null) {
                        derniers.addLast(brut.copyOf())
                        if (derniers.size > DEBUT) derniers.removeFirst()
                        if (!parle) continue
                        essai = Essai(derniers.toMutableList())
                        derniers.clear()
                        // Au milieu d'une foule, il ne fait pas le yoyo : il vérifie sans rien changer.
                        if (refus < 2) tts.baisser(true)
                        continue
                    }
                    e.ajouter(brut.copyOf(), p >= 0.5f && detecteur.exces >= 3f, detecteur.exces)
                    val fini = e.fini
                    if (!fini && !e.palier()) continue
                    val confiance = (if (connue) QuiParle.ressemblance(context, e.parole())?.let { ConfianceCoupure.parLaVoix(it, e.secondes) } else null)
                        ?: ConfianceCoupure.parLeVolume(e.exces())
                    Log.i(TAG, "Coupure : ${(confiance * 100).toInt()} % sur ${"%.1f".format(e.secondes)} s (il faut ${(taux * 100).toInt()} %)")
                    if (confiance >= taux) {
                        JournalCoupures.noter(reglages, confiance, coupe = true)
                        debut = e.tout()
                        return true
                    }
                    e.meilleure = maxOf(e.meilleure, confiance)
                    if (fini) {
                        JournalCoupures.noter(reglages, e.meilleure, coupe = false)
                        refus++
                        essai = null
                        detecteur.oublier()
                        tts.baisser(false)
                    }
                }
                false
            } finally {
                tts.baisser(false)
            }
        }

    /** Ce qui est dit par-dessus Talos, le temps de savoir par qui. */
    private class Essai(private val trames: MutableList<ShortArray>) {
        private val avant = (trames.size - DetecteurInterruption.FENETRE).coerceAtLeast(0)
        private var parlees = DetecteurInterruption.NECESSAIRES
        private var silence = 0
        private var paliers = 0
        private val depassements = mutableListOf<Float>()
        var meilleure = 0f

        val secondes get() = parlees * DetecteurInterruption.TRAME / 16_000f
        val fini get() = silence >= SILENCE || trames.size - avant >= MAX_TRAMES

        fun ajouter(trame: ShortArray, parle: Boolean, exces: Float) {
            trames += trame
            if (parle) {
                parlees++
                silence = 0
                depassements += exces
            } else silence++
        }

        /** Vrai à chaque fois qu'il y a assez de parole en plus pour juger de nouveau. */
        fun palier(): Boolean = (paliers < PALIERS.size && parlees >= PALIERS[paliers]).also { if (it) paliers++ }

        fun exces(): Float = depassements.sorted().let { if (it.isEmpty()) 0f else it[it.size / 2] }
        fun parole() = coller(trames.drop(avant))
        fun tout() = coller(trames)

        private fun coller(l: List<ShortArray>) = ShortArray(l.size * DetecteurInterruption.TRAME) {
            l[it / DetecteurInterruption.TRAME][it % DetecteurInterruption.TRAME]
        }

        private companion object {
            /** 0,6 s, 0,8 s, 1,1 s et 1,6 s de parole. */
            val PALIERS = intArrayOf(19, 25, 35, 50)
            const val SILENCE = 10
            const val MAX_TRAMES = 80
        }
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

        /** ~450 ms : le temps qu'il a fallu pour être sûr que quelqu'un parlait. */
        const val DEBUT = 14
    }
}
