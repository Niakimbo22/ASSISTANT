package com.nico.assistant.core.wake

import android.content.Context
import android.util.Log
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * La voix de l'utilisateur quand il dit le mot d'activation : une petite régression logistique
 * sur les mêmes embeddings que le modèle principal. Elle s'apprend en une ou deux secondes, sur
 * le téléphone, et ne contient aucun enregistrement, seulement des coefficients.
 */
class SignatureVoix(private val moyenne: FloatArray, private val echelle: FloatArray, private val poids: FloatArray, private val biais: Float) {

    /** Probabilité que la fenêtre soit le mot dit par la voix apprise. */
    fun score(fenetre: FloatArray): Float {
        var z = biais
        for (i in poids.indices) z += poids[i] * (fenetre[i] - moyenne[i]) * echelle[i]
        return 1f / (1f + exp(-z))
    }

    fun enregistrer(fichier: File) {
        fichier.parentFile?.mkdirs()
        val temporaire = File(fichier.path + ".tmp")
        DataOutputStream(temporaire.outputStream().buffered()).use { s ->
            s.writeInt(VERSION)
            s.writeInt(poids.size)
            for (t in listOf(moyenne, echelle, poids)) t.forEach(s::writeFloat)
            s.writeFloat(biais)
        }
        temporaire.renameTo(fichier)
    }

    companion object {
        /** À changer si les embeddings changent : l'ancienne voix apprise ne vaudrait plus rien. */
        private const val VERSION = 1
        const val SEUIL = 0.5f

        fun lire(fichier: File): SignatureVoix? = runCatching {
            DataInputStream(fichier.inputStream().buffered()).use { s ->
                if (s.readInt() != VERSION) return null
                val n = s.readInt()
                fun tableau() = FloatArray(n) { s.readFloat() }
                SignatureVoix(tableau(), tableau(), tableau(), s.readFloat())
            }
        }.getOrNull()

        /**
         * Apprend à séparer [positifs] (le mot, par l'utilisateur) de [negatifs] (sa voix sans le
         * mot, et le mot par d'autres). Descente de gradient simple, chaque camp comptant autant.
         */
        fun apprendre(positifs: List<FloatArray>, negatifs: List<FloatArray>, tours: Int = 250, retenue: Float = 0.02f): SignatureVoix {
            require(positifs.isNotEmpty() && negatifs.isNotEmpty())
            val n = positifs.first().size
            val tous = positifs + negatifs
            val moyenne = FloatArray(n)
            val echelle = FloatArray(n)
            for (x in tous) for (i in 0 until n) moyenne[i] += x[i] / tous.size
            for (x in tous) for (i in 0 until n) { val d = x[i] - moyenne[i]; echelle[i] += d * d / tous.size }
            // Divisé aussi par √n : le pas d'apprentissage ne dépend plus de la taille des données.
            for (i in 0 until n) echelle[i] = 1f / (sqrt(echelle[i] + 1e-3f) * sqrt(n.toFloat()))
            val x = tous.map { v -> FloatArray(n) { (v[it] - moyenne[it]) * echelle[it] } }
            val y = FloatArray(x.size) { if (it < positifs.size) 1f else 0f }
            val c = FloatArray(x.size) { if (it < positifs.size) 0.5f / positifs.size else 0.5f / negatifs.size }

            val w = FloatArray(n)
            var b = 0f
            val g = FloatArray(n)
            val elan = FloatArray(n)
            var elanB = 0f
            repeat(tours) {
                g.fill(0f)
                var gb = 0f
                for (k in x.indices) {
                    val v = x[k]
                    var z = b
                    for (i in 0 until n) z += w[i] * v[i]
                    val e = c[k] * (1f / (1f + exp(-z)) - y[k])
                    gb += e
                    for (i in 0 until n) g[i] += e * v[i]
                }
                for (i in 0 until n) {
                    elan[i] = 0.9f * elan[i] + g[i] + retenue / 100f * w[i]
                    w[i] -= PAS * elan[i]
                }
                elanB = 0.9f * elanB + gb
                b -= PAS * elanB
            }
            return SignatureVoix(moyenne, echelle, w, b)
        }

        private const val PAS = 2f
    }
}

/** Où sont gardées les voix apprises : une par mot d'activation, jamais envoyées ailleurs. */
object VoixApprise {
    private const val TAG = "NICO_WAKE"

    private fun fichier(context: Context, mot: WakeWord) = File(context.noBackupFilesDir, "voix/${mot.name}.bin")

    fun existe(context: Context, mot: WakeWord): Boolean = fichier(context, mot).exists()

    fun charger(context: Context, mot: WakeWord): SignatureVoix? = SignatureVoix.lire(fichier(context, mot))

    fun enregistrer(context: Context, mot: WakeWord, signature: SignatureVoix) = signature.enregistrer(fichier(context, mot))

    fun oublier(context: Context, mot: WakeWord) {
        fichier(context, mot).delete()
    }

    /**
     * Le mot dit par d'autres voix, et les sons qui lui ressemblent (fabriqués par
     * `outils/talos/autres_voix.py`) : ce que la voix de l'utilisateur n'est pas.
     */
    fun autres(context: Context): List<FloatArray> = runCatching {
        DataInputStream(context.assets.open("wake/autres_voix.bin").buffered()).use { s ->
            val nombre = s.readInt()
            val taille = s.readInt()
            val pas = FloatArray(taille) { s.readFloat() }
            val octets = ByteArray(taille)
            List(nombre) {
                s.readFully(octets)
                FloatArray(taille) { i -> octets[i] * pas[i] }
            }
        }
    }.onFailure { Log.w(TAG, "Voix de comparaison illisibles", it) }.getOrDefault(emptyList())
}
