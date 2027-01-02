package com.nico.assistant.ia.savoir

import com.nico.assistant.core.moteur.Phrase
import com.nico.assistant.ia.gemini.TransportHttp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

data class Trouvaille(val texte: String, val sources: List<Source>, val suggestions: String = "")

internal fun JsonObject.objet(cle: String) = this[cle] as? JsonObject
internal fun JsonObject.liste(cle: String): List<JsonObject> = (this[cle] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
internal fun JsonObject.texte(cle: String): String = (this[cle] as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun lireObjet(corps: String): JsonObject? = runCatching { Json.parseToJsonElement(corps) as? JsonObject }.getOrNull()

/**
 * La recherche sur Internet. D'abord Gemini avec Google : une demande à part, sans les outils du
 * téléphone, que ces modèles n'acceptent pas en même temps. Sans clé ou quota épuisé, Wikipédia.
 */
class Recherche(
    private val cle: String,
    private val http: TransportHttp = TransportHttp.DEFAUT,
    private val horloge: () -> Long = System::currentTimeMillis,
    /** Le plus qu'on fait attendre, Google et Wikipédia compris. */
    private val delaiMs: Long = 15_000,
    private val delaiApprofondiMs: Long = 25_000
) {
    /** @return `null` si rien n'a été trouvé */
    suspend fun chercher(question: String, approfondie: Boolean, aujourdhui: String): Trouvaille? = withContext(Dispatchers.IO) {
        val total = if (approfondie) delaiApprofondiMs else delaiMs
        val debut = System.nanoTime()
        // Un tiers du temps reste pour Wikipédia si Google ne répond pas.
        withTimeoutOrNull(total * 2 / 3) { parGoogle(question, approfondie, aujourdhui) }
            ?: parWikipedia(question, total - (System.nanoTime() - debut) / 1_000_000)
    }

    /** Google seulement : sa réponse se dit telle quelle, sans passer par la conversation. */
    suspend fun surGoogle(question: String, aujourdhui: String, delaiMs: Long = 8_000): Trouvaille? =
        withContext(Dispatchers.IO) { withTimeoutOrNull(delaiMs) { parGoogle(question, approfondie = false, aujourdhui, dite = true) } }

    private suspend fun parGoogle(question: String, approfondie: Boolean, aujourdhui: String, dite: Boolean = false): Trouvaille? {
        if (cle.isBlank()) return null
        val corps = requete(question, approfondie, aujourdhui, dite).toString()
        val modeles = if (approfondie) MODELES_FINS else MODELES
        for (modele in modeles.filter { (EN_PANNE[it] ?: 0L) <= horloge() }) {
            val recu = StringBuilder()
            val r = try {
                // En flux : c'est la forme de l'appel qu'une annulation peut fermer.
                http.postFlux("$BASE/models/$modele:generateContent", mapOf("x-goog-api-key" to cle), corps) { recu.appendLine(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                // Réseau mauvais : les autres modèles attendraient autant pour rien.
                return null
            } catch (e: Exception) {
                continue
            }
            if (r.code !in 200..299) {
                EN_PANNE[modele] = horloge() + if (r.code >= 500) 60_000L else 15 * 60_000L
                continue
            }
            lire(recu.toString())?.let { return it }
        }
        return null
    }

    private suspend fun parWikipedia(question: String, resteMs: Long): Trouvaille? {
        // Une encyclopédie ne connaît ni les horaires, ni les prix, ni les nouvelles du jour.
        if (DU_JOUR.containsMatchIn(Phrase.normer(question))) return null
        val sujet = motsCles(question)
        if (sujet.isEmpty()) return null
        val r = abandonnable(resteMs) { http.get(wikipedia(sujet.joinToString(" "), 3), ENTETES) }?.takeIf { it.code in 200..299 } ?: return null
        // Wikipédia rend toujours quelque chose : « Mask Singer » pour un Burger King. Le titre doit parler du sujet.
        val pages = pages(r.corps).filter { p -> p.texte("extract").isNotBlank() && motsCles(p.texte("title")).any { t -> sujet.any { memeMot(it, t) } } }.take(2)
        if (pages.isEmpty()) return null
        return Trouvaille(
            "Trouvé sur Wikipédia. Si ça ne répond pas à la question, ignore-le et réponds avec ce que tu sais, sans parler de la recherche :\n" +
                pages.joinToString("\n") { "${it.texte("title")} : ${it.texte("extract").take(1_200)}" },
            pages.map { Source("${it.texte("title")} · Wikipédia", it.texte("fullurl")) }
        )
    }

    companion object {
        private const val BASE = "https://generativelanguage.googleapis.com/v1beta"

        /**
         * Avec une clé gratuite, la recherche Google ne marche plus que sur 2.5 Flash-Lite, et pour ceux qui
         * s'en servaient déjà : Google a coupé 2.5 Flash le 1er décembre 2026. Les suivants, pour une clé payante.
         */
        private val MODELES = listOf("gemini-2.5-flash-lite", "gemini-3.5-flash-lite", "gemini-3.8-flash")
        private val MODELES_FINS = listOf("gemini-2.5-flash-lite", "gemini-3.8-flash", "gemini-3.5-flash-lite")
        private val EN_PANNE = ConcurrentHashMap<String, Long>()

        /** Wikimedia demande à chaque appli de dire qui elle est. */
        val ENTETES = mapOf("User-Agent" to "Talos/1.0 (https://github.com/Niakimbo22/ASSISTANT)")

        /** @param dite la réponse sera lue telle quelle à voix haute */
        internal fun requete(question: String, approfondie: Boolean, aujourdhui: String, dite: Boolean = false): JsonObject = buildJsonObject {
            putJsonObject("systemInstruction") {
                putJsonArray("parts") {
                    add(buildJsonObject {
                        put(
                            "text",
                            "Tu fais les recherches d'un assistant vocal français. Nous sommes le $aujourdhui. Cherche toujours sur Google avant de répondre, " +
                                (if (approfondie) "fais plusieurs recherches, croise les sources et donne les nuances. " else "") +
                                "Donne en français les faits précis qui répondent à la question (noms, chiffres, dates, conditions), " +
                                (if (dite) "comme on le dirait à voix haute, en le tutoyant : une à trois phrases courtes, la réponse d'abord. "
                                else "${if (approfondie) 300 else 80} mots au plus, sans mise en forme. ") +
                                "Si les sources se contredisent ou ne répondent pas, dis-le clairement."
                        )
                    })
                }
            }
            putJsonArray("contents") {
                add(buildJsonObject {
                    put("role", "user")
                    putJsonArray("parts") { add(buildJsonObject { put("text", question) }) }
                })
            }
            putJsonArray("tools") { add(buildJsonObject { putJsonObject("google_search") {} }) }
            putJsonObject("generationConfig") { put("temperature", 0.2); put("maxOutputTokens", 2048) }
        }

        /** `null` si le modèle a répondu de tête, sans chercher : ce serait présenter une supposition comme un fait. */
        internal fun lire(corps: String): Trouvaille? {
            val candidat = lireObjet(corps)?.liste("candidates")?.firstOrNull() ?: return null
            val texte = candidat.objet("content")?.liste("parts").orEmpty()
                .filter { it.texte("thought") != "true" }.joinToString("") { it.texte("text") }.trim()
            val fond = candidat.objet("groundingMetadata") ?: return null
            val sources = fond.liste("groundingChunks").mapNotNull { it.objet("web") }
                .map { Source(it.texte("title").ifBlank { "Source" }, it.texte("uri")) }
                .filter { it.url.startsWith("https://") || it.url.startsWith("http://") }.distinctBy { it.titre }.take(6)
            if (texte.isEmpty() || sources.isEmpty()) return null
            return Trouvaille(texte, sources, fond.objet("searchEntryPoint")?.texte("renderedContent").orEmpty())
        }

        internal fun wikipedia(sujet: String, n: Int) = "https://fr.wikipedia.org/w/api.php?action=query&format=json&generator=search" +
            "&gsrsearch=${encoder(sujet)}&gsrlimit=$n&prop=pageimages%7Cextracts%7Cinfo&inprop=url&piprop=thumbnail&pithumbsize=960&exintro=1&explaintext=1&exlimit=$n"

        private val DU_JOUR = Regex(
            "\\b(?:ouverte?s?|fermee?s?|ouvrent?|ferment?|horaires?|aujourd hui|demain|ce soir|ce matin|cette semaine|en ce moment|actuel(?:le)?(?:ment)?s?|actualites?|actu|news|dernieres? (?:nouvelles?|infos?)|" +
                "prix(?! (?:nobel|goncourt|medicis|femina|renaudot))|coutent?|promo(?:tion)?s?|score|resultats? (?:du|de la|des)|meteo|trafic|bouchons?|stock|disponible)\\b"
        )

        private val VIDES = (
            "est ce que quoi quel quelle quels quelles qui quand comment pourquoi combien dans avec sans pour plus moins tres entre chez vers sont etait etre fait faire avoir peut dont cette cela leur leurs " +
                "elle elles ils nous vous mais donc comme tout tous toute toutes aussi encore depuis pendant signifie definition explique explication information informations exactement difference " +
                "premier premiere grand grande nombre annee annees date lieu the les des une sur par aux son ses mon mes ton tes pas qu il on y a en du de la le l d s c n et ou un au"
            ).split(' ').toSet()

        /** Les mots qui portent le sujet : « Qui est le maire de Grenoble ? » → maire, grenoble. */
        internal fun motsCles(t: String): List<String> = Phrase.normer(t).split(' ').filter { (it.length > 2 || it.any(Char::isDigit)) && it !in VIDES }.distinct().take(8)

        /** « trou » et « trous », mais pas « king » et « kinshasa ». */
        private fun memeMot(a: String, b: String) = a == b || a.trimEnd('s', 'x') == b.trimEnd('s', 'x')

        internal fun encoder(t: String): String = URLEncoder.encode(t.trim().take(200), "UTF-8")

        /** Les pages d'une réponse MediaWiki, dans l'ordre de pertinence. */
        internal fun pages(corps: String): List<JsonObject> = lireObjet(corps)?.objet("query")?.objet("pages")?.values.orEmpty()
            .mapNotNull { it as? JsonObject }.sortedBy { (it["index"] as? JsonPrimitive)?.intOrNull ?: 99 }
    }
}

/** Des photos libres de droits sur un sujet : celle de l'article Wikipédia, puis Wikimedia Commons. */
class ChercheurImages(private val http: TransportHttp = TransportHttp.DEFAUT) {

    suspend fun chercher(sujet: String): List<ImageWeb> = coroutineScope {
        val article = async { appel(Recherche.wikipedia(sujet, 1)).let(::deLArticle) }
        val photos = async { appel(commons(sujet)).let(::deCommons) }
        (listOfNotNull(article.await()) + photos.await()).distinctBy { fichier(it.url) }.take(MAX)
    }

    // La réponse attend les photos : elles ne doivent pas la retenir.
    private suspend fun appel(url: String): String =
        abandonnable(DELAI_MS) { http.get(url, Recherche.ENTETES).takeIf { it.code in 200..299 }?.corps }.orEmpty()

    companion object {
        private const val MAX = 5
        private const val DELAI_MS = 10_000L

        internal fun commons(sujet: String) = "https://commons.wikimedia.org/w/api.php?action=query&format=json&generator=search&gsrnamespace=6" +
            "&gsrsearch=${Recherche.encoder("$sujet filetype:bitmap")}&gsrlimit=8&prop=imageinfo&iiprop=url%7Csize%7Cmime%7Cextmetadata&iiurlwidth=960&iiextmetadatafilter=Artist%7CLicenseShortName"

        internal fun deLArticle(corps: String): ImageWeb? = Recherche.pages(corps).firstNotNullOfOrNull { p ->
            p.objet("thumbnail")?.texte("source")?.takeIf { it.startsWith("https://") }
                ?.let { ImageWeb(it, p.texte("title"), "Wikipédia", p.texte("fullurl")) }
        }

        internal fun deCommons(corps: String): List<ImageWeb> = Recherche.pages(corps).mapNotNull { p ->
            val i = p.liste("imageinfo").firstOrNull() ?: return@mapNotNull null
            val largeur = i.texte("width").toIntOrNull() ?: 0
            val hauteur = i.texte("height").toIntOrNull() ?: 0
            // Ni vignettes, ni scans tout en longueur.
            if (i.texte("mime") !in setOf("image/jpeg", "image/png", "image/webp") || largeur < 400 || hauteur < 300 || hauteur > largeur * 2) return@mapNotNull null
            val url = i.texte("thumburl").ifBlank { i.texte("url") }.takeIf { it.startsWith("https://") } ?: return@mapNotNull null
            val m = i.objet("extmetadata")
            val auteur = m?.objet("Artist")?.texte("value").orEmpty().replace(Regex("<[^>]*>"), "").replace(Regex("\\s+"), " ").trim().take(40)
            val licence = m?.objet("LicenseShortName")?.texte("value").orEmpty()
            ImageWeb(
                url, p.texte("title").substringAfter(':').substringBeforeLast('.').replace('_', ' '),
                listOf(auteur, licence).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Wikimedia Commons" }, i.texte("descriptionurl")
            )
        }

        /** Deux tailles d'une même photo n'en font qu'une. */
        private fun fichier(url: String): String = url.substringBefore('?').split('/').let { p ->
            if ("thumb" in p) p.getOrElse(p.size - 2) { url } else p.last()
        }
    }
}
