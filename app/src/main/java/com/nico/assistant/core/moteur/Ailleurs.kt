package com.nico.assistant.core.moteur

import java.time.Instant as Moment
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * « Quelle heure est-il à Tokyo ? », « combien d'heures de décalage avec New York ? » : le téléphone
 * connaît les fuseaux et l'heure d'été de chaque pays, sans Internet et sans se tromper.
 *
 * Même méthode que [QuestionsSimples] : un lieu, un signe de question, et rien d'autre que des mots connus.
 */
internal object Ailleurs {

    private class Lieu(val dit: String, val zones: List<Pair<String, String>>, val place: IntRange)

    /** @param ici le fuseau du téléphone */
    fun repondre(p: Phrase, maintenant: Long, ici: ZoneId = ZoneId.systemDefault()): String? {
        val n = p.norme
        if (n.count { it == ' ' } >= MAX_MOTS || !SIGNE.containsMatchIn(n)) return null
        val a = trouver(p, 0) ?: return null
        val b = trouver(p, a.place.last + 1)
        val reste = (if (b == null) n.removeRange(a.place) else n.removeRange(b.place).removeRange(a.place)).split(' ').filter { it.isNotEmpty() }
        if (reste.any { it !in CONNUS }) return null
        val moment = Moment.ofEpochMilli(maintenant)
        return when {
            "decalage" in reste -> {
                if (a.zones.size > 1 || (b?.zones?.size ?: 1) > 1) return null
                decalage(a, b, moment, ici)
            }
            b == null -> heure(a, moment.atZone(ici))
            else -> null
        }
    }

    private fun heure(l: Lieu, ici: ZonedDateTime): String {
        val (premiere, zone) = l.zones.first()
        val la = ici.withZoneSameInstant(ZoneId.of(zone))
        if (l.zones.size > 1) return "${l.dit.replaceFirstChar { it.uppercase() }}, ça dépend : " + l.zones.joinToString(", ") { (ville, z) -> "${dire(ici.withZoneSameInstant(ZoneId.of(z)))} à $ville" } + "."
        val jour = when {
            la.toLocalDate() > ici.toLocalDate() -> ", et on est déjà ${JOURS[la.dayOfWeek.value - 1]}"
            la.toLocalDate() < ici.toLocalDate() -> ", et on est encore ${JOURS[la.dayOfWeek.value - 1]}"
            else -> ""
        }
        return "Il est ${dire(la)} ${l.dit.ifEmpty { "à $premiere" }}$jour."
    }

    private fun decalage(a: Lieu, b: Lieu?, moment: Moment, ici: ZoneId): String {
        fun minutes(z: ZoneId) = z.rules.getOffset(moment).totalSeconds / 60
        val zoneA = ZoneId.of(a.zones.first().second)
        // « entre Paris et Tokyo » : de combien Tokyo est en avance sur Paris.
        val ecart = if (b == null) minutes(zoneA) - minutes(ici) else minutes(ZoneId.of(b.zones.first().second)) - minutes(zoneA)
        val sujet = (b ?: a).dit.replaceFirstChar { it.uppercase() }
        val reference = if (b == null) "qu'ici" else "qu'${a.dit}"
        if (ecart == 0) return "$sujet, il est la même heure $reference."
        val h = Math.abs(ecart) / 60
        val m = Math.abs(ecart) % 60
        val duree = listOfNotNull("$h heure${if (h > 1) "s" else ""}".takeIf { h > 0 }, "$m".takeIf { m > 0 && h > 0 } ?: "$m minutes".takeIf { m > 0 }).joinToString(" ")
        return "$sujet, c'est $duree de ${if (ecart > 0) "plus" else "moins"} $reference."
    }

    private fun dire(t: ZonedDateTime) = Quantites.direHeure(t.hour * 60 + t.minute)

    /** Le premier lieu connu à partir de [debut], avec sa préposition : « au Japon », « à Los Angeles ». */
    private fun trouver(p: Phrase, debut: Int): Lieu? {
        if (debut >= p.norme.length) return null
        val m = LIEU.find(p.norme, debut) ?: return null
        val nom = m.groupValues[2]
        // « Quelle est l'heure de la réunion » : celle du travail.
        if (nom == "reunion" && m.groupValues[1].trim() != "a la") return null
        val zones = ZONES.getValue(nom)
        val avant = m.groupValues[1].trim()
        val ecrit = p.sous(m.groups[2]!!.range).brut().split(' ').joinToString(" ") { mot -> if (Phrase.normer(mot) in PETITS) mot.lowercase() else mot.replaceFirstChar { it.uppercase() } }
        val prep = avant.substringBefore(' ')
        val dit = when {
            prep in setOf("a", "au", "aux", "en") -> "${if (prep == "a") "à" else prep}${when { avant.endsWith(" la") -> " la "; avant.endsWith(" l") -> " l'"; else -> " " }}$ecrit"
            // « entre Paris et Tokyo », « avec le Japon », « l'heure de Montréal »
            nom in PAYS -> "${PAYS.getValue(nom)} $ecrit"
            else -> "à $ecrit"
        }
        return Lieu(dit, zones, m.range)
    }

    private const val MAX_MOTS = 18
    private val PETITS = setOf("de", "du", "des", "la", "le", "les", "et", "d", "l", "sud", "nord", "ile")
    private val JOURS = listOf("lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi", "dimanche")

    /** Pas « à quelle heure » : il demande quand, pas l'heure qu'il est. */
    private val SIGNE = Regex("\\b(?:(?<!\\ba )quelle heure|l heure|decalage)\\b")
    private val CONNUS = (
        "quelle quel quoi combien heure heures est il elle a au aux en sur de d du la le l les c ce ca qu que y t on ici nous avec entre et par rapport donne donnes moi dis dire me sais tu peux " +
            "montre maintenant actuellement actuelle exactement juste moment bas locale decalage horaire horaires plus vers alors deja"
        ).split(' ').toSet()

    /** Une ligne par fuseau. Les pays qui en ont plusieurs sont dans [PLUSIEURS]. */
    private val TABLE = """
        Europe/Paris=france paris lyon marseille lille nice toulouse bordeaux nantes strasbourg grenoble rennes montpellier monaco corse
        Europe/London=royaume_uni grande_bretagne angleterre ecosse pays_de_galles londres manchester liverpool edimbourg glasgow
        Europe/Dublin=irlande dublin
        Europe/Lisbon=portugal lisbonne porto
        Atlantic/Azores=acores
        Atlantic/Canary=canaries tenerife
        Europe/Madrid=espagne madrid barcelone seville valencia ibiza majorque andorre
        Europe/Brussels=belgique bruxelles liege anvers
        Europe/Luxembourg=luxembourg
        Europe/Amsterdam=pays_bas hollande amsterdam rotterdam
        Europe/Berlin=allemagne berlin munich francfort hambourg cologne
        Europe/Zurich=suisse geneve zurich lausanne berne
        Europe/Rome=italie rome milan naples venise turin florence sicile sardaigne
        Europe/Vienna=autriche vienne
        Europe/Prague=republique_tcheque tchequie prague
        Europe/Warsaw=pologne varsovie cracovie
        Europe/Budapest=hongrie budapest
        Europe/Stockholm=suede stockholm
        Europe/Oslo=norvege oslo
        Europe/Copenhagen=danemark copenhague
        Europe/Helsinki=finlande helsinki laponie
        Europe/Athens=grece athenes crete
        Europe/Bucharest=roumanie bucarest
        Europe/Sofia=bulgarie sofia
        Europe/Belgrade=serbie belgrade
        Europe/Zagreb=croatie zagreb
        Europe/Tirane=albanie tirana
        Europe/Kiev=ukraine kiev kyiv
        Europe/Istanbul=turquie istanbul ankara antalya
        Europe/Moscow=moscou saint_petersbourg
        Asia/Vladivostok=vladivostok
        Europe/Malta=malte
        Atlantic/Reykjavik=islande reykjavik
        Africa/Casablanca=maroc casablanca rabat marrakech tanger agadir fes
        Africa/Algiers=algerie alger oran
        Africa/Tunis=tunisie tunis djerba
        Africa/Tripoli=libye tripoli
        Africa/Cairo=egypte le_caire caire
        Africa/Dakar=senegal dakar
        Africa/Abidjan=cote_d_ivoire abidjan
        Africa/Bamako=mali bamako
        Africa/Conakry=guinee conakry
        Africa/Ouagadougou=burkina_faso ouagadougou
        Africa/Niamey=niger niamey
        Africa/Lome=togo lome
        Africa/Porto-Novo=benin cotonou
        Africa/Lagos=nigeria lagos
        Africa/Douala=cameroun douala yaounde
        Africa/Libreville=gabon libreville
        Africa/Brazzaville=congo brazzaville
        Africa/Kinshasa=kinshasa
        Africa/Johannesburg=afrique_du_sud johannesburg le_cap
        Africa/Nairobi=kenya nairobi
        Africa/Addis_Ababa=ethiopie
        Africa/Djibouti=djibouti
        Indian/Antananarivo=madagascar antananarivo
        Indian/Mauritius=ile_maurice maurice
        Indian/Reunion=reunion ile_de_la_reunion
        Indian/Mayotte=mayotte
        Indian/Comoro=comores
        Indian/Maldives=maldives
        Asia/Dubai=emirats_arabes_unis emirats dubai abou_dabi abu_dhabi
        Asia/Riyadh=arabie_saoudite riyad la_mecque mecque
        Asia/Qatar=qatar doha
        Asia/Jerusalem=israel jerusalem tel_aviv
        Asia/Beirut=liban beyrouth
        Asia/Tehran=iran teheran
        Asia/Kolkata=inde new_delhi delhi bombay mumbai calcutta goa
        Asia/Karachi=pakistan karachi
        Asia/Kathmandu=nepal katmandou
        Asia/Colombo=sri_lanka colombo
        Asia/Bangkok=thailande bangkok phuket
        Asia/Ho_Chi_Minh=vietnam hanoi saigon ho_chi_minh
        Asia/Phnom_Penh=cambodge phnom_penh
        Asia/Vientiane=laos
        Asia/Singapore=singapour
        Asia/Kuala_Lumpur=malaisie kuala_lumpur
        Asia/Jakarta=jakarta
        Asia/Makassar=bali
        Asia/Manila=philippines manille
        Asia/Hong_Kong=hong_kong
        Asia/Shanghai=chine pekin shanghai
        Asia/Taipei=taiwan taipei
        Asia/Seoul=coree_du_sud coree seoul
        Asia/Tokyo=japon tokyo osaka kyoto
        Australia/Sydney=sydney melbourne canberra
        Australia/Brisbane=brisbane
        Australia/Perth=perth
        Pacific/Auckland=nouvelle_zelande auckland wellington
        Pacific/Noumea=nouvelle_caledonie noumea
        Pacific/Tahiti=tahiti polynesie polynesie_francaise papeete
        Pacific/Honolulu=hawai hawaii honolulu
        America/New_York=new_york boston miami washington philadelphie atlanta orlando floride
        America/Chicago=chicago houston dallas texas nouvelle_orleans
        America/Denver=denver colorado
        America/Phoenix=phoenix arizona
        America/Los_Angeles=los_angeles san_francisco las_vegas seattle san_diego californie hollywood
        America/Anchorage=alaska
        America/Toronto=toronto montreal quebec ottawa
        America/Vancouver=vancouver
        America/Mexico_City=mexico
        America/Cancun=cancun
        America/Havana=cuba la_havane havane
        America/Guadeloupe=guadeloupe pointe_a_pitre
        America/Martinique=martinique fort_de_france
        America/Cayenne=guyane cayenne kourou
        America/Miquelon=saint_pierre_et_miquelon
        America/Port-au-Prince=haiti port_au_prince
        America/Santo_Domingo=republique_dominicaine saint_domingue punta_cana
        America/Jamaica=jamaique kingston
        America/Bogota=colombie bogota medellin
        America/Lima=perou lima
        America/Caracas=venezuela caracas
        America/La_Paz=bolivie
        America/Santiago=chili santiago
        America/Argentina/Buenos_Aires=argentine buenos_aires
        America/Sao_Paulo=rio_de_janeiro rio sao_paulo brasilia
    """.trim().lines().associate { l -> l.trim().split('=').let { (zone, noms) -> zone to noms.split(' ').map { it.replace('_', ' ') } } }

    private val PLUSIEURS = mapOf(
        listOf("etats unis", "usa", "amerique") to listOf("New York" to "America/New_York", "Los Angeles" to "America/Los_Angeles"),
        listOf("canada") to listOf("Montréal" to "America/Toronto", "Vancouver" to "America/Vancouver"),
        listOf("russie") to listOf("Moscou" to "Europe/Moscow", "Vladivostok" to "Asia/Vladivostok"),
        listOf("australie") to listOf("Sydney" to "Australia/Sydney", "Perth" to "Australia/Perth"),
        listOf("bresil") to listOf("Rio" to "America/Sao_Paulo", "Manaus" to "America/Manaus"),
        listOf("mexique") to listOf("Mexico" to "America/Mexico_City", "Cancún" to "America/Cancun"),
        listOf("indonesie") to listOf("Jakarta" to "Asia/Jakarta", "Bali" to "Asia/Makassar")
    )

    private val ZONES: Map<String, List<Pair<String, String>>> =
        TABLE.flatMap { (zone, noms) -> noms.map { it to listOf(it to zone) } }.toMap() + PLUSIEURS.flatMap { (noms, zones) -> noms.map { it to zones } }

    internal val lieux: Set<String> get() = ZONES.keys

    /** La préposition des pays, quand la phrase ne la donne pas : « avec le Japon » → « au Japon ». */
    private val PAYS: Map<String, String> = mapOf(
        "au" to "royaume uni,portugal,luxembourg,danemark,maroc,senegal,mali,burkina faso,niger,togo,benin,nigeria,cameroun,gabon,congo,kenya,qatar,liban,pakistan,nepal,sri lanka,vietnam,cambodge,laos,japon,texas,colorado,quebec,perou,venezuela,chili,canada,bresil,mexique",
        "aux" to "pays bas,acores,canaries,comores,maldives,emirats arabes unis,emirats,philippines,etats unis,usa",
        "en" to "france,corse,grande bretagne,angleterre,ecosse,irlande,espagne,andorre,belgique,hollande,allemagne,suisse,italie,sicile,sardaigne,autriche,republique tcheque,tchequie,pologne,hongrie,suede,norvege," +
            "finlande,laponie,grece,crete,roumanie,bulgarie,serbie,croatie,albanie,ukraine,turquie,islande,algerie,tunisie,libye,egypte,cote d ivoire,guinee,afrique du sud,ethiopie,arabie saoudite,israel,iran,inde," +
            "thailande,malaisie,chine,coree du sud,coree,nouvelle zelande,nouvelle caledonie,polynesie,polynesie francaise,floride,arizona,californie,alaska,guadeloupe,martinique,guyane,republique dominicaine," +
            "jamaique,colombie,bolivie,argentine,amerique,russie,australie,indonesie"
    ).flatMap { (prep, noms) -> noms.split(',').map { it to prep } }.toMap()

    /** Le nom le plus long d'abord : « Nouvelle-Calédonie » avant « Calédonie », « New Delhi » avant « Delhi ». */
    private val LIEU = Regex("(?:\\b((?:a|au|aux|en|de|d|du|des|avec|sur|et|dans)(?: la| le| les| l)?) )?\\b(${ZONES.keys.sortedByDescending { it.length }.joinToString("|")})\\b")
}
