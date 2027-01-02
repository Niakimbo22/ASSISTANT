package com.nico.assistant.core.ecoute

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OnnxTensorLike
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.LongBuffer

/**
 * Parakeet TDT 0.6B v3 (NVIDIA, licence CC BY 4.0), exécuté par ONNX Runtime, déjà dans l'appli.
 * Le son devient des « instants » de 80 ms, puis [Faisceau] écrit la phrase. Une phrase de quatre
 * secondes prend environ un quart de seconde sur deux cœurs d'ordinateur.
 */
class Parakeet(dossier: File, coeurs: Int = COEURS) : AutoCloseable {

    private val env = OrtEnvironment.getEnvironment()
    val morceaux = Morceaux(File(dossier, VOCABULAIRE).readLines())
    private val spectre = session(File(dossier, SPECTRE), 1)
    private val encodeur = session(File(dossier, ENCODEUR), coeurs)
    private val plume = session(File(dossier, PLUME), 1)

    private fun session(fichier: File, coeurs: Int): OrtSession = OrtSession.SessionOptions().use { o ->
        o.setIntraOpNumThreads(coeurs)
        o.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        env.createSession(fichier.absolutePath, o)
    }

    /**
     * @param son la phrase, en 16 kHz
     * @return ce qui a été dit, puis les autres lectures possibles ; vide si personne n'a parlé
     */
    fun ecrire(son: ShortArray, noms: NomsAttendus? = null): List<String> {
        if (son.size < MINIMUM) return emptyList()
        val onde = FloatArray(son.size) { son[it] / 32768f }
        val lus = OnnxTensor.createTensor(env, FloatBuffer.wrap(onde), longArrayOf(1, onde.size.toLong())).use { x ->
            OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(onde.size.toLong())), longArrayOf(1)).use { n ->
                spectre.run(mapOf("waveforms" to x, "waveforms_lens" to n)).use { s ->
                    encodeur.run(mapOf<String, OnnxTensorLike>("audio_signal" to s.get("features").get() as OnnxTensor, "length" to s.get("features_lens").get() as OnnxTensor)).use { e ->
                        val sortie = e.get("outputs").get() as OnnxTensor
                        val longueur = (e.get("encoded_lengths").get() as OnnxTensor).longBuffer.get(0).toInt()
                        Instants(sortie.floatBuffer, sortie.info.shape[2].toInt(), longueur)
                    }
                }
            }
        }
        return Faisceau(morceaux, noms?.takeUnless { it.vide }).chercher(lus)
    }

    /** @param notes [CANAUX] lignes de [pas] colonnes : une colonne par instant */
    private inner class Instants(private val notes: FloatBuffer, private val pas: Int, longueur: Int) : Plume {
        override val instants = minOf(longueur, pas)
        override val memoireVide = Memoire(FloatArray(COUCHES * CACHE), FloatArray(COUCHES * CACHE))

        override fun lire(instant: Int, derniers: List<Pair<Int, Memoire>>): List<Avis> {
            val n = derniers.size
            val son = FloatArray(n * CANAUX)
            for (c in 0 until CANAUX) son[c] = notes.get(c * pas + instant)
            for (i in 1 until n) System.arraycopy(son, 0, son, i * CANAUX, CANAUX)
            val a = melanger(derniers.map { it.second.a })
            val b = melanger(derniers.map { it.second.b })
            val forme = longArrayOf(COUCHES.toLong(), n.toLong(), CACHE.toLong())
            val entrees = LinkedHashMap<String, OnnxTensorLike>()
            try {
                entrees["encoder_outputs"] = OnnxTensor.createTensor(env, FloatBuffer.wrap(son), longArrayOf(n.toLong(), CANAUX.toLong(), 1))
                entrees["targets"] = OnnxTensor.createTensor(env, IntBuffer.wrap(IntArray(n) { derniers[it].first }), longArrayOf(n.toLong(), 1))
                entrees["target_length"] = OnnxTensor.createTensor(env, IntBuffer.wrap(IntArray(n) { 1 }), longArrayOf(n.toLong()))
                entrees["input_states_1"] = OnnxTensor.createTensor(env, FloatBuffer.wrap(a), forme)
                entrees["input_states_2"] = OnnxTensor.createTensor(env, FloatBuffer.wrap(b), forme)
                plume.run(entrees).use { r ->
                    val notes = (r.get("outputs").get() as OnnxTensor).floatBuffer
                    val ea = (r.get("output_states_1").get() as OnnxTensor).floatBuffer
                    val eb = (r.get("output_states_2").get() as OnnxTensor).floatBuffer
                    val taille = notes.remaining() / n
                    return List(n) { i ->
                        Avis(FloatArray(taille).also { notes.position(i * taille); notes.get(it) }, Memoire(demeler(ea, i, n), demeler(eb, i, n)))
                    }
                }
            } finally {
                entrees.values.forEach { it.close() }
            }
        }

        /** Le réseau range la mémoire couche par couche, pas phrase par phrase. */
        private fun melanger(memoires: List<FloatArray>) = FloatArray(memoires.size * COUCHES * CACHE).also { t ->
            memoires.forEachIndexed { i, m -> for (c in 0 until COUCHES) System.arraycopy(m, c * CACHE, t, (c * memoires.size + i) * CACHE, CACHE) }
        }

        private fun demeler(t: FloatBuffer, i: Int, n: Int) = FloatArray(COUCHES * CACHE).also { m ->
            for (c in 0 until COUCHES) {
                t.position((c * n + i) * CACHE)
                t.get(m, c * CACHE, CACHE)
            }
        }
    }

    override fun close() = listOf(spectre, encodeur, plume).forEach { runCatching { it.close() } }

    companion object {
        const val SPECTRE = "nemo128.onnx"
        const val ENCODEUR = "encoder-model.int8.onnx"
        const val PLUME = "decoder_joint-model.int8.onnx"
        const val VOCABULAIRE = "vocab.txt"
        private const val COEURS = 4
        private const val CANAUX = 1024
        private const val COUCHES = 2
        private const val CACHE = 640

        /** En dessous d'un cinquième de seconde, il n'y a pas de mot. */
        private const val MINIMUM = 3_200
    }
}
