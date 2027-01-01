package com.nico.assistant.prefs

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Accès centralisé aux préférences (SharedPreferences).
 * On y stocke le paquet de l'appli musique choisie (RVX, nom inconnu à priori)
 * et le comportement d'écoute automatique au démarrage.
 */
class Prefs(context: Context) {

    private val sp = context.applicationContext
        .getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Nom de paquet de l'appli musique cible sélectionnée par l'utilisateur. */
    var musicPackage: String?
        get() = sp.getString(KEY_MUSIC_PKG, null)
        set(value) = sp.edit().putString(KEY_MUSIC_PKG, value).apply()

    /** Écouter automatiquement le micro à l'ouverture de l'appli. */
    var autoListen: Boolean
        get() = sp.getBoolean(KEY_AUTO_LISTEN, true)
        set(value) = sp.edit().putBoolean(KEY_AUTO_LISTEN, value).apply()

    /** Seuils du moteur de matching (spec §4.4), réglables depuis les paramètres. */
    var confidentThreshold: Float
        get() = sp.getFloat(KEY_CONFIDENT, 0.75f)
        set(value) = sp.edit().putFloat(KEY_CONFIDENT, value.coerceIn(0.3f, 1f)).apply()

    var ambiguousFloor: Float
        get() = sp.getFloat(KEY_FLOOR, 0.45f)
        set(value) = sp.edit().putFloat(KEY_FLOOR, value.coerceIn(0.1f, 0.9f)).apply()

    var minimumGap: Float
        get() = sp.getFloat(KEY_GAP, 0.15f)
        set(value) = sp.edit().putFloat(KEY_GAP, value.coerceIn(0f, 0.5f)).apply()

    // --- Talos : écoute permanente du mot d'activation ------------------------

    /** L'utilisateur veut que Talos écoute en permanence (relancé après redémarrage). */
    var wakeEnabled: Boolean
        get() = sp.getBoolean(KEY_WAKE_ENABLED, false)
        set(value) = sp.edit().putBoolean(KEY_WAKE_ENABLED, value).apply()

    /** Mot d'activation choisi : nom de l'énum `WakeWord` (TALOS par défaut). */
    var wakeWord: String
        get() = sp.getString(KEY_WAKE_WORD, "TALOS").orEmpty()
        set(value) = sp.edit().putString(KEY_WAKE_WORD, value).apply()

    /** Confiance minimale pour se réveiller (0,5 à 0,97). Remplace l'ancienne sensibilité. */
    var wakeConfiance: Float
        get() = sp.getFloat(KEY_WAKE_CONFIANCE, 0.85f)
        set(value) = sp.edit().putFloat(KEY_WAKE_CONFIANCE, value.coerceIn(0.5f, 0.97f)).apply()

    /**
     * Les modèles du mot ont changé (1er janvier 2027) : une confiance montée ou baissée pour compenser les
     * défauts des anciens rendrait Talos sourd ou trop facile à réveiller. Une seule fois, elle revient au
     * réglage de départ.
     */
    fun recalerConfiance() {
        if (sp.getInt(KEY_REGLE_REVEIL, 1) >= REGLE_REVEIL) return
        sp.edit().remove(KEY_WAKE_CONFIANCE).putInt(KEY_REGLE_REVEIL, REGLE_REVEIL).apply()
    }

    /** Retirer du micro la musique que joue le haut-parleur, pour entendre son nom par-dessus. */
    var wakeSansEcho: Boolean
        get() = sp.getBoolean("wake_sans_echo", true)
        set(value) = sp.edit().putBoolean("wake_sans_echo", value).apply()

    /** Écouter son nom avec le micro des écouteurs quand rien ne se joue. Éteint : ça use leur batterie. */
    var wakeEcouteurs: Boolean
        get() = sp.getBoolean(KEY_WAKE_ECOUTEURS, false)
        set(value) = sp.edit().putBoolean(KEY_WAKE_ECOUTEURS, value).apply()

    /** Derniers réveils et appels refusés (voir `JournalReveils`). */
    /** Jusqu'où les arrêts inattendus de l'appli ont déjà été racontés, voir `Plantages`. */
    var arretsVusA: Long
        get() = sp.getLong("arrets_vus", 0L)
        set(value) { sp.edit().putLong("arrets_vus", value).apply() }

    var journalReveils: String
        get() = sp.getString(KEY_JOURNAL_REVEILS, "").orEmpty()
        set(value) = sp.edit().putString(KEY_JOURNAL_REVEILS, value).apply()

    /** Vérifier chaque réveil avec la voix apprise, quand il y en a une. */
    var wakeMyVoice: Boolean
        get() = sp.getBoolean(KEY_WAKE_MY_VOICE, true)
        set(value) = sp.edit().putBoolean(KEY_WAKE_MY_VOICE, value).apply()

    /** Reconnaître l'utilisateur à sa voix, et répondre aux autres sans rien de personnel. */
    var knowMe: Boolean
        get() = sp.getBoolean(KEY_KNOW_ME, true)
        set(value) = sp.edit().putBoolean(KEY_KNOW_ME, value).apply()

    /** Téléphone verrouillé : sa voix suffit pour tout ce qui n'est pas inoffensif. */
    var verrouMaVoix: Boolean
        get() = sp.getBoolean("verrou_ma_voix", true)
        set(value) = sp.edit().putBoolean("verrou_ma_voix", value).apply()

    /** Écoutes d'affilée où le moteur vocal n'a rien rendu de notre son ; à la deuxième, on arrête de le lui passer. */
    var echecsPartage: Int
        get() = sp.getInt(KEY_ECHECS_PARTAGE, 0)
        set(value) = sp.edit().putInt(KEY_ECHECS_PARTAGE, value).apply()

    /** Pourquoi le partage du son a été coupé tout seul (vide : jamais). */
    var souciPartage: String
        get() = sp.getString(KEY_SOUCI_PARTAGE, "").orEmpty()
        set(value) = sp.edit().putString(KEY_SOUCI_PARTAGE, value).apply()

    /**
     * Posé pendant une écoute avec notre son, écrit tout de suite : encore là au démarrage, c'est
     * que l'appli est morte en plein milieu.
     */
    var partageEnCours: Boolean
        get() = sp.getBoolean(KEY_PARTAGE_EN_COURS, false)
        set(value) { sp.edit().putBoolean(KEY_PARTAGE_EN_COURS, value).commit() }

    /** Résultat du test du son partagé : nom de `PartageMicro`. */
    var partageMicro: String
        get() = sp.getString(KEY_PARTAGE_MICRO, "INCONNU").orEmpty()
        set(value) = sp.edit().putString(KEY_PARTAGE_MICRO, value).apply()

    /**
     * Transcrire avec le service en ligne du moteur vocal : plus juste, mais la voix quitte le
     * téléphone. Coupé par défaut, Nico tient à une écoute locale.
     */
    var ecoutePrecise: Boolean
        get() = sp.getBoolean(KEY_ECOUTE_PRECISE, false)
        set(value) = sp.edit().putBoolean(KEY_ECOUTE_PRECISE, value).apply()

    /** Petit son quand Talos se réveille. */
    var wakeChime: Boolean
        get() = sp.getBoolean(KEY_WAKE_CHIME, true)
        set(value) = sp.edit().putBoolean(KEY_WAKE_CHIME, value).apply()

    /** Mode Voix : quand on lui parle, il répond à voix haute. Sinon, mode Texte : il écrit sa réponse. */
    var speakReplies: Boolean
        get() = sp.getBoolean(KEY_SPEAK_REPLIES, true)
        set(value) = sp.edit().putBoolean(KEY_SPEAK_REPLIES, value).apply()

    /** En mode Voix, afficher aussi ce qu'il dit. */
    var texteVisible: Boolean
        get() = sp.getBoolean(KEY_TEXTE_VISIBLE, true)
        set(value) = sp.edit().putBoolean(KEY_TEXTE_VISIBLE, value).apply()

    /** Une valeur, et ses changements : la carte et les réglages montrent toujours la même chose. */
    fun <T> suivre(lire: Prefs.() -> T): Flow<T> = callbackFlow {
        val ecoute = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(lire()) }
        sp.registerOnSharedPreferenceChangeListener(ecoute)
        trySend(lire())
        awaitClose { sp.unregisterOnSharedPreferenceChangeListener(ecoute) }
    }.distinctUntilChanged()

    /** Apparence : AUTO, LIGHT ou DARK (nom de l'énum `Appearance`). */
    var appearance: String
        get() = sp.getString(KEY_APPEARANCE, "AUTO").orEmpty()
        set(value) = sp.edit().putString(KEY_APPEARANCE, value).apply()

    fun resetThresholds() {
        sp.edit().remove(KEY_CONFIDENT).remove(KEY_FLOOR).remove(KEY_GAP).apply()
    }

    companion object {
        // Doit correspondre au chemin déclaré dans backup_rules.xml.
        const val FILE = "nico_assistant_prefs"
        private const val KEY_MUSIC_PKG = "music_package"
        private const val KEY_TEXTE_VISIBLE = "texte_visible"
        private const val KEY_AUTO_LISTEN = "auto_listen"
        private const val KEY_CONFIDENT = "match_confident"
        private const val KEY_FLOOR = "match_floor"
        private const val KEY_GAP = "match_gap"
        private const val KEY_WAKE_ENABLED = "wake_enabled"
        private const val KEY_WAKE_WORD = "wake_word_modele"
        private const val KEY_WAKE_ECOUTEURS = "wake_ecouteurs"
        private const val KEY_WAKE_CONFIANCE = "wake_confiance"
        private const val KEY_REGLE_REVEIL = "wake_regle"

        /** À augmenter quand le modèle du mot change d'échelle. */
        private const val REGLE_REVEIL = 3
        private const val KEY_JOURNAL_REVEILS = "journal_reveils"
        private const val KEY_WAKE_MY_VOICE = "wake_my_voice"
        private const val KEY_KNOW_ME = "know_me"
        private const val KEY_PARTAGE_MICRO = "partage_micro"
        private const val KEY_ECHECS_PARTAGE = "echecs_partage"
        private const val KEY_SOUCI_PARTAGE = "souci_partage"
        private const val KEY_PARTAGE_EN_COURS = "partage_en_cours"
        private const val KEY_ECOUTE_PRECISE = "ecoute_precise"
        private const val KEY_WAKE_CHIME = "wake_chime"
        private const val KEY_SPEAK_REPLIES = "speak_replies"
        private const val KEY_APPEARANCE = "appearance"
    }
}
