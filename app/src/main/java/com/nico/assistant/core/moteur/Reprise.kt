package com.nico.assistant.core.moteur

import com.nico.assistant.action.ActionType

/**
 * « Recommence », « vas-y, rappelle-les », « réessaie » : la même chose que la dernière fois. Ça se
 * comprend tout seul, sans demander à une IA qui n'a pas vu ce que le téléphone vient de faire.
 */
internal object Reprise {

    /** Au-delà, « rappelle-les » parle sans doute d'autre chose. */
    const val DELAI_MS = 5 * 60_000L

    private val AVANT = Regex("^(?:(?:vas y|allez|aller|bon|ok|okay|non|mais|et|alors|du coup|euh|bah|ben|oui|talos|jarvis|s il te plait|stp|tu peux|peux tu|essaie de|essaye de|quand meme) )+")
    private val APRES = Regex("(?: (?:talos|jarvis|stp|s il te plait|steuplait|encore(?: une fois)?|maintenant|du coup|quand meme|alors|la|une (?:deuxieme|autre) fois))+$")

    private val ENCORE = Regex("(?:recommenc(?:e|es|er)|re ?essa(?:ie|ye|yer|is)|essa(?:ie|ye) (?:encore|a nouveau|de nouveau)|ret(?:ente|enter|ry)|re ?fai(?:s|t|re)|relanc(?:e|er)|encore(?: une fois)?|une autre fois)(?: (?:le|la|les|ca|sa|un coup))?")
    private val EUX = "(?:le|la|les|lui|leur|eux)"
    private val APPEL = Regex("(?:r ?)?ap+el(?:le|les|er|ez|s)?(?: $EUX)?|telephone(?: $EUX)|contacte(?: $EUX)|rassemble(?: $EUX)")
    private val OUVRE = Regex("(?:re)?ouvr(?:e|es|ir)(?: $EUX)?")

    private val APPELS = setOf(ActionType.CALL_NUMBER, ActionType.OPEN_SNAP_CHAT, ActionType.OPEN_WHATSAPP_CHAT, ActionType.NCOS_MESSAGES)
    private val OUVERTURES = setOf(ActionType.LAUNCH_APP, ActionType.OPEN_SNAP_CHAT, ActionType.OPEN_WHATSAPP_CHAT, ActionType.OPEN_URL, ActionType.OPEN_SETTINGS)

    /**
     * @param types ce que Talos vient de faire
     * @param rate ça n'a pas marché : « vas-y » tout court veut alors dire « réessaie »
     */
    fun reconnait(phrase: String, types: Set<ActionType>, rate: Boolean): Boolean {
        val n = Phrase.normer(phrase)
        if (rate && Regex("(?:(?:allez|bon|ok|talos) )*(?:vas y|essaie|essaye)").matches(n)) return true
        val coeur = n.replace(AVANT, "")
        return listOf(coeur, coeur.replace(APRES, "")).any { c ->
            ENCORE.matches(c) || APPEL.matches(c) && types.any { it in APPELS } || OUVRE.matches(c) && types.any { it in OUVERTURES }
        }
    }
}
