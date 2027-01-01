package com.nico.assistant.ia.savoir

import android.util.Log
import com.nico.assistant.core.moteur.Phrase
import com.nico.assistant.ia.gemini.TransportHttp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import java.net.URLEncoder
import java.time.LocalDateTime
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Un point sur la carte. [commune] : où c'est, dit simplement. */
data class Point(val lat: Double, val lon: Double, val commune: String = "") {

    fun metres(autre: Point): Double {
        val a = sin(Math.toRadians(autre.lat - lat) / 2).pow(2) +
            cos(Math.toRadians(lat)) * cos(Math.toRadians(autre.lat)) * sin(Math.toRadians(autre.lon - lon) / 2).pow(2)
        return 2 * 6_371_000 * asin(sqrt(a))
    }
}

data class Endroit(val nom: String, val ou: Point, val adresse: String, val metres: Double, val horaires: String, val telephone: String, /** Un magasin, plutôt qu'un restaurant ou un service. */ val magasin: Boolean = false) {
    val distance: String
        get() = if (metres < 950) "${((metres / 50).roundToInt() * 50).coerceAtLeast(50)} m" else "%.1f km".format(Locale.FRANCE, metres / 1000).replace(",0 ", " ")
}

/**
 * Les commerces et services autour d'un point, avec leurs horaires. Données d'OpenStreetMap, par
 * l'API publique Overpass : gratuite et sans clé, contrairement à la recherche Google de Gemini.
 */
class LieuxProches(
    private val http: TransportHttp = TransportHttp.DEFAUT,
    /** L'adresse d'un point, quand la fiche ne la donne pas. */
    private val adresseDe: suspend (Point) -> String? = { null },
    /** Un serveur muet : on demande aussi au suivant. */
    private val relaisMs: Long = 3_500,
    private val reessaiMs: Long = 1_500,
    private val journal: (String) -> Unit = { Log.w(TAG, it) }
) {

    /** @return `null` si aucun serveur n'a répondu, vide s'il n'y a rien autour */
    suspend fun chercher(quoi: String, ici: Point): List<Endroit>? = withContext(Dispatchers.IO) { withTimeoutOrNull(DELAI_MS) { autour(quoi, ici) } }

    private suspend fun autour(quoi: String, ici: Point): List<Endroit>? {
        val cible = Cible.lire(quoi) ?: return emptyList()
        var trouves: List<Endroit>? = null
        for (rayon in cible.rayons) {
            val requete = requete(cible, ici, rayon)
            // Ces serveurs publics refusent parfois une demande, puis acceptent la même juste après.
            val corps = demander(requete) ?: run {
                delay(reessaiMs)
                demander(requete)
            } ?: break
            trouves = lire(corps, ici, cible.nom)
            if (trouves.size >= cible.assez) break
        }
        return trouves?.take(MAX)?.map { e -> if (e.adresse.isNotBlank()) e else e.copy(adresse = adresseDe(e.ou).orEmpty()) }
    }

    /** Le premier serveur qui répond gagne. */
    private suspend fun demander(requete: String): String? = coroutineScope {
        val gagnant = CompletableDeferred<String?>()
        val essais = mutableListOf<Job>()
        SERVEURS.forEach { serveur ->
            val precedent = essais.lastOrNull()
            essais += launch {
                // En panne, on passe au suivant tout de suite ; muet, au bout d'un moment.
                if (precedent != null) withTimeoutOrNull(relaisMs) { precedent.join() }
                if (gagnant.isCompleted) return@launch
                val corps = abandonnable(APPEL_MS) {
                    try {
                        val r = http.get("$serveur?data=${URLEncoder.encode(requete, "UTF-8")}", Recherche.ENTETES)
                        if (r.code !in 200..299) journal("$serveur : refus ${r.code}")
                        r.corps.takeIf { r.code in 200..299 }
                    } catch (e: Exception) {
                        journal("$serveur : $e")
                        null
                    }
                }
                // Surchargé, Overpass répond parfois « 200 » avec une remarque et une liste vide.
                if (corps != null && lireObjet(corps)?.let { it["elements"] != null && "error" !in it.texte("remark") } == true) gagnant.complete(corps)
            }
        }
        val fin = launch { essais.joinAll() }
        select {
            gagnant.onAwait { it }
            fin.onJoin { if (gagnant.isCompleted) gagnant.await() else null }
        }.also {
            essais.forEach { it.cancel() }
            fin.cancel()
        }
    }

    /** Ce qu'il cherche : une enseigne (par son nom) ou une sorte de commerce (par ses étiquettes). */
    internal class Cible(val filtres: List<String>, val rayons: List<Int>, val assez: Int, /** L'enseigne cherchée ; vide pour une sorte de commerce. */ val nom: String = "") {
        companion object {
            fun lire(quoi: String): Cible? {
                val n = Phrase.normer(quoi).replace(Regex("^(?:(?:le|la|les|l|un|une|des|du|de|d) )+"), "")
                    .replace(Regex(" (?:(?:le|la) plus proches?|(?:pres|proche|a cote) (?:de )?(?:d ici|moi|chez moi)?|du coin|ouverte?s?|dans le coin)$"), "").trim()
                if (n.isEmpty()) return null
                SORTES.firstOrNull { it.first.matches(n) }?.let { return Cible(it.second, listOf(1_500, 6_000, 25_000), 3) }
                val nom = SURNOMS.entries.firstOrNull { it.key.matches(n) }?.value ?: n
                return Cible(listOf("[~\"^(name|brand)$\"~\"${motif(nom)}\",i][~\"^(amenity|shop|leisure|tourism|office|craft|healthcare|railway)$\"~\".\"]"), listOf(10_000, 40_000), 1, nom)
            }

            /**
             * « burger king » trouve « Burger-King ». Le texte vient de la voix et part dans une
             * requête : seuls lettres et chiffres passent.
             */
            private fun motif(n: String): String = n.map { c ->
                when (c) {
                    'a' -> "(a|à|â|À|Â)"
                    'c' -> "(c|ç|Ç)"
                    'e' -> "(e|é|è|ê|ë|É|È|Ê)"
                    'i' -> "(i|î|ï|Î)"
                    'o' -> "(o|ô|ö|Ô)"
                    'u' -> "(u|ù|û|ü)"
                    else -> if (c.isLetterOrDigit()) c.toString() else ".?.?"
                }
            }.joinToString("")

            private val SURNOMS = mapOf(
                Regex("(?:mc|mac) ?do(?:nald(?: ?s)?)?") to "mc donald",
                Regex("bk") to "burger king",
                Regex("inter") to "intermarche",
                Regex("decath") to "decathlon"
            )

            private fun s(motif: String, vararg filtres: String) = Regex(motif) to filtres.toList()
            private fun cuisine(motif: String, valeur: String) = s("(?:restos?|restaurants?|resto|fast ?food)? ?(?:$motif)", "[amenity~\"^(restaurant|fast_food)$\"][cuisine~\"$valeur\",i]")

            private val SORTES: List<Pair<Regex, List<String>>> = listOf(
                s("pharmacies?(?: de garde)?", "[amenity=pharmacy]"),
                s("boulangeries?|pain", "[shop=bakery]"),
                s("patisseries?", "[shop~\"^(pastry|bakery)$\"]"),
                s("supermarches?|magasins? d alimentation|courses", "[shop=supermarket]"),
                s("superettes?|epiceries?", "[shop~\"^(convenience|supermarket)$\"]"),
                s("fast ?foods?", "[amenity=fast_food]"),
                s("restos?|restaurants?", "[amenity=restaurant]"),
                cuisine("kebabs?|tacos", "kebab|tacos|turkish"),
                cuisine("pizzas?|pizzerias?|italiens?", "pizza|italian"),
                cuisine("burgers?|hamburgers?", "burger"),
                cuisine("sushis?|japonais", "sushi|japanese"),
                cuisine("chinois|asiatiques?", "chinese|asian"),
                cuisine("indiens?", "indian"),
                s("cafes?", "[amenity=cafe]"),
                s("bars?|pubs?", "[amenity~\"^(bar|pub)$\"]"),
                s("stations? ?(?:service|essence)?|essence|pompes?(?: a essence)?", "[amenity=fuel]"),
                s("bornes?(?: de recharge)?", "[amenity=charging_station]"),
                s("distributeurs?(?: de billets?)?|dab|retrait", "[amenity=atm]", "[amenity=bank][atm=yes]"),
                s("banques?", "[amenity=bank]"),
                s("postes?|bureaux? de poste", "[amenity=post_office]"),
                s("hopita(?:l|ux)|urgences?", "[amenity=hospital]"),
                s("medecins?|docteurs?|generalistes?", "[amenity=doctors]"),
                s("dentistes?", "[amenity=dentist]"),
                s("veterinaires?|veto", "[amenity=veterinary]"),
                s("opticiens?", "[shop=optician]"),
                s("coiffeurs?|barbiers?|salons? de coiffure", "[shop=hairdresser]"),
                s("(?:bureaux? de )?tabacs?", "[shop=tobacco]", "[tobacco=yes]"),
                s("gares?", "[railway=station]"),
                s("parkings?", "[amenity=parking]"),
                s("toilettes?|wc", "[amenity=toilets]"),
                s("cinemas?|cine", "[amenity=cinema]"),
                s("salles? de sport|gym|muscu(?:lation)?", "[leisure=fitness_centre]"),
                s("piscines?", "[leisure=sports_centre][sport=swimming]", "[leisure=water_park]"),
                s("parcs?", "[leisure=park][name]"),
                s("hotels?", "[tourism=hotel]"),
                s("fleuristes?", "[shop=florist]"),
                s("librairies?", "[shop=books]"),
                s("bibliotheques?|mediatheques?", "[amenity=library]"),
                s("bricolage|magasins? de bricolage", "[shop~\"^(doityourself|hardware)$\"]"),
                s("garages?|garagistes?", "[shop=car_repair]"),
                s("laveries?", "[shop=laundry]"),
                s("lavages?(?: auto)?", "[amenity=car_wash]"),
                s("marches?", "[amenity=marketplace]"),
                s("police|commissariats?|gendarmeries?", "[amenity=police]")
            )
        }
    }

    companion object {
        private val SERVEURS = listOf("https://overpass-api.de/api/interpreter", "https://overpass.private.coffee/api/interpreter")
        private const val TAG = "NICO_LIEUX"
        private const val DELAI_MS = 16_000L
        private const val APPEL_MS = 9_000L
        private const val MAX = 4

        /** Ce qui porte le nom d'un magasin sans en être un. */
        private val ANNEXES = setOf("parking", "parking_entrance", "parking_space", "charging_station", "bicycle_parking", "recycling", "vending_machine", "atm", "shelter", "car_wash")

        /** Arrondi à une centaine de mètres : bien assez pour trier, et le serveur n'a pas à savoir mieux. */
        internal fun requete(cible: Cible, ici: Point, rayon: Int): String {
            val autour = "around:$rayon,%.3f,%.3f".format(Locale.US, ici.lat, ici.lon)
            return "[out:json][timeout:8];(${cible.filtres.joinToString("") { "nwr($autour)$it;" }});out tags center 250;"
        }

        internal fun requete(quoi: String, ici: Point): String? = Cible.lire(quoi)?.let { requete(it, ici, it.rayons.first()) }

        /** Un élément de la carte, le temps du tri. */
        private class Trouve(val endroit: Endroit, val sorte: String, val enseigne: Boolean)

        /** « E.Leclerc » est bien un Leclerc ; « Pharmacie Leclerc Le Goffic », non. */
        private fun enseigne(t: JsonObject, nom: String): Boolean {
            if (nom.isEmpty()) return false
            fun colle(x: String) = Phrase.normer(x).replace(" ", "")
            return colle(nom).let { n -> n in colle(t.texte("brand")) || n == colle(t.texte("name")) }
        }

        /** @param nom l'enseigne cherchée, pour écarter ses homonymes */
        internal fun lire(corps: String, ici: Point, nom: String = ""): List<Endroit> = lireObjet(corps)?.liste("elements").orEmpty().mapNotNull { e ->
            val t = e.objet("tags") ?: return@mapNotNull null
            val centre = e.objet("center") ?: e
            val ou = Point(centre.texte("lat").toDoubleOrNull() ?: return@mapNotNull null, centre.texte("lon").toDoubleOrNull() ?: return@mapNotNull null)
            if (t.keys.any { it.startsWith("disused:") || it.startsWith("abandoned:") } && "amenity" !in t && "shop" !in t) return@mapNotNull null
            val titre = t.texte("name").ifBlank { t.texte("brand") }.ifBlank { t.texte("operator") }
            val telephone = t.texte("phone").ifBlank { t.texte("contact:phone") }.substringBefore(';').trim()
            Trouve(Endroit(titre.ifBlank { "Sans nom" }, ou, adresse(t), ici.metres(ou), t.texte("opening_hours"), telephone, magasin = "shop" in t), t.texte("amenity"), enseigne(t, nom))
        }.let { tous ->
            // Le parking d'un Leclerc ne passe pas pour le magasin, sauf si c'est un parking qu'on cherche.
            val vrais = tous.filter { it.sorte !in ANNEXES }.ifEmpty { tous }.let { l -> l.filter { it.enseigne }.ifEmpty { l } }.map { it.endroit }.sortedBy { it.metres }
            vrais.filterIndexed { i, e -> vrais.take(i).none { it.nom.equals(e.nom, ignoreCase = true) && it.ou.metres(e.ou) < 120 } }
        }

        private fun adresse(t: JsonObject): String {
            val rue = listOf(t.texte("addr:housenumber"), t.texte("addr:street")).filter { it.isNotBlank() }.joinToString(" ")
            return listOf(rue, t.texte("addr:city")).filter { it.isNotBlank() }.joinToString(", ").takeIf { t.texte("addr:city").isNotBlank() }.orEmpty()
        }

        /**
         * Pour le cerveau : tout est déjà calculé, il n'a plus qu'à le dire.
         *
         * Un jour férié, des horaires habituels ne disent pas si c'est ouvert : il ne les voit donc pas.
         * Prévenu que « ce n'est pas garanti », il répondait quand même « oui, c'est ouvert ».
         * @param maps ce que Google Maps en dit à l'instant
         */
        fun enTexte(quoi: String, endroits: List<Endroit>, ici: Point, maintenant: LocalDateTime, maps: String? = null): String = buildString {
            val ferie = JoursFeries.nom(maintenant.toLocalDate())

            appendLine("« $quoi » autour de lui${if (ici.commune.isBlank()) "" else ", à ${ici.commune}"}, du plus proche au plus loin, à vol d'oiseau :")
            val lus = endroits.map { Horaires.lire(it.horaires) }
            endroits.forEachIndexed { i, e ->
                append("${i + 1}. ${e.nom}")
                if (e.adresse.isNotBlank()) append(", ${e.adresse}")
                append(", à environ ${e.distance} : ")
                append(if (ferie != null && lus[i]?.etat(maintenant)?.surs != true) (if (e.magasin && JoursFeries.toutFerme(maintenant.toLocalDate())) "sans doute fermé aujourd'hui" else "horaires d'aujourd'hui inconnus") else lus[i]?.enTexte(maintenant) ?: if (e.horaires.isBlank()) "horaires inconnus" else "horaires notés « ${e.horaires.take(120)} »")
                if (e.telephone.isNotBlank()) append(" ; téléphone ${e.telephone}")
                appendLine(".")
            }
            if (maps != null) appendLine("Google Maps, lu à l'instant. C'est lui qui a raison s'il dit autre chose que la liste :\n$maps")
            else if (ferie != null && lus.any { it?.etat(maintenant)?.surs != true }) appendLine(
                "Aujourd'hui c'est férié ($ferie). Ne dis jamais que c'est ouvert sans preuve ici. Dis franchement ce que tu sais : « Sans doute fermé, c'est $ferie », ou « Je n'ai pas ses horaires d'aujourd'hui, c'est $ferie ». Puis : « Touche sa fiche en dessous pour vérifier. »"
            )
            append("Réponds d'abord pour le plus proche : sa rue ou sa ville, et sa distance. Les autres, seulement si le premier est fermé ou s'il en veut plusieurs. N'ajoute aucun horaire que tu ne vois pas ici.")
        }

        /** @param maps les fiches que Google Maps a citées ; sinon, de quoi ouvrir celle du plus proche, horaires compris */
        fun sources(endroits: List<Endroit>, maps: List<Source> = emptyList()): List<Source> = maps.ifEmpty {
            endroits.take(1).map { Source("Fiche de ${it.nom} · Google Maps", "https://www.google.com/maps/search/?api=1&query=${URLEncoder.encode("${it.nom} ${it.adresse}".trim(), "UTF-8")}") }
        } + endroits.map {
            Source("${it.nom} · ${it.distance}", "https://www.google.com/maps/dir/?api=1&destination=%.6f,%.6f".format(Locale.US, it.ou.lat, it.ou.lon))
        } + Source("© OpenStreetMap", "https://www.openstreetmap.org/copyright")
    }
}
