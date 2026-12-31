package com.nico.assistant.tts.naturelle

/**
 * L'orthographe qui fait bien prononcer la voix. [TexteOral] écrit le texte en toutes lettres, en
 * bon français ; ici, on triche sur les mots que Supertonic écorche, quelle que soit la voix.
 *
 * Mesuré le 31/12/2026 avec un modèle qui reconnaît les sons un par un, sur quatre à six voix :
 * « soixante » se disait « soiksante », « dix-huit » « diks-uit », « vingt » « vang » (de quoi
 * croire à de l'anglais), « sept » « sèpte ». Outil : `outils/voix/diction.py`. Rien de tout ça ne s'affiche.
 */
internal object Diction {

    /** De la phrase de l'IA à ce que la voix reçoit. */
    fun dire(texte: String): String = nombres(pluriels(francais(TexteOral.dire(etrangers(texte)))))

    // --- Nombres ----------------------------------------------------------------------

    /** Du plus long au plus court : « dix-huit » avant « dix ». */
    private fun nombres(texte: String): String = NOMBRES.replace(texte) { m ->
        val suite = texte.substring(m.range.last + 1)
        val liaison = LIAISON.containsMatchIn(suite)
        val fin = SEUL.containsMatchIn(suite)
        val dit = when (val mot = m.value.lowercase()) {
            "dix-sept" -> "dissette"
            "dix-huit" -> if (liaison || fin) "dize-huite" else "dize-huit"
            "huit" -> if (fin) "huite" else mot
            "dix-neuf" -> "dize-neuf"
            "six" -> if (fin) "sisse" else if (liaison) "sise" else "sis"
            "dix" -> if (fin) "disse" else if (liaison) "dise" else "dis"
            "sept" -> "sette"
            "sixième", "sixièmes" -> mot.replace('x', 'z')
            "dixième", "dixièmes" -> mot.replace('x', 'z')
            "quatre-vingt", "quatre-vingts" -> if (liaison) "quatre-vinze" else "quatre-vin"
            // « vingt-cinq », « vingt et un », « vingt ans » : le t s'entend. « vingt minutes », non.
            "vingt" -> if (suite.startsWith("-") || suite.startsWith(" et un") || liaison) "vinte" else "vin"
            else -> "soissant" + mot.removePrefix("soixant")
        }
        if (m.value[0].isUpperCase()) dit.replaceFirstChar { it.uppercase() } else dit
    }

    private val NOMBRES = Regex(
        "(?<!\\p{L})(?:quatre-vingts?|soixant(?:e|aines?|ièmes?)|dix-(?:sept|huit|neuf)|dixièmes?|sixièmes?|six|dix|sept|huit|vingt)(?!\\p{L})", RegexOption.IGNORE_CASE
    )

    /** Rien derrière, ou un mot qui ne se compte pas : « dix à vingt », « six sur dix ». */
    private val SEUL = Regex("^(?![ -]?\\p{L})|^ (?:à|et|ou|sur|est|contre|moins|plus|égale|virgule)(?!\\p{L})", RegexOption.IGNORE_CASE)

    /** Le mot d'après commence par une voyelle qui se lie : « dix heures », pas « dix haricots » ni « dix onzièmes ». */
    private val LIAISON = Regex(
        "^ (?!(?:à|et|ou|ouest|est|en|haut|hauts|hors|huit|hub|hubs|héros|haricots?|hamburgers?|hectos?|onze|oui|un|une)(?!\\p{L}))[aeiouéèêàâîôûœh]", RegexOption.IGNORE_CASE
    )

    // --- « ils parlent » -----------------------------------------------------------------

    /**
     * « Les gens parlent » se disait « parlan ». Le « -ent » d'un verbe au pluriel est muet : on
     * l'écrit « -e », seulement derrière un sujet au pluriel. « Un moment », « souvent » n'y passent pas.
     */
    private fun pluriels(texte: String): String {
        if ("ent" !in texte) return texte
        var sujet = false
        /** Le mot d'avant peut être suivi du verbe : le sujet, un « se », un « et », un autre verbe. */
        var pret = false
        var articles = 0
        return MORCEAU.replace(texte) { m ->
            val mot = m.value
            if (!mot[0].isLetter()) {
                if (mot.any { it in ".!?;:\n" }) {
                    sujet = false
                    pret = false
                    articles = 0
                }
                return@replace mot
            }
            val bas = mot.lowercase().replace('’', '\'')
            articles--
            when {
                bas == "ils" || bas == "elles" -> { sujet = true; pret = true; mot }
                bas in PETITS -> { if (sujet && bas in RELIENT) pret = true; if (bas in ARTICLES) articles = 4; mot }
                sujet && pret && bas.length > 3 && bas.endsWith("ent") && !bas.endsWith("aient") && estVerbe(bas) -> mot.dropLast(2)
                articles > 0 && (bas.endsWith("s") || bas.endsWith("x")) && bas !in LIENS -> { sujet = true; pret = true; mot }
                else -> { pret = false; mot }
            }
        }
    }

    private fun estVerbe(mot: String): Boolean = mot !in PAS_DES_VERBES && (!mot.endsWith("ment") || mot in VERBES_EN_MENT)

    private val MORCEAU = Regex("\\p{L}+['’]?|[^\\p{L}]+")
    private val ARTICLES = setOf("les", "des", "ces", "mes", "tes", "ses", "nos", "vos", "leurs", "plusieurs", "quelques", "certains", "certaines", "deux", "trois", "quatre", "cinq", "aux")
    private val RELIENT = setOf("ne", "se", "me", "te", "le", "la", "les", "lui", "leur", "nous", "vous", "y", "en", "et", "ou", "qui", "n'", "s'", "m'", "t'", "l'")
    private val PETITS = ARTICLES + RELIENT
    private val LIENS = setOf("dans", "sans", "sous", "vers", "puis", "mais", "plus", "moins", "très", "pas", "tous", "toutes", "depuis", "après", "dès", "près", "alors", "jamais", "toujours", "fois")
    private val PAS_DES_VERBES = setOf(
        "argent", "vent", "talent", "accent", "accident", "agent", "client", "patient", "parent", "président", "cent", "dent", "content", "différent",
        "récent", "urgent", "violent", "excellent", "intelligent", "absent", "présent", "souvent", "continent", "équivalent", "occident", "orient",
        "serpent", "torrent", "ingrédient", "inconvénient", "récipient", "quotient", "coefficient", "incident", "évident", "prudent", "innocent",
        "adolescent", "permanent", "transparent", "concurrent", "fréquent", "éloquent", "avent", "couvent", "auvent", "gent", "lent", "onguent"
    )
    private val VERBES_EN_MENT = setOf(
        "aiment", "dorment", "endorment", "forment", "ferment", "referment", "affirment", "confirment", "consomment", "nomment", "surnomment", "fument",
        "allument", "rallument", "animent", "expriment", "estiment", "programment", "transforment", "informent", "impriment", "suppriment", "assument",
        "résument", "réclament", "proclament", "entament", "filment", "calment", "arment", "gomment", "sèment", "parsèment", "déforment", "dépriment"
    )

    // --- Mots écorchés ---------------------------------------------------------------------

    private fun francais(texte: String): String = remplacer(FILS.replace(texte, "$1fisse"), FRANCAIS, MOTS_FRANCAIS)

    /** Avant tout le reste : ensuite, « Deezer » passerait pour un verbe et « Premier League » perdrait son r. */
    private fun etrangers(texte: String): String = remplacer(texte, ETRANGERS, MOTS_ETRANGERS)

    private fun remplacer(texte: String, ecritures: Map<String, String>, motif: Regex): String = motif.replace(texte) { m ->
        val dit = ecritures[m.value.lowercase()] ?: return@replace m.value
        if (m.value[0].isUpperCase()) dit.replaceFirstChar { it.uppercase() } else dit
    }

    /** « -eil », « -ail », « -um », « -ille », le ch de « orchestre »… */
    private val FRANCAIS: Map<String, String> = mapOf(
        "maximum" to "maximome", "minimum" to "minimomme", "aquarium" to "acouariomme",
        "fille" to "fiye", "filles" to "fiyes", "gentille" to "gentiye", "gentilles" to "gentiyes", "famille" to "famiye", "familles" to "famiyes",
        "billet" to "biyè", "billets" to "biyès", "juillet" to "juiyè",
        "conseil" to "conseille", "conseils" to "conseilles", "réveil" to "réveille", "réveils" to "réveilles", "soleil" to "soleille",
        "appareil" to "appareille", "appareils" to "appareilles", "pareil" to "pareille", "pareils" to "pareilles", "sommeil" to "sommeille",
        "travail" to "travaille", "détail" to "détaille", "détails" to "détailles", "portail" to "portaille",
        "cancer" to "cancère", "cancers" to "cancères", "orchestre" to "orkestre", "orchestres" to "orkestres", "chorale" to "korale",
        "chorégraphe" to "korégraphe", "chorégraphie" to "korégraphie", "oignon" to "ognon", "oignons" to "ognons", "août" to "oute",
        "second" to "segond", "seconde" to "segonde", "secondes" to "segondes", "monsieur" to "meussieu", "bruxelles" to "brusselles", "auxerre" to "ausserre"
    )

    /** « Mon fils », pas « les fils électriques ». */
    private val FILS = Regex("(?<!\\p{L})((?:mon|ton|son|notre|votre|leur|un|le|du|au|petit|beau|mes|tes|ses|nos|vos|leurs) )fils(?!\\p{L}| (?:électriques?|de fer))", RegexOption.IGNORE_CASE)

    /** Dits à la française, comme on les dit ici. */
    private val ETRANGERS: Map<String, String> = mapOf(
        "amazon" to "amazone", "apple" to "apeule", "avengers" to "avenne-djeurse", "batman" to "batte-manne", "bluetooth" to "blou-tousse",
        "burger" to "beurgueur", "canva" to "canne-va", "champions league" to "tchampionne-ce Ligue", "chatgpt" to "tchatte GPT", "deezer" to "dizeur",
        "disney" to "disné", "download" to "daone-lode", "elon musk" to "élone Meusk", "email" to "imèle", "epic games" to "épic Guèmes",
        "ethernet" to "étère-nette", "feedback" to "fide-baque", "fortnite" to "fortnaïtte", "gamepad" to "guéme-pad", "gamer" to "guémeur",
        "gemini" to "djémini", "gmail" to "dji-mèle", "google" to "gougueule", "gta" to "jé-té-a", "hardware" to "arde-ouère",
        "harry potter" to "ari Potteur", "ipad" to "aïe-pade", "jason" to "djèzonne", "kotlin" to "kotline", "los angeles" to "losse Andjélesse",
        "lucia" to "loucia", "manchester united" to "mann-tchesteur Younaïtède", "messenger" to "messèndjeur", "microsoft" to "micro-softe",
        "newsletter" to "niouze-letteur", "nintendo switch" to "nine-tèndo Souitche", "nothing" to "nossing", "nvidia" to "enne-vidia", "pc" to "pécé",
        "playlist" to "pléliste", "playstation" to "plèstécheune", "podcast" to "pode-caste", "premier league" to "prémieur Ligue",
        "prime video" to "praïme vidéo", "python" to "pitonne", "raspberry pi" to "raspe-béri paille", "real madrid" to "réal Madride",
        "reddit" to "rédite", "router" to "routeur", "screenshot" to "scrine-chote", "snapchat" to "snaptchatte", "spacex" to "spèce-ixe",
        "spider-man" to "spaïdeur-manne", "stranger things" to "strène-djeur Singse", "the weeknd" to "ze Ouikènde", "uber" to "ubeur",
        "update" to "eupe-dète", "vice city" to "vaïsse Citi", "vinted" to "vinne-tède", "waze" to "ouèze", "weekend" to "ouikènde",
        "windows" to "windoze", "xbox" to "iksboks", "xiaomi" to "chao-mi", "youtube" to "youtoube"
    )

    private fun motif(ecritures: Map<String, String>) = Regex(
        "(?<![\\p{L}\\d])(?:" + ecritures.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) } + ")(?![\\p{L}\\d])", RegexOption.IGNORE_CASE
    )
    private val MOTS_FRANCAIS = motif(FRANCAIS)
    private val MOTS_ETRANGERS = motif(ETRANGERS)
}
