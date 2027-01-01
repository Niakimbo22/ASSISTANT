package com.nico.assistant.ia.savoir

import com.nico.assistant.ia.gemini.TransportHttp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Les vrais horaires du jour, demandés à Google Maps par Gemini. OpenStreetMap ne connaît que les
 * horaires habituels : il donnait un Intermarché ouvert un 1er janvier (retour de Nico, 01/01/2027).
 *
 * Avec une clé gratuite, seul 2.5 Flash-Lite y a droit (500 demandes par jour). On lui donne
 * l'adresse des magasins trouvés, pas la position de l'utilisateur.
 */
class GoogleMaps(
    private val cle: String,
    private val http: TransportHttp = TransportHttp.DEFAUT,
    private val delaiMs: Long = 7_000
) {
    /** Ce que Google Maps dit de ces endroits, maintenant ; `null` s'il ne répond pas ou ne sait pas. */
    suspend fun horaires(endroits: List<Endroit>, maintenant: LocalDateTime): Trouvaille? {
        if (cle.isBlank() || endroits.isEmpty()) return null
        val corps = requete(endroits.take(MAX), maintenant).toString()
        return withContext(Dispatchers.IO) {
            withTimeoutOrNull(delaiMs) {
                val recu = StringBuilder()
                val r = try {
                    http.postFlux(URL, mapOf("x-goog-api-key" to cle), corps) { recu.appendLine(it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return@withTimeoutOrNull null
                }
                if (r.code in 200..299) lire(recu.toString()) else null
            }
        }
    }

    companion object {
        private const val URL = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-lite:generateContent"
        private const val MAX = 3
        internal const val INCONNU = "INCONNU"

        internal fun requete(endroits: List<Endroit>, maintenant: LocalDateTime): JsonObject = buildJsonObject {
            val quand = maintenant.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH 'h' mm", Locale.FRANCE))
            val ferie = JoursFeries.nom(maintenant.toLocalDate())
            putJsonArray("contents") {
                add(buildJsonObject {
                    put("role", "user")
                    putJsonArray("parts") {
                        add(buildJsonObject {
                            put(
                                "text",
                                "Nous sommes le $quand${if (ferie == null) "" else ", jour férié en France ($ferie)"}. Cherche ces endroits sur Google Maps et dis pour chacun, en une ligne : " +
                                    "ouvert ou fermé à cet instant, et ses horaires d'aujourd'hui.\n" +
                                    endroits.joinToString("\n") { "- ${it.nom}${if (it.adresse.isBlank()) "" else ", ${it.adresse}"}" } +
                                    "\nSers-toi seulement de ce que Google Maps affiche." +
                                    (if (ferie == null) "" else " Les horaires exceptionnels du jour férié passent avant ceux d'une semaine normale. Si Google Maps ne donne que les horaires habituels, réponds $INCONNU pour cet endroit.") +
                                    " Si tu ne trouves pas l'endroit, réponds $INCONNU. Aucune supposition, aucune mise en forme."
                            )
                        })
                    }
                })
            }
            putJsonArray("tools") { add(buildJsonObject { putJsonObject("googleMaps") {} }) }
            putJsonObject("toolConfig") {
                putJsonObject("retrievalConfig") {
                    putJsonObject("latLng") {
                        put("latitude", endroits.first().ou.lat)
                        put("longitude", endroits.first().ou.lon)
                    }
                }
            }
            putJsonObject("generationConfig") { put("temperature", 0); put("maxOutputTokens", 1024) }
        }

        /** `null` s'il a répondu de tête, sans rien lire sur Google Maps, ou s'il ne sait pas. */
        internal fun lire(corps: String): Trouvaille? {
            val candidat = lireObjet(corps)?.liste("candidates")?.firstOrNull() ?: return null
            val texte = candidat.objet("content")?.liste("parts").orEmpty().filter { it.texte("thought") != "true" }.joinToString("") { it.texte("text") }
                .lines().filter { it.isNotBlank() && INCONNU !in it }.joinToString("\n").trim()
            val sources = candidat.objet("groundingMetadata")?.liste("groundingChunks").orEmpty().mapNotNull { it.objet("maps") }
                .map { Source("${it.texte("title").ifBlank { "Fiche" }} · Google Maps", it.texte("uri")) }
                .filter { it.url.startsWith("https://") }.distinctBy { it.url }.take(MAX)
            return if (texte.isEmpty() || sources.isEmpty()) null else Trouvaille(texte, sources)
        }
    }
}
