package com.nico.assistant.tts.naturelle

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * La voix naturelle de Talos. Le texte est découpé en phrases : la première se joue pendant
 * que les suivantes se calculent, pour répondre vite. Une nouvelle phrase coupe la précédente,
 * comme `QUEUE_FLUSH` de la synthèse Android.
 */
object VoixNaturelle {

    private const val TAG = "NICO_VOIX"
    private const val GARDE_MS = 10 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val verrou = Mutex()
    private var moteur: MoteurSupertonic? = null
    private var style: Pair<VoixSupertonic, StyleVoix>? = null
    private var lecture: Job? = null
    private var liberation: Job? = null

    /** Numéro de la phrase en cours : une lecture coupée ne doit pas annoncer la fin de la suivante. */
    @Volatile
    private var generation = 0

    private val _erreur = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** Dernière raison d'un repli sur la voix d'Android, affichée dans les réglages ; `null` si tout va bien. */
    val erreur: kotlinx.coroutines.flow.StateFlow<String?> = _erreur

    /** Vrai du début du calcul à la dernière milliseconde jouée. */
    @Volatile
    var parle: Boolean = false
        private set

    fun estDisponible(context: Context): Boolean = ModeleVoix.estPret(context)

    /**
     * @param surEchec appelé si la voix naturelle n'a pas pu parler (modèle abîmé, mémoire) :
     * l'appelant se rabat alors sur la synthèse Android.
     */
    fun dire(context: Context, texte: String, voix: VoixSupertonic, vitesse: Float, surEchec: () -> Unit) {
        val app = context.applicationContext
        arreter()
        if (texte.isBlank()) return
        val numero = ++generation
        parle = true
        lecture = scope.launch {
            var piste: AudioTrack? = null
            try {
                val (m, s) = preparer(app, voix)
                val morceaux = TexteSupertonic.morceaux(texte)
                val file = Channel<FloatArray>(capacity = 2)
                // Le calcul avance pendant que la lecture joue le morceau précédent.
                launch(Dispatchers.Default) {
                    try {
                        morceaux.forEach { file.send(m.synthetiser(it, s, vitesse = 1.05f * vitesse)) }
                    } finally {
                        file.close()
                    }
                }
                val p = piste(m.frequence).also { piste = it }
                p.play()
                var ecrits = 0L
                val pause = FloatArray(m.frequence * 15 / 100)
                var premier = true
                for (onde in file) {
                    if (!premier) {
                        p.write(pause, 0, pause.size, AudioTrack.WRITE_BLOCKING)
                        ecrits += pause.size
                    }
                    premier = false
                    p.write(onde, 0, onde.size, AudioTrack.WRITE_BLOCKING)
                    ecrits += onde.size
                }
                // Laisser la fin se jouer avant d'annoncer le silence.
                while (isActive && p.playbackHeadPosition < ecrits) delay(40)
                _erreur.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "Voix naturelle indisponible", e)
                _erreur.value = "${e::class.simpleName} : ${e.message.orEmpty().take(160)}"
                surEchec()
            } finally {
                piste?.let { runCatching { it.pause(); it.flush(); it.release() } }
                if (generation == numero) parle = false
                garder()
            }
        }
    }

    fun arreter() {
        lecture?.cancel()
        lecture = null
        generation++
        parle = false
    }

    /** Charge le modèle à l'avance (ouverture de la carte d'écoute) : la réponse part plus vite. */
    fun prechauffer(context: Context, voix: VoixSupertonic) {
        val app = context.applicationContext
        if (!estDisponible(app) || (moteur != null && style?.first == voix)) return
        scope.launch { runCatching { preparer(app, voix) } }
    }

    private suspend fun preparer(app: Context, voix: VoixSupertonic): Pair<MoteurSupertonic, StyleVoix> = verrou.withLock {
        liberation?.cancel()
        // Les modèles sont dans le sous-dossier onnx/ : c'était la cause de la voix robotique
        // du build 39 (fichiers introuvables → repli silencieux sur la voix d'Android).
        val m = moteur ?: MoteurSupertonic(ModeleVoix.dossierModele(app)).also {
            moteur = it
            Log.i(TAG, "Voix naturelle chargée")
        }
        val s = style?.takeIf { it.first == voix }?.second
            ?: MoteurSupertonic.lireStyle(ModeleVoix.fichierStyle(app, voix)).also { style = voix to it }
        m to s
    }

    private fun piste(frequence: Int): AudioTrack {
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setSampleRate(frequence)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val minimum = AudioTrack.getMinBufferSize(frequence, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(format)
            .setBufferSizeInBytes(minimum * 4)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    /** Le modèle occupe ~400 Mo : libéré après quelques minutes sans parler. */
    private fun garder() {
        liberation?.cancel()
        liberation = scope.launch {
            delay(GARDE_MS)
            liberer()
        }
    }

    fun liberer() {
        scope.launch {
            verrou.withLock {
                moteur?.close()
                moteur = null
                style = null
            }
        }
    }
}
