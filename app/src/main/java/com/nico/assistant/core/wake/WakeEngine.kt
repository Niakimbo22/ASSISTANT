package com.nico.assistant.core.wake

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import android.util.Log
import com.nico.assistant.core.voix.RelaisMicro
import com.nico.assistant.prefs.Prefs
import java.nio.FloatBuffer
import kotlin.math.exp
import kotlin.math.ln

/** Ce qui empêche la détection de tourner, dit simplement. */
sealed interface WakeProblem {
    val message: String

    data object MicUnavailable : WakeProblem {
        override val message = "Le micro est indisponible (autorisation refusée, ou une autre appli l'utilise)."
    }

    /** Micro ouvert, mais Android n'y met que du silence : seul un geste dans l'appli le débloque. */
    data object MicMuet : WakeProblem {
        override val message = "Android a coupé mon micro. Touche pour que je t'entende de nouveau."
    }

    data class Other(override val message: String) : WakeProblem
}

/** Les mots d'activation livrés avec l'app (modèles openWakeWord dans les assets). */
enum class WakeWord(
    val label: String, val asset: String, val hint: String,
    /** Un second modèle du même mot, entraîné à part. Il faut que les deux soient d'accord. */
    val second: String? = null
) {
    /** Modèle maison, entraîné par les scripts de `outils/talos`. */
    TALOS("Talos", "talos.onnx", "Prononcé « Talosse ». Entraîné dans le bruit, la musique et les conversations", second = "talos_second.onnx"),
    HEY_JARVIS("Hey Jarvis", "hey_jarvis.onnx", "Prononcé à l'anglaise");

    companion object {
        fun from(name: String?): WakeWord = entries.firstOrNull { it.name == name } ?: TALOS
    }
}

/**
 * Détection du mot d'activation avec openWakeWord, 100 % sur le téléphone, sans compte ni
 * clé : l'audio ne quitte jamais l'appareil.
 *
 * Toutes les 80 ms (1 280 échantillons à 16 kHz), trois petits modèles ONNX s'enchaînent
 * ([WakePipeline]). Coût : quelques millisecondes de calcul par bloc, sur un seul cœur.
 */
class WakeEngine(private val context: Context) {

    /** Une écoute en cours. Chacune a son propre drapeau : relancer n'en réveille pas une ancienne, lente à s'arrêter. */
    private class Boucle {
        @Volatile
        var active = true

        /** Arrêtée pour écouter la suite : le micro reste ouvert et change de mains. */
        @Volatile
        var relais = false
        var fil: Thread? = null
    }

    private val verrou = Any()

    @Volatile
    private var boucle: Boucle? = null

    /** Change à chaque arrêt : un démarrage en cours voit qu'on n'en veut plus. */
    private var arrets = 0

    val isRunning: Boolean get() = boucle?.active == true

    /** Session audio du micro de l'écoute, -1 quand elle est arrêtée. */
    @Volatile
    var session: Int = -1
        private set

    /**
     * Démarre la détection (appel bloquant le temps de charger les modèles : à faire hors du
     * fil principal). [onWake] est appelé sur le fil audio : à rebasculer soi-même.
     * Renvoie le problème rencontré, ou `null` si tout tourne.
     */
    fun start(onWake: (Float) -> Unit, onRefus: (Float) -> Unit = {}, ecouteurs: Boolean = false, onMuet: () -> Unit = {}, onSon: () -> Unit = {}, onError: (WakeProblem) -> Unit): WakeProblem? {
        stop()
        val depart = synchronized(verrou) { arrets }
        val prefs = Prefs(context)
        val word = WakeWord.from(prefs.wakeWord)
        val pipeline = try {
            WakePipeline.load(context, word)
        } catch (error: Exception) {
            Log.w(TAG, "Chargement des modèles impossible", error)
            return WakeProblem.Other("Le modèle du mot d'activation est illisible.")
        }

        val record = try {
            openMic(ecouteurs)
        } catch (error: SecurityException) {
            null
        }
        if (record == null) {
            pipeline.close()
            return WakeProblem.MicUnavailable
        }

        val b = Boucle()
        val worker = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val chunk = ShortArray(WakePipeline.CHUNK)
            val decision = decision(context, word, prefs, avecVoix = !ecouteurs, repetition = word == WakeWord.TALOS)
            val echo = AntiEcho(context, record.audioSessionId, permis = prefs.wakeSansEcho && !ecouteurs)
            var tours = 0
            var muets = 0
            var entendu = false
            /** Le son depuis un peu avant « Talos » : de quoi transcrire la phrase dite d'une traite. */
            val derniers = ArrayDeque<ShortArray>()
            var reveil = false
            try {
                record.startRecording()
                if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    onError(WakeProblem.MicUnavailable)
                    return@Thread
                }
                while (b.active) {
                    var filled = 0
                    while (filled < chunk.size && b.active) {
                        val n = record.read(chunk, filled, chunk.size - filled)
                        if (n < 0) {
                            if (b.active) onError(WakeProblem.MicUnavailable)
                            return@Thread
                        }
                        filled += n
                    }
                    derniers.addLast(chunk.copyOf(filled))
                    if (derniers.size > if (reveil) APRES_REVEIL else AVANT_REVEIL) derniers.removeFirst()
                    if (!b.active) break
                    if (tours++ % UNE_SECONDE == 0) decision.musique = echo.suivre()
                    // Que des zéros : le micro est ouvert mais Android ne nous donne plus rien.
                    if (chunk.all { it.toInt() == 0 }) muets++ else {
                        if (!entendu) onSon()
                        entendu = true
                        muets = 0
                    }
                    if (muets == MUET && echo.renoncer()) muets = 0
                    if (muets == MUET) {
                        Log.w(TAG, "Le micro ne donne plus aucun son")
                        onMuet()
                    }
                    val score = pipeline.push(chunk)
                    if (decision.trame(score, pipeline::fenetre)) {
                        val c = affichee(decision.confiance, word)
                        Log.i(TAG, "Mot détecté (confiance ${"%.2f".format(c)})")
                        reveil = true
                        onWake(c)
                    } else if (decision.refuse) {
                        val c = affichee(decision.confiance, word)
                        Log.i(TAG, "Mot entendu, pas assez sûr (confiance ${"%.2f".format(c)})")
                        onRefus(c)
                    }
                }
            } catch (error: Exception) {
                Log.w(TAG, "Erreur pendant la détection", error)
                if (b.active) onError(WakeProblem.Other("La détection s'est arrêtée."))
            } finally {
                echo.close()
                if (b.relais && reveil) {
                    RelaisMicro.donner(RelaisMicro.Relais(record, coller(derniers)))
                } else {
                    runCatching { record.stop() }
                    record.release()
                }
                b.active = false
                if (boucle === b) session = -1
                pipeline.close()
            }
        }, "talos-ecoute")
        b.fil = worker
        val voulue = synchronized(verrou) {
            (arrets == depart).also {
                if (it) {
                    boucle = b
                    session = record.audioSessionId
                }
            }
        }
        if (!voulue) {
            // Arrêtée pendant le chargement des modèles.
            record.release()
            pipeline.close()
            return null
        }
        worker.start()
        Log.i(TAG, "Détection active (${word.label}, confiance demandée ${prefs.wakeConfiance})")
        return null
    }

    /**
     * N'attend jamais un démarrage en cours : appelé depuis le fil de l'interface.
     * @param relais Talos vient d'entendre son nom : le micro passe à l'écoute sans se refermer ([RelaisMicro])
     */
    fun stop(relais: Boolean = false) {
        val b = synchronized(verrou) {
            arrets++
            boucle.also { boucle = null; session = -1 }
        } ?: return
        b.relais = relais
        b.active = false
        // Le fil sort de sa boucle au bloc suivant (80 ms au plus) et libère le micro.
        if (b.fil !== Thread.currentThread()) runCatching { b.fil?.join(500) }
    }

    private fun coller(blocs: Collection<ShortArray>): ShortArray {
        val sortie = ShortArray(blocs.sumOf { it.size })
        var i = 0
        blocs.forEach { it.copyInto(sortie, i); i += it.size }
        return sortie
    }

    @SuppressLint("MissingPermission") // Vérifiée par l'appelant ; une SecurityException est gérée.
    private fun openMic(ecouteurs: Boolean): AudioRecord? {
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return null
        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(min, TAMPON)
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return null
        }
        if (ecouteurs) context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_INPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
            ?.let { record.preferredDevice = it }
        return record
    }

    companion object {
        private const val TAG = "NICO_WAKE"
        const val SAMPLE_RATE = 16_000

        /**
         * Deux secondes d'avance, en octets. Un téléphone occupé (jeu, économie d'énergie) prend parfois du
         * retard : avec 0,3 s, des bouts de son se perdaient, et le mot avec.
         */
        private const val TAMPON = 2 * SAMPLE_RATE * 2

        private const val UNE_SECONDE = SAMPLE_RATE / WakePipeline.CHUNK

        /** « Talos » dure six dixièmes de seconde, et il est reconnu un instant après. */
        private const val AVANT_REVEIL = 13

        /** L'écoute prend la suite en une fraction de seconde ; au-delà, elle ne viendra plus. */
        private const val APRES_REVEIL = 50

        /** Cinq secondes sans le moindre souffle : même une pièce vide en a un. */
        private const val MUET = 5 * SAMPLE_RATE / WakePipeline.CHUNK

        /** La règle de réveil avec les réglages du moment : mot, confiance, voix apprise. */
        fun decision(context: Context, word: WakeWord, prefs: Prefs, avecVoix: Boolean = true, repetition: Boolean = false): DecisionReveil {
            // La voix a été apprise avec le micro du téléphone : aux écouteurs, elle sonne autrement.
            val signature = if (prefs.wakeMyVoice && avecVoix) VoixApprise.charger(context, word) else null
            return DecisionReveil(seuil(prefs.wakeConfiance, word), signature, repetition)
        }

        /**
         * La confiance demandée, telle qu'elle s'affiche → score du modèle. « Talos » est très
         * sûr de lui quand il a raison ; « Hey Jarvis » donne des scores plus bas pour la même
         * certitude.
         */
        fun seuil(confiance: Float, word: WakeWord): Float =
            (confiance.coerceIn(CONFIANCE_MIN, CONFIANCE_MAX) - decalage(word)).coerceAtLeast(0.15f)

        /** Le chemin inverse, pour montrer un score sur la même échelle que le réglage. */
        fun affichee(score: Float, word: WakeWord): Float = (score + decalage(word)).coerceIn(0f, 0.99f)

        private fun decalage(word: WakeWord) = if (word == WakeWord.HEY_JARVIS) 0.35f else 0f

        const val CONFIANCE_MIN = 0.5f
        const val CONFIANCE_MAX = 0.97f
    }
}

/**
 * Les trois modèles openWakeWord et leurs tampons, à l'identique de la version Python de
 * référence. Séparé du micro pour être testable : on lui donne des blocs de 1 280
 * échantillons, il rend un score entre 0 et 1.
 *
 * 1. Spectrogramme mel du bloc (+ 480 échantillons de recouvrement), transformé par
 *    `x / 10 + 2`.
 * 2. Embedding (96 valeurs) des 76 dernières trames mel.
 * 3. Score du mot sur les 16 derniers embeddings (≈ 1,3 s de son).
 */
class WakePipeline private constructor(
    private val env: OrtEnvironment,
    private val mel: OrtSession,
    private val embedding: OrtSession,
    private val classifier: OrtSession,
    private val second: OrtSession?
) : AutoCloseable {

    /** Derniers échantillons bruts : le bloc courant et son recouvrement. */
    private val raw = ShortArray(CHUNK + OVERLAP)

    /** Trames mel (32 valeurs), les plus récentes en fin. */
    private val melFrames = ArrayDeque<FloatArray>()

    /** Embeddings (96 valeurs), les plus récents en fin. */
    private val features = ArrayDeque<FloatArray>()

    init {
        repeat(MEL_WINDOW) { melFrames.addLast(FloatArray(MEL_BINS) { 1f }) }
        repeat(FEATURE_WINDOW) { features.addLast(FloatArray(EMBEDDING_SIZE)) }
    }

    /** Ajoute 1 280 échantillons et renvoie le score du mot d'activation. */
    fun push(chunk: ShortArray): Float {
        require(chunk.size == CHUNK)
        System.arraycopy(raw, CHUNK, raw, 0, OVERLAP)
        System.arraycopy(chunk, 0, raw, OVERLAP, CHUNK)

        // 1. Spectrogramme mel.
        val audio = FloatArray(raw.size) { raw[it].toFloat() }
        OnnxTensor.createTensor(env, FloatBuffer.wrap(audio), longArrayOf(1, raw.size.toLong())).use { input ->
            mel.run(mapOf(mel.inputNames.first() to input)).use { out ->
                val values = (out[0] as OnnxTensor).floatBuffer
                val frames = values.remaining() / MEL_BINS
                repeat(frames) {
                    melFrames.addLast(FloatArray(MEL_BINS) { values.get() / 10f + 2f })
                }
            }
        }
        while (melFrames.size > MEL_WINDOW) melFrames.removeFirst()

        // 2. Embedding des 76 dernières trames.
        val window = FloatArray(MEL_WINDOW * MEL_BINS)
        melFrames.forEachIndexed { i, frame -> System.arraycopy(frame, 0, window, i * MEL_BINS, MEL_BINS) }
        OnnxTensor.createTensor(
            env, FloatBuffer.wrap(window), longArrayOf(1, MEL_WINDOW.toLong(), MEL_BINS.toLong(), 1)
        ).use { input ->
            embedding.run(mapOf(embedding.inputNames.first() to input)).use { out ->
                val values = (out[0] as OnnxTensor).floatBuffer
                features.addLast(FloatArray(EMBEDDING_SIZE) { values.get() })
            }
        }
        while (features.size > FEATURE_WINDOW) features.removeFirst()

        // 3. Score sur les 16 derniers embeddings.
        val stacked = fenetre()
        val score = noter(classifier, stacked)
        return if (second == null) score else accord(score, noter(second, stacked))
    }

    private fun noter(modele: OrtSession, fenetre: FloatArray): Float = OnnxTensor.createTensor(
        env, FloatBuffer.wrap(fenetre), longArrayOf(1, FEATURE_WINDOW.toLong(), EMBEDDING_SIZE.toLong())
    ).use { input ->
        modele.run(mapOf(modele.inputNames.first() to input)).use { out -> (out[0] as OnnxTensor).floatBuffer.get() }
    }

    /** Les 16 derniers embeddings à la suite, tels que les voit le modèle du mot. */
    fun fenetre(): FloatArray = FloatArray(FEATURE_WINDOW * EMBEDDING_SIZE).also { stacked ->
        features.forEachIndexed { i, f -> System.arraycopy(f, 0, stacked, i * EMBEDDING_SIZE, EMBEDDING_SIZE) }
    }

    /** Les modèles restent chargés (quelques Mo) : l'écoute reprend plus vite après chaque échange. */
    override fun close() = Unit

    companion object {
        /** 80 ms à 16 kHz. */
        const val CHUNK = 1280

        /** Recouvrement de 3 trames (3 × 160 échantillons), comme la référence Python. */
        private const val OVERLAP = 480
        private const val MEL_BINS = 32
        private const val MEL_WINDOW = 76
        private const val EMBEDDING_SIZE = 96
        private const val FEATURE_WINDOW = 16

        private val MODELES = java.util.concurrent.ConcurrentHashMap<String, OrtSession>()

        /**
         * L'avis commun des deux modèles : la moyenne, en logit. Chacun se trompe sur des sons différents ;
         * l'un des deux qui doute suffit donc à écarter presque tous les réveils pour rien.
         */
        internal fun accord(a: Float, b: Float): Float {
            fun logit(x: Float) = x.coerceIn(1e-6f, 1 - 1e-6f).let { ln(it / (1 - it)) }
            return 1f / (1f + exp(-(logit(a) + logit(b)) / 2))
        }

        fun load(context: Context, word: WakeWord): WakePipeline {
            val env = OrtEnvironment.getEnvironment()
            fun session(asset: String): OrtSession = MODELES.getOrPut(asset) {
                val bytes = context.assets.open("wake/$asset").use { it.readBytes() }
                val options = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(1)
                    setInterOpNumThreads(1)
                }
                env.createSession(bytes, options)
            }
            return WakePipeline(env, session("melspectrogram.onnx"), session("embedding_model.onnx"), session(word.asset), word.second?.let(::session))
        }
    }
}
