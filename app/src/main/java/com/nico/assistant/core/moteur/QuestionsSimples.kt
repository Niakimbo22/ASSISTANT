package com.nico.assistant.core.moteur

import com.nico.assistant.action.ActionType
import com.nico.assistant.action.impl.NcosAppelsAction
import com.nico.assistant.action.impl.NcosHorlogeAction
import com.nico.assistant.action.impl.NcosMessagesAction
import com.nico.assistant.data.model.ActionSpec
import com.nico.assistant.ncos.AppNcos

/**
 * Les questions que le téléphone sait régler seul, dites n'importe comment : « à quelle heure elle
 * est ma prochaine alarme », « ma batterie elle est à combien ». Lister les tournures ne suffit
 * pas : il en manquait toujours une, et la phrase partait à l'IA, qui ne répond pas sans Internet.
 *
 * Ici, l'ordre des mots ne compte pas. Il faut le mot du sujet (« alarme »), un signe que c'est une
 * question (« quelle heure », « combien »), et **rien d'autre que des mots connus** : « mets »,
 * « à Tokyo » ou « papa » suffisent à laisser la phrase à quelqu'un d'autre. Ces réponses ne font
 * que lire : se tromper ne casse rien.
 */
internal object QuestionsSimples {

    private val COMMUNS = mots(
        "a est c ce que qu qui quoi il ils elle elles on y t m me moi je j ai as tu la le les l de d du des un une et en " +
            "ma mon mes ta ton tes quel quelle quels quelles combien deja encore bien juste la ici dis dit donne donner dire sais savoir montre stp " +
            "peux peut sont aujourd hui actuellement moment"
    )

    private fun mots(liste: String): Set<String> = liste.split(' ').toSet()

    /**
     * @param sujet de quoi il parle
     * @param signe ce qui en fait une question
     * @param debuts un ordre, s'il commence la phrase : « programme ma prochaine alarme »
     */
    private class Sorte(autres: String, sujet: String, signe: String, debuts: String = "", communs: Set<String> = COMMUNS) {
        private val permis = communs + mots(autres)
        private val sujet = Regex("\\b(?:$sujet)\\b")
        private val signe = Regex("\\b(?:$signe)\\b")
        private val debuts = mots(debuts)

        fun reconnait(n: String): Boolean {
            val phrase = n.split(' ')
            return phrase.size <= MAX_MOTS && phrase.first() !in debuts && phrase.all { it in permis } && sujet.containsMatchIn(n) && signe.containsMatchIn(n)
        }
    }

    /** « c'est quoi mon réveil », mais pas « c'est quoi un réveil ». */
    private const val DEMANDE = "combien|quels?|quelles?|est ce qu?e?|quoi (?:mon|ma|mes)"

    private val ALARMES = Sorte(
        "alarme alarmes alarm reveil reveils prochain prochaine prochains prochaines heure heures quand sonne sonnent sonner sonnera va vont doit dois " +
            "programme programmes programmee programmees regle regles reglee reglees prevu prevus prevue prevues mis mise active actives activee activees actif actifs autre autres " +
            "demain matin soir nuit cette temps dans avant reste dormir pour liste rappelle",
        "alarmes?|alarm|reveils?", "$DEMANDE|quand|prochaine?s?|mes|(?:j ai|ai je|y a t il|il y a)(?: \\w+)? (?:un|une|des|mon|d)",
        debuts = "programme regle active sonne reveil alarme"
    )
    private val LEVER = Sorte(
        "heure heures reveille reveilles reveiller reveil leve lever dois doit demain matin soir nuit cette pour suis cense rappelle",
        // « tu me réveilles » arrive sans son « tu me » : [Politesse] l'a pris pour un ordre poli.
        "me (?:reveilles?|reveiller|leve|lever)|^reveilles", "quelle heure"
    )
    private val MINUTEURS = Sorte(
        "minuteur minuteurs timer timers minuterie temps minute minutes seconde secondes reste restant restantes sur au dans avant fin ou cours tourne tournent toujours fini finie " +
            "termine sonne sonner va quand heure pour",
        "minuteurs?|timers?|minuterie", "$DEMANDE|reste|restant|quand|ou (?:il |elle )?en|en est|ou|en cours|mes|toujours|fini|(?:j ai|ai je|y a t il|il y a) (?:un|des)",
        debuts = "termine sonne minuteur timer"
    )
    private val HEURE = Sorte(
        "heure exacte actuelle exactement precisement est maintenant connais tu affiche avoir puis savoir dit",
        "quelle heure|l heure", "quelle|quoi|donne|dis|dit|dire|as|sais|qu il est|connais|montre|affiche|avoir|savoir", communs = COMMUNS - setOf("a", "de", "des", "un", "une", "y", "et", "du", "d")
    )
    private val JOUR = Sorte(
        "jour date mois annee sommes nous sera serons etait etions exacte actuelle demain apres hier maintenant affiche avoir puis savoir dit",
        "quel jour|quelle date|la date|le combien|quel mois|quelle annee|quel est le jour|quoi le jour", "quels?|quelles?|combien|quoi|donne|dis|dit|dire|sais|montre|affiche|avoir|savoir",
        communs = COMMUNS - setOf("a", "y", "des", "un", "une", "mes", "ma", "mon")
    )
    private val BATTERIE = Sorte(
        "batterie batteries charge chargee decharge dechargee telephone portable tel niveau pourcentage pourcent pourcents pour cent etat reste restant assez beaucoup ou sur maintenant",
        "batteries?|(?:telephone|portable|tel) (?:il |elle )?(?:est )?(?:bien |encore )?(?:decharge|charge)|combien (?:de |il est |est )?charge", "$DEMANDE|niveau|pourcentage|etat|reste|ou en|en est|encore|assez",
        debuts = "charge"
    )
    private val APPELS = Sorte(
        "appel appels manque manques rate rates loupe loupes absence absences appele appelee appeler telephone recu recus eu ont quelqu personne dernier derniers recemment essaye tente pas reponse sans",
        "appels? (?:\\w+ )?(?:manques?|rates?|loupes?|absence)|(?:manques?|rates?|loupes?|recus?|eu) (?:\\w+ )?(?:\\w+ )?appels?|qu(?:i|elqu un) (?:est ce qui )?(?:m a|ma|a) (?:appelee?|telephone|essaye de m appeler|tente de m appeler)|qui a (?:essaye|tente) de m appeler",
        "$DEMANDE|qui|quelqu un|mes|les|donne|dis|(?:j ai|ai je)"
    )
    private val MESSAGES = Sorte(
        "message messages sms texto textos recu recus eu nouveau nouveaux nouvel non lu lus attente dernier derniers ecrit quelqu ont",
        "messages?|sms|textos?|(?:qui|quelqu un) (?:est ce qui )?m a ecrit", "$DEMANDE|qui|quelqu un|mes|(?:j ai|ai je)"
    )

    /** Ce qui se demande à une appli ou au téléphone ; l'heure et la batterie se répondent sur place. */
    fun comprendre(n: String, ncos: Set<AppNcos>, repertoire: Repertoire, maintenant: Long): Commande? = when {
        // Même sans Clock : Android connaît le prochain réveil.
        ALARMES.reconnait(n) || LEVER.reconnait(n) -> lire("Alarmes", ActionType.NCOS_HORLOGE, NcosHorlogeAction.PARAM_COMMAND, NcosHorlogeAction.ALARMES)
        AppNcos.CLOCK in ncos && MINUTEURS.reconnait(n) -> lire("Minuteur", ActionType.NCOS_HORLOGE, NcosHorlogeAction.PARAM_COMMAND, NcosHorlogeAction.MINUTEURS)
        APPELS.reconnait(n) ->
            if (AppNcos.DIAL in ncos) lire("Appels manqués", ActionType.NCOS_APPELS, NcosAppelsAction.PARAM_COMMAND, NcosAppelsAction.MANQUES)
            else PhrasesUtiles.quiAAppele(repertoire, maintenant, manque = Regex("\\b(?:manques?|rates?|loupes?|absences?)\\b").containsMatchIn(n))
        AppNcos.PING in ncos && MESSAGES.reconnait(n) -> lire("Messages", ActionType.NCOS_MESSAGES, NcosMessagesAction.PARAM_COMMAND, NcosMessagesAction.NON_LUS)
        else -> null
    }

    fun demandeLHeure(n: String): Boolean = HEURE.reconnait(n)
    fun demandeLeJour(n: String): Boolean = JOUR.reconnait(n)
    fun demandeLaBatterie(n: String): Boolean = BATTERIE.reconnait(n)

    /** La réponse vient de l'appli ; la phrase d'ici ne sert que si elle n'a rien dit. */
    private fun lire(libelle: String, type: ActionType, cle: String, commande: String) =
        Commande(libelle, listOf(ActionSpec(type = type, params = mapOf(cle to commande), critical = true)), "C'est fait.")

    /** Au-delà, il raconte quelque chose. */
    private const val MAX_MOTS = 16
}
