package com.nico.assistant.ia

import android.util.Log
import com.nico.assistant.action.ActionType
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
    val relancer: Boolean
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

    suspend fun systeme(compact: Boolean): String

    suspend fun outils(): List<OutilIa>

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

    val estPrete: Boolean get() = env.cerveaux().isNotEmpty()

    /** Une conversation récente est encore ouverte : la suite va directement à l'IA. */
    val enConversation: Boolean get() = session != null && horloge() - dernierUsage < FIL_MS

    /** Nom du cerveau qui va probablement répondre, pour l'affichage. */
    val cerveauProbable: String? get() = (cerveauSession.takeIf { enConversation } ?: env.cerveaux().firstOrNull())?.nom

    fun oublierConversation() {
        session?.close()
        session = null
        cerveauSession = null
    }

    suspend fun traiter(phrase: String, suivi: (EtapeIa) -> Unit = {}, confirmateur: Confirmateur = Confirmateur.REFUSE): ResultatIa {
        val candidats = env.cerveaux()
        if (candidats.isEmpty()) throw ErreurCerveau("L'IA n'est pas configurée", ErreurCerveau.Type.MODELE)
        if (!enConversation) oublierConversation()

        // La conversation en cours garde son cerveau ; sinon, on suit l'ordre de préférence.
        val ordre = cerveauSession?.let { actuel -> listOf(actuel) + candidats.filter { it.nom != actuel.nom } } ?: candidats

        var derniere: ErreurCerveau? = null
        for (cerveau in ordre) {
            try {
                return dialoguer(cerveau, phrase, suivi, confirmateur)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ErreurCerveau) {
                Log.w(TAG, "${cerveau.nom} : ${e.message}")
                derniere = e
                oublierConversation()
                val repare = env.reparer(cerveau, e)
                if (repare != null) {
                    try {
                        return dialoguer(repare, phrase, suivi, confirmateur)
                    } catch (e2: ErreurCerveau) {
                        derniere = e2
                        oublierConversation()
                    }
                }
                if (!e.repliPossible) break
            }
        }
        throw derniere ?: ErreurCerveau("Aucune IA disponible", ErreurCerveau.Type.AUTRE)
    }

    private suspend fun dialoguer(cerveau: Cerveau, phrase: String, suivi: (EtapeIa) -> Unit, confirmateur: Confirmateur): ResultatIa {
        suivi(EtapeIa.Reflechit(cerveau.nom))
        val s = session?.takeIf { cerveauSession === cerveau } ?: run {
            outilsSession = env.outils()
            cerveau.ouvrir(env.systeme(compact = cerveau.nom != NOM_GEMINI), outilsSession).also {
                session = it
                cerveauSession = cerveau
            }
        }
        dernierUsage = horloge()

        val lignes = mutableListOf<LigneAction>()
        var reponse = s.envoyer(phrase)
        var tours = 0
        while (reponse.appels.isNotEmpty() && tours < MAX_TOURS) {
            tours++
            val resultats = reponse.appels.map { appel -> lancer(appel, phrase, suivi, confirmateur, lignes) }
            suivi(EtapeIa.Reflechit(cerveau.nom))
            reponse = s.rendre(resultats)
        }
        dernierUsage = horloge()

        val texte = reponse.texte.ifBlank { conclusionParDefaut(lignes) }
        return ResultatIa(
            texte = nettoyer(texte),
            actions = lignes,
            cerveau = cerveau.nom,
            relancer = env.conversationSuivie && !Personnalite.estUneFin(phrase) &&
                // Une appli vient de s'ouvrir ou de la musique de partir : rouvrir le micro
                // capterait le son de l'appli, et l'utilisateur est passé à autre chose.
                lignes.none { it.ok && it.type in QUITTENT_L_ECRAN }
        )
    }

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

        if (outil?.aConfirmer == true) {
            val detail = appel.arguments.values.filterNotNull().joinToString(" ").take(80)
            val ok = confirmateur.confirmer("Je lance « $libelle »${if (detail.isNotBlank()) " : $detail" else ""} ?")
            if (!ok) {
                lignes += LigneAction(libelle, outil.type, false, "Annulé")
                return ResultatOutil(appel, false, "L'utilisateur a refusé, ne réessaie pas.")
            }
        }

        val resultat = try {
            env.executer(appel, outil, phrase)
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
