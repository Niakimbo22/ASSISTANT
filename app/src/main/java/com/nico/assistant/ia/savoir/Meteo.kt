package com.nico.assistant.ia.savoir

import com.nico.assistant.core.matching.TextNormalizer
import com.nico.assistant.ia.gemini.TransportHttp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

data class HeureMeteo(val heure: String, val temperature: Int, val code: Int, val jour: Boolean, val pluie: Int)
data class JourMeteo(val nom: String, val code: Int, val min: Int, val max: Int, val pluie: Int)

/** De quoi dessiner une carte Brume : fournie par Brume, ou par Open-Meteo quand elle n'est pas là. */
data class DonneesMeteo(
    val lieu: String,
    val temperature: Int,
    val ressenti: Int,
    val code: Int,
    val jour: Boolean,
    val heures: List<HeureMeteo>,
    val jours: List<JourMeteo>,
    /** Le jour demandé dans [jours], 0 pour aujourd'hui. */
    val choisi: Int = 0,
    /** Toucher la carte en grand peut ouvrir Brume. */
    val deBrume: Boolean = false
) {
    /** Pour le cerveau : tout ce qu'il faut pour répondre à la question posée. */
    fun enTexte(): String = "Météo à $lieu. Maintenant : $temperature degrés, ressenti $ressenti, ${Ciel.deCode(code).libelle(jour).lowercase()}. " +
        "Prochaines heures : ${heures.joinToString(", ") { "${it.heure} ${it.temperature}°, ${Ciel.deCode(it.code).libelle(it.jour).lowercase()}, pluie ${it.pluie} %" }}. " +
        "Jours : ${jours.joinToString(", ") { "${it.nom} ${it.min} à ${it.max}°, ${Ciel.deCode(it.code).libelle.lowercase()}, pluie ${it.pluie} %" }}."

    companion object {
        /** Le format envoyé par Brume (`FournisseurTalos`, dépôt NC.OS). */
        fun deBrume(corps: String): DonneesMeteo? = runCatching {
            val o = lireObjet(corps) ?: return null
            fun JsonObject.n(cle: String) = texte(cle).toDouble().roundToInt()
            DonneesMeteo(
                o.texte("lieu"), o.n("temp"), o.n("ressenti"), o.n("code"), o.texte("jour") == "true",
                o.liste("heures").map { HeureMeteo(it.texte("h"), it.n("t"), it.n("code"), it.texte("jour") == "true", it.n("pluie")) },
                o.liste("jours").map { JourMeteo(it.texte("j"), it.n("code"), it.n("min"), it.n("max"), it.n("pluie")) },
                o.texte("choisi").toIntOrNull() ?: 0, deBrume = true
            )
        }.getOrNull()

        /** Brume pas encore à jour : sa phrase suffit à dessiner le ciel et la température. */
        fun dePhrase(phrase: String, heure: Int): DonneesMeteo? {
            val p = TextNormalizer.normalize(phrase)
            val fait = Regex("il fait (moins )?(\\d+) degres").find(p)
            val entre = Regex("de (moins )?(\\d+) a (moins )?(\\d+) degres").find(p)
            fun n(moins: String, v: String) = if (moins.isEmpty()) v.toInt() else -v.toInt()
            val t = fait?.let { n(it.groupValues[1], it.groupValues[2]) } ?: entre?.let { n(it.groupValues[3], it.groupValues[4]) } ?: return null
            val ressenti = Regex("ressenti (moins )?(\\d+)").find(p)?.let { n(it.groupValues[1], it.groupValues[2]) } ?: t
            // Le premier temps cité est celui qui vient.
            val code = MOTS.mapNotNull { (mot, code) -> p.indexOf(mot).takeIf { it >= 0 }?.let { it to code } }.minByOrNull { it.first }?.second ?: 2
            val lieu = Regex(" à ([A-ZÀ-Ý][\\p{L}' -]+?)[,.]").find(phrase)?.groupValues?.get(1) ?: "Ta position"
            return DonneesMeteo(lieu, t, ressenti, code, fait == null || heure in 8..18, emptyList(), emptyList(), deBrume = true)
        }

        private val MOTS = listOf(
            "orage" to 95, "neige" to 73, "averse" to 80, "forte pluie" to 65, "bruine" to 51, "pluie" to 61, "brouillard" to 45,
            "couvert" to 3, "nuage" to 2, "eclaircie" to 1, "soleil" to 0, "ensoleille" to 0, "degage" to 0
        )

        /** Réponse d'Open-Meteo, avec les paramètres de [MeteoWeb]. */
        internal fun dOpenMeteo(corps: String, lieu: String): DonneesMeteo? = runCatching {
            val o = lireObjet(corps) ?: return null
            val a = o.objet("current")!!
            val h = o.objet("hourly")!!
            val j = o.objet("daily")!!
            fun JsonObject.col(cle: String) = (this[cle] as JsonArray).map { (it as? JsonPrimitive)?.contentOrNull }
            fun List<String?>.n(i: Int) = getOrNull(i)?.toDoubleOrNull()?.roundToInt() ?: 0
            val th = h.col("temperature_2m"); val ch = h.col("weather_code"); val ph = h.col("precipitation_probability"); val dh = h.col("is_day")
            val mi = j.col("temperature_2m_min"); val ma = j.col("temperature_2m_max"); val cj = j.col("weather_code"); val pj = j.col("precipitation_probability_max")
            DonneesMeteo(
                lieu, a.texte("temperature_2m").toDouble().roundToInt(), a.texte("apparent_temperature").toDouble().roundToInt(),
                a.texte("weather_code").toDouble().roundToInt(), a.texte("is_day") == "1",
                h.col("time").mapIndexed { i, t -> HeureMeteo(if (i == 0) "Maint." else "${t!!.substring(11, 13).toInt()} h", th.n(i), ch.n(i), dh.getOrNull(i) == "1", ph.n(i)) },
                j.col("time").mapIndexed { i, t -> JourMeteo(nomJour(LocalDate.parse(t), i), cj.n(i), mi.n(i), ma.n(i), pj.n(i)) }
            )
        }.getOrNull()

        private fun nomJour(d: LocalDate, i: Int) = if (i == 0) "Auj." else d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.FRENCH)
    }
}

/** La météo sans Brume, pour ceux qui n'ont que Talos. Open-Meteo, gratuit et sans clé. */
class MeteoWeb(private val http: TransportHttp = TransportHttp.DEFAUT) {

    /** @return `null` si la ville est inconnue ou Internet absent */
    suspend fun pour(ville: String): DonneesMeteo? = abandonnable(DELAI_MS) {
        val lieu = lireObjet(http.get("https://geocoding-api.open-meteo.com/v1/search?count=1&language=fr&name=${Recherche.encoder(ville)}", emptyMap()).corps)
            ?.liste("results")?.firstOrNull() ?: return@abandonnable null
        previsions(lieu.texte("latitude"), lieu.texte("longitude"), lieu.texte("name"))
    }

    /** Là où il est, sans demander la ville. */
    suspend fun ici(p: Point): DonneesMeteo? = abandonnable(DELAI_MS) {
        previsions("%.2f".format(Locale.US, p.lat), "%.2f".format(Locale.US, p.lon), p.commune.ifBlank { "Ta position" })
    }

    private fun previsions(lat: String, lon: String, nom: String): DonneesMeteo? {
        val r = http.get(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&timezone=auto" +
                "&current=temperature_2m,apparent_temperature,weather_code,is_day&hourly=temperature_2m,weather_code,precipitation_probability,is_day&forecast_hours=12" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max&forecast_days=7",
            emptyMap()
        )
        return DonneesMeteo.dOpenMeteo(r.corps, nom)
    }

    /** Les coordonnées d'une ville citée. */
    suspend fun ville(nom: String): Point? = abandonnable(DELAI_MS) {
        lireObjet(http.get("https://geocoding-api.open-meteo.com/v1/search?count=1&language=fr&name=${Recherche.encoder(nom)}", emptyMap()).corps)
            ?.liste("results")?.firstOrNull()?.let { Point(it.texte("latitude").toDouble(), it.texte("longitude").toDouble(), it.texte("name")) }
    }

    private companion object {
        /** Les deux appels ensemble : au-delà, mieux vaut dire qu'Internet ne répond pas. */
        const val DELAI_MS = 15_000L
    }
}

/** Les conditions de Brume, mêmes noms et mêmes codes. */
enum class Ciel(val libelle: String) {
    Degage("Ensoleillé"), PeuNuageux("Éclaircies"), Nuageux("Nuageux"), Couvert("Couvert"), Brouillard("Brouillard"), Bruine("Bruine"),
    Pluie("Pluie"), FortePluie("Forte pluie"), Averses("Averses"), PluieVerglacante("Pluie verglaçante"), Neige("Neige"),
    AversesNeige("Averses de neige"), Orage("Orage"), OrageGrele("Orage et grêle");

    fun libelle(jour: Boolean): String = if (!jour && this == Degage) "Dégagé" else libelle

    companion object {
        /** Codes WMO d'Open-Meteo. */
        fun deCode(code: Int): Ciel = when (code) {
            0 -> Degage
            1 -> PeuNuageux
            2 -> Nuageux
            3 -> Couvert
            45, 48 -> Brouillard
            51, 53, 55 -> Bruine
            56, 57, 66, 67 -> PluieVerglacante
            61, 63 -> Pluie
            65 -> FortePluie
            80, 81, 82 -> Averses
            71, 73, 75, 77 -> Neige
            85, 86 -> AversesNeige
            95 -> Orage
            96, 99 -> OrageGrele
            else -> Nuageux
        }
    }
}
