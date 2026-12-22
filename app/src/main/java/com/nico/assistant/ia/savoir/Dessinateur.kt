package com.nico.assistant.ia.savoir

import com.nico.assistant.ia.ModeGemini
import com.nico.assistant.ia.gemini.CerveauGemini
import com.nico.assistant.ia.gemini.TransportHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

/**
 * Dessine un schéma pour expliquer : triangle de Pythagore, cycle de l'eau, courbe… Un autre
 * appel à Gemini écrit le dessin en SVG pendant que Talos commence à parler.
 */
object Dessinateur {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val numero = AtomicLong(System.currentTimeMillis())
    private var enCours: Job? = null

    fun dessiner(cle: String, titre: String, description: String, http: TransportHttp = TransportHttp.DEFAUT) {
        val id = numero.incrementAndGet()
        Cartes.montrer(Carte.Schema(id, titre))
        enCours = scope.launch {
            val svg = withTimeoutOrNull(DELAI_MS) {
                runCatching {
                    // Le modèle le plus malin d'abord : un schéma faux est pire que pas de schéma.
                    val ordre = ModeGemini.MALIN.ordre
                    CerveauGemini(cle, ordre.first(), http, ordre.drop(1)).ouvrir(CONSIGNES, emptyList())
                        .envoyer("Titre : $titre\nÀ dessiner : $description").texte
                }.getOrNull()
            }
            Cartes.dessine(id, svg?.let(::extraire))
        }
    }

    /** Le dessin seul, sans rien qui puisse s'exécuter ou appeler Internet. `null` s'il est inutilisable. */
    internal fun extraire(texte: String): String? {
        val debut = texte.indexOf("<svg")
        val fin = texte.lastIndexOf("</svg>")
        if (debut < 0 || fin < debut) return null
        val svg = texte.substring(debut, fin + 6)
            .replace(Regex("<(script|foreignObject|iframe|image|style)\\b.*?</\\1>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "")
            .replace(Regex("<(script|foreignObject|iframe|image|a)\\b[^>]*/?>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\son\\w+\\s*=\\s*(\"[^\"]*\"|'[^']*')", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s(xlink:)?href\\s*=\\s*(\"(?!#)[^\"]*\"|'(?!#)[^']*')", RegexOption.IGNORE_CASE), "")
        return svg.takeIf { Regex("viewBox\\s*=").containsMatchIn(it.substringBefore('>')) }
    }

    /** Hauteur sur largeur, d'après le `viewBox`. */
    fun proportions(svg: String): Float {
        val b = Regex("viewBox\\s*=\\s*[\"']([^\"']+)").find(svg)?.groupValues?.get(1)?.trim()?.split(Regex("[\\s,]+"))?.mapNotNull { it.toFloatOrNull() }
        return if (b == null || b.size != 4 || b[2] <= 0f || b[3] <= 0f) 0.7f else (b[3] / b[2]).coerceIn(0.3f, 1.3f)
    }

    private const val DELAI_MS = 45_000L

    private const val CONSIGNES = "Tu dessines des schémas pédagogiques en SVG pour un petit écran de téléphone. Réponds uniquement par le code SVG, sans rien autour.\n" +
        "- viewBox=\"0 0 360 H\", H entre 160 et 340 selon le besoin, fond transparent, marge de 14 sur les bords, rien ne dépasse.\n" +
        "- Exact avant tout : proportions, angles, valeurs et sens des flèches justes. Vérifie chaque coordonnée.\n" +
        "- Textes et traits principaux en currentColor (le fond peut être clair ou sombre). Accents parmi #0A84FF, #FF9F0A, #30B25A, #FF453A, #BF5AF2, #32ADE6, avec fill-opacity 0.18 pour les surfaces.\n" +
        "- Traits de 2 à 3, bouts et angles arrondis. Textes en français, courts, font-family=\"sans-serif\", font-size de 13 à 18, jamais superposés ni posés sur un trait.\n" +
        "- Écris les formules en texte simple (a² + b² = c²), les plus importantes en font-weight=\"700\".\n" +
        "- Style épuré et moderne, peu d'éléments. Attributs directement sur les éléments : ni style, ni script, ni image, ni lien."
}
