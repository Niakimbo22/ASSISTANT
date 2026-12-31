package com.nico.assistant.action

/**
 * Catalogue des actions exécutables (spec §5.3).
 *
 * Lot 1 : seule l'énumération existe, elle sert de colonne typée à [com.nico.assistant.data.db.ActionEntity].
 * Les implémentations, le backend et le schéma de paramètres arrivent au lot 3 (`action/impl/`).
 * Ajouter une valeur ici ne doit jamais impliquer de branche `if` ailleurs.
 *
 * Chaque type porte son [ActionGlyph] : l'UI n'a jamais à décider elle-même de l'icône
 * d'une action. La couleur, elle, vient de la catégorie ([ActionCategory.accent]).
 */
enum class ActionType(
    /** Pictogramme affiché partout où l'action apparaît (liste, éditeur, sélecteur). */
    val glyph: ActionGlyph
) {
    // Applications & navigation — INTENT
    LAUNCH_APP(ActionGlyph.APPS),
    OPEN_URL(ActionGlyph.LINK),
    OPEN_SETTINGS(ActionGlyph.SETTINGS),
    SEND_INTENT(ActionGlyph.SEND),
    NAVIGATE_TO(ActionGlyph.NAVIGATION),
    SEARCH_WEB(ActionGlyph.WEB_SEARCH),

    // Communication — INTENT
    CALL_NUMBER(ActionGlyph.CALL),
    SEND_SMS(ActionGlyph.SMS),
    SHARE_TEXT(ActionGlyph.SHARE),
    OPEN_WHATSAPP_CHAT(ActionGlyph.CHAT),
    OPEN_SNAP_CHAT(ActionGlyph.CHAT),

    // Média — INTENT + ACCESSIBILITY
    PLAY_MUSIC_SEARCH(ActionGlyph.MUSIC),
    PLAY_MUSIC_UI(ActionGlyph.MUSIC_QUEUE),
    MEDIA_CONTROL(ActionGlyph.PLAY_PAUSE),

    // Système — SHIZUKU (sauf TOGGLE_TORCH / SET_VOLUME, réalisables en INTERNAL)
    TOGGLE_WIFI(ActionGlyph.WIFI),
    TOGGLE_BLUETOOTH(ActionGlyph.BLUETOOTH),
    TOGGLE_DND(ActionGlyph.DO_NOT_DISTURB),
    CONNECT_BLUETOOTH(ActionGlyph.BLUETOOTH_CONNECTED),
    TOGGLE_AIRPLANE(ActionGlyph.AIRPLANE),
    TOGGLE_ROTATION(ActionGlyph.ROTATION),
    /** Économie d'énergie, mode sombre, localisation… : voir `Reglage`. */
    TOGGLE_SETTING(ActionGlyph.SETTINGS),
    TOGGLE_TORCH(ActionGlyph.TORCH),
    SET_VOLUME(ActionGlyph.VOLUME),
    SET_BRIGHTNESS(ActionGlyph.BRIGHTNESS),
    RUN_SHELL(ActionGlyph.TERMINAL),

    // Utilitaires — INTERNAL
    SPEAK(ActionGlyph.SPEAK),
    VIBRATE(ActionGlyph.VIBRATE),
    WAIT(ActionGlyph.WAIT),
    SET_TIMER(ActionGlyph.TIMER),
    SET_ALARM(ActionGlyph.ALARM),
    CANCEL_ALARM(ActionGlyph.ALARM),
    STOPWATCH(ActionGlyph.TIMER),
    CREATE_NOTE(ActionGlyph.NOTE),
    COPY_TO_CLIPBOARD(ActionGlyph.COPY),
    SHOW_TOAST(ActionGlyph.NOTIFICATION),
    RUN_AUTOMATION(ActionGlyph.AUTOMATION),

    // Dans la conversation : poser une question, ou confier une consigne à l'IA
    ASK(ActionGlyph.QUESTION),
    AI_TASK(ActionGlyph.TALOS),

    // Pilotage de l'écran — ACCESSIBILITY
    TAKE_SCREENSHOT(ActionGlyph.SCREENSHOT),
    GLOBAL_ACTION(ActionGlyph.GESTURE),
    TAP_TEXT(ActionGlyph.TOUCH),
    TYPE_TEXT(ActionGlyph.KEYBOARD),

    // Applis NC.OS, par leur pont Talos — INTENT
    NCOS_APPELS(ActionGlyph.CALL),
    NCOS_MESSAGES(ActionGlyph.CHAT),
    NCOS_METEO(ActionGlyph.WEATHER),
    NCOS_HORLOGE(ActionGlyph.ALARM);

    /** Son résultat est une phrase à dire telle quelle, réussite ou non. */
    val repond: Boolean get() = this in REPONDENT

    /**
     * Son résultat se voit ou s'entend tout seul : le dire en plus ne sert à rien, et baisse la
     * musique (demande de Nico, 28/12/2026). Un échec, lui, se dit toujours. Restent parlés ceux
     * qu'on ne peut pas vérifier d'un coup d'œil : minuteur, réveil, message envoyé.
     */
    val seVoit: Boolean get() = this in SE_VOIENT

    companion object {
        private val SE_VOIENT = setOf(
            LAUNCH_APP, OPEN_URL, OPEN_SETTINGS, NAVIGATE_TO, SEARCH_WEB, CALL_NUMBER, SHARE_TEXT, OPEN_SNAP_CHAT,
            PLAY_MUSIC_SEARCH, PLAY_MUSIC_UI, MEDIA_CONTROL,
            TOGGLE_WIFI, TOGGLE_BLUETOOTH, TOGGLE_DND, CONNECT_BLUETOOTH, TOGGLE_AIRPLANE, TOGGLE_ROTATION, TOGGLE_SETTING, TOGGLE_TORCH,
            SET_VOLUME, SET_BRIGHTNESS, VIBRATE, WAIT, CREATE_NOTE, COPY_TO_CLIPBOARD, SHOW_TOAST,
            TAKE_SCREENSHOT, GLOBAL_ACTION, TAP_TEXT, TYPE_TEXT
        )
        private val REPONDENT = setOf(NCOS_APPELS, NCOS_MESSAGES, NCOS_METEO, NCOS_HORLOGE, STOPWATCH, CANCEL_ALARM)
    }
}
