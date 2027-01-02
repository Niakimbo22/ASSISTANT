package com.nico.assistant.core.voix

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import com.nico.assistant.core.ecoute.Ecoutes
import com.nico.assistant.core.interruption.DetecteurInterruption
import com.nico.assistant.core.interruption.DetecteurVoix
import com.nico.assistant.core.verrou.Verrou
import com.nico.assistant.prefs.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.sqrt

/** Qui vient de parler, d'après sa phrase. */
enum class Locuteur {
    /** L'utilisateur qui a appris sa voix à Talos. */
    TOI,

    /** Quelqu'un d'autre : réponse normale, sans rien de personnel. */
    AUTRE,

    /** Phrase trop courte ou ressemblance moyenne. */
    INCERTAIN;

    companion object {
        /**
         * Seuils mesurés sur 36 vrais lecteurs français : à 2 s de parole, 0,45 reconnaît la bonne
         * personne 98 % du temps et en accepte une autre 1,5 % du temps ; sous 0,30, c'est
         * quelqu'un d'autre 99 fois sur 100. Avant 1,5 s, on ne conclut jamais « quelqu'un d'autre ».
         *
         * @param strict téléphone verrouillé : il faut une ressemblance plus nette et une vraie phrase
         */
        fun decider(ressemblance: Float, secondes: Float, strict: Boolean = false): Locuteur = when {
            secondes < 0.4f -> INCERTAIN
            // Verrouillé, une erreur ouvrirait le téléphone à un autre : mieux vaut redemander.
            strict && (secondes < 0.8f || ressemblance < 0.50f) && ressemblance >= 0.30f -> INCERTAIN
            ressemblance >= (if (secondes < 1.5f) 0.40f else 0.45f) -> TOI
            secondes >= 1.5f && ressemblance < 0.30f -> AUTRE
            else -> INCERTAIN
        }
    }
}

/**
 * Reconnaît l'utilisateur à sa voix, sur la phrase entière. Modèle CAM++ (3D-Speaker, licence
 * Apache 2.0) exécuté sur le téléphone. On ne garde qu'une empreinte de 512 nombres, dans un
 * fichier exclu des sauvegardes ; aucun son. Ça personnalise, ça ne protège pas : un
 * enregistrement ou une voix proche peut tromper le modèle.
 */
object QuiParle {
    private const val TAG = "NICO_VOIX"
    private const val VERSION = 1

    private var session: OrtSession? = null

    private fun fichier(context: Context) = File(context.noBackupFilesDir, "voix/moi.bin")

    fun existe(context: Context): Boolean = fichier(context).exists()

    /** Voix apprise, et il veut que Talos s'en serve. */
    fun voulu(context: Context): Boolean = existe(context) && Prefs(context).knowMe

    /** La reconnaissance peut servir : le son de la phrase passe aussi par Talos. */
    fun estActif(context: Context): Boolean =
        voulu(context) && (PartageMicro.de(Prefs(context).partageMicro).possible || Ecoutes.aLesSiennes(context))

    /** Durée de vraie parole dans [audio] : un bruit ou une musique n'en sont pas. */
    suspend fun secondesDeVoix(context: Context, audio: ShortArray): Float = withContext(Dispatchers.Default) {
        runCatching { garderVoix(context, audio).second }.getOrDefault(0f)
    }

    /** Charge le modèle pendant que l'utilisateur parle. */
    suspend fun prechauffer(context: Context) = withContext(Dispatchers.Default) {
        runCatching { modele(context) }
        Unit
    }

    /** À quel point [audio] (déjà réduit à la parole) ressemble à la voix apprise, ou `null` si on ne peut pas le dire. */
    suspend fun ressemblance(context: Context, audio: ShortArray): Float? = withContext(Dispatchers.Default) {
        runCatching {
            val moi = lire(context) ?: return@runCatching null
            empreinte(context, audio)?.let { ressemblance(it, moi) }
        }.onFailure { Log.w(TAG, "Comparaison impossible", it) }.getOrNull()
    }

    /** @return `null` si la reconnaissance est coupée ou en panne : Talos fait alors comme avant */
    suspend fun identifier(context: Context, audio: ShortArray): Locuteur? = withContext(Dispatchers.Default) {
        if (!voulu(context)) return@withContext null
        runCatching {
            val moi = lire(context) ?: return@runCatching null
            val (utile, secondes) = garderVoix(context, audio)
            val e = empreinte(context, utile) ?: return@runCatching Locuteur.INCERTAIN
            val r = ressemblance(e, moi)
            Locuteur.decider(r, secondes, strict = Verrou.estFerme(context)).also { Log.i(TAG, "Voix : $it (ressemblance ${"%.2f".format(r)}, ${"%.1f".format(secondes)} s)") }
        }.onFailure { Log.w(TAG, "Reconnaissance de la personne impossible", it) }.getOrNull()
    }

    /**
     * Apprend la voix de l'utilisateur à partir de ses phrases longues.
     * @return faux s'il n'y a pas assez de parole, ou si les phrases ne se ressemblent pas
     */
    suspend fun apprendre(context: Context, phrases: List<ShortArray>): Boolean = withContext(Dispatchers.Default) {
        val empreintes = phrases.mapNotNull { audio ->
            val (utile, secondes) = garderVoix(context, audio)
            if (secondes < 1.2f) null else empreinte(context, utile)
        }
        val moi = resumer(empreintes) ?: return@withContext false
        val f = fichier(context)
        f.parentFile?.mkdirs()
        DataOutputStream(f.outputStream().buffered()).use { s ->
            s.writeInt(VERSION)
            s.writeInt(moi.size)
            moi.forEach(s::writeFloat)
        }
        true
    }

    fun oublier(context: Context) {
        fichier(context).delete()
    }

    /** L'empreinte moyenne, sans les phrases ratées (bruit, quelqu'un d'autre qui parle). */
    internal fun resumer(empreintes: List<FloatArray>): FloatArray? {
        if (empreintes.size < 3) return null
        val moyenne = normer(somme(empreintes))
        val bonnes = empreintes.filter { ressemblance(it, moyenne) >= 0.5f }
        return if (bonnes.size < 3) null else normer(somme(bonnes))
    }

    internal fun ressemblance(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in a.indices) s += a[i] * b[i]
        return s
    }

    private fun somme(liste: List<FloatArray>) = FloatArray(liste.first().size) { i -> liste.fold(0f) { s, e -> s + e[i] } }

    internal fun normer(v: FloatArray): FloatArray {
        val n = sqrt(ressemblance(v, v)).coerceAtLeast(1e-9f)
        return FloatArray(v.size) { v[it] / n }
    }

    private fun lire(context: Context): FloatArray? = runCatching {
        DataInputStream(fichier(context).inputStream().buffered()).use { s ->
            if (s.readInt() != VERSION) null else FloatArray(s.readInt()) { s.readFloat() }
        }
    }.getOrNull()

    /** Retire les silences de bord ; rend aussi la durée de vraie parole, en secondes. */
    private fun garderVoix(context: Context, audio: ShortArray): Pair<ShortArray, Float> = DetecteurVoix(context).use { vad ->
        val n = DetecteurInterruption.TRAME
        val voix = (0 until audio.size / n).filter { t -> vad.probabilite(FloatArray(n) { audio[t * n + it] / 32768f }) > 0.5f }
        if (voix.isEmpty()) return ShortArray(0) to 0f
        audio.copyOfRange((voix.first() - 1).coerceAtLeast(0) * n, ((voix.last() + 2) * n).coerceAtMost(audio.size)) to voix.size * n / 16_000f
    }

    @Synchronized
    private fun modele(context: Context): OrtSession = session ?: OrtEnvironment.getEnvironment().createSession(
        context.assets.open("voix/qui_parle.onnx").use { it.readBytes() },
        OrtSession.SessionOptions().apply { setIntraOpNumThreads(2) }
    ).also { session = it }

    private fun empreinte(context: Context, audio: ShortArray): FloatArray? {
        val trames = Fbank.calculer(audio)
        if (trames.size < 30 * Fbank.BANDES) return null
        val s = modele(context)
        val forme = longArrayOf(1, (trames.size / Fbank.BANDES).toLong(), Fbank.BANDES.toLong())
        return OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), FloatBuffer.wrap(trames), forme).use { x ->
            s.run(mapOf(s.inputNames.first() to x)).use { r ->
                (r[0] as OnnxTensor).floatBuffer.let { b -> normer(FloatArray(b.remaining()).also { b.get(it) }) }
            }
        }
    }
}
