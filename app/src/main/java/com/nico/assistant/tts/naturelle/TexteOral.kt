package com.nico.assistant.tts.naturelle

/**
 * Réécrit un texte comme il se dit, pour la voix naturelle : Supertonic lit mal les chiffres
 * (« 14 h 50 » devient une bouillie), les symboles, et prononce « taper » comme « tapère ».
 * Vérifié à l'oreille avec un outil qui reconnaît les sons un par un. Fonctions pures, testées.
 */
object TexteOral {

    fun dire(texte: String): String {
        var t = texte
        t = SYMBOLES_SEULS.entries.fold(t) { acc, (s, mot) -> acc.replace(s, mot) }
        t = heures(t)
        t = Regex("""\b(\d+)\s?(?:er)\b""").replace(t) { ordinal(it.groupValues[1].toLong(), "premier") }
        t = Regex("""\b(\d+)\s?(?:re|ère)\b""").replace(t) { ordinal(it.groupValues[1].toLong(), "première") }
        t = Regex("""\b(\d+)\s?(?:e|è|ème|eme)\b""").replace(t) { ordinal(it.groupValues[1].toLong(), "") }
        t = Regex("""(\d)\s?%""").replace(t) { "${it.groupValues[1]} pour cent" }
        t = Regex("""(\d)\s?°\s?C\b""").replace(t) { "${it.groupValues[1]} degrés" }
        t = Regex("""(\d)\s?°""").replace(t) { "${it.groupValues[1]} degrés" }
        t = Regex("""(\d)\s?€""").replace(t) { "${it.groupValues[1]} euros" }
        t = Regex("""€\s?(\d[\d\s,.]*)""").replace(t) { "${it.groupValues[1].trim()} euros" }
        UNITES.forEach { (re, mot) -> t = re.replace(t) { "${it.groupValues[1]} $mot" } }
        t = Regex("""\bn°\s?(?=\d)""", RegexOption.IGNORE_CASE).replace(t, "numéro ")
        t = nombres(t)
        t = infinitifs(t)
        t = initiales(t)
        return t
    }

    // --- Heures -------------------------------------------------------------------

    /** « 14 h 50 », « 14h », « 7:05 » → « quatorze heures cinquante ». */
    private fun heures(texte: String): String =
        Regex("""\b([01]?\d|2[0-3])\s?(?:h|:)\s?([0-5]\d)?(?![\w:])""").replace(texte) { m ->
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
        // « 06 12 » : un numéro se lit chiffre à chiffre pour les zéros de tête.
        val base = if (entier.length > 1 && entier.startsWith("0")) {
            entier.takeWhile { it == '0' }.map { "zéro" }.joinToString(" ") +
                entier.dropWhile { it == '0' }.let { if (it.isEmpty()) "" else " " + cardinal(it.toLong()) }
        } else if (entier.length > 15) {
            entier.map { cardinal(it.digitToInt().toLong()) }.joinToString(" ")
        } else {
            val n = entier.toLong()
            val feminin = mot in FEMININS && decimales.isEmpty()
            feminiser(cardinal(n), feminin)
        }
        val virgule = if (decimales.isEmpty()) "" else " virgule " +
            (if (decimales.startsWith("0")) decimales.map { cardinal(it.digitToInt().toLong()) }.joinToString(" ") else cardinal(decimales.toLong()))
        base + virgule + suite
    }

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
     */
    private fun infinitifs(texte: String): String =
        Regex("""(?<![\p{L}-])(\p{L}{2,})er(?!\p{L})""").replace(texte) { m ->
            val mot = m.value
            if (mot.lowercase() in GARDER_ER || mot.length < 4 || mot.any { it.isUpperCase() } && mot.drop(1).any { it.isUpperCase() }) mot
            else m.groupValues[1] + "é"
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

    private val SYMBOLES_SEULS = linkedMapOf(" & " to " et ", " + " to " plus ", " = " to " égale ", "≈" to "environ ")

    private val UNITES = listOf(
        Regex("""(\d)\s?km/h\b""") to "kilomètres heure",
        Regex("""(\d)\s?km\b""") to "kilomètres",
        Regex("""(\d)\s?kg\b""") to "kilos",
        Regex("""(\d)\s?cm\b""") to "centimètres",
        Regex("""(\d)\s?mm\b""") to "millimètres",
        Regex("""(\d)\s?m\b(?!['’])""") to "mètres",
        Regex("""(\d)\s?min\b""") to "minutes",
        Regex("""(\d)\s?Go\b""") to "gigas",
        Regex("""(\d)\s?Mo\b""") to "mégas"
    )

    private val GARDER_ER = setOf(
        // Français où l'on entend « -èr »
        "hier", "fier", "mer", "fer", "ver", "cher", "hiver", "enfer", "amer", "super", "cancer", "laser", "cuiller", "éther",
        "aster", "magister", "auster", "starter", "revolver", "geyser", "kaiser", "gangster", "hamster", "master", "poster",
        // Noms propres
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
