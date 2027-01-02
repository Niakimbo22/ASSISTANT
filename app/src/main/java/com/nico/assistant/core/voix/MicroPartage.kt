package com.nico.assistant.core.voix

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.annotation.RequiresApi
import com.nico.assistant.core.matching.TextNormalizer
import com.nico.assistant.prefs.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.OutputStream
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Le moteur vocal d'Android accepte-t-il qu'on lui passe le son, au lieu d'ouvrir le micro
 * lui-même ? Permis depuis Android 13, mais tous les moteurs ne suivent pas : c'est vérifié une
 * fois, à la fin de la séance de voix.
 */
enum class PartageMicro(val possible: Boolean) {
    INCONNU(false),
    NON(false),

    /** Avec le moteur vocal choisi par défaut sur le téléphone. */
    MOTEUR(true),

    /** Avec le moteur intégré à Android, sur le téléphone. */
    INTEGRE(true);

    companion object {
        fun de(nom: String?): PartageMicro = entries.firstOrNull { it.name == nom } ?: INCONNU
    }
}

/** Crée le bon moteur, et prépare la demande qui lui dit de lire notre son. */
object MoteurPartage {
    private const val TAG = "NICO_STT"

    fun creer(context: Context, mode: PartageMicro): SpeechRecognizer =
        if (mode == PartageMicro.INTEGRE && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun brancher(intent: Intent, son: ParcelFileDescriptor): Intent = intent
        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, son)
        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16_000)

    /**
     * Repasse au moteur une phrase déjà enregistrée, micro fermé : s'il en retrouve les mots,
     * c'est qu'il lit bien notre son.
     * @param intent la demande habituelle de l'app
     */
    suspend fun tester(context: Context, audio: ShortArray, attendu: String, intent: () -> Intent): PartageMicro {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return PartageMicro.NON
        val modes = buildList {
            if (SpeechRecognizer.isRecognitionAvailable(context)) add(PartageMicro.MOTEUR)
            if (SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) add(PartageMicro.INTEGRE)
        }
        for (mode in modes) {
            val entendu = withTimeoutOrNull(12_000) { transcrire(context, mode, audio, intent()) }?.firstOrNull().orEmpty()
            val ok = correspond(entendu, attendu)
            Log.i(TAG, "Son partagé, $mode : « $entendu » → ${if (ok) "accepté" else "refusé"}")
            if (ok) return mode
        }
        return PartageMicro.NON
    }

    /**
     * Le moteur n'a rien rendu en direct : on lui repasse la phrase entière, comme pendant le test
     * qu'il a réussi. @return ses hypothèses, vide s'il ne comprend toujours rien
     */
    suspend fun repasser(context: Context, mode: PartageMicro, audio: ShortArray, intent: Intent): List<String> =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) emptyList()
        else withTimeoutOrNull(REPASSER_MS) { transcrire(context, mode, audio, intent, pauseMs = 15) }.orEmpty()

    /** Rend le micro au moteur vocal, comme avant l'apprentissage : Talos ne doit jamais rester sourd. */
    fun couper(prefs: Prefs, souci: String) {
        Log.w(TAG, "Son partagé coupé : $souci")
        prefs.partageMicro = PartageMicro.NON.name
        prefs.echecsPartage = 0
        prefs.souciPartage = souci
    }

    /** À la première utilisation du processus : l'appli est-elle morte pendant une écoute partagée ? */
    fun verifierApresPlantage(prefs: Prefs) {
        if (!prefs.partageEnCours) return
        prefs.partageEnCours = false
        couper(prefs, "l'appli s'est arrêtée pendant l'écoute")
    }

    private const val REPASSER_MS = 6_000L

    /** Au moins la moitié des mots attendus : la reconnaissance n'a pas besoin d'être parfaite. */
    internal fun correspond(entendu: String, attendu: String): Boolean {
        fun mots(t: String) = TextNormalizer.normalize(t).split(' ', '\'').filter { it.length >= 3 }.toSet()
        val voulus = mots(attendu)
        return voulus.isNotEmpty() && mots(entendu).count { it in voulus } * 2 >= voulus.size
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun transcrire(context: Context, mode: PartageMicro, audio: ShortArray, intent: Intent, pauseMs: Long = 40): List<String> =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { suite ->
                val moteur = creer(context, mode)
                val (lecture, ecriture) = ParcelFileDescriptor.createPipe()
                var dernier = emptyList<String>()
                fun finir(textes: List<String>) {
                    if (suite.isActive) suite.resume(textes)
                    runCatching { moteur.destroy() }
                    runCatching { lecture.close() }
                }
                fun textes(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.filter { it.isNotBlank() }.orEmpty()
                moteur.setRecognitionListener(object : RecognitionListener {
                    override fun onResults(results: Bundle?) = finir(textes(results).ifEmpty { dernier })
                    override fun onPartialResults(partialResults: Bundle?) {
                        textes(partialResults).takeIf { it.isNotEmpty() }?.let { dernier = it }
                    }
                    override fun onError(error: Int) = finir(dernier)
                    override fun onReadyForSpeech(params: Bundle?) = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBeginningOfSpeech() = Unit
                    override fun onEndOfSpeech() = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
                suite.invokeOnCancellation {
                    context.mainExecutor.execute { runCatching { moteur.destroy() } }
                    runCatching { lecture.close() }
                }
                moteur.startListening(brancher(intent, lecture))
                thread(name = "talos-test-son") {
                    ParcelFileDescriptor.AutoCloseOutputStream(ecriture).use { sortie ->
                        runCatching {
                            // À peu près au rythme de la voix : certains moteurs n'aiment pas tout d'un coup.
                            for (d in audio.indices step 1600) {
                                sortie.ecrire(audio, d, minOf(1600, audio.size - d))
                                Thread.sleep(pauseMs)
                            }
                            repeat(8) {
                                sortie.ecrire(ShortArray(1600), 0, 1600)
                                Thread.sleep(pauseMs)
                            }
                        }
                    }
                }
            }
        }
}

private fun OutputStream.ecrire(audio: ShortArray, debut: Int, n: Int) {
    val octets = ByteArray(n * 2)
    for (i in 0 until n) {
        val v = audio[debut + i].toInt()
        octets[2 * i] = v.toByte()
        octets[2 * i + 1] = (v shr 8).toByte()
    }
    write(octets)
}

/**
 * Le micro tenu par Talos pendant une phrase : le son part au moteur vocal pour la transcription,
 * et reste en mémoire le temps de savoir qui parle.
 *
 * @param avant son déjà capté (début d'une phrase dite par-dessus Talos), envoyé en premier
 * @param ouvert un micro qui enregistre déjà ; `null` : on l'ouvre
 * @param surBloc reçoit tout le son, [avant] compris, sur le fil du micro
 */
class MicroPartage(
    private val avant: ShortArray = ShortArray(0), private val ouvert: AudioRecord? = null,
    private val surBloc: ((ShortArray) -> Unit)? = null, private val surNiveau: (Float) -> Unit
) {

    private val blocs = ArrayList<ShortArray>()

    @Volatile
    private var actif = true
    private var tuyau: Array<ParcelFileDescriptor>? = null
    private var lu = false

    /** @return le bout à donner au moteur vocal, ou `null` si le micro est pris */
    fun ouvrir(): ParcelFileDescriptor? {
        val micro = prendre() ?: return null
        val (lecture, ecriture) = ParcelFileDescriptor.createPipe().also { tuyau = it }
        lire(micro, ParcelFileDescriptor.AutoCloseOutputStream(ecriture))
        return lecture
    }

    /** Seulement garder le son, sans moteur vocal au bout. @return faux si le micro est pris */
    fun enregistrer(): Boolean {
        lire(prendre() ?: return false, null)
        return true
    }

    @SuppressLint("MissingPermission") // SecurityException : traitée comme un micro indisponible.
    private fun prendre(): AudioRecord? {
        if (ouvert != null) return ouvert
        val min = AudioRecord.getMinBufferSize(16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return null
        val micro = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 32_000))
        } catch (e: SecurityException) {
            return null
        }
        if (micro.state != AudioRecord.STATE_INITIALIZED) {
            micro.release()
            return null
        }
        MicroEcouteurs.entree?.let { micro.preferredDevice = it }
        micro.startRecording()
        if (micro.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            micro.release()
            return null
        }
        return micro
    }

    private fun lire(micro: AudioRecord, vers: OutputStream?) {
        lu = true
        thread(name = "talos-micro") {
            try {
                vers.use { sortie ->
                    if (avant.isNotEmpty()) garder(avant, sortie)
                    while (actif) {
                        val bloc = ShortArray(800)
                        val n = micro.read(bloc, 0, bloc.size)
                        if (n <= 0) break
                        val utile = if (n == bloc.size) bloc else bloc.copyOf(n)
                        surNiveau(niveau(utile))
                        garder(utile, sortie)
                    }
                }
            } catch (e: IOException) {
                // Le moteur a refermé son bout : il a fini d'écouter.
            } finally {
                runCatching { micro.stop() }
                micro.release()
            }
        }
    }

    private fun garder(bloc: ShortArray, sortie: OutputStream?) {
        synchronized(blocs) { blocs += bloc }
        surBloc?.invoke(bloc)
        sortie?.ecrire(bloc, 0, bloc.size)
    }

    /** Tout ce qui a été dit jusqu'ici. */
    fun audio(): ShortArray = synchronized(blocs) {
        val sortie = ShortArray(blocs.sumOf { it.size })
        var i = 0
        blocs.forEach { it.copyInto(sortie, i); i += it.size }
        sortie
    }

    /** Rend le micro ; le moteur vocal voit la fin du son et conclut. */
    fun fermer() {
        actif = false
    }

    fun liberer() {
        fermer()
        // Annulé avant d'avoir servi : personne d'autre ne refermerait ce micro-là.
        if (!lu) ouvert?.let { runCatching { it.stop() }; it.release() }
        tuyau?.firstOrNull()?.let { runCatching { it.close() } }
    }

    companion object {
        /** Volume → même échelle que le moteur d'Android (−2 au calme, 10 fort) : liseré et fin de parole. */
        internal fun niveau(bloc: ShortArray): Float {
            var s = 0.0
            for (x in bloc) s += x * x.toDouble()
            val db = 20 * log10(sqrt(s / bloc.size) / 32768 + 1e-6)
            return ((db + 50) * 0.5 - 2).coerceIn(-2.0, 10.0).toFloat()
        }
    }
}
