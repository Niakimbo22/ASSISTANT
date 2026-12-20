package com.nico.assistant.ia.gemini

import com.nico.assistant.ia.AppelOutil
import com.nico.assistant.ia.Cerveau
import com.nico.assistant.ia.ErreurCerveau
import com.nico.assistant.ia.ModeGemini
import com.nico.assistant.ia.OutilIa
import com.nico.assistant.ia.Reponse
import com.nico.assistant.ia.ResultatOutil
import com.nico.assistant.ia.SessionCerveau
import com.nico.assistant.ia.TypeParam
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Réponse HTTP brute. */
data class ReponseHttp(val code: Int, val corps: String)

/** Le réseau, derrière une interface : le format des échanges se teste sans Internet. */
interface TransportHttp {
    fun post(url: String, entetes: Map<String, String>, corps: String): ReponseHttp
    fun get(url: String, entetes: Map<String, String>): ReponseHttp

    companion object {
        val DEFAUT: TransportHttp = object : TransportHttp {
            override fun post(url: String, entetes: Map<String, String>, corps: String) = appel(url, "POST", entetes, corps)
            override fun get(url: String, entetes: Map<String, String>) = appel(url, "GET", entetes, null)

            private fun appel(url: String, methode: String, entetes: Map<String, String>, corps: String?): ReponseHttp {
                val cnx = URL(url).openConnection() as HttpURLConnection
                try {
                    cnx.requestMethod = methode
                    cnx.connectTimeout = 10_000
                    cnx.readTimeout = 30_000
                    entetes.forEach { (k, v) -> cnx.setRequestProperty(k, v) }
                    if (corps != null) {
                        cnx.doOutput = true
                        cnx.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                        cnx.outputStream.use { it.write(corps.toByteArray(Charsets.UTF_8)) }
                    }
                    val code = cnx.responseCode
                    val flux = if (code in 200..299) cnx.inputStream else cnx.errorStream
                    return ReponseHttp(code, flux?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty())
                } finally {
                    cnx.disconnect()
                }
            }
        }
    }
}

/**
 * Gemini, via l'API REST gratuite de Google AI Studio. Pas de SDK : un appel HTTP par tour,
 * l'historique est renvoyé à chaque fois (c'est comme ça que l'API garde le fil).
 */
class CerveauGemini(
    private val cle: String,
    private val modele: String,
    private val http: TransportHttp = TransportHttp.DEFAUT
) : Cerveau {

    override val nom = "Gemini"

    override suspend fun ouvrir(systeme: String, outils: List<OutilIa>): SessionCerveau =
        SessionGemini(systeme, outils)

    private inner class SessionGemini(
        private val systeme: String,
        private val outils: List<OutilIa>
    ) : SessionCerveau {

        /** Tours déjà échangés, au format de l'API (les signatures de pensée y restent intactes). */
        private val contenus = mutableListOf<JsonObject>()

        /** Taille de l'historique avant la demande en cours : on y revient si le tour échoue. */
        private var debutTour = 0

        override suspend fun envoyer(texte: String): Reponse {
            debutTour = contenus.size
            contenus += FormatGemini.messageUtilisateur(texte)
            return tour()
        }

        override suspend fun rendre(resultats: List<ResultatOutil>): Reponse {
            contenus += FormatGemini.resultatsOutils(resultats)
            return tour()
        }

        private suspend fun tour(): Reponse {
            val requete = FormatGemini.requete(systeme, contenus, outils)
            val reponse = withContext(Dispatchers.IO) {
                try {
                    http.post(
                        "$BASE/models/$modele:generateContent",
                        mapOf("x-goog-api-key" to cle),
                        requete.toString()
                    )
                } catch (e: IOException) {
                    annulerTour()
                    throw ErreurCerveau("Pas de connexion à Internet", ErreurCerveau.Type.RESEAU, e)
                }
            }
            if (reponse.code !in 200..299) {
                annulerTour()
                throw FormatGemini.erreur(reponse.code, reponse.corps)
            }
            val (contenu, lu) = FormatGemini.lireReponse(reponse.corps)
            contenu?.let { contenus += it }
            return lu
        }

        /**
         * Une demande ratée ne doit pas rester à moitié dans l'historique (un appel d'outil sans
         * sa réponse rendrait la conversation invalide) : on revient à l'état d'avant.
         */
        private fun annulerTour() {
            while (contenus.size > debutTour) contenus.removeAt(contenus.lastIndex)
        }
    }

    companion object {
        const val BASE = "https://generativelanguage.googleapis.com/v1beta"

        /**
         * Vérifie la clé et choisit le meilleur modèle autorisé pour [mode].
         * @return le nom du modèle (sans le préfixe `models/`)
         */
        suspend fun choisirModele(cle: String, mode: ModeGemini, http: TransportHttp = TransportHttp.DEFAUT): String =
            withContext(Dispatchers.IO) {
                val reponse = try {
                    http.get("$BASE/models?pageSize=200", mapOf("x-goog-api-key" to cle.trim()))
                } catch (e: IOException) {
                    throw ErreurCerveau("Pas de connexion à Internet", ErreurCerveau.Type.RESEAU, e)
                }
                if (reponse.code !in 200..299) throw FormatGemini.erreur(reponse.code, reponse.corps)
                val disponibles = FormatGemini.modelesDisponibles(reponse.corps)
                FormatGemini.meilleurModele(disponibles, mode)
                    ?: throw ErreurCerveau("Aucun modèle Gemini utilisable avec cette clé", ErreurCerveau.Type.MODELE)
            }
    }
}

/** Conversion entre nos types et le JSON de l'API Gemini. Fonctions pures, testées. */
object FormatGemini {

    private val json = Json { ignoreUnknownKeys = true }

    fun messageUtilisateur(texte: String): JsonObject = buildJsonObject {
        put("role", "user")
        putJsonArray("parts") { add(buildJsonObject { put("text", texte) }) }
    }

    fun resultatsOutils(resultats: List<ResultatOutil>): JsonObject = buildJsonObject {
        put("role", "user")
        putJsonArray("parts") {
            resultats.forEach { r ->
                add(buildJsonObject {
                    putJsonObject("functionResponse") {
                        r.appel.id?.let { put("id", it) }
                        put("name", r.appel.nom)
                        put("response", enJson(r.enDonnees()))
                    }
                })
            }
        }
    }

    fun declaration(outil: OutilIa): JsonObject = buildJsonObject {
        put("name", outil.nom)
        put("description", outil.description)
        if (outil.parametres.isNotEmpty()) {
            putJsonObject("parameters") {
                put("type", "object")
                putJsonObject("properties") {
                    outil.parametres.forEach { p ->
                        putJsonObject(p.cle) {
                            put("type", p.type.json)
                            put("description", p.description)
                            if (p.type == TypeParam.CHOIX && p.choix.isNotEmpty()) {
                                putJsonArray("enum") { p.choix.forEach { add(JsonPrimitive(it)) } }
                            }
                        }
                    }
                }
                val requis = outil.parametres.filter { it.requis }.map { it.cle }
                if (requis.isNotEmpty()) putJsonArray("required") { requis.forEach { add(JsonPrimitive(it)) } }
            }
        }
    }

    fun requete(systeme: String, contenus: List<JsonObject>, outils: List<OutilIa>): JsonObject = buildJsonObject {
        putJsonObject("systemInstruction") {
            putJsonArray("parts") { add(buildJsonObject { put("text", systeme) }) }
        }
        put("contents", JsonArray(contenus))
        if (outils.isNotEmpty()) {
            putJsonArray("tools") {
                add(buildJsonObject { put("functionDeclarations", JsonArray(outils.map(::declaration))) })
            }
        }
        putJsonObject("generationConfig") {
            put("temperature", 0.7)
            put("maxOutputTokens", 1024)
        }
    }

    /**
     * @return le contenu du modèle tel quel (à remettre dans l'historique) et ce qu'on en tire.
     * Le contenu est `null` quand Gemini n'a rien produit (réponse bloquée).
     */
    fun lireReponse(corps: String): Pair<JsonObject?, Reponse> {
        val racine = json.parseToJsonElement(corps).jsonObject
        val candidat = racine["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
        val contenu = candidat?.get("content") as? JsonObject
        val parts = (contenu?.get("parts") as? JsonArray).orEmpty().map { it.jsonObject }

        val texte = parts
            .filter { (it["thought"] as? JsonPrimitive)?.booleanOrNull != true }
            .mapNotNull { (it["text"] as? JsonPrimitive)?.content }
            .joinToString("")
            .trim()
        val appels = parts.mapNotNull { part ->
            val appel = part["functionCall"] as? JsonObject ?: return@mapNotNull null
            AppelOutil(
                nom = appel["name"]?.jsonPrimitive?.content.orEmpty(),
                arguments = (appel["args"] as? JsonObject)?.mapValues { (_, v) -> enKotlin(v) }.orEmpty(),
                id = (appel["id"] as? JsonPrimitive)?.content
            )
        }
        if (contenu == null || (texte.isEmpty() && appels.isEmpty())) {
            val raison = candidat?.get("finishReason")?.jsonPrimitive?.content
                ?: (racine["promptFeedback"] as? JsonObject)?.get("blockReason")?.jsonPrimitive?.content
            if (raison != null && raison != "STOP") {
                return null to Reponse("Je préfère ne pas répondre à ça.")
            }
        }
        return contenu to Reponse(texte, appels)
    }

    fun erreur(code: Int, corps: String): ErreurCerveau {
        val message = runCatching {
            json.parseToJsonElement(corps).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content
        }.getOrNull().orEmpty()
        return when {
            code == 429 -> ErreurCerveau("Quota gratuit de Gemini atteint pour le moment", ErreurCerveau.Type.QUOTA)
            code == 401 || code == 403 || (code == 400 && "API key" in message) ->
                ErreurCerveau("Clé Gemini refusée", ErreurCerveau.Type.CLE)
            code == 404 -> ErreurCerveau("Modèle Gemini introuvable", ErreurCerveau.Type.MODELE)
            code >= 500 -> ErreurCerveau("Gemini est indisponible pour l'instant", ErreurCerveau.Type.RESEAU)
            else -> ErreurCerveau(message.ifBlank { "Erreur Gemini ($code)" }, ErreurCerveau.Type.AUTRE)
        }
    }

    /** Noms des modèles qui savent générer du texte. */
    fun modelesDisponibles(corps: String): Set<String> {
        val modeles = json.parseToJsonElement(corps).jsonObject["models"] as? JsonArray ?: return emptySet()
        return modeles.mapNotNull { element ->
            val m = element.jsonObject
            val methodes = (m["supportedGenerationMethods"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
            if ("generateContent" !in methodes) null
            else m["name"]?.jsonPrimitive?.content?.removePrefix("models/")
        }.toSet()
    }

    fun meilleurModele(disponibles: Set<String>, mode: ModeGemini): String? {
        val ordre = mode.preferes + ModeGemini.entries.filter { it != mode }.flatMap { it.preferes }
        return ordre.firstOrNull { it in disponibles }
    }

    private fun enKotlin(e: JsonElement): Any? = when (e) {
        is JsonNull -> null
        is JsonPrimitive -> when {
            e.isString -> e.content
            e.booleanOrNull != null -> e.booleanOrNull
            e.longOrNull != null -> e.longOrNull
            else -> e.doubleOrNull ?: e.content
        }
        is JsonArray -> e.map(::enKotlin)
        is JsonObject -> e.mapValues { (_, v) -> enKotlin(v) }
    }

    private fun enJson(valeur: Any?): JsonElement = when (valeur) {
        null -> JsonNull
        is Boolean -> JsonPrimitive(valeur)
        is Number -> JsonPrimitive(valeur)
        is Map<*, *> -> JsonObject(valeur.entries.associate { (k, v) -> k.toString() to enJson(v) })
        is List<*> -> buildJsonArray { valeur.forEach { add(enJson(it)) } }
        else -> JsonPrimitive(valeur.toString())
    }
}
