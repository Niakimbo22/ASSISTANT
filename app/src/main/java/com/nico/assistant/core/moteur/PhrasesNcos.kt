package com.nico.assistant.core.moteur

import com.nico.assistant.core.stt.Ponctuation
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.impl.CallNumberAction
import com.nico.assistant.action.impl.NcosAppelsAction
import com.nico.assistant.action.impl.NcosHorlogeAction
import com.nico.assistant.action.impl.NcosMessagesAction
import com.nico.assistant.action.impl.NcosMeteoAction
import com.nico.assistant.data.model.ActionSpec
import com.nico.assistant.ncos.AppNcos
import java.util.Calendar

/**
 * Les demandes adressées aux applis NC.OS, comprises sans IA. Même règle d'or que
 * [MoteurInterne] : la phrase entière, ou rien.
 */
internal object PhrasesNcos {

    fun comprendre(p: Phrase, pretes: Set<AppNcos>, maintenant: Long): Commande? {
        val n = p.norme
        return (if (AppNcos.DIAL in pretes) appel(p) else null)
            ?: (if (AppNcos.PING in pretes) messages(n) else null)
            ?: (if (AppNcos.BRUME in pretes) meteo(p, maintenant) else null)
            ?: (if (AppNcos.CLOCK in pretes) horloge(n) else null)
    }

    private fun commande(libelle: String, type: ActionType, params: Map<String, String>, muette: Boolean = false, confirmation: Question? = null) =
        // La réponse vient de l'appli ; celle-ci ne sert que si elle n'a rien dit.
        Commande(libelle, listOf(ActionSpec(type = type, params = params, critical = true)), "C'est fait.", muette = muette, confirmation = confirmation)

    // --- Appels ------------------------------------------------------------------

    private const val HP = "(?:en |sur |avec |et mets |et met |et active )?(?:le |un )?hauts? parleurs?"
    private val DECROCHER = Regex("(?:decroch(?:e|er|es)|repon(?:ds|dre)|(?:pren(?:ds|dre)|accept(?:e|er)) (?:l |cet )appel)(?: (?:a )?(?:l |cet )appel| au telephone)?( $HP)?")
    private val REFUSER = Regex("(?:refus(?:e|er)|rejet(?:te|er)|ignor(?:e|er))(?: (?:l |cet )appel)?(?: et (?:dis|ecris|reponds|envoie)(?: lui)?(?: qu?e?)? (.+))?")
    private val RACCROCHER = Regex("raccroch(?:e|er|es)|(?:termin(?:e|er)|coup(?:e|er)|arret(?:e|er)|fini(?:s|r)) (?:l |cet )appel")
    private val HP_ON = Regex("(?:(?:re)?mets?|mettre|met|active|passe|passer|bascule) (?:l appel )?(?:en |sur |le )?(?:mode )?hauts? parleurs?|hauts? parleurs?")
    private val HP_OFF = Regex("(?:coupe|desactive|enleve|arrete|retire|eteins) (?:le )?(?:mode )?hauts? parleurs?")
    private val MUET_ON = Regex("(?:coupe|desactive|eteins) (?:le |mon )micro")
    private val MUET_OFF = Regex("(?:rallume|reactive|remets|rouvre|active) (?:le |mon )micro")
    private val ATTENTE = Regex("mets? (?:l appel |le |la )?en attente")
    private val REPRENDRE = Regex("(?:reprends|reprendre) (?:l |cet )appel")
    private val QUI = Regex("(?:c est )?qui (?:est ce qui )?(?:m )?appelle")
    private val MANQUES = Regex("(?:(?:est ce que )?(?:j ai|ai je)(?: eu| recu)? (?:des |un |combien d )?|(?:quels sont |donne(?: moi)? |dis moi )?(?:mes |les )?)appels? manques?|qui (?:est ce qui )?m a appele|(?:est ce que )?quelqu un m a appele")

    private fun appel(p: Phrase): Commande? {
        val n = p.norme
        fun faire(libelle: String, c: String, muette: Boolean = true) = commande(libelle, ActionType.NCOS_APPELS, mapOf(NcosAppelsAction.PARAM_COMMAND to c), muette)
        DECROCHER.matchEntire(n)?.let { m ->
            return if (m.groupValues[1].isEmpty()) faire("Décrocher", NcosAppelsAction.DECROCHER) else faire("Décrocher", NcosAppelsAction.DECROCHER_HP)
        }
        REFUSER.matchEntire(n)?.let { m ->
            val dit = m.groups[1] ?: return faire("Refuser l'appel", NcosAppelsAction.REFUSER)
            val message = Ponctuation.mettre(p.sous(dit.range).brut(ponctuation = true))
            return commande(
                "Refuser l'appel", ActionType.NCOS_APPELS,
                mapOf(NcosAppelsAction.PARAM_COMMAND to NcosAppelsAction.REFUSER, NcosAppelsAction.PARAM_MESSAGE to message),
                muette = true, confirmation = Question("Je refuse et j'écris : « $message » ?")
            )
        }
        return when {
            RACCROCHER.matches(n) -> faire("Raccrocher", NcosAppelsAction.RACCROCHER)
            HP_ON.matches(n) -> faire("Haut-parleur", NcosAppelsAction.HP_ON)
            HP_OFF.matches(n) -> faire("Haut-parleur", NcosAppelsAction.HP_OFF)
            MUET_ON.matches(n) -> faire("Micro", NcosAppelsAction.MUET_ON)
            MUET_OFF.matches(n) -> faire("Micro", NcosAppelsAction.MUET_OFF)
            ATTENTE.matches(n) -> faire("Attente", NcosAppelsAction.ATTENTE)
            REPRENDRE.matches(n) -> faire("Attente", NcosAppelsAction.REPRENDRE)
            QUI.matches(n) -> faire("Appel", NcosAppelsAction.QUI, muette = false)
            MANQUES.matches(n) -> faire("Appels manqués", NcosAppelsAction.MANQUES, muette = false)
            else -> null
        }
    }

    // --- Messages ----------------------------------------------------------------

    private const val MSG = "(?:messages?|sms|textos?)"
    private const val LIS = "(?:(?:re)?lis|(?:re)?lire|(?:re)?lises|donne|dis|montre)(?: moi)?"
    private val NON_LUS = Regex("$LIS (?:tous )?(?:mes|les|mon|le) (?:nouveaux? |derniers? )?$MSG(?: non lus?| recus?| que j ai (?:recus?|eus?|pas lus?))?(?: (?:de|sur|dans) ping)?|(?:lis|lire) (?:moi )?ping|(?:est ce que )?(?:j ai|ai je) (?:recu |eu )?quoi comme (?:nouveaux? )?$MSG|(?:est ce que )?(?:j ai|ai je)(?: recu| eu)? (?:des |un |de )?(?:nouveaux? )?$MSG|(?:est ce que )?(?:quelqu un|qui) m a (?:ecrit|envoye un $MSG)|(?:quels sont )?mes (?:nouveaux |derniers )$MSG")
    private val LUS = Regex("marqu(?:e|er) (?:tous )?(?:mes |les )?$MSG (?:comme |en )?lus?|marqu(?:e|er) tout (?:comme |en )?lu")
    private val DE_CONTACT = listOf(
        Regex("$LIS (?:le |les )(?:derniers? )?$MSG (?:de |d |du )(.+)"),
        Regex("(?:qu est ce qu?e? )(.+) m a (?:ecrit|envoye|dit|repondu)"),
        Regex("(?:qu est ce que |que |qu )m a (?:ecrit|envoye|dit|repondu) (.+)"),
        Regex("est ce qu?e? (.+) m a (?:ecrit|repondu)")
    )
    private val VIDEO = listOf(
        Regex("(?:appel(?:le|er|les)|telephone a) (.+) (?:en |par )(?:appel )?(?:video|visio)"),
        Regex("(?:lanc(?:e|er)|fai(?:s|re)|pass(?:e|er)) (?:un |une )(?:appel (?:en )?(?:video|visio)|visio) (?:avec|a) (.+)")
    )

    private fun messages(n: String): Commande? = when {
        NON_LUS.matches(n) -> commande("Messages", ActionType.NCOS_MESSAGES, mapOf(NcosMessagesAction.PARAM_COMMAND to NcosMessagesAction.NON_LUS))
        LUS.matches(n) -> commande("Messages", ActionType.NCOS_MESSAGES, mapOf(NcosMessagesAction.PARAM_COMMAND to NcosMessagesAction.MARQUER_LUS))
        else -> null
    }

    /** « lis le dernier message de maman » → le nom prononcé et la commande. */
    fun versContact(p: Phrase): Pair<String, String>? {
        fun nom(modeles: List<Regex>) = modeles.firstNotNullOfOrNull { it.matchEntire(p.norme)?.groupValues?.get(1) }
        nom(VIDEO)?.let { return it to NcosMessagesAction.VIDEO }
        return nom(DE_CONTACT)?.takeIf { it != "quelqu un" }?.let { it to NcosMessagesAction.DERNIERS }
    }

    fun messageDe(contact: ContactTel, commande: String): Commande = commande(
        if (commande == NcosMessagesAction.VIDEO) "Appel vidéo" else "Messages de ${contact.nom}", ActionType.NCOS_MESSAGES,
        mapOf(NcosMessagesAction.PARAM_COMMAND to commande, CallNumberAction.PARAM_CONTACT to contact.nom, CallNumberAction.PARAM_NUMBER to contact.numero),
        confirmation = if (commande == NcosMessagesAction.VIDEO) Question("J'appelle ${contact.nom} en vidéo ?", contact.lisible) else null
    )

    // --- Météo -------------------------------------------------------------------

    private val TEMPS = Regex("(?:(?:quel|le) temps (?:fait il|il fait|fera t il|il fera|va t il faire|il va faire|fait)|(?:donne(?: moi)? |c est quoi |dis moi |quelle est )?(?:la |le )?(?:meteo|previsions meteo)|(?:il fait|fait il|il fera|fera t il|il va faire|va t il faire) (?:combien(?: de degres)?|quelle temperature|chaud|froid|beau|moche|bon)|(?:quelle |c est quoi la |donne(?: moi)? la )temperature(?: (?:fait il|il fait|fera t il|il fera))?|combien (?:il fait|fait il)(?: de degres)?)(?: (.+))?")
    private val PLUIE = Regex("(?:(?:est ce qu )?(?:il va|va t il|il doit|ca va) (?:pleuvoir|neiger)|(?:est ce qu )?il (?:pleut|pleuvra|neige)|(?:pleut|pleuvra t|neige t) il|(?:est ce que )?(?:je prends|je dois prendre|il me faut|j ai besoin d|faut il|faut) (?:un |mon |prendre un )?parapluie)(?: (.+))?")
    private val JOUR = Regex("(?:^| )(?:pour |de |d |le |ce |cet |cette )*(aujourd hui|apres demain|demain|lundi|mardi|mercredi|jeudi|vendredi|samedi|dimanche|week end|weekend|matin|apres midi|soir|nuit|journee)(?: (?:matin|soir|apres midi|prochain))?(?= |$)")
    private val LIEU = Regex("(?:a|au|aux|sur) (?!la |ma |mon |notre |l )(.+)")

    private fun meteo(p: Phrase, maintenant: Long): Commande? {
        val pluie = PLUIE.matchEntire(p.norme)
        val m = pluie ?: TEMPS.matchEntire(p.norme) ?: return null
        var reste = m.groupValues[1]
        var quand: String? = null
        JOUR.find(reste)?.let { j ->
            quand = when (val mot = j.groupValues[1]) {
                "aujourd hui", "journee" -> "aujourd'hui"
                "apres demain" -> "après-demain"
                "week end", "weekend" -> "samedi"
                // Le soir même : la réponse du moment parle déjà des heures qui viennent.
                "matin", "apres midi", "soir", "nuit" -> null
                else -> mot.takeIf { it != aujourdhui(maintenant) } ?: "aujourd'hui"
            }
            reste = reste.removeRange(j.range).trim()
        }
        reste = reste.replace(Regex("(?:^| )(?:dehors|ici|en ce moment|bientot|dans l heure)$"), "").trim()
        // Il reste des mots : un lieu, ou une demande plus fine que l'IA comprendra.
        val ville = if (reste.isEmpty()) null else LIEU.matchEntire(reste)?.groupValues?.get(1)?.takeIf { it.split(' ').size <= 4 } ?: return null
        return commande(
            "Météo", ActionType.NCOS_METEO,
            listOfNotNull(
                NcosMeteoAction.PARAM_COMMAND to if (pluie != null) NcosMeteoAction.PLUIE else NcosMeteoAction.PREVISIONS,
                quand?.let { NcosMeteoAction.PARAM_QUAND to it },
                ville?.let { NcosMeteoAction.PARAM_VILLE to it }
            ).toMap()
        )
    }

    private fun aujourdhui(maintenant: Long): String =
        listOf("dimanche", "lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi")[Calendar.getInstance().apply { timeInMillis = maintenant }.get(Calendar.DAY_OF_WEEK) - 1]

    // --- Alarmes et minuteurs ----------------------------------------------------

    private const val ALARME = "(?:reveils?|alarmes?)"
    private const val MINUTEUR = "(?:minuteurs?|timers?)"
    private val LISTE = Regex("(?:quels? sont |quelles? sont |c est quoi |dis(?: moi)? |donne(?: moi)? |montre(?: moi)? )?(?:mes|les) $ALARME|(?:est ce que )?(?:j ai|ai je)(?: mis)? (?:un |une |des |mon |quoi comme )$ALARME(?: demain)?|(?:a |pour )?quelle heure (?:est |sonne |j ai mis )?(?:mon |le |l )(?:prochaine? )?$ALARME|(?:mon |ma )?prochaine? $ALARME|je me (?:reveille|leve) a quelle heure(?: demain)?")
    private val ARRETER = Regex("(?:arret(?:e|er)|stop(?:pe)?|etein(?:s|dre)|coup(?:e|er)) (?:le |l |mon |cette |ce )?$ALARME")
    private val ANNULER = Regex("(?:annul(?:e|er)|supprim(?:e|er)|enlev(?:e|er)|retir(?:e|er)|desactiv(?:e|er)|arret(?:e|er)|coup(?:e|er)) (?:le |l |mon |ma |cette )?(?:prochaine? )?$ALARME(?: (?:de |d |a |du )(.+))?")
    private val ACTIVER = Regex("(?:re)?activ(?:e|er) (?:le |l |mon )$ALARME (?:de |d )(.+)")
    private val SAUTER = Regex("(?:saut(?:e|er)|pass(?:e|er)|ignor(?:e|er)) (?:le |l |mon |ma )?(?:prochaine? )?$ALARME(?: (?:de |d |du )(.+))?")
    private val REPETER = Regex("(?:repet(?:e|er)|repouss(?:e|er)) (?:le |l |mon )$ALARME|snooze")
    private val RESTE = Regex("(?:il (?:me |en )?reste |dis moi )?combien (?:de (?:temps|minutes) )?(?:il )?(?:(?:me |en )?reste(?: t il)? )?(?:sur|au|pour|dans|a|avant la fin de) (?:le |mon |du )?$MINUTEUR|(?:il )?en est ou (?:le |mon )$MINUTEUR|ou en est (?:le |mon )$MINUTEUR|(?:quels sont )?mes minuteurs")
    private val MIN_ANNULER = Regex("(?:annul(?:e|er)|supprim(?:e|er)|arret(?:e|er)|stop(?:pe)?|coup(?:e|er)|enlev(?:e|er)|etein(?:s|dre)) (?:le |mon |ce )?$MINUTEUR")
    private val MIN_PAUSE = Regex("(?:mets? (?:le |mon )?$MINUTEUR en pause|(?:mets? )?(?:en )?pause (?:le |au |du )?$MINUTEUR)")
    private val MIN_REPRENDRE = Regex("(?:reprends|reprendre|relance|continue) (?:le |mon )$MINUTEUR")

    private fun horloge(n: String): Commande? {
        fun faire(libelle: String, c: String, heure: String? = null): Commande? {
            val minutes = heure?.takeIf { it.isNotEmpty() && it != "demain" && it != "demain matin" }?.let { dite ->
                Quantites.heure(dite.replace(Regex(" ?demain(?: matin)? ?"), "").replace(Regex("^(?:de |a )"), "")) ?: return null
            }
            val params = mapOf(NcosHorlogeAction.PARAM_COMMAND to c) +
                (minutes?.let { mapOf(NcosHorlogeAction.PARAM_HEURE to "%02d:%02d".format(it / 60, it % 60)) } ?: emptyMap())
            return commande(libelle, ActionType.NCOS_HORLOGE, params)
        }
        if (ARRETER.matches(n)) return faire("Alarme", NcosHorlogeAction.ARRETER)
        ANNULER.matchEntire(n)?.let { return faire("Alarme", NcosHorlogeAction.ANNULER, it.groupValues[1]) }
        ACTIVER.matchEntire(n)?.let { return faire("Alarme", NcosHorlogeAction.ACTIVER, it.groupValues[1]) }
        SAUTER.matchEntire(n)?.let { return faire("Alarme", NcosHorlogeAction.SAUTER, it.groupValues[1]) }
        return when {
            LISTE.matches(n) -> faire("Alarmes", NcosHorlogeAction.ALARMES)
            REPETER.matches(n) -> faire("Alarme", NcosHorlogeAction.REPETER)
            RESTE.matches(n) -> faire("Minuteur", NcosHorlogeAction.MINUTEURS)
            MIN_ANNULER.matches(n) -> faire("Minuteur", NcosHorlogeAction.MINUTEUR_ANNULER)
            MIN_PAUSE.matches(n) -> faire("Minuteur", NcosHorlogeAction.MINUTEUR_PAUSE)
            MIN_REPRENDRE.matches(n) -> faire("Minuteur", NcosHorlogeAction.MINUTEUR_REPRENDRE)
            else -> null
        }
    }
}
