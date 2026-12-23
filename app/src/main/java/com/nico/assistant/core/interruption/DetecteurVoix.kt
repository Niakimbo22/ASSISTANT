package com.nico.assistant.core.interruption

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * Silero VAD (licence MIT) : la probabilité qu'une trame de 32 ms contienne une voix humaine.
 * Moins d'un milliseconde de calcul par trame, tout sur le téléphone.
 */
class DetecteurVoix(context: Context) : AutoCloseable {

    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = modele(context, env)
    private var etat = FloatArray(2 * 128)

    /** Fin de la trame précédente, que le modèle attend en tête de la suivante. */
    private val contexte = FloatArray(CONTEXTE)

    /** @param trame [DetecteurInterruption.TRAME] échantillons à 16 kHz, entre -1 et 1 */
    fun probabilite(trame: FloatArray): Float {
        val entree = contexte + trame
        System.arraycopy(trame, trame.size - CONTEXTE, contexte, 0, CONTEXTE)
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(entree), longArrayOf(1, entree.size.toLong())).use { x ->
            OnnxTensor.createTensor(env, FloatBuffer.wrap(etat), longArrayOf(2, 1, 128)).use { h ->
                OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(16_000)), longArrayOf()).use { sr ->
                    session.run(mapOf("input" to x, "state" to h, "sr" to sr)).use { r ->
                        (r[1] as OnnxTensor).floatBuffer.get(etat)
                        (r[0] as OnnxTensor).floatBuffer.get()
                    }
                }
            }
        }
    }

    /** Le modèle (2 Mo) reste chargé : il sert à chaque phrase. */
    override fun close() = Unit

    private companion object {
        private var charge: OrtSession? = null

        @Synchronized
        fun modele(context: Context, env: OrtEnvironment): OrtSession = charge ?: env.createSession(
            context.assets.open("vad/silero_vad.onnx").use { it.readBytes() },
            OrtSession.SessionOptions().apply { setIntraOpNumThreads(1) }
        ).also { charge = it }

        const val CONTEXTE = 64
    }
}
