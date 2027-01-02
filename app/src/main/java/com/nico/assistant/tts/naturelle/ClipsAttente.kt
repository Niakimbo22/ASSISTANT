package com.nico.assistant.tts.naturelle

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.VolumeShaper
import android.util.Log
import com.nico.assistant.tts.FocusVoix
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Ce que Talos fait entendre quand une réponse tarde : deux notes douces, ou une courte phrase calculée
 * d'avance. Avant, elle se calculait sur le moment, et la réponse la coupait en plein mot : une
 * demi-seconde d'une voix grave et hachée, qui faisait peur (retour de Nico, 02/01/2027). Un clip se
 * joue en entier, et la réponse attend qu'il finisse.
 */
object ClipsAttente {

    private const val TAG = "NICO_VOIX"
    private const val FREQUENCE_NOTES = 24_000
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var piste: AudioTrack? = null

    @Volatile
    private var finNs = 0L

    val enCours: Boolean get() = System.nanoTime() < finNs

    /** À appeler avant de parler : rien ne se superpose à un clip. */
    suspend fun attendreLaFin() {
        while (enCours) delay(10)
    }

    /** @return faux si la phrase n'est pas encore prête : mieux vaut alors les notes qu'une phrase calculée en retard */
    fun phrase(context: Context, texte: String, voix: VoixSupertonic, vitesse: Float): Boolean {
        val (frequence, onde) = lire(fichier(context, texte, voix, vitesse)) ?: return false
        jouer(context, onde, frequence)
        return true
    }

    fun notes(context: Context) = jouer(context, notes(FREQUENCE_NOTES), FREQUENCE_NOTES)

    @Synchronized
    private fun jouer(context: Context, onde: FloatArray, frequence: Int) {
        if (enCours || onde.isEmpty()) return
        try {
            val p = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(frequence).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(onde.size * 4)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            FocusVoix.prendre(context, this)
            p.write(onde, 0, onde.size, AudioTrack.WRITE_BLOCKING)
            p.play()
            piste = p
            finNs = System.nanoTime() + onde.size * 1_000_000_000L / frequence
            scope.launch {
                attendreLaFin()
                // Le son sort du haut-parleur un peu après qu'Android l'a joué.
                delay(SORTIE_MS)
                ranger(p)
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "Son d'attente impossible", e)
            FocusVoix.rendre(this)
        }
    }

    @Synchronized
    private fun ranger(p: AudioTrack) {
        runCatching { p.release() }
        if (piste !== p) return
        piste = null
        FocusVoix.rendre(this)
    }

    /** L'utilisateur a tout arrêté : il s'éteint en douceur. */
    @Synchronized
    fun couper() {
        piste?.fondre()
        finNs = 0L
    }

    /** Les phrases pas encore prêtes avec cette voix. Celles d'une autre voix s'effacent. */
    internal fun manquantes(context: Context, voix: VoixSupertonic, vitesse: Float): List<String> {
        val prefixe = prefixe(voix, vitesse)
        dossier(context).listFiles().orEmpty().filterNot { it.name.startsWith(prefixe) }.forEach { it.delete() }
        return Patience.TOUTES.filterNot { fichier(context, it, voix, vitesse).exists() }
    }

    internal fun preparer(context: Context, texte: String, moteur: MoteurSupertonic, style: StyleVoix, voix: VoixSupertonic, vitesse: Float) {
        val onde = Rythme.rogner(moteur.synthetiser(texte, style, vitesse = 1.05f * vitesse, etapes = 8), moteur.frequence)
        ecrire(fichier(context, texte, voix, vitesse), moteur.frequence, onde)
    }

    private fun dossier(context: Context) = File(context.cacheDir, "attente")
    private fun prefixe(voix: VoixSupertonic, vitesse: Float) = "${voix.name}-${(vitesse * 100).toInt()}-"
    private fun fichier(context: Context, texte: String, voix: VoixSupertonic, vitesse: Float) = File(dossier(context), prefixe(voix, vitesse) + texte.hashCode().toUInt().toString(16) + ".son")

    /** La fréquence, puis le son en 16 bits. */
    internal fun ecrire(f: File, frequence: Int, onde: FloatArray) {
        f.parentFile?.mkdirs()
        val b = ByteBuffer.allocate(4 + onde.size * 2).order(ByteOrder.LITTLE_ENDIAN).putInt(frequence)
        onde.forEach { b.putShort((it.coerceIn(-1f, 1f) * 32767).toInt().toShort()) }
        // D'un coup : à moitié écrit, il se jouerait à moitié.
        val provisoire = File(f.parentFile, f.name + ".tmp")
        provisoire.writeBytes(b.array())
        provisoire.renameTo(f)
    }

    internal fun lire(f: File): Pair<Int, FloatArray>? = runCatching {
        if (!f.exists()) return null
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        b.getInt() to FloatArray(b.remaining() / 2) { b.getShort() / 32767f }
    }.getOrNull()?.takeIf { it.first in 8_000..48_000 && it.second.isNotEmpty() }

    /** Deux notes qui montent doucement et s'éteignent : « je suis toujours là ». */
    internal fun notes(frequence: Int): FloatArray = FloatArray(frequence * 62 / 100) { i ->
        val t = i.toFloat() / frequence
        note(t, 523.25f) + 0.85f * note(t - 0.14f, 783.99f)
    }

    private fun note(t: Float, hauteur: Float): Float {
        if (t < 0f) return 0f
        val enveloppe = (1f - exp(-t / 0.012f)) * exp(-t / 0.11f)
        val phase = 2f * PI.toFloat() * hauteur * t
        return 0.13f * enveloppe * (sin(phase) + 0.12f * sin(2f * phase))
    }

    private const val SORTIE_MS = 250L
}

/** Coupé net au milieu d'un mot, un son claque : il s'éteint en un clin d'œil. */
internal fun AudioTrack.fondre(ms: Long = FONDU_MS) {
    runCatching {
        createVolumeShaper(
            VolumeShaper.Configuration.Builder().setDuration(ms).setCurve(floatArrayOf(0f, 1f), floatArrayOf(1f, 0f))
                .setInterpolatorType(VolumeShaper.Configuration.INTERPOLATOR_TYPE_LINEAR).build()
        ).apply(VolumeShaper.Operation.PLAY)
    }.onFailure { runCatching { setVolume(0f) } }
}

internal const val FONDU_MS = 90L
