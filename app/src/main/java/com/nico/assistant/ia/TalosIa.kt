package com.nico.assistant.ia

import android.util.Log
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.impl.CallNumberAction
import com.nico.assistant.action.impl.SendSmsAction
import com.nico.assistant.core.moteur.Arbitrage
import com.nico.assistant.core.pipeline.Chrono
import com.nico.assistant.core.voix.Locuteur
import kotlinx.coroutines.CancellationException

/** Ce que Talos est en train de faire, pour la carte d'écoute. */
sealed interface EtapeIa {
    data class Reflechit(val cerveau: String) : EtapeIa
    data class Agit(val libelle: String, val type: ActionType?) : EtapeIa
}

/** Une action lancée par l'IA, telle qu'affichée sous la réponse. */
data class LigneAction(val libelle: String, val type: ActionType?, val ok: Boolean, val detail: String)

data class ResultatIa(
    val texte: String,
    val actions: List<LigneAction>,
    val cerveau: String,
    /** Rouvrir le micro après la réponse : la conversation continue. */
    val relancer: Boolean,
    /** La réponse est déjà partie à la voix, phrase par phrase. */
    val dejaDit: Boolean = false
)

/** Demande un « oui » avant une action sensible. Faux = refusé ou sans réponse. */
fun interface Confirmateur {
    suspend fun confirmer(question: String): Boolean

    companion object {
        val REFUSE = Confirmateur { false }
    }
}

/** Ce dont l'agent a besoin du monde extérieur. Une version Android, des versions de test. */
interface EnvironnementIa {
    /** Cerveaux utilisables, par ordre de préférence. Vide : IA désactivée ou pas configurée. */
    fun cerveaux(): List<Cerveau>

    /** @param invite quelqu'un d'autre que l'utilisateur parle : rien de personnel */
    suspend fun systeme(compact: Boolean, invite: Boolean = false): String

    suspend fun outils(invite: Boolean = false): List<OutilIa>

    /** Exécute un outil (sans confirmation : l'agent s'en charge avant). */
    suspend fun executer(appel: AppelOutil, outil: OutilIa?, phrase: String): ResultatOutil

    /** Après une erreur, un cerveau corrigé à réessayer (ex. modèle Gemini renommé), ou `null`. */
    suspend fun reparer(cerveau: Cerveau, erreur: ErreurCerveau): Cerveau? = null

    /** Réglage « conversation suivie ». */
    val conversationSuivie: Boolean
}

/**
 * L'agent : il donne la phrase au cerveau, exécute les outils qu'il demande, lui rend les
 * résultats, et recommence jusqu'à obtenir une réponse à dire. La conversation reste ouverte
 * quelques minutes : « et mets-en un autre » se comprend.
 */
class TalosIa(
    private val env: EnvironnementIa,
    private val horloge: () -> Long = System::currentTimeMillis
) {

    private var session: SessionCerveau? = null
    private var cerveauSession: Cerveau? = null
    private var outilsSession: List<OutilIa> = emptyList()
    private var dernierUsage = 0L

    /** Derniers échanges, pour changer de cerveau en cours de route sans perdre le fil. */
    private val fil = ArrayDeque<Pair<String, String>>()

    /** Ce que le moteur interne a fait sans l'IA, à lui raconter à sa prochaine phrase. */
    private data class Fait(val phrase: String, val resultat: String, val invite: Boolean, val quand: Long)

    private val faits = ArrayDeque<Fait>()

    /** Le cerveau préféré vient d'échouer : inutile de le redemander avant cet instant. */
    private var reprise = 0L

    /** La conversation en cours est menée par quelqu'un d'autre que l'utilisateur. */
    var avecInvite = false
        private set

    /** Pas sûr que ce soit l'utilisateur : on demande avant d'appeler ou d'écrire en son nom. */
    private var prudent = false

    val estPrete: Boolean get() = env.cerveaux().isNotEmpty()

    /** Une conversation récente est encore ouverte : la suite va directement à l'IA. */
    val enConversation: Boolean get() = session != null && horloge() - dernierUsage < FIL_MS

    /** Nom du cerveau qui va probablement répondre, pour l'affichage. */
    val cerveauProbable: String? get() = (cerveauSession.takeIf { enConversation } ?: env.cerveaux().firstOrNull())?.nom

    /** Réglage « conversation suivie ». */
    val conversationSuivie: Boolean get() = env.conversationSuivie

    fun oublierConversation() {
        oublierFil()
        faits.clear()
    }

    private fun oublierFil() {
        fermerSession()
        fil.clear()
    }

    /**
     * Une demande vient d'être réglée sur le téléphone, sans l'IA. Elle l'apprendra à la phrase
     * suivante : « et mets-en un autre » garde un sens. La conversation en cours reste ouverte.
     */
    fun noter(phrase: String, resultat: String, qui: Locuteur?) {
        val invite = when (qui) {
            Locuteur.AUTRE -> true
            Locuteur.INCERTAIN -> enConversation && avecInvite
            Locuteur.TOI, null -> false
        }
        faits.addLast(Fait(phrase, resultat, invite, horloge()))
        while (faits.size > MAX_FIL) faits.removeFirst()
        if (enConversation) dernierUsage = horloge()
    }

    private fun fermerSession() {
        session?.close()
        session = null
        cerveauSession = null
    }

    /** Pendant que l'utilisateur parle : le cerveau qui répondra prépare sa connexion. */
    suspend fun prechauffer() {
        runCatching { (cerveauSession.takeIf { enConversation } ?: env.cerveaux().firstOrNull())?.prechauffer() }
    }

    /** @param parole reçoit les phrases de la réponse au fil de l'eau */
    suspend fun traiter(
        phrase: String,
        suivi: (EtapeIa) -> Unit = {},
        confirmateur: Confirmateur = Confirmateur.REFUSE,
        parole: Parole = Parole.MUETTE,
        qui: Locuteur? = null
    ): ResultatIa {
        val candidats = env.cerveaux()
        if (candidats.isEmpty()) throw ErreurCerveau("L'IA n'est pas configurée", ErreurCerveau.Type.MODELE)
        if (!enConversation) {
            oublierFil()
            avecInvite = false
        }
        // Un doute ne change rien à la conversation en cours. Quelqu'un d'autre prend la suite :
        // il repart de zéro, sans entendre ce que Talos sait de l'utilisateur.
        val invite = when (qui) {
            Locuteur.AUTRE -> true
            Locuteur.INCERTAIN -> avecInvite
            Locuteur.TOI, null -> false
        }
        if (invite != avecInvite) {
            oublierFil()
            avecInvite = invite
        }
        prudent = qui != null && qui != Locuteur.TOI

        // La conversation garde son cerveau, sauf s'il n'était qu'un remplaçant : l'IA du
        // téléphone est bien plus lente, on revient à Gemini dès qu'il a une chance de répondre.
        val actuel = cerveauSession
        val ordre = when {
            actuel == null -> candidats
            actuel.nom != candidats.first().nom && horloge() >= reprise -> candidats
            else -> listOf(actuel) + candidats.filter { it.nom != actuel.nom }
        }

        var derniere: ErreurCerveau? = null
        for (cerveau in ordre) {
            try {
                return dialoguer(cerveau, phrase, suivi, confirmateur, parole)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ErreurCerveau) {
                Log.w(TAG, "${cerveau.nom} : ${e.message}")
                derniere = e
                parole.annuler()
                fermerSession()
                if (cerveau.nom == candidats.first().nom) {
                    reprise = horloge() + if (e.type == ErreurCerveau.Type.QUOTA) REPRISE_QUOTA_MS else REPRISE_MS
                }
                val repare = env.reparer(cerveau, e)
                if (repare != null) {
                    try {
                        return dialoguer(repare, phrase, suivi, confirmateur, parole)
                    } catch (e2: ErreurCerveau) {
                        derniere = e2
                        parole.annuler()
                        fermerSession()
                    }
                }
                if (!e.repliPossible) break
            }
        }
        throw derniere ?: ErreurCerveau("Aucune IA disponible", ErreurCerveau.Type.AUTRE)
    }

    private suspend fun dialoguer(
        cerveau: Cerveau,
        phrase: String,
        suivi: (EtapeIa) -> Unit,
        confirmateur: Confirmateur,
        parole: Parole
    ): ResultatIa {
        suivi(EtapeIa.Reflechit(cerveau.nom))
        val s = session?.takeIf { cerveauSession === cerveau } ?: run {
            fermerSession()
            outilsSession = env.outils(avecInvite)
            cerveau.ouvrir(env.systeme(compact = cerveau.nom != NOM_GEMINI, invite = avecInvite) + rappel(), outilsSession).also {
                session = it
                cerveauSession = cerveau
            }
        }
        dernierUsage = horloge()

        val lignes = mutableListOf<LigneAction>()
        val dit = StringBuilder()
        val phrases = DecoupeurPhrases {
            dit.append(it).append(' ')
            parole.phrase(it)
        }
        fun recu(morceau: String) {
            Chrono.premiersMots(cerveau.nom)
            phrases.ajouter(morceau)
        }
        // Rien de ce qu'a fait l'utilisateur n'est raconté à quelqu'un d'autre, ni l'inverse.
        val recents = faits.filter { it.invite == avecInvite && horloge() - it.quand < FIL_MS }
        var reponse = s.envoyer(raconter(recents) + phrase, ::recu)
        phrases.terminer()
        var tours = 0
        while (reponse.appels.isNotEmpty() && tours < MAX_TOURS) {
            tours++
            val resultats = reponse.appels.map { appel -> lancer(appel, phrase, suivi, confirmateur, lignes) }
            suivi(EtapeIa.Reflechit(cerveau.nom))
            dit.clear()
            reponse = s.rendre(resultats, ::recu)
            phrases.terminer()
        }
        dernierUsage = horloge()

        val texte = nettoyer(reponse.texte.ifBlank { conclusionParDefaut(lignes) })
        faits.clear()
        recents.forEach { fil.addLast(it.phrase to it.resultat) }
        fil.addLast(phrase to texte)
        while (fil.size > MAX_FIL) fil.removeFirst()
        return ResultatIa(
            texte = texte,
            actions = lignes,
            cerveau = cerveau.nom,
            relancer = env.conversationSuivie && !Personnalite.estUneFin(phrase) &&
                // Une appli vient de s'ouvrir ou de la musique de partir : rouvrir le micro
                // capterait le son de l'appli, et l'utilisateur est passé à autre chose.
                lignes.none { it.ok && it.type in QUITTENT_L_ECRAN },
            dejaDit = dit.isNotBlank()
        )
    }

    /** Le fil de la conversation, pour un cerveau qui la prend en cours. */
    private fun rappel(): String = if (fil.isEmpty()) "" else fil.joinToString(
        separator = "\n", prefix = "\n\nLa conversation a déjà commencé. Derniers échanges :\n"
    ) { (lui, toi) -> "- Lui : $lui\n  Toi : $toi" }

    private fun raconter(faits: List<Fait>): String = if (faits.isEmpty()) "" else faits.joinToString(
        separator = "\n", prefix = "[Déjà fait sur le téléphone juste avant, sans passer par toi. N'en reparle que si c'est utile.\n", postfix = "]\n"
    ) { "- Lui : « ${it.phrase} ». Toi : « ${it.resultat} »" }

    private suspend fun lancer(
        appel: AppelOutil,
        phrase: String,
        suivi: (EtapeIa) -> Unit,
        confirmateur: Confirmateur,
        lignes: MutableList<LigneAction>
    ): ResultatOutil {
        val outil = outilsSession.firstOrNull { it.nom == appel.nom }
        val libelle = outil?.libelle ?: appel.nom
        suivi(EtapeIa.Agit(libelle, outil?.type))

        val sms = outil?.type == ActionType.SEND_SMS
        if (outil != null && (sms || outil.aConfirmer || (prudent && outil.type in Arbitrage.ENGAGENT))) {
            // Un SMS est relu en entier, puis envoyé sur « oui » (choix de Nico).
            val ok = confirmateur.confirmer(if (sms) relire(appel) else {
                val detail = appel.arguments.values.filterNotNull().joinToString(" ").take(80)
                "Je lance « $libelle »${if (detail.isNotBlank()) " : $detail" else ""} ?"
            })
            if (!ok) {
                lignes += LigneAction(libelle, outil.type, false, "Annulé")
                return ResultatOutil(appel, false, "L'utilisateur a refusé, ne réessaie pas.")
            }
        }

        val resultat = try {
            env.executer(if (sms) appel.copy(arguments = appel.arguments + (SendSmsAction.PARAM_DIRECT to "on")) else appel, outil, phrase)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ResultatOutil(appel, false, e.message ?: "Erreur inconnue")
        }
        // Retenir un fait n'a pas sa place parmi les actions affichées.
        if (appel.nom != CatalogueOutils.MEMORISER) {
            lignes += LigneAction(libelle, outil?.type, resultat.ok, resultat.message)
        }
        return resultat
    }

    private fun relire(appel: AppelOutil): String {
        val a = (appel.arguments[CallNumberAction.PARAM_CONTACT] ?: appel.arguments[CallNumberAction.PARAM_NUMBER])?.let { " à $it" }.orEmpty()
        return "J'envoie$a : « ${appel.arguments[SendSmsAction.PARAM_MESSAGE] ?: ""} » ?"
    }

    private fun conclusionParDefaut(lignes: List<LigneAction>): String = when {
        lignes.isEmpty() -> "Je n'ai pas de réponse à ça."
        lignes.all { it.ok } -> "C'est fait."
        else -> "Je n'ai pas pu : ${lignes.first { !it.ok }.detail}."
    }

    companion object {
        private const val TAG = "NICO_IA"
        const val NOM_GEMINI = "Gemini"

        /** Le fil de la conversation se perd après ce délai sans parler. */
        const val FIL_MS = 5 * 60_000L

        private const val MAX_FIL = 5

        /** Après un échec, délai avant de redonner sa chance au cerveau préféré. */
        const val REPRISE_MS = 30_000L
        const val REPRISE_QUOTA_MS = 5 * 60_000L

        /** Actions après lesquelles on ne relance pas l'écoute. */
        val QUITTENT_L_ECRAN = setOf(
            ActionType.LAUNCH_APP, ActionType.OPEN_URL, ActionType.SEARCH_WEB, ActionType.NAVIGATE_TO,
            ActionType.OPEN_SETTINGS, ActionType.CALL_NUMBER, ActionType.OPEN_WHATSAPP_CHAT, ActionType.SHARE_TEXT,
            ActionType.PLAY_MUSIC_SEARCH, ActionType.PLAY_MUSIC_UI, ActionType.MEDIA_CONTROL
        )

        /** Garde-fou : un modèle qui appelle des outils en boucle finit par devoir conclure. */
        const val MAX_TOURS = 6

        /** Ce qui ne se prononce pas (markdown, émojis) ne doit pas arriver à la synthèse vocale. */
        fun nettoyer(texte: String): String = texte
            .replace(Regex("\\*\\*|__|`+|^#+\\s*", RegexOption.MULTILINE), "")
            .replace(Regex("^\\s*[-*•]\\s+", RegexOption.MULTILINE), "")
            .replace(Regex("[\\x{1F300}-\\x{1FAFF}\\x{2600}-\\x{27BF}]"), "")
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex("\\n{2,}"), "\n")
            .trim()
    }
}
