package com.nico.assistant.tts.naturelle

/**
 * Réécrit un texte comme il se dit, pour la voix naturelle : Supertonic lit mal les chiffres
 * (« 14 h 50 » devient une bouillie), les symboles, et prononce « taper » comme « tapère ».
 * Vérifié à l'oreille avec un outil qui reconnaît les sons un par un. Fonctions pures, testées.
 */
object TexteOral {

    fun dire(texte: String): String {
        var t = espaces(texte)
        t = dates(t)
        t = intervalles(t)
        t = comparaisons(t)
        t = SYMBOLES_SEULS.entries.fold(t) { acc, (s, mot) -> acc.replace(s, mot) }
        t = adresses(t)
        t = civilites(t)
        // Les numéros avant tout le reste : ensuite leurs paires passeraient pour des nombres.
        t = telephones(t)
        t = barres(t)
        t = signes(t)
        t = heures(t)
        t = Regex("""\b(\d+)\s?(?:er)\b""").replace(t) { m -> m.groupValues[1].toLongOrNull()?.let { ordinal(it, "premier") } ?: m.value }
        t = Regex("""\b(\d+)\s?(?:re|ère)\b""").replace(t) { m -> m.groupValues[1].toLongOrNull()?.let { ordinal(it, "première") } ?: m.value }
        t = Regex("""\b(\d+)\s?(?:e|è|ème|eme)\b""").replace(t) { m -> m.groupValues[1].toLongOrNull()?.let { ordinal(it, "") } ?: m.value }
        t = Regex("""(\d)\s?%""").replace(t) { "${it.groupValues[1]} pour cent" }
        t = temperatures(t)
        t = monnaies(t)
        t = unites(t)
        t = Regex("""\bn°\s?(?=\d)""", RegexOption.IGNORE_CASE).replace(t, "numéro ")
        t = nombres(t)
        t = infinitifs(t)
        t = initiales(t)
        return t
    }

    // --- Espaces, dates, intervalles ----------------------------------------------------

    /**
     * L'IA écrit « 20 % » avec une espace insécable, que les règles d'après ne voyaient pas : le
     * signe arrivait tel quel à la voix, qui le lisait de travers, à l'anglaise parfois (31/12/2026).
     */
    private fun espaces(texte: String): String =
        texte.replace(ESPACES, " ").replace(INVISIBLES, "")

    /** « 25/12/2026 » → « 25 décembre 2026 ». */
    private fun dates(texte: String): String =
        Regex("""(?<![\d/.\-])(0?[1-9]|[12]\d|3[01])([/.\-])(0?[1-9]|1[0-2])\2(\d{4})(?![\d/\-]|[.]\d)""").replace(texte) { m ->
            val jour = m.groupValues[1].toInt()
            "${if (jour == 1) "1er" else "$jour"} ${MOIS[m.groupValues[3].toInt() - 1]} ${m.groupValues[4]}"
        }.let { t ->
            Regex("""(?<![\d/.\-])(\d{4})-(0[1-9]|1[0-2])-(0[1-9]|[12]\d|3[01])(?![\d\-])""").replace(t) { m ->
                val jour = m.groupValues[3].toInt()
                "${if (jour == 1) "1er" else "$jour"} ${MOIS[m.groupValues[2].toInt() - 1]} ${m.groupValues[1]}"
            }
        }

    /** « 10-20 % » → « 10 à 20 % ». Un score (« 3-1 »), un numéro ou une date en chiffres gardent leur tiret. */
    private fun intervalles(texte: String): String =
        Regex("""(\b[Ee]ntre )?(?<![\p{L}\d.,/\-–—+])($QUANTITE)(?:-| ?[–—] ?)($QUANTITE)(?![\d/]|[.,]\d|[ .]?[-–—][ ]?\d)""").replace(texte) { m ->
            val (entre, a, b) = m.destructured
            fun valeur(t: String) = t.replace(" ", "").replace(',', '.').toDoubleOrNull() ?: 0.0
            if (a.startsWith("0") && a.length > 1 || valeur(a) >= valeur(b)) m.value else "$entre$a ${if (entre.isEmpty()) "à" else "et"} $b"
        }

    /** « < 5 % », « 12 × 8 », « ~20 € » : les signes que la voix saute ou invente. */
    private fun comparaisons(texte: String): String = SIGNES_DITS.fold(texte) { t, (re, mots) -> re.replace(t, mots) }

    // --- Adresses et civilités ------------------------------------------------------

    /** « talos.fr » → « talos point fr ». Seules les fins connues : « fin.Ensuite » n'est pas une adresse. */
    private fun adresses(texte: String): String =
        Regex("""(?<![\p{L}\d.\-])((?:[\p{L}\d\-]+\.)+)(fr|com|net|org|io|eu|be|ch|info|app|dev)(?![\p{L}\d\-])""")
            .replace(texte) { it.groupValues[1].replace(".", " point ") + it.groupValues[2] }

    private fun civilites(texte: String): String {
        // « M. » seulement devant un nom : « la lettre M. Je… » garde son initiale.
        var t = Regex("""(?<![\p{L}\d.\-])M\.[ \u00a0]*(?=(\p{Lu}[\p{L}'’\-]*))""").replace(texte) {
            if (it.groupValues[1] in DEBUTS_DE_PHRASE) it.value else "Monsieur "
        }
        t = Regex("""(?<![\p{L}\d.\-])MM\.[ \u00a0]*(?=\p{Lu})""").replace(t, "Messieurs ")
        CIVILITES.forEach { (abrege, entier) ->
            t = Regex("""(?<![\p{L}\d\-])$abrege(?![\p{L}\d\-])(?:\.(?=[ \u00a0]+\p{Lu}))?""").replace(t, entier)
        }
        return Regex("""(?<![\p{L}\d\-])Dr\.?(?=[ \u00a0]+\p{Lu})""").replace(t, "Docteur")
    }

    // --- Numéros de téléphone ---------------------------------------------------------

    /** « 06 12 34 56 78 » → « zéro six, douze, … » : par paires, comme on le dicte. */
    private fun telephones(texte: String): String {
        val dix = Regex(
            """(?<![\p{L}\d+.,])(?:\+33[ .\u00a0\-]?(?:\(0\)[ .\u00a0\-]?)?|0)([1-9])([ .\u00a0\u202f\-]?)""" +
                """(\d{2})\2(\d{2})\2(\d{2})\2(\d{2})(?!\d|[.,\-]\d)"""
        )
        val t = dix.replace(texte) { m ->
            (listOf("0" + m.groupValues[1]) + (3..6).map { m.groupValues[it] }).joinToString(", ") { paire(it) }
        }
        // « 3639 » se dit en deux fois, mais « 3600 secondes » reste un nombre.
        val court = Regex(
            """(\b(?:au|le|numéro|appelle|appeler|appelez|compose|composer|composez) |(?<![\d.,])(?=3639))""" +
                """(3\d{3})(?![\p{L}\d]|[.,]\d|\s?(?:[€$%°]|(?:$SUITES_DE_NOMBRE)(?!\p{L})))""",
            RegexOption.IGNORE_CASE
        )
        return court.replace(t) { m ->
            val n = m.groupValues[2]
            if (n.endsWith("00")) m.value else m.groupValues[1] + paire(n.take(2)) + " " + paire(n.drop(2))
        }
    }

    private fun paire(deux: String): String =
        if (deux.startsWith("0")) "zéro " + cardinal(deux.drop(1).toLong()) else cardinal(deux.toLong())

    // --- Barres obliques et signes ----------------------------------------------------

    /** « 24h/24 », « 7j/7 », « 3/4 », « 12/20 ». Le reste (dates) n'est pas touché. */
    private fun barres(texte: String): String {
        var t = Regex("""(?<![\d/])(\d{1,2})\s?h\s?/\s?(\d{1,2})(?![\p{L}\d/])""").replace(texte) { "${it.groupValues[1]} heures sur ${it.groupValues[2]}" }
        t = Regex("""(?<![\d/])(\d{1,2})\s?j\s?/\s?(\d{1,2})(?![\p{L}\d/])""").replace(t) { "${it.groupValues[1]} jours sur ${it.groupValues[2]}" }
        t = Regex("""(?<![\d/.,])1/2[ \-](heure)(?!\p{L})""").replace(t, "une demi-heure")
        return Regex("""(?<![\d/.,])(\d{1,3})/(\d{1,3})(?![\d/]|[.,]\d)""").replace(t) { m ->
            val (a, b) = m.destructured
            FRACTIONS[m.value] ?: when {
                m.value == "7/7" -> "7 jours sur 7"
                m.value == "24/24" -> "24 heures sur 24"
                b in NOTES && !a.startsWith("0") && a.toInt() <= b.toInt() -> "$a sur $b"
                else -> m.value
            }
        }
    }

    /** « -5 » → « moins 5 ». Un tiret collé à ce qui précède (« 10-12 ») n'est pas un signe. */
    private fun signes(texte: String): String =
        Regex("""(^|[\s(\[«:=])([-−+])(?=\d)""").replace(texte) {
            it.groupValues[1] + if (it.groupValues[2] == "+") "plus " else "moins "
        }

    private fun temperatures(texte: String): String =
        Regex("""($QUANTITE)\s?°(?:\s?([CF])(?!\p{L}))?""").replace(texte) {
            val n = it.groupValues[1]
            val echelle = if (it.groupValues[2] == "F") " Fahrenheit" else ""
            "$n degré${if (n == "1") "" else "s"}$echelle"
        }

    // --- Monnaie ------------------------------------------------------------------------

    private fun monnaies(texte: String): String {
        // « 2,50 € », « 2€50 », « 5 $ ».
        val apres = Regex(
            """(?<![\p{L}\d])(?<!\d[.,])($ENTIER)(?:[.,](\d+))?[ \u00a0\u202f]?(€|\$|euros?(?!\p{L})|dollars?(?!\p{L}))""" +
                """(?:(?<=[€$])(\d{2})(?![\p{L}\d]))?"""
        )
        var t = apres.replace(texte) { m ->
            montant(m.groupValues[1], m.groupValues[2].ifEmpty { m.groupValues[4] }, m.groupValues[3])
        }
        // « €5 », « $12.50 ».
        t = Regex("""([€$])[ \u00a0]?($ENTIER)(?:[.,](\d+))?""").replace(t) { m ->
            montant(m.groupValues[2], m.groupValues[3], m.groupValues[1])
        }
        return t
    }

    private fun montant(entier: String, decimales: String, devise: String): String {
        val nom = if (devise == "$" || devise.startsWith("dollar")) "dollar" else "euro"
        val n = entier.filter { it.isDigit() }.toLongOrNull()
        // Trois décimales ou un nombre démesuré : on lit tel quel, sans centimes.
        if (n == null || n >= 1_000_000_000_000L || decimales.length > 2) {
            return entier + (if (decimales.isEmpty()) "" else ",$decimales") + " ${nom}s"
        }
        val centimes = if (decimales.isEmpty()) 0L else decimales.padEnd(2, '0').toLong()
        val sous = "${cardinal(centimes)} centime${if (centimes > 1) "s" else ""}"
        if (n == 0L && centimes > 0) return sous
        val mots = cardinal(n)
        val liaison = when {
            mots.endsWith("million") || mots.endsWith("millions") || mots.endsWith("milliard") || mots.endsWith("milliards") -> "d'${nom}s"
            n > 1 -> "${nom}s"
            else -> nom
        }
        return "$mots $liaison" + if (centimes > 0) " ${cardinal(centimes)}" else ""
    }

    // --- Unités -----------------------------------------------------------------------

    private fun unites(texte: String): String = UNITES.fold(texte) { t, (re, pluriel, singulier) ->
        re.replace(t) { "${it.groupValues[1]} ${if (it.groupValues[1] == "1") singulier else pluriel}" }
    }

    // --- Heures -------------------------------------------------------------------

    /** « 14 h 50 », « 14h », « 7:05 » → « quatorze heures cinquante ». */
    private fun heures(texte: String): String =
        Regex("""\b(?<!\d[.,])([01]?\d|2[0-3])\s?(?:h|:)(?:\s?([0-5]\d)(?:\s?min(?!\p{L}))?)?(?![\p{L}\d_:])""").replace(texte) { m ->
            val h = m.groupValues[1].toInt()
            val min = m.groupValues[2]
            // « 7:5 » ou « 2:30:00 » : ce n'est pas une heure.
            if (":" in m.value && min.isEmpty()) return@replace m.value
            val heure = when (h) {
                0 -> "minuit"
                1 -> "une heure"
                else -> "${feminiser(cardinal(h.toLong()), true)} heures"
            }
            if (min.isEmpty() || min == "00") heure else "$heure ${cardinal(min.toLong())}"
        }

    // --- Nombres ------------------------------------------------------------------

    private val NOMBRE = Regex("""(?<![\w.,])(\d{1,3}(?:[  ]\d{3})+|\d+)(?:([.,])(\d+))?(?![\w])(\s+(\p{L}+))?""")

    private fun nombres(texte: String): String = NOMBRE.replace(texte) { m ->
        val entier = m.groupValues[1].replace(Regex("""[  ]"""), "")
        val decimales = m.groupValues[3]
        val suite = m.groupValues[4]
        val mot = m.groupValues[5].lowercase()
        // Les zéros de tête se disent un par un.
        val base = if (entier.length > 1 && entier.startsWith("0")) {
            val reste = entier.dropWhile { it == '0' }
            (entier.takeWhile { it == '0' }.map { "zéro" } + if (reste.isEmpty()) emptyList() else listOf(entierOuChiffres(reste))).joinToString(" ")
        } else if (entier.length > 15) {
            chiffres(entier)
        } else {
            val n = entier.toLong()
            val feminin = mot in FEMININS && decimales.isEmpty()
            feminiser(cardinal(n), feminin)
        }
        val virgule = if (decimales.isEmpty()) "" else " virgule " +
            (if (decimales.startsWith("0")) chiffres(decimales) else entierOuChiffres(decimales))
        base + virgule + suite
    }

    private fun chiffres(suite: String): String = suite.map { cardinal(it.digitToInt().toLong()) }.joinToString(" ")

    /** Au-delà de quinze chiffres, plus personne n'écoute un nombre : on épelle. */
    private fun entierOuChiffres(suite: String): String = if (suite.length > 15) chiffres(suite) else cardinal(suite.toLong())

    /** « vingt et un heures » → « vingt et une heures ». */
    private fun feminiser(nombre: String, feminin: Boolean): String =
        if (feminin && (nombre == "un" || nombre.endsWith(" un") || nombre.endsWith("-un"))) nombre.dropLast(2) + "une" else nombre

    fun cardinal(n: Long): String = when {
        n < 0 -> "moins " + cardinal(-n)
        n < 17 -> UNITES_MOTS[n.toInt()]
        n < 20 -> "dix-" + UNITES_MOTS[(n - 10).toInt()]
        n < 100 -> dizaines(n.toInt())
        n < 1000 -> {
            val c = (n / 100).toInt()
            val reste = n % 100
            val tete = if (c == 1) "cent" else UNITES_MOTS[c] + " cent"
            if (reste == 0L) (if (c > 1) "${tete}s" else tete) else "$tete ${cardinal(reste)}"
        }
        n < 1_000_000 -> {
            val m = n / 1000
            val reste = n % 1000
            // « deux cents » mais « deux cent mille » ; « quatre-vingts » mais « quatre-vingt mille ».
            val tete = if (m == 1L) "mille" else cardinal(m).replace(Regex("(cent|vingt)s$"), "$1") + " mille"
            if (reste == 0L) tete else "$tete ${cardinal(reste)}"
        }
        n < 1_000_000_000 -> grand(n, 1_000_000, "million")
        else -> grand(n, 1_000_000_000, "milliard")
    }

    private fun grand(n: Long, unite: Long, nom: String): String {
        val q = n / unite
        val reste = n % unite
        val tete = "${cardinal(q)} $nom${if (q > 1) "s" else ""}"
        return if (reste == 0L) tete else "$tete ${cardinal(reste)}"
    }

    private fun dizaines(n: Int): String {
        val d = n / 10
        val u = n % 10
        return when (d) {
            7 -> if (u == 1) "soixante et onze" else "soixante-" + cardinal((10 + u).toLong())
            8 -> if (u == 0) "quatre-vingts" else "quatre-vingt-" + UNITES_MOTS[u]
            9 -> "quatre-vingt-" + cardinal((10 + u).toLong())
            else -> DIZAINES[d] + when (u) {
                0 -> ""
                1 -> " et un"
                else -> "-" + UNITES_MOTS[u]
            }
        }
    }

    private fun ordinal(n: Long, premier: String): String = when {
        n == 1L && premier.isNotEmpty() -> premier
        n == 1L -> "premier"
        else -> {
            val c = cardinal(n)
            when {
                c.endsWith("cinq") -> c + "uième"
                c.endsWith("neuf") -> c.dropLast(1) + "vième"
                c.endsWith("cents") || c.endsWith("vingts") -> c.dropLast(1) + "ième"
                c.endsWith("e") -> c.dropLast(1) + "ième"
                else -> c + "ième"
            }
        }
    }

    // --- Verbes en -er ---------------------------------------------------------------

    /**
     * La voix dit « tapère » pour « taper » : un « -er » final se lit « é », sauf dans les mots
     * où on l'entend vraiment (mer, hiver, super) et les mots anglais (timer, trailer).
     * Une majuscule au milieu d'une phrase désigne un nom propre : on n'y touche pas, sauf « Roger ».
     */
    private fun infinitifs(texte: String): String =
        Regex("""(?<![\p{L}-])(\p{L}{2,})er(?!\p{L})""").replace(texte) { m ->
            val mot = m.value
            val bas = mot.lowercase()
            val nomPropre = mot.first().isUpperCase() && bas != "roger" && !debutDePhrase(texte, m.range.first)
            if (bas in GARDER_ER || Diction.connait(bas) || mot.length < 4 || mot.drop(1).any { it.isUpperCase() } || nomPropre) mot
            else m.groupValues[1] + "é"
        }

    private fun debutDePhrase(texte: String, position: Int): Boolean {
        var i = position - 1
        while (i >= 0 && texte[i] in HABILLAGE) i--
        return i < 0 || texte[i] in ".!?…\n"
    }

    // --- Lettres seules ------------------------------------------------------------------

    /**
     * « Hugo H » : une initiale seule se lit mal (« Hugo heu… »). On l'écrit comme elle se dit.
     * Les sigles (SMS, GPS) sont déjà bien lus. « A » et « Y » restent : ce sont aussi des mots.
     */
    private fun initiales(texte: String): String =
        Regex("""(?<![\p{L}\d'’.-])([B-XZ])\.?(?![\p{L}\d'’-])""").replace(texte) { m ->
            val nom = LETTRES[m.groupValues[1][0]] ?: return@replace m.value
            // Le point d'une initiale n'est pas une fin de phrase, sauf tout au bout.
            nom + if (m.value.endsWith(".") && m.range.last == texte.trimEnd().lastIndex) "." else ""
        }

    private val LETTRES = mapOf(
        'B' to "bé", 'C' to "cé", 'D' to "dé", 'E' to "eu", 'F' to "èf", 'G' to "jé", 'H' to "ache", 'I' to "i",
        'J' to "ji", 'K' to "ka", 'L' to "èl", 'M' to "èm", 'N' to "ène", 'O' to "o", 'P' to "pé", 'Q' to "ku",
        'R' to "ère", 'S' to "èsse", 'T' to "té", 'U' to "u", 'V' to "vé", 'W' to "double vé", 'X' to "ixe", 'Z' to "zède"
    )

    private val UNITES_MOTS = listOf(
        "zéro", "un", "deux", "trois", "quatre", "cinq", "six", "sept", "huit", "neuf",
        "dix", "onze", "douze", "treize", "quatorze", "quinze", "seize"
    )
    private val DIZAINES = listOf("", "dix", "vingt", "trente", "quarante", "cinquante", "soixante")

    private val FEMININS = setOf(
        "heure", "heures", "minute", "minutes", "seconde", "secondes", "fois", "semaine", "semaines",
        "personne", "personnes", "journée", "journées", "nuit", "nuits", "chanson", "chansons", "année", "années",
        "étoile", "étoiles", "page", "pages", "place", "places", "fille", "filles", "photo", "photos", "alarme", "alarmes"
    )

    private val ESPACES = Regex("[\u00a0\u2000-\u200a\u202f\u205f\u3000]")
    private val INVISIBLES = Regex("[\u00ad\u200b\u200c\u200e\u200f\u2060\ufeff]")

    private val MOIS = listOf(
        "janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août", "septembre", "octobre", "novembre", "décembre"
    )

    private val SIGNES_DITS: List<Pair<Regex, String>> = listOf(
        """(?:<=|≤) ?(?=\d)""" to "au plus ",
        """(?:>=|≥) ?(?=\d)""" to "au moins ",
        """(?<![\p{L}\d<>=-])< ?(?=\d)""" to "moins de ",
        """(?<![\p{L}\d<>=-])> ?(?=\d)""" to "plus de ",
        """(?<=\d) ?[×✕] ?(?=\d)""" to " fois ",
        """(?<=\d) ?÷ ?(?=\d)""" to " divisé par ",
        """(?<![\p{L}\d~])~ ?(?=\d)""" to "environ ",
        """(?<![\p{L}\d])x(?=\d+(?![\p{L}\d]))""" to "fois ",
        """(?<![\p{L}\d.,])(\d+(?:[.,]\d+)?)x(?![\p{L}\d])""" to "$1 fois",
        """ ?→ ?""" to ", "
    ).map { (motif, mots) -> Regex(motif) to mots }

    private val SYMBOLES_SEULS = linkedMapOf(" & " to " et ", " + " to " plus ", " = " to " égale ", "≈" to "environ ")

    /** Un entier, avec ses éventuels groupes de milliers (« 1 254 »). */
    private const val ENTIER = """\d{1,3}(?:[ \u00a0\u202f]\d{3})+|\d+"""
    private const val QUANTITE = """(?:$ENTIER)(?:[.,]\d+)?"""

    /** Du plus long au plus court : « m² » avant « m ». */
    private val UNITES: List<Triple<Regex, String, String>> = listOf(
        Triple("km/h", "kilomètres heure", "kilomètre heure"),
        Triple("km²", "kilomètres carrés", "kilomètre carré"),
        Triple("km", "kilomètres", "kilomètre"),
        Triple("kg", "kilos", "kilo"),
        Triple("kWh", "kilowattheures", "kilowattheure"),
        Triple("kW", "kilowatts", "kilowatt"),
        Triple("kHz", "kilohertz", "kilohertz"),
        Triple("Ko", "kilos octets", "kilo octet"),
        Triple("(?:[Ff][Pp][Ss]|[Ii]ps)", "images par seconde", "image par seconde"),
        Triple("[Mm]b(?:it)?/s", "mégabits par seconde", "mégabit par seconde"),
        Triple("[Gg]b(?:it)?/s", "gigabits par seconde", "gigabit par seconde"),
        Triple("Mo/s", "mégas par seconde", "méga par seconde"),
        Triple("Go/s", "gigas par seconde", "giga par seconde"),
        Triple("mAh", "milliampères heure", "milliampère heure"),
        Triple("m/s", "mètres par seconde", "mètre par seconde"),
        Triple("(?:MP|Mpx)", "mégapixels", "mégapixel"),
        Triple("MB", "mégas", "méga"),
        Triple("GB", "gigas", "giga"),
        Triple("TB", "téras", "téra"),
        Triple("ha", "hectares", "hectare"),
        Triple("cm²", "centimètres carrés", "centimètre carré"),
        Triple("cm³", "centimètres cubes", "centimètre cube"),
        Triple("cm", "centimètres", "centimètre"),
        Triple("c[lL]", "centilitres", "centilitre"),
        Triple("mm", "millimètres", "millimètre"),
        Triple("mg", "milligrammes", "milligramme"),
        Triple("m[lL]", "millilitres", "millilitre"),
        Triple("min", "minutes", "minute"),
        Triple("m²", "mètres carrés", "mètre carré"),
        Triple("m³", "mètres cubes", "mètre cube"),
        Triple("m", "mètres", "mètre"),
        Triple("MHz", "mégahertz", "mégahertz"),
        Triple("Mo", "mégas", "méga"),
        Triple("GHz", "gigahertz", "gigahertz"),
        Triple("Go", "gigas", "giga"),
        Triple("g", "grammes", "gramme"),
        Triple("Hz", "hertz", "hertz"),
        Triple("To", "téras", "téra"),
        Triple("Wh", "wattheures", "wattheure"),
        Triple("W", "watts", "watt"),
        Triple("[Ll]", "litres", "litre"),
        Triple("s", "secondes", "seconde"),
        Triple("h", "heures", "heure")
    ).map { (symbole, pluriel, singulier) ->
        Triple(Regex("""(?<![\p{L}\d])(?<!\d[.,])($QUANTITE)[ \u00a0\u202f]?$symbole(?![\p{L}\d'’²³])"""), pluriel, singulier)
    }

    /** Ce qui, après « 3000 et quelques », montre que c'est une quantité et pas un numéro. */
    private const val SUITES_DE_NOMBRE = "euros?|dollars?|mètres?|m|km|kg|g|W|ans|habitants|personnes|fois|tours|points|secondes|minutes|mots|pas de"

    private val CIVILITES = listOf("Mmes" to "Mesdames", "Mme" to "Madame", "Mlles" to "Mesdemoiselles", "Mlle" to "Mademoiselle")

    private val DEBUTS_DE_PHRASE = setOf(
        "Je", "J", "Tu", "Il", "Elle", "On", "Nous", "Vous", "Ils", "Elles", "Le", "La", "Les", "Un", "Une", "Des", "Ce", "C", "Ça",
        "Et", "Ou", "Mais", "Puis", "Ensuite", "Voilà", "Oui", "Non", "Tout", "Pour", "Avec", "Dans", "En", "À", "Au"
    )

    private val FRACTIONS = mapOf(
        "1/2" to "un demi", "1/3" to "un tiers", "2/3" to "deux tiers", "1/4" to "un quart", "3/4" to "trois quarts"
    )
    private val NOTES = setOf("5", "10", "20", "100")

    /** Ce qui peut précéder le premier mot d'une phrase sans en faire un mot du milieu. */
    private const val HABILLAGE = " \t\u00a0«»\"“”(*_-–—•"

    private val GARDER_ER = setOf(
        // Français où l'on entend « -èr »
        "hier", "fier", "mer", "fer", "ver", "cher", "hiver", "enfer", "amer", "super", "cancer", "laser", "cuiller", "éther",
        "aster", "magister", "auster", "starter", "revolver", "geyser", "kaiser", "gangster", "hamster", "master", "poster",
        // Noms propres
        "quimper", "jennifer", "niger", "alger", "tanger", "kléber", "gérardmer", "prosper", "xavier", "olivier",
        "jupiter", "lucifer", "esther", "peter", "walter", "oliver", "luther", "schumacher", "foster", "hitchcock", "baxter", "ester",
        // Anglais courant
        "timer", "trailer", "player", "speaker", "user", "power", "router", "printer", "scanner", "server", "container", "folder",
        "sticker", "cluster", "burger", "hamburger", "cheeseburger", "docker", "flipper", "thriller", "killer", "banner", "blender",
        "shaker", "tracker", "tuner", "loser", "gamer", "streamer", "youtuber", "freelancer", "designer", "leader", "footer", "header",
        "scooter", "poker", "joker", "bunker", "hacker", "rocker", "flyer", "cutter", "boxer", "setter", "teaser", "manager",
        "computer", "browser", "spoiler", "boomer", "rapper", "dealer", "never", "ever", "over", "remember", "together", "whatever",
        "driver", "partner", "smaller", "better", "after", "water", "father", "mother", "brother", "summer", "winter", "number", "paper",
        "her", "per", "fever", "cover", "converter", "kicker", "sneaker", "sneakers", "chatter", "twitter", "tinder", "uber", "viber",
        "messenger", "harper", "fisher", "trooper", "blaster", "sniper", "monster", "spider", "finder", "starter"
    )
}
