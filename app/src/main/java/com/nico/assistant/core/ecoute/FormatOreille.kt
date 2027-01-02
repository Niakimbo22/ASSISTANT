package com.nico.assistant.core.ecoute

import com.nico.assistant.core.moteur.Phrase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Base64

/** Les messages échangés avec l'écoute en direct de Google. Fonctions pures, testées. */
internal object FormatOreille {

    private val json = Json { ignoreUnknownKeys = true }

    class Recu(val prete: Boolean = false, val provisoire: String? = null, val definitif: String? = null)

    /** @param mots ses noms à lui, que Google écrirait autrement */
    fun ouverture(modele: String, mots: List<String>): String = buildJsonObject {
        putJsonObject("setup") {
            put("model", "models/$modele")
            putJsonObject("generationConfig") { putJsonArray("responseModalities") { add("TEXT") } }
            putJsonObject("inputAudioTranscription") {
                putJsonArray("languageCodes") { add("fr-FR") }
                if (mots.isNotEmpty()) putJsonArray("customVocabulary") { mots.take(MOTS_MAX).forEach { add(it) } }
            }
        }
    }.toString()

    fun son(blocs: ShortArray): String {
        val octets = ByteArray(blocs.size * 2)
        for (i in blocs.indices) {
            octets[2 * i] = blocs[i].toInt().toByte()
            octets[2 * i + 1] = (blocs[i].toInt() shr 8).toByte()
        }
        return "{\"realtimeInput\":{\"audio\":{\"data\":\"${Base64.getEncoder().encodeToString(octets)}\",\"mimeType\":\"audio/pcm;rate=16000\"}}}"
    }

    const val FIN = "{\"realtimeInput\":{\"audioStreamEnd\":true}}"

    fun lire(message: String): Recu {
        val racine = runCatching { json.parseToJsonElement(message).jsonObject }.getOrNull() ?: return Recu()
        val contenu = racine["serverContent"] as? JsonObject
        fun texte(cle: String) = ((contenu?.get(cle) as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull?.trim()
        return Recu(
            prete = "setupComplete" in racine,
            provisoire = texte("interimInputTranscription"),
            definitif = texte("inputTranscription")?.takeIf { it.isNotEmpty() }
        )
    }

    /**
     * Les phrases finies, puis celle qui s'écrit. Google recommence parfois la nouvelle par les
     * derniers mots de la précédente.
     */
    fun recoller(finies: List<String>, enCours: String): String {
        val debut = finies.joinToString(" ").trim()
        val suite = enCours.trim()
        if (debut.isEmpty() || suite.isEmpty()) return debut + suite
        val fin = Phrase.normer(debut).split(' ')
        val mots = suite.split(Regex("\\s+"))
        for (n in minOf(REDITE, fin.size, mots.size) downTo 1) {
            if (Phrase.normer(mots.take(n).joinToString(" ")) == fin.takeLast(n).joinToString(" ")) {
                return (debut + " " + mots.drop(n).joinToString(" ")).trim()
            }
        }
        return "$debut $suite"
    }

    private enum class Souci(val pauseMs: Long, val dit: String) {
        QUOTA(10 * 60_000L, "Quota gratuit atteint pour le moment"),
        RETIRE(24 * 3_600_000L, "Google a retiré ce modèle d'écoute"),
        CLE(30 * 60_000L, "Clé Gemini refusée"),

        /** Demande refusée telle quelle : inutile d'insister à chaque phrase. */
        REFUS(60 * 60_000L, "Google a refusé ma demande"),
        SURCHARGE(60_000L, "Google est surchargé"),

        /** Ce n'est pas le modèle, c'est la ligne. */
        LIGNE(0L, "La connexion a lâché");

        companion object {
            fun de(code: Int, raison: String): Souci {
                val r = raison.lowercase()
                return when {
                    code == 429 || "quota" in r || "exhausted" in r || "rate limit" in r -> QUOTA
                    code == 404 || "not found" in r || "not supported" in r -> RETIRE
                    code == 401 || code == 403 || "api key" in r || "permission" in r -> CLE
                    code == 400 || code == 1007 || code == 1008 -> REFUS
                    code in 500..599 || code == 1011 || code == 1013 -> SURCHARGE
                    else -> LIGNE
                }
            }
        }
    }

    /** Combien de temps se passer de ce modèle ; 0 : ce n'est pas lui, c'est la ligne. */
    fun pause(code: Int, raison: String): Long = Souci.de(code, raison).pauseMs

    /** Pour les réglages : de quoi comprendre pourquoi Google n'écoute pas. */
    fun expliquer(code: Int, raison: String): String = Souci.de(code, raison).dit + if (code > 0) " (code $code)" else ""

    /** Google en accepte mille, mais conseille d'en rester à une centaine. */
    private const val MOTS_MAX = 200
    private const val REDITE = 4
}
