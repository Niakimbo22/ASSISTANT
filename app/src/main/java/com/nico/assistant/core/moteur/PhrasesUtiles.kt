package com.nico.assistant.core.moteur

import com.nico.assistant.a11y.PiloteSnap
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.impl.CancelAlarmAction
import com.nico.assistant.action.impl.ShareTextAction
import com.nico.assistant.action.impl.StopwatchAction
import com.nico.assistant.data.model.ActionSpec

/**
 * Réveils à annuler, chronomètre et dernier appel, compris sans IA. Même règle d'or que
 * [MoteurInterne] : la phrase entière, ou rien.
 */
internal object PhrasesUtiles {

    const val TOUT_ANNULER = "J'annule tous tes réveils ?"

    fun comprendre(p: Phrase, repertoire: Repertoire, maintenant: Long): Commande? =
        rapport(p.norme) ?: reveils(p.norme) ?: chrono(p.norme) ?: appels(p.norme, repertoire, maintenant)

    /** Ce qui a coincé dans Snap : la forme de l'écran, sans un nom ni un message. */
    private fun rapport(n: String): Commande? {
        if (!RAPPORT.matches(n)) return null
        val rapport = PiloteSnap.rapport.ifEmpty { return Commande("Rapport", reponse = "Je n'ai pas de rapport à envoyer.") }
        return Commande("Rapport", listOf(ActionSpec(type = ActionType.SHARE_TEXT, params = mapOf(ShareTextAction.PARAM_TEXT to rapport), critical = true)), "Choisis à qui l'envoyer.", muette = true)
    }

    private val RAPPORT = Regex("(?:envo(?:ie|yer|yez)|partag(?:e|er))(?: moi)? (?:le |ton |un )?rapport(?: (?:de |sur )?snap(?: ?chat)?)?")

    // --- Réveils -----------------------------------------------------------------

    private const val ALARME = "(?:reveils?|alarmes?)"
    private const val ANNULER = "(?:annul(?:e|es|er)|supprim(?:e|es|er)|desactiv(?:e|es|er)|enlev(?:e|es|er)|retir(?:e|es|er))"
    private val TOUS = Regex("$ANNULER (?:(?:tous|toutes|tout) (?:mes |les )|mes |les )$ALARME")
    private val A_UNE_HEURE = Regex("$ANNULER (?:le |l |mon |ma |cette |ce )?(?:reveil|alarme) (?:de |d |a |du |pour )(.+)")
    private val SONNE = Regex("(?:arret(?:e|es|er)|stop(?:pe|per)?|etein(?:s|dre)|coup(?:e|es|er)) (?:le |l |mon |ma |cette |ce )?(?:reveil|alarme)(?: qui sonne)?")

    private fun reveils(n: String): Commande? {
        fun faire(quoi: String, heure: String? = null) = Commande(
            "Réveil",
            listOf(
                ActionSpec(
                    type = ActionType.CANCEL_ALARM,
                    params = listOfNotNull(CancelAlarmAction.PARAM_QUOI to quoi, heure?.let { CancelAlarmAction.PARAM_TIME to it }).toMap(),
                    critical = true
                )
            ),
            // La réponse vient de l'action, qui a vérifié ; celle-ci ne sert que si elle n'a rien dit.
            "C'est demandé à ton horloge."
        )
        // Un mot mal entendu ne doit pas lui faire rater son réveil.
        if (TOUS.matches(n)) return faire(CancelAlarmAction.TOUT).copy(confirmation = Question(TOUT_ANNULER))
        if (SONNE.matches(n)) return faire(CancelAlarmAction.SONNE)
        val m = A_UNE_HEURE.matchEntire(n) ?: return null
        val minutes = Quantites.heure(m.groupValues[1], seule = true) ?: return null
        return faire(CancelAlarmAction.HEURE, "%02d:%02d".format(minutes / 60, minutes % 60))
    }

    // --- Chronomètre -------------------------------------------------------------

    private const val CHRONO = "(?:chrono(?:metre)?)"
    private const val LE = "(?:le |mon |ce )"
    private val CHRONOS = listOf(
        StopwatchAction.LANCER to Regex("(?:(?:lanc(?:e|es|er)|demarr(?:e|es|er)|mets?|mettre|activ(?:e|er)|declench(?:e|er)|commenc(?:e|er))(?: moi)? (?:un |le |mon )?(?:nouveau )?$CHRONO|chronometre moi)"),
        StopwatchAction.PAUSE to Regex("(?:(?:mets?|mettre) $LE$CHRONO (?:en |sur )pause|(?:(?:mets?|mettre) )?(?:en )?pause (?:le |au |du )?$CHRONO|$CHRONO en pause)"),
        StopwatchAction.REPRENDRE to Regex("(?:reprends|reprendre|relanc(?:e|er)|continu(?:e|er)) $LE$CHRONO"),
        StopwatchAction.ARRETER to Regex("(?:arret(?:e|es|er)|stop(?:pe|per)?|coup(?:e|er)|termin(?:e|er)|etein(?:s|dre)) $LE?$CHRONO"),
        StopwatchAction.ZERO to Regex("(?:(?:remets?|remettre|mets?) (?:$LE$CHRONO a zero|a zero $LE$CHRONO)|reinitialis(?:e|er) $LE$CHRONO)"),
        StopwatchAction.LIRE to Regex("(?:$LE$CHRONO (?:en )?est (?:ou|a combien)|(?:il )?(?:en )?est ou $LE$CHRONO|ou en est $LE$CHRONO|combien (?:de temps )?(?:au|sur le|fait le) $CHRONO)")
    )

    private fun chrono(n: String): Commande? {
        val (commande, _) = CHRONOS.firstOrNull { it.second.matches(n) } ?: return null
        return Commande(
            "Chrono",
            listOf(ActionSpec(type = ActionType.STOPWATCH, params = mapOf(StopwatchAction.PARAM_COMMANDE to commande), critical = true)),
            // La réponse vient de l'action ; celle-ci ne sert que si elle n'a rien dit.
            "C'est fait."
        )
    }

    // --- Dernier appel -----------------------------------------------------------

    private const val ACCES = "Il me faut l'accès à ton historique d'appels. Ouvre mes réglages, Autorisations, puis « Historique d'appels »."
    private const val RAPPELLE = "(?:r?appel(?:le|les|er|ez)?)"
    private val DERNIER = Regex("$RAPPELLE (?:le )?dernier (?:numero(?: (?:compose|appele))?|appel)")
    private val RECU = Regex("$RAPPELLE (?:(?:la derniere personne|le dernier) qui (?:m a|ma) (?:appelee?|telephone)|(?:le )?dernier (?:numero|appel) (?:recu|qui (?:m a|ma) appelee?))")
    private val MANQUE = Regex("$RAPPELLE (?:le |mon )?dernier (?:appel (?:manque|en absence)|numero (?:manque|en absence))")
    private val QUI = Regex("(?:c est (?:qui )?)?qui (?:est ce qui )?(?:m a|ma) (?:appelee?|telephone)(?: en dernier)?")

    private fun appels(n: String, repertoire: Repertoire, maintenant: Long): Commande? {
        if (QUI.matches(n)) return quiAAppele(repertoire, maintenant)
        val manque = MANQUE.matches(n)
        val recu = RECU.matches(n)
        if (!recu && !manque && !DERNIER.matches(n)) return null
        if (!repertoire.historiqueLisible()) return Commande("Historique", reponse = ACCES)
        val appel = repertoire.dernierAppel(recu, manque) ?: return Commande(
            "Historique", reponse = if (manque) "Je ne trouve aucun appel manqué." else "Je ne trouve aucun numéro à rappeler."
        )
        val numero = ContactTel("", appel.numero)
        val nom = nomDe(appel, repertoire)
        val appele = nom ?: "le ${numero.lisible}"
        return commandeAppel(appele, appel.numero, numero.lisible, "Je rappelle $appele ?").copy(personnel = true)
    }

    /** @param manque seulement les appels restés sans réponse */
    fun quiAAppele(repertoire: Repertoire, maintenant: Long, manque: Boolean = false): Commande {
        if (!repertoire.historiqueLisible()) return Commande("Historique", reponse = ACCES)
        val appel = repertoire.dernierAppel(recu = !manque, manque = manque)
            ?: return Commande("Historique", reponse = if (manque) "Aucun appel manqué." else "Personne récemment.")
        val dit = nomDe(appel, repertoire) ?: "Le ${ContactTel("", appel.numero).lisible}"
        val quand = ilYA(maintenant - appel.quand)
        return Commande("Historique", reponse = if (manque) "Dernier appel manqué : ${dit.replaceFirstChar { if (dit.startsWith("Le 0")) it.lowercase() else "$it" }}, $quand." else "$dit, $quand.", personnel = true)
    }

    private fun nomDe(appel: AppelPasse, repertoire: Repertoire): String? =
        appel.nom ?: ContactTel("", appel.numero).cle.let { cle -> repertoire.contacts()?.firstOrNull { it.cle == cle }?.nom }

    private fun ilYA(millis: Long): String {
        val minutes = (millis / 60_000).toInt()
        fun n(valeur: Int, unite: String) = "il y a $valeur $unite${if (valeur > 1) "s" else ""}"
        return when {
            minutes < 1 -> "à l'instant"
            minutes < 60 -> n(minutes, "minute")
            minutes < 1440 -> n(minutes / 60, "heure")
            else -> n(minutes / 1440, "jour")
        }
    }
}
