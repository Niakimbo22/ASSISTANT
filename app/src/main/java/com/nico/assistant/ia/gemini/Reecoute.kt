package com.nico.assistant.ia.gemini

import android.util.Log
import com.nico.assistant.core.moteur.Phrase
import com.nico.assistant.ia.ErreurCerveau
import com.nico.assistant.ia.ModeGemini
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/** Réécoute une phrase que le moteur vocal du téléphone a sans doute mal écrite. */
fun interface Reecoute {
    /**
     * @param son la phrase, en 16 kHz mono
     * @param hypotheses ce que le téléphone a cru entendre
     * @return ce qui a vraiment été dit, ou `null` si rien de sûr
     */
    suspend fun transcrire(son: ShortArray, hypotheses: List<String>): String?
}

/**
 * Par Gemini. D'abord le modèle fait pour ça (« Transcribe »), à qui on donne les mots de
 * l'utilisateur ; s'il tarde ou n'est pas ouvert à la clé, un modèle général, qui sait écouter
 * aussi. Le premier qui rend une phrase gagne.
 */
class ReecouteGemini(
    private val cle: String,
    private val mots: () -> List<String> = { emptyList() },
    private val http: TransportHttp = TransportHttp.DEFAUT,
    private val horloge: () -> Long = System::currentTimeMillis,
    private val relaisMs: Long = RELAIS_MS
) : Reecoute {

    override suspend fun transcrire(son: ShortArray, hypotheses: List<String>): String? {
        if (cle.isBlank() || son.size < MIN_ECHANTILLONS) return null
        val audio = son.copyOfRange((son.size - MAX_ECHANTILLONS).coerceAtLeast(0), son.size)
        val wav = Base64.getEncoder().encodeToString(FormatReecoute.wav(audio))
        val libres = { liste: List<String> -> liste.filter { (EN_PANNE[it] ?: 0L) <= horloge() } }
        val debut = horloge()
        val texte = withTimeoutOrNull(TOTAL_MS) {
            channelFlow {
                val specialiste = async { libres(SPECIALISTES).firstNotNullOfOrNull { essayer(it, FormatReecoute.dediee(wav, mots())) }?.also { send(it) } }
                val general = async {
                    // Il n'entre en course que si le spécialiste tarde ou renonce.
                    val attente = launch { delay(relaisMs) }
                    val veille = launch { if (specialiste.await() == null) attente.cancel() }
                    attente.join()
                    veille.cancel()
                    libres(GENERAUX).firstNotNullOfOrNull { essayer(it, FormatReecoute.generale(it, wav, hypotheses)) }?.also { send(it) }
                }
                listOf<Deferred<String?>>(specialiste, general).awaitAll()
            }.firstOrNull()
        }
        val propre = texte?.let { FormatReecoute.nettoyer(it, audio.size / 16_000f) }
        Log.i(TAG, "Réécouté en ${horloge() - debut} ms : ${propre ?: "rien de sûr"}")
        return propre
    }

    private suspend fun essayer(modele: String, corps: JsonObject): String? = try {
        val recu = StringBuilder()
        // En flux seulement pour pouvoir couper la connexion si l'autre a gagné.
        val r = http.postFlux("${CerveauGemini.BASE}/models/$modele:generateContent", mapOf("x-goog-api-key" to cle), corps.toString()) { recu.append(it).append('\n') }
        if (r.code in 200..299) FormatReecoute.lire(recu.toString())
        else {
            val erreur = FormatGemini.erreur(r.code, r.corps, modele)
            Log.w(TAG, "$modele : ${erreur.message} (${r.code})")
            EN_PANNE[modele] = horloge() + when (erreur.type) {
                ErreurCerveau.Type.QUOTA -> 5 * 60_000L
                ErreurCerveau.Type.RESEAU -> 60_000L
                // Modèle retiré, pas ouvert à cette clé, ou demande qu'il ne comprend pas.
                else -> 6 * 3_600_000L
            }
            null
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        Log.w(TAG, "$modele : pas de réseau")
        null
    }

    companion object {
        private const val TAG = "NICO_STT"

        /** Faits pour transcrire. Le premier remplace le second, gardé le temps qu'il soit ouvert à tous. */
        val SPECIALISTES = listOf("gemini-transcribe-1", "gemini-3.5-transcribe")
        val GENERAUX = ModeGemini.RAPIDE.preferes.take(2)

        private const val RELAIS_MS = 1_500L

        /** Au-delà, mieux vaut répondre à ce qu'on a cru entendre. */
        private const val TOTAL_MS = 5_000L
        private const val MIN_ECHANTILLONS = 16_000 * 3 / 10
        private const val MAX_ECHANTILLONS = 16_000 * 20
        private val EN_PANNE = ConcurrentHashMap<String, Long>()

        internal fun oublierLesPannes() = EN_PANNE.clear()
    }
}

/** Les échanges avec Google pour une réécoute. Fonctions pures, testées. */
object FormatReecoute {

    private val json = Json { ignoreUnknownKeys = true }

    /** Le son, avec l'en-tête qui dit comment le lire. */
    fun wav(son: ShortArray): ByteArray {
        val octets = son.size * 2
        val b = java.nio.ByteBuffer.allocate(44 + octets).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + octets).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(16_000).putInt(32_000).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(octets)
        son.forEach { b.putShort(it) }
        return b.array()
    }

    private fun morceau(wav: String) = buildJsonObject {
        putJsonObject("inlineData") {
            put("mimeType", "audio/wav")
            put("data", wav)
        }
    }

    /** @param mots des noms propres et mots rares seulement : un mot courant y serait préféré à tort */
    fun dediee(wav: String, mots: List<String>): JsonObject = buildJsonObject {
        putJsonArray("contents") {
            addJsonObject {
                put("role", "user")
                putJsonArray("parts") { add(morceau(wav)) }
            }
        }
        putJsonObject("generationConfig") {
            putJsonObject("audioTranscriptionConfig") {
                putJsonArray("languageCodes") { add("fr-FR") }
                if (mots.isNotEmpty()) putJsonArray("customVocabulary") { mots.take(100).forEach { add(it) } }
            }
        }
    }

    fun generale(modele: String, wav: String, hypotheses: List<String>): JsonObject = buildJsonObject {
        putJsonObject("systemInstruction") {
            putJsonArray("parts") { addJsonObject { put("text", CONSIGNE) } }
        }
        putJsonArray("contents") {
            addJsonObject {
                put("role", "user")
                putJsonArray("parts") {
                    add(morceau(wav))
                    val vues = hypotheses.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(4)
                    addJsonObject {
                        put("text", if (vues.isEmpty()) "Écris ce qui est dit." else "Le téléphone a cru entendre ${vues.joinToString(" ou ") { "« $it »" }}. Il s'est sans doute trompé. Écris ce qui est vraiment dit.")
                    }
                }
            }
        }
        putJsonObject("generationConfig") {
            put("temperature", 0)
            put("maxOutputTokens", 1024)
            FormatGemini.reflexion(modele)?.let { put("thinkingConfig", it) }
        }
    }

    /** Le texte arrive dans `text`, ou dans `audioTranscription` avec le modèle spécialisé. */
    fun lire(corps: String): String? {
        val candidat = (runCatching { json.parseToJsonElement(corps).jsonObject }.getOrNull()?.get("candidates") as? JsonArray)?.firstOrNull() as? JsonObject
        val parts = ((candidat?.get("content") as? JsonObject)?.get("parts") as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            .filter { (it["thought"] as? JsonPrimitive)?.booleanOrNull != true }
        val simple = parts.mapNotNull { (it["text"] as? JsonPrimitive)?.content }.joinToString("").trim()
        if (simple.isNotEmpty()) return simple
        return parts.mapNotNull { ((it["audioTranscription"] as? JsonObject)?.get("text") as? JsonPrimitive)?.content }.joinToString(" ").trim().ifEmpty { null }
    }

    /**
     * @param secondes durée du son
     * @return `null` si ce n'est pas une phrase dite : silence, commentaire du modèle, ou texte bien trop long pour ce son
     */
    fun nettoyer(texte: String, secondes: Float): String? {
        val t = texte.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
            .replace(Regex("[\\[<(][^\\])>]*[\\])>]"), " ").replace(Regex("\\s+"), " ")
            .trim().trim('«', '»', '"', '“', '”', '*', ' ').trim()
        val n = Phrase.normer(t)
        if (n.isEmpty() || Regex("^(?:inaudible|silence|aucune parole.*|rien)$").matches(n)) return null
        return t.takeIf { n.split(' ').size <= 4 + secondes * 7 }
    }

    private const val CONSIGNE =
        "Tu transcris une phrase dite à un assistant vocal, en français. Écris exactement les mots prononcés, avec la bonne orthographe, et rien d'autre : ni commentaire, ni réponse, ni guillemets. " +
            "Les noms étrangers, titres et marques gardent leur orthographe. Écoute surtout le son : une expression rare mais qui colle au son vaut mieux que des mots courants qui n'ont pas de sens ensemble. " +
            "Si personne ne parle ou si c'est incompréhensible, écris seulement [inaudible]."
}
