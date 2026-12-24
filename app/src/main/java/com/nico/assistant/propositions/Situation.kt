package com.nico.assistant.propositions

import com.nico.assistant.action.ActionType

/** Une chose que Talos peut proposer. L'ordre est celui de l'affichage et de l'exécution. */
enum class Geste(
    val titre: String,
    /** Utilisé pour l'icône et la couleur, les mêmes que partout ailleurs. */
    val type: ActionType,
    /** Se remet comme avant une fois la situation terminée. */
    val reversible: Boolean = true
) {
    SILENCIEUX("Silencieux", ActionType.SET_VOLUME),
    NE_PAS_DERANGER("Ne pas déranger", ActionType.TOGGLE_DND),
    LUMINOSITE("Baisser la luminosité", ActionType.SET_BRIGHTNESS),
    ECONOMISEUR("Économiseur de batterie", ActionType.OPEN_SETTINGS),
    BLUETOOTH("Couper le Bluetooth", ActionType.TOGGLE_BLUETOOTH),
    WIFI("Couper le Wi-Fi", ActionType.TOGGLE_WIFI),
    VOLUME("Régler le volume", ActionType.SET_VOLUME, reversible = false),
    MUSIQUE("Lancer la musique", ActionType.PLAY_MUSIC_SEARCH, reversible = false),
    REVEIL("Mettre un réveil", ActionType.SET_ALARM, reversible = false),

    /** En dernier : il coupe le reste. */
    MODE_AVION("Mode avion", ActionType.TOGGLE_AIRPLANE)
}

/**
 * Un moment où Talos prend la parole de lui-même.
 *
 * @param possibles ce que Nico peut choisir de voir proposé
 * @param parDefaut ce qui est proposé et coché tant qu'il n'a rien changé
 */
enum class Situation(
    val titre: String,
    val quand: String,
    /** Ce que Talos constate, au début puis à la fin. */
    val debut: String,
    val fin: String,
    val possibles: List<Geste>,
    val parDefaut: Set<Geste>
) {
    AVION(
        "Mode avion", "Quand tu l'actives", "Mode avion activé", "Mode avion coupé",
        listOf(Geste.SILENCIEUX, Geste.NE_PAS_DERANGER, Geste.LUMINOSITE, Geste.BLUETOOTH, Geste.WIFI, Geste.ECONOMISEUR),
        setOf(Geste.SILENCIEUX, Geste.NE_PAS_DERANGER)
    ),
    CASQUE(
        "Casque ou écouteurs", "Quand tu les branches, avec ou sans fil", "Casque branché", "Casque débranché",
        listOf(Geste.MUSIQUE, Geste.VOLUME, Geste.NE_PAS_DERANGER),
        setOf(Geste.MUSIQUE)
    ),
    BATTERIE(
        "Batterie faible", "Quand elle passe sous le seuil", "Batterie faible", "Téléphone en charge",
        listOf(Geste.LUMINOSITE, Geste.ECONOMISEUR, Geste.BLUETOOTH, Geste.WIFI, Geste.MODE_AVION),
        setOf(Geste.LUMINOSITE, Geste.BLUETOOTH)
    ),
    NUIT(
        "Branché le soir", "Quand tu mets le téléphone à charger", "En charge pour la nuit", "Bonjour",
        listOf(Geste.REVEIL, Geste.NE_PAS_DERANGER, Geste.SILENCIEUX, Geste.LUMINOSITE, Geste.MODE_AVION),
        setOf(Geste.REVEIL, Geste.NE_PAS_DERANGER)
    )
}

/** Comment Talos se fait remarquer quand il propose. */
enum class Annonce(val titre: String, val detail: String) {
    MUET("Muet", "Une petite vibration et la carte."),
    PARLE("Il parle", "Il pose la question, tu réponds au doigt."),
    ECOUTE("Il écoute", "Il pose la question et attend ton « oui » ou ton « non ».")
}

/** Le détail réglable des gestes. Jours : 1 = lundi … 7 = dimanche ; vide = une seule fois. */
data class Details(
    val luminosite: Int = 15,
    val volume: Int = 40,
    val heure: Int = 7,
    val minute: Int = 0,
    val jours: Set<Int> = emptySet()
)

/** Les phrases de Talos. Pures : tout se teste sans téléphone. */
object Phrases {

    fun geste(geste: Geste, details: Details): String = when (geste) {
        Geste.SILENCIEUX -> "je coupe la sonnerie"
        Geste.NE_PAS_DERANGER -> "j'active Ne pas déranger"
        Geste.LUMINOSITE -> "je baisse la luminosité"
        Geste.ECONOMISEUR -> "j'active l'économiseur"
        Geste.BLUETOOTH -> "je coupe le Bluetooth"
        Geste.WIFI -> "je coupe le Wi-Fi"
        Geste.VOLUME -> "je mets le volume à ${details.volume} %"
        Geste.MUSIQUE -> "je lance ta musique"
        Geste.REVEIL -> "je mets le réveil à ${heure(details.heure, details.minute)}"
        Geste.MODE_AVION -> "j'active le mode avion"
    }

    /** « Je coupe la sonnerie et j'active Ne pas déranger ? » */
    fun question(gestes: List<Geste>, details: Details): String =
        enumerer(gestes.map { geste(it, details) }).replaceFirstChar { it.uppercase() } + " ?"

    /** « Je remets le son ? », ou « Je remets tout comme avant ? » dès qu'il y a plusieurs choses. */
    fun retour(gestes: Collection<Geste>): String = when (gestes.singleOrNull()) {
        Geste.SILENCIEUX -> "Je remets le son ?"
        Geste.NE_PAS_DERANGER -> "Je coupe Ne pas déranger ?"
        Geste.LUMINOSITE -> "Je remets la luminosité ?"
        Geste.BLUETOOTH -> "Je rallume le Bluetooth ?"
        Geste.WIFI -> "Je rallume le Wi-Fi ?"
        Geste.ECONOMISEUR -> "Je coupe l'économiseur ?"
        Geste.MODE_AVION -> "Je coupe le mode avion ?"
        else -> "Je remets tout comme avant ?"
    }

    /** Titre et détail du compte rendu : « C'est fait » seulement pour ce que le téléphone confirme. */
    fun bilan(faits: List<Geste>, ecran: List<Geste>, rates: List<Geste>): Pair<String, String> = when {
        // Un seul raté : autant dire quoi faire.
        ecran == listOf(Geste.MUSIQUE) && rates.isEmpty() -> "Ton appli est ouverte" to "Elle n'a rien lancé toute seule : touche lecture."
        rates == listOf(Geste.MUSIQUE) && faits.isEmpty() && ecran.isEmpty() ->
            "Je n'ai pas pu lancer la musique" to "Vérifie « Affichage par-dessus les applis » dans Réglages, Autorisations."
        ecran.isNotEmpty() -> "Je t'ai ouvert l'écran" to
            titres(ecran) + if (rates.isEmpty()) "" else ". Pas pu : ${titres(rates)}"
        rates.isNotEmpty() -> (if (faits.isEmpty()) "Je n'ai pas pu" else "Fait, sauf") to titres(rates)
        else -> "C'est fait" to titres(faits)
    }

    fun bilanRetour(faits: List<Geste>, ecran: List<Geste>, rates: List<Geste>): Pair<String, String> = when {
        ecran.isNotEmpty() -> bilan(faits, ecran, rates)
        rates.isNotEmpty() -> "Je n'ai pas tout remis" to titres(rates)
        else -> "C'est remis" to titres(faits)
    }

    private fun titres(gestes: List<Geste>) = gestes.joinToString(" · ") { it.titre }

    fun heure(h: Int, m: Int): String = if (m == 0) "$h h" else "$h h %02d".format(m)

    fun jours(jours: Set<Int>): String = when (jours) {
        emptySet<Int>() -> "Une seule fois"
        (1..7).toSet() -> "Tous les jours"
        (1..5).toSet() -> "En semaine"
        setOf(6, 7) -> "Le week-end"
        else -> jours.sorted().joinToString(" ") { JOURS[it - 1] }
    }

    private val JOURS = listOf("lun.", "mar.", "mer.", "jeu.", "ven.", "sam.", "dim.")

    private fun enumerer(morceaux: List<String>): String =
        if (morceaux.size <= 1) morceaux.joinToString()
        else morceaux.dropLast(1).joinToString(", ") + " et " + morceaux.last()
}

/** Les règles qui décident si Talos a le droit de déranger. Pures elles aussi. */
object Regles {

    /** Même proposition : pas deux fois dans cet intervalle (câble débranché puis rebranché…). */
    const val REPOS_MS = 30 * 60_000L

    /** « Oui » d'affilée avant que Talos propose de le faire tout seul. */
    const val OUI_POUR_AUTO = 3

    /** Il a répondu non au mode automatique : on attend longtemps avant de reposer la question. */
    const val APRES_REFUS_AUTO = -7

    /** Branché puis débranché dans la soirée : la nuit n'est pas finie. */
    private const val NUIT_MIN_MS = 4 * 3_600_000L

    /** [debut] et [fin] en minutes depuis minuit ; la plage peut passer minuit. */
    fun dansPlage(minute: Int, debut: Int, fin: Int): Boolean =
        if (debut <= fin) minute in debut until fin else minute >= debut || minute < fin

    /** L'horloge a pu reculer : une date dans le futur ne bloque rien. */
    fun repose(derniere: Long, maintenant: Long): Boolean = maintenant - derniere !in 0 until REPOS_MS

    /** Franchit le seuil vers le bas, sans être en charge. Le tout premier niveau lu ne compte pas. */
    fun batterieFaible(avant: Int?, niveau: Int, seuil: Int, enCharge: Boolean): Boolean =
        !enCharge && avant != null && avant > seuil && niveau <= seuil

    fun nuitFinie(appliqueeA: Long, maintenant: Long, minute: Int, debut: Int, fin: Int): Boolean =
        maintenant - appliqueeA >= NUIT_MIN_MS && !dansPlage(minute, debut, fin)

    /** Le nouveau compteur de « oui » d'affilée. */
    fun compter(actuel: Int, oui: Boolean): Int = when {
        oui -> actuel + 1
        actuel < 0 -> actuel
        else -> 0
    }
}
