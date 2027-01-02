package com.nico.assistant.ia

import android.content.Context
import com.nico.assistant.tts.Prononciation

/** Quel cerveau répond quand aucun raccourci ne correspond. */
enum class ChoixCerveau(val titre: String, val detail: String) {
    LES_DEUX("Les deux", "Gemini quand il y a Internet, sinon celle du téléphone"),
    GEMINI("Gemini", "La plus maligne et la plus rapide. Il faut Internet"),
    LOCAL("Sur le téléphone", "Privée et sans Internet, mais plus lente"),
    AUCUN("Désactivée", "Seulement les demandes simples et tes réflexes")
}

/**
 * Modèle Gemini voulu. On ne code pas un seul nom en dur : Google renomme ses modèles, alors
 * on prend le premier de la liste que la clé a vraiment le droit d'utiliser.
 */
enum class ModeGemini(val titre: String, val detail: String, val preferes: List<String>) {
    RAPIDE(
        "Rapide",
        "Un ordre part tout de suite, une vraie question le fait réfléchir un peu",
        listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-flash-lite-latest", "gemini-2.5-flash-lite")
    ),
    MALIN(
        "Malin",
        "Le modèle le plus malin pour tout, ordres compris : plus lent",
        listOf("gemini-3.8-flash", "gemini-3.6-flash", "gemini-flash-latest", "gemini-3-flash-preview", "gemini-2.5-flash")
    );

    /** Tous les modèles à essayer : ceux du mode, puis ceux de l'autre, en alternant pour en changer vraiment. */
    val ordre: List<String>
        get() {
            val autres = entries.first { it != this }.preferes
            return (preferes.take(3) + autres.take(2) + preferes.drop(3) + autres.drop(2)).distinct()
        }

    companion object {
        /**
         * Pour une vraie question à la voix. Sans abonnement, Google ne donne que quelques dizaines
         * de réponses par jour à chacun des modèles malins : on passe de l'un à l'autre, puis aux
         * rapides, qui réfléchissent un peu eux aussi.
         */
        val QUESTIONS = listOf(
            "gemini-3.8-flash", "gemini-3.6-flash", "gemini-3-flash-preview", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-2.5-flash"
        )
    }
}

enum class Ton(val titre: String, val exemple: String) {
    JARVIS("Jarvis", "« C'est fait, Monsieur. Autre chose ? »"),
    POTE("Pote", "« Ça roule, c'est lancé ! »"),
    NEUTRE("Neutre", "« Minuteur lancé. »")
}

enum class Longueur(val titre: String, val consigne: String) {
    COURTE("Courtes", "Une phrase, deux au maximum."),
    NORMALE("Normales", "Deux ou trois phrases."),
    DETAILLEE("Détaillées", "Développe, mais reste agréable à écouter : six phrases au plus.")
}

/** Qui écoute ses phrases. Google écoute mieux, mais le son part chez lui : il faut un vrai oui. */
enum class ChoixEcoute { A_DEMANDER, TOUJOURS, NON }

/** Sa voix ne part chez Google qu'avec son accord : Talos le demande au premier doute. */
enum class ChoixReecoute { A_DEMANDER, OUI, NON }

/** Ce qui fait taire Talos pendant qu'il répond. Toucher la carte marche toujours. */
enum class ModeInterruption(val titre: String, val detail: String) {
    VOIX("Ma voix", "Parle par-dessus lui : il se tait tout de suite et t'écoute. Si ce n'était pas toi, il reprend où il en était."),
    MOT("Son nom", "Dis son mot d'activation pour le couper. Mieux avec la télé ou du monde autour."),
    TOUCHER("Toucher", "Touche la carte pour le couper.")
}

/**
 * Réglages de l'IA de Talos. Fichier séparé des préférences de l'app : il contient la clé
 * Gemini, qui ne doit pas partir dans la sauvegarde Google (voir backup_rules.xml).
 */
class ReglagesIa(context: Context) {

    private val sp = context.applicationContext.getSharedPreferences(FICHIER, Context.MODE_PRIVATE)

    var cerveau: ChoixCerveau
        get() = enumOr(sp.getString(K_CERVEAU, null), ChoixCerveau.LES_DEUX)
        set(value) = sp.edit().putString(K_CERVEAU, value.name).apply()

    var cleGemini: String
        get() = sp.getString(K_CLE, "").orEmpty()
        set(value) = sp.edit().putString(K_CLE, value.trim()).remove(K_MODELE).apply()

    init {
        // Le choix d'avant valait pour tout ; la voix repart sur le plus rapide (demande de Nico, 25/12).
        if (sp.contains(ANCIEN_MODE)) sp.edit().apply {
            if (sp.getString(ANCIEN_MODE, null) != ModeGemini.RAPIDE.name) remove(K_MODELE)
        }.remove(ANCIEN_MODE).apply()
    }

    /** Une réponse à lire peut attendre quelques secondes de plus : Gemini réfléchit davantage. */
    var reflechirALEcrit: Boolean
        get() = sp.getBoolean(K_REFLECHIR, true)
        set(value) = sp.edit().putBoolean(K_REFLECHIR, value).apply()

    /** Pour les réponses à voix haute. */
    var modeGemini: ModeGemini
        get() = enumOr(sp.getString(K_MODE, null), ModeGemini.RAPIDE)
        set(value) = sp.edit().putString(K_MODE, value.name).remove(K_MODELE).apply()

    /** Nom exact du modèle retenu pour la clé et le mode (vide : à redemander à Google). */
    var modeleGemini: String
        get() = sp.getString(K_MODELE, "").orEmpty()
        set(value) = sp.edit().putString(K_MODELE, value).apply()

    var prenom: String
        get() = sp.getString(K_PRENOM, "").orEmpty()
        set(value) = sp.edit().putString(K_PRENOM, value.trim()).apply()

    /** Comment Talos s'adresse à toi : le prénom, « Monsieur », un surnom… */
    var appellation: String
        get() = sp.getString(K_APPELLATION, "").orEmpty().ifBlank { prenom }
        set(value) = sp.edit().putString(K_APPELLATION, value.trim()).apply()

    /** Comment ce nom s'écrit pour être bien dit (vide : tel quel). Oublié si le nom change. */
    var prononciation: String
        get() = if (Prononciation.memeNom(sp.getString(K_PRONONCE_NOM, "").orEmpty(), appellation)) sp.getString(K_PRONONCE, "").orEmpty() else ""
        set(value) = sp.edit().putString(K_PRONONCE, value.trim()).putString(K_PRONONCE_NOM, appellation).apply()

    /** Talos peut poser une petite question de temps en temps, pour mieux connaître l'utilisateur. */
    var curieux: Boolean
        get() = sp.getBoolean("curieux", true)
        set(value) = sp.edit().putBoolean("curieux", value).apply()

    var derniereCuriosite: Long
        get() = sp.getLong("curiosite_quand", 0)
        set(value) = sp.edit().putLong("curiosite_quand", value).apply()

    var themeCuriosite: Int
        get() = sp.getInt("curiosite_theme", 0)
        set(value) = sp.edit().putInt("curiosite_theme", value).apply()

    var ton: Ton
        get() = enumOr(sp.getString(K_TON, null), Ton.JARVIS)
        set(value) = sp.edit().putString(K_TON, value.name).apply()

    var longueur: Longueur
        get() = enumOr(sp.getString(K_LONGUEUR, null), Longueur.COURTE)
        set(value) = sp.edit().putString(K_LONGUEUR, value.name).apply()

    var humour: Boolean
        get() = sp.getBoolean(K_HUMOUR, true)
        set(value) = sp.edit().putBoolean(K_HUMOUR, value).apply()

    /** L'IA a le droit d'agir sur le téléphone (sinon elle ne fait que répondre). */
    var piloter: Boolean
        get() = sp.getBoolean(K_PILOTER, true)
        set(value) = sp.edit().putBoolean(K_PILOTER, value).apply()

    /** Le micro se rouvre après une réponse, pour enchaîner sans rappeler Talos. */
    var conversation: Boolean
        get() = sp.getBoolean(K_CONVERSATION, true)
        set(value) = sp.edit().putBoolean(K_CONVERSATION, value).apply()

    /** Talos retient ce que tu lui apprends sur toi. */
    var memoire: Boolean
        get() = sp.getBoolean(K_MEMOIRE, true)
        set(value) = sp.edit().putBoolean(K_MEMOIRE, value).apply()

    /**
     * Voix de Talos : une voix naturelle Supertonic (`M5`…`F5`), ou [VOIX_SYSTEME] pour la
     * synthèse d'Android. La voix naturelle n'est utilisée qu'une fois téléchargée.
     */
    var voix: String
        get() = sp.getString(K_VOIX, "M5").orEmpty()
        set(value) = sp.edit().putString(K_VOIX, value).apply()

    /** Vitesse de la voix, 0.5 (lente) à 1.8 (rapide). */
    var vitesseVoix: Float
        get() = sp.getFloat(K_VITESSE, 1.0f)
        set(value) = sp.edit().putFloat(K_VITESSE, value.coerceIn(0.5f, 1.8f)).apply()

    /** Hauteur de la voix, 0.6 (grave) à 1.5 (aiguë). */
    var hauteurVoix: Float
        get() = sp.getFloat(K_HAUTEUR, 0.92f)
        set(value) = sp.edit().putFloat(K_HAUTEUR, value.coerceIn(0.6f, 1.5f)).apply()

    /** Silence avant de répondre : nom de [com.nico.assistant.core.stt.Reactivite]. */
    var reactivite: String
        get() = sp.getString(K_REACTIVITE, "RAPIDE").orEmpty()
        set(value) = sp.edit().putString(K_REACTIVITE, value).apply()

    /** Comment couper la parole à Talos. */
    var interruption: ModeInterruption
        get() = enumOr(sp.getString(K_INTERRUPTION, null), ModeInterruption.VOIX)
        set(value) = sp.edit().putString(K_INTERRUPTION, value.name).apply()

    /** Taux de reconnaissance exigé pour le couper à la voix. */
    var confianceCoupure: Float
        get() = sp.getFloat(K_CONFIANCE_COUPURE, com.nico.assistant.core.interruption.ConfianceCoupure.DEFAUT)
        set(value) = sp.edit().putFloat(K_CONFIANCE_COUPURE, value).apply()

    /** Voir `JournalCoupures`. */
    var journalCoupures: String
        get() = sp.getString(K_JOURNAL_COUPURES, "").orEmpty()
        set(value) = sp.edit().putString(K_JOURNAL_COUPURES, value).apply()

    /** Google écoute chaque phrase, en direct, quand il y a Internet. */
    var ecoute: ChoixEcoute
        get() = enumOr(sp.getString("ecoute", null), ChoixEcoute.A_DEMANDER)
        set(value) = sp.edit().putString("ecoute", value.name).apply()

    /** Faire réécouter une phrase à Google quand Talos n'est pas sûr de l'avoir bien entendue. */
    var reecoute: ChoixReecoute
        get() = enumOr(sp.getString("reecoute", null), ChoixReecoute.A_DEMANDER)
        set(value) = sp.edit().putString("reecoute", value.name).apply()

    var accueilVu: Boolean
        get() = sp.getBoolean(K_ACCUEIL, false)
        set(value) = sp.edit().putBoolean(K_ACCUEIL, value).apply()

    val geminiPossible: Boolean get() = cerveau in setOf(ChoixCerveau.GEMINI, ChoixCerveau.LES_DEUX) && cleGemini.isNotBlank()
    val localVoulu: Boolean get() = cerveau in setOf(ChoixCerveau.LOCAL, ChoixCerveau.LES_DEUX)

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        runCatching { enumValueOf<E>(name.orEmpty()) }.getOrDefault(default)

    companion object {
        const val FICHIER = "talos_ia"
        const val VOIX_SYSTEME = "SYSTEME"
        private const val K_VOIX = "voix"
        private const val K_CERVEAU = "cerveau"
        private const val K_CLE = "cle_gemini"
        private const val ANCIEN_MODE = "mode_gemini"
        private const val K_MODE = "mode_voix"
        private const val K_REFLECHIR = "reflechir_a_l_ecrit"
        private const val K_MODELE = "modele_gemini"
        private const val K_PRENOM = "prenom"
        private const val K_APPELLATION = "appellation"
        private const val K_PRONONCE = "prononciation"
        private const val K_PRONONCE_NOM = "prononciation_nom"
        private const val K_TON = "ton"
        private const val K_LONGUEUR = "longueur"
        private const val K_HUMOUR = "humour"
        private const val K_PILOTER = "piloter"
        private const val K_CONVERSATION = "conversation"
        private const val K_MEMOIRE = "memoire"
        private const val K_VITESSE = "vitesse_voix"
        private const val K_HAUTEUR = "hauteur_voix"
        private const val K_REACTIVITE = "reactivite"
        private const val K_INTERRUPTION = "interruption"
        private const val K_CONFIANCE_COUPURE = "confiance_coupure"
        private const val K_JOURNAL_COUPURES = "journal_coupures"
        private const val K_ACCUEIL = "accueil_vu"
    }
}
