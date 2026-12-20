package com.nico.assistant.tts.naturelle

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.float
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Random
import kotlin.math.ceil

/** Une voix Supertonic : deux vecteurs de style, lus depuis `voice_styles/<nom>.json`. */
class StyleVoix(val ttl: FloatArray, val ttlDims: LongArray, val dp: FloatArray, val dpDims: LongArray)

/**
 * Supertonic 3 (Supertone, licence OpenRAIL-M) exécuté par ONNX Runtime, déjà embarqué pour le
 * mot d'activation. Même enchaînement que le SDK officiel : durée → encodage du texte →
 * débruitage en [etapes] pas → vocodeur. Sortie : PCM flottant mono à [frequence] Hz.
 */
class MoteurSupertonic(dossier: File, threads: Int = 4) : AutoCloseable {

    private val env = OrtEnvironment.getEnvironment()
    private val options = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(threads)
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
    }
    private val duree = session(dossier, "duration_predictor.onnx")
    private val encodeur = session(dossier, "text_encoder.onnx")
    private val estimateur = session(dossier, "vector_estimator.onnx")
    private val vocodeur = session(dossier, "vocoder.onnx")
    private val index: IntArray
    val frequence: Int
    private val tailleBloc: Int
    private val dimLatente: Int
    private val hasard = Random()

    init {
        val json = Json { ignoreUnknownKeys = true }
        val config = json.parseToJsonElement(File(dossier, "tts.json").readText()).jsonObject
        val ae = config["ae"]!!.jsonObject
        val ttl = config["ttl"]!!.jsonObject
        frequence = ae["sample_rate"]!!.jsonPrimitive.int
        val compression = ttl["chunk_compress_factor"]!!.jsonPrimitive.int
        tailleBloc = ae["base_chunk_size"]!!.jsonPrimitive.int * compression
        dimLatente = ttl["latent_dim"]!!.jsonPrimitive.int * compression
        index = json.parseToJsonElement(File(dossier, "unicode_indexer.json").readText())
            .jsonArray.map { it.jsonPrimitive.int }.toIntArray()
    }

    private fun session(dossier: File, nom: String): OrtSession =
        env.createSession(File(dossier, nom).absolutePath, options)

    /** @param vitesse 1.05 = débit naturel (valeur du SDK). */
    fun synthetiser(texte: String, voix: StyleVoix, vitesse: Float = 1.05f, etapes: Int = 8): FloatArray {
        val ids = TexteSupertonic.indices(TexteSupertonic.preparer(texte), index)
        if (ids.isEmpty()) return FloatArray(0)
        val n = ids.size.toLong()
        val masqueTexte = FloatArray(ids.size) { 1f }

        tenseurLong(ids, longArrayOf(1, n)).use { tIds ->
            tenseur(masqueTexte, longArrayOf(1, 1, n)).use { tMasque ->
                tenseur(voix.dp, voix.dpDims).use { tDp ->
                    tenseur(voix.ttl, voix.ttlDims).use { tTtl ->
                        val secondes = duree.run(mapOf("text_ids" to tIds, "style_dp" to tDp, "text_mask" to tMasque)).use { r ->
                            (r[0].value as FloatArray)[0] / vitesse.coerceIn(0.7f, 2f)
                        }
                        val texteEncode = encodeur.run(mapOf("text_ids" to tIds, "style_ttl" to tTtl, "text_mask" to tMasque)).use { r ->
                            val t = r[0] as OnnxTensor
                            t.floatBuffer.let { b -> FloatArray(b.remaining()).also { b.get(it) } } to t.info.shape
                        }

                        val echantillons = (secondes * frequence).toInt()
                        val longueur = ceil(echantillons.toDouble() / tailleBloc).toInt().coerceAtLeast(1)
                        var latent = FloatArray(dimLatente * longueur) { hasard.nextGaussian().toFloat() }
                        val masqueLatent = FloatArray(longueur) { 1f }

                        tenseur(texteEncode.first, texteEncode.second).use { tEmb ->
                            tenseur(masqueLatent, longArrayOf(1, 1, longueur.toLong())).use { tMasqueLatent ->
                                tenseur(floatArrayOf(etapes.toFloat()), longArrayOf(1)).use { tTotal ->
                                    for (pas in 0 until etapes) {
                                        val sortie = tenseur(latent, longArrayOf(1, dimLatente.toLong(), longueur.toLong())).use { tLatent ->
                                            tenseur(floatArrayOf(pas.toFloat()), longArrayOf(1)).use { tPas ->
                                                estimateur.run(
                                                    mapOf(
                                                        "noisy_latent" to tLatent,
                                                        "text_emb" to tEmb,
                                                        "style_ttl" to tTtl,
                                                        "text_mask" to tMasque,
                                                        "latent_mask" to tMasqueLatent,
                                                        "current_step" to tPas,
                                                        "total_step" to tTotal
                                                    )
                                                ).use { r -> (r[0] as OnnxTensor).floatBuffer.let { b -> FloatArray(b.remaining()).also { b.get(it) } } }
                                            }
                                        }
                                        latent = sortie
                                    }
                                }
                            }
                        }

                        val onde = tenseur(latent, longArrayOf(1, dimLatente.toLong(), longueur.toLong())).use { tLatent ->
                            vocodeur.run(mapOf("latent" to tLatent)).use { r ->
                                (r[0] as OnnxTensor).floatBuffer.let { b -> FloatArray(b.remaining()).also { b.get(it) } }
                            }
                        }
                        // La fin du dernier bloc n'est que du remplissage.
                        return if (echantillons in 1 until onde.size) onde.copyOf(echantillons) else onde
                    }
                }
            }
        }
    }

    private fun tenseur(donnees: FloatArray, forme: LongArray): OnnxTensor =
        OnnxTensor.createTensor(env, FloatBuffer.wrap(donnees), forme)

    private fun tenseurLong(donnees: LongArray, forme: LongArray): OnnxTensor =
        OnnxTensor.createTensor(env, LongBuffer.wrap(donnees), forme)

    override fun close() {
        listOf(duree, encodeur, estimateur, vocodeur).forEach { runCatching { it.close() } }
        runCatching { options.close() }
    }

    companion object {
        fun lireStyle(fichier: File): StyleVoix {
            val racine = Json.parseToJsonElement(fichier.readText()).jsonObject
            fun partie(cle: String): Pair<FloatArray, LongArray> {
                val o = racine[cle]!!.jsonObject
                val dims = o["dims"]!!.jsonArray.map { it.jsonPrimitive.int.toLong() }.toLongArray()
                val valeurs = ArrayList<Float>()
                fun aplatir(e: kotlinx.serialization.json.JsonElement) {
                    if (e is kotlinx.serialization.json.JsonArray) e.forEach(::aplatir) else valeurs += e.jsonPrimitive.float
                }
                aplatir(o["data"]!!)
                return valeurs.toFloatArray() to dims
            }
            val (ttl, ttlDims) = partie("style_ttl")
            val (dp, dpDims) = partie("style_dp")
            return StyleVoix(ttl, ttlDims, dp, dpDims)
        }
    }
}
