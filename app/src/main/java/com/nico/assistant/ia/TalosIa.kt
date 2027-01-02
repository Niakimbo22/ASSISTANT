package com.nico.assistant.ia

import android.util.Log
import com.nico.assistant.action.ActionType
import com.nico.assistant.core.moteur.Accord
import com.nico.assistant.core.moteur.Question
import com.nico.assistant.core.pipeline.Chrono
import com.nico.assistant.core.voix.Locuteur
import kotlinx.coroutines.CancellationException

/** Ce que Talos est en train de faire, pour la carte d'écoute. */
sealed interface EtapeIa {
    data class Reflechit(val cerveau: String) : EtapeIa
    /** [surPlace] : il cherche ou dessine, sans rien faire au téléphone. */
    /** [cerveau] n'a pas répondu : un autre prend la suite. */
    data class Relais(val cerveau: String, val erreur: ErreurCerveau) : EtapeIa
    data class Agit(val libelle: String, val type: ActionType?, val surPlace: Boolean = false) : EtapeIa
}

/** Une action lancée par l'IA, telle qu'affichée sous la réponse. */
data class LigneAction(val libelle: String, val type: ActionType?, val ok: Boolean, val detail: String)

data class ResultatIa(
    val texte: String,
    val actions: List<LigneAction>,
    val cerveau: String,
    /** Rouvrir le micro après la réponse : la conversation continue. Voir [Personnalite.attendLaSuite]. */
    val relancer: Boolean,
    /** La réponse est déjà partie à la voix, phrase par phrase. */
    val dejaDit: Boolean = false,
    /** Talos a répondu lui-même : le cerveau a compris la demande, sans voir le résultat. */
    val surTelephone: Boolean = false,
    /** La réponse avec ses mots importants et ses puces, pour l'écran. Vide : pareille que [texte]. */
    val riche: String = "",
    /** Les outils lancés, dans l'ordre, pour apprendre ses habitudes. */
    val lances: List<Lance> = emptyList(),
    /** Talos vient de lui demander de redire sa phrase. */
    val aRedire: Boolean = false,
    /** Ce que le cerveau sait de cette réponse, sans le contenu des messages lus. */
    val connu: String = texte,
    /** Tout ce qui a été fait se voit ou s'entend : la réponse s'affiche, sans être dite. */
    val muet: Boolean = false,
    /** Un fait ou un calcul, donné de tête et très vite : un modèle plus malin peut le vérifier. Voir [TalosIa.relire]. */
    val aRelire: Boolean = false
)

/** Un outil que l'IA a lancé, et ce que ça a donné. */
data class Lance(val appel: AppelOutil, val libelle: String, val ok: Boolean)

/** Demande un « oui » avant une action sensible. Sans réponse, c'est non. */
fun interface Confirmateur {
    suspend fun confirmer(question: Question): Accord

    companion object {
        val REFUSE = Confirmateur { Accord.Non }
    }
}

/** Ce qu'il faut demander avant une action, et l'action à lancer si c'est oui. */
data class Verification(val question: Question, val appel: AppelOutil)

/** Ce dont l'agent a besoin du monde extérieur. Une version Android, des versions de test. */
interface EnvironnementIa {
    /** Cerveaux utilisables, par ordre de préférence. Vide : IA désactivée ou pas configurée. */
    fun cerveaux(): List<Cerveau>

    /** @param pose la réponse sera lue, pas dite : le cerveau peut réfléchir plus longtemps */
    fun cerveaux(pose: Boolean): List<Cerveau> = cerveaux()

    /**
     * @param invite quelqu'un d'autre que l'utilisateur parle : rien de personnel
     * @param verrouille téléphone verrouillé et voix pas reconnue : rien que l'inoffensif
     */
    suspend fun systeme(compact: Boolean, invite: Boolean = false, verrouille: Boolean = false): String

    suspend fun outils(invite: Boolean = false, verrouille: Boolean = false): List<OutilIa>

    /**
     * Pour un appel, un message ou un raccourci qui en contient : la question à poser, avec le vrai
     * nom du contact. `null` : rien à vérifier, ou contact introuvable (l'action le dira).
     */
    suspend fun verifier(appel: AppelOutil, outil: OutilIa?): Verification? = null

    /** Exécute un outil (sans confirmation : l'agent s'en charge avant). */
    suspend fun executer(appel: AppelOutil, outil: OutilIa?, phrase: String): ResultatOutil

    /** Après une erreur, un cerveau corrigé à réessayer (ex. modèle Gemini renommé), ou `null`. */
    suspend fun reparer(cerveau: Cerveau, erreur: ErreurCerveau): Cerveau? = null

    /** Internet répond. Sans lui, l'IA du téléphone n'a pas d'outil qui cherche, et un échec s'explique autrement. */
    fun enLigne(): Boolean = true

    /** Une question posée directement à la recherche Google, sans passer par la conversation. `null` : rien de sûr. */
    suspend fun demanderAGoogle(question: String): String? = null

    /**
     * Fait relire une réponse par un modèle plus malin.
     * @return la bonne réponse, ou `null` si la première convient, ou si personne n'a pu la vérifier
     */
    suspend fun relire(question: String, reponse: String, avant: Pair<String, String>?): String? = null

    /** Un sujet à aborder pour mieux connaître l'utilisateur, ou `null` si ce n'est pas le moment. */
    fun curiosite(): String? = null
    fun curiositeSatisfaite() = Unit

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

    /** Talos a répondu à la place du cerveau : la conversation continue, dans une session neuve. */
    private var aRouvrir = false
    private var cerveauSession: Cerveau? = null
    private var outilsSession: List<OutilIa> = emptyList()
    private var dernierUsage = 0L

    /** Le cerveau de la conversation est celui qui prend son temps. */
    private var posee = false

    /** Ce que la session a déjà lu et écrit, en lettres. L'IA du téléphone n'a pas beaucoup de place. */
    private var poids = 0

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

    /** Elle se tient téléphone verrouillé, par une voix pas reconnue. */
    private var verrouillee = false

    val estPrete: Boolean get() = env.cerveaux().isNotEmpty()

    /** Une conversation récente est encore ouverte : la suite va directement à l'IA. */
    val enConversation: Boolean get() = (session != null || aRouvrir) && horloge() - dernierUsage < FIL_MS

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

    /** @return ce qu'il aurait fallu répondre à [phrase], ou `null` si [reponse] convient */
    suspend fun relire(phrase: String, reponse: String): String? = try {
        // Le dernier échange du fil est celui qu'on relit.
        env.relire(phrase, reponse, fil.dropLast(1).lastOrNull())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Relecture impossible : ${e.message}")
        null
    }

    private fun fermerSession() {
        session?.close()
        session = null
        poids = 0
        aRouvrir = false
        cerveauSession = null
    }

    /** Pendant que l'utilisateur parle : le cerveau qui répondra prépare sa connexion. */
    suspend fun prechauffer() {
        runCatching { (cerveauSession.takeIf { enConversation } ?: env.cerveaux().firstOrNull())?.prechauffer() }
    }

    /**
     * @param parole reçoit les phrases de la réponse au fil de l'eau
     * @param variantes ce que le moteur vocal a aussi cru entendre, pour retrouver un mot écorché
     * @param verrouille téléphone verrouillé et voix pas reconnue
     * @param reecouter rend ce qui a vraiment été dit ; `null` s'il faut le lui faire redire
     * @param note à savoir pour cette phrase seulement : il écrit au clavier, il se corrige
     * @param pose la réponse sera lue, pas dite : on peut réfléchir davantage
     * @param passe la discussion affichée, pour la reprendre quand le fil s'est perdu
     * @param enchaine il répond sans avoir rappelé Talos : ils sont en train de discuter
     */
    suspend fun traiter(
        phrase: String,
        suivi: (EtapeIa) -> Unit = {},
        confirmateur: Confirmateur = Confirmateur.REFUSE,
        parole: Parole = Parole.MUETTE,
        qui: Locuteur? = null,
        variantes: List<String> = emptyList(),
        verrouille: Boolean = false,
        reecouter: (suspend () -> String?)? = null,
        note: String = "",
        pose: Boolean = false,
        passe: List<Pair<String, String>> = emptyList(),
        enchaine: Boolean = false
    ): ResultatIa {
        val candidats = env.cerveaux(pose)
        if (candidats.isEmpty()) throw ErreurCerveau("L'IA n'est pas configurée", ErreurCerveau.Type.MODELE)
        if (!enConversation) {
            oublierFil()
            avecInvite = false
            // Ce que le téléphone vient de faire sera raconté à part.
            if (!verrouille && qui != Locuteur.AUTRE) fil.addAll(passe.filterNot { p -> faits.any { it.phrase == p.first } }.takeLast(MAX_FIL))
        }
        // Un doute ne change rien à la conversation en cours. Quelqu'un d'autre prend la suite :
        // il repart de zéro, sans entendre ce que Talos sait de l'utilisateur.
        val invite = verrouille || when (qui) {
            Locuteur.AUTRE -> true
            // La session verrouillée était celle d'une voix pas reconnue, pas d'un invité.
            Locuteur.INCERTAIN -> avecInvite && !verrouillee
            Locuteur.TOI, null -> false
        }
        if (invite != avecInvite || verrouille != verrouillee) {
            oublierFil()
            avecInvite = invite
            verrouillee = verrouille
        }

        // De la voix à l'écrit, ou l'inverse : un autre cerveau prend la suite, et le fil lui est rappelé.
        if (pose != posee) {
            fermerSession()
            posee = pose
        }

        // La conversation garde son cerveau, sauf s'il n'était qu'un remplaçant : l'IA du
        // téléphone est bien plus lente, on revient à Gemini dès qu'il a une chance de répondre.
        val actuel = cerveauSession
        val ordre = when {
            actuel == null -> candidats
            actuel.nom != candidats.first().nom && horloge() >= reprise -> candidats
            else -> listOf(actuel) + candidats.filter { it.nom != actuel.nom }
        }

        // De tête, un modèle raconte l'actualité de l'an dernier, et choisir de chercher lui prend une seconde de plus : droit à Google.
        val droitAGoogle = !pose && ordre.first().carrure == Carrure.GRANDE && Personnalite.estDActualite(phrase)
        if (droitAGoogle) parGoogle(ordre.first(), phrase, suivi, parole)?.let { return it }

        var derniere: ErreurCerveau? = null
        for (cerveau in ordre) {
            try {
                return tenter(cerveau, phrase, variantes, suivi, confirmateur, parole, reecouter, note, enchaine)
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
                        return tenter(repare, phrase, variantes, suivi, confirmateur, parole, reecouter, note, enchaine)
                    } catch (e2: ErreurCerveau) {
                        derniere = e2
                        parole.annuler()
                        fermerSession()
                    }
                }
                if (!e.repliPossible) break
                if (cerveau.carrure == Carrure.GRANDE) {
                    suivi(EtapeIa.Relais(cerveau.nom, e))
                    if (!droitAGoogle && Personnalite.demandeUnFait(phrase)) parGoogle(cerveau, phrase, suivi, parole)?.let { return it }
                }
            }
        }
        val erreur = derniere ?: ErreurCerveau("Aucune IA disponible", ErreurCerveau.Type.AUTRE)
        // Une clé refusée se corrige dans les réglages : elle se dit telle quelle.
        if (erreur.type == ErreurCerveau.Type.CLE || env.enLigne()) throw erreur
        throw ErreurCerveau(horsLigne(aCale = erreur.type == ErreurCerveau.Type.PANNE || erreur.type == ErreurCerveau.Type.AUTRE), erreur.type, erreur)
    }

    /**
     * La recherche Google répond seule, sans passer par la conversation. Pour l'actualité, et quand Gemini ne
     * répond plus : elle passe par un autre modèle, qui a souvent encore de la place.
     * @return `null` si elle n'a rien trouvé de sûr
     */
    private suspend fun parGoogle(cerveau: Cerveau, phrase: String, suivi: (EtapeIa) -> Unit, parole: Parole): ResultatIa? {
        if (!env.enLigne()) return null
        suivi(EtapeIa.Agit("Je cherche sur Internet", null, surPlace = true))
        // « Et elle est où ? » ne veut rien dire tout seul.
        val avant = fil.lastOrNull()?.let { (lui, toi) -> "Juste avant, il a demandé « ${lui.take(RAPPEL_COURT)} » et on lui a répondu « ${toi.take(RAPPEL_COURT)} ». Sa question maintenant : " }.orEmpty()
        val texte = env.demanderAGoogle(avant + phrase)?.let(::nettoyer)?.takeIf { it.isNotBlank() } ?: return null
        Chrono.premiersMots(cerveau.nom)
        parole.phrase(texte)
        fil.addLast(phrase to texte)
        while (fil.size > MAX_FIL) fil.removeFirst()
        // Le cerveau de la conversation n'a rien vu de tout ça : un autre prendra la suite, à qui le fil sera rappelé.
        fermerSession()
        dernierUsage = horloge()
        aRouvrir = true
        return ResultatIa(
            texte = texte, actions = emptyList(), cerveau = cerveau.nom,
            relancer = env.conversationSuivie && Personnalite.attendLaSuite(phrase, texte, false), dejaDit = true, connu = texte
        )
    }

    /** Sans Internet, et sans réponse : pourquoi, et ce qui marche quand même. Deux phrases courtes (choix de Nico, 02/01/2027). */
    private fun horsLigne(aCale: Boolean): String {
        val pourquoi = if (aCale) "Pas d'Internet, et mon IA de secours n'a pas réussi à répondre." else "Je n'ai pas Internet pour répondre à ça."
        val quandMeme = if (verrouillee) "Je peux quand même régler un réveil, un minuteur ou la lampe." else "Je peux quand même appeler, lire tes alarmes, mettre un minuteur ou ouvrir une appli."
        return "$pourquoi $quandMeme"
    }

    /** Une réponse illisible ou un pépin du moteur local ne doit pas fermer l'appli : un autre cerveau essaie. */
    private suspend fun tenter(
        cerveau: Cerveau, phrase: String, variantes: List<String>, suivi: (EtapeIa) -> Unit, confirmateur: Confirmateur, parole: Parole,
        reecouter: (suspend () -> String?)?, note: String, enchaine: Boolean
    ): ResultatIa = try {
        dialoguer(cerveau, phrase, variantes, suivi, confirmateur, parole, reecouter, note, enchaine)
    } catch (e: CancellationException) {
        throw e
    } catch (e: ErreurCerveau) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "${cerveau.nom} : erreur imprévue", e)
        throw ErreurCerveau("J'ai eu un souci en réfléchissant", ErreurCerveau.Type.PANNE, e)
    }

    private suspend fun dialoguer(
        cerveau: Cerveau,
        phrase: String,
        variantes: List<String>,
        suivi: (EtapeIa) -> Unit,
        confirmateur: Confirmateur,
        parole: Parole,
        reecouter: (suspend () -> String?)?,
        note: String,
        enchaine: Boolean
    ): ResultatIa {
        suivi(EtapeIa.Reflechit(cerveau.nom))
        val petite = cerveau.carrure != Carrure.GRANDE
        // Bientôt pleine : une session neuve, à qui les derniers échanges sont rappelés en court.
        if (petite && poids > PLEINE) fermerSession()
        val s = session?.takeIf { cerveauSession === cerveau } ?: run {
            fermerSession()
            outilsSession = when (cerveau.carrure) {
                Carrure.GRANDE -> env.outils(avecInvite, verrouillee)
                Carrure.PETITE -> CatalogueOutils.alleger(env.outils(avecInvite, verrouillee), env.enLigne())
                Carrure.MINIMALE -> emptyList()
            }
            cerveau.ouvrir(env.systeme(compact = petite, invite = avecInvite, verrouille = verrouillee) + if (cerveau.carrure == Carrure.MINIMALE) SANS_OUTIL else rappel(petite), outilsSession).also {
                session = it
                cerveauSession = cerveau
            }
        }
        dernierUsage = horloge()

        val lignes = mutableListOf<LigneAction>()
        val lances = mutableListOf<Lance>()
        val dit = StringBuilder()
        /** Les phrases d'après une action qui se voit : gardées pour l'écran, dites seulement si c'est une question. */
        var enSilence = false
        val gardees = mutableListOf<String>()
        val phrases = DecoupeurPhrases(surBrut = parole::affiche) {
            if (enSilence) gardees += it else {
                dit.append(it).append(' ')
                parole.phrase(it)
            }
        }
        fun recu(morceau: String) {
            Chrono.premiersMots(cerveau.nom)
            phrases.ajouter(morceau)
        }
        // Rien de ce qu'a fait l'utilisateur n'est raconté à quelqu'un d'autre, ni l'inverse.
        val recents = faits.filter { it.invite == avecInvite && horloge() - it.quand < FIL_MS }
        val curiosite = if (avecInvite || !Personnalite.bavarde(phrase)) null else env.curiosite()
        s.exigeante(Personnalite.seCalcule(phrase))
        var reponse = s.envoyer(raconter(if (petite) recents.takeLast(1) else recents) + phrase + autres(phrase, variantes) + demanderSur(curiosite) + Personnalite.rappelDeContenu(phrase) + note, ::recu)
        phrases.terminer()
        var tours = 0
        val direct = mutableListOf<String>()
        val pourLeFil = mutableListOf<String>()
        var fini = false
        var perdue = false
        var aRedire = false
        /** Ce qu'il a vraiment dit, si la phrase a été réécoutée. */
        var vraie = phrase
        while (reponse.appels.isNotEmpty() && tours < MAX_TOURS) {
            tours++
            val reecoute = reponse.appels.firstOrNull { it.nom == CatalogueOutils.REECOUTER }
            val juste = if (reecoute == null) null else {
                suivi(EtapeIa.Agit("Je réécoute ta phrase", null, surPlace = true))
                reecouter?.invoke()?.also { vraie = it }
            }
            aRedire = reecoute != null && juste == null
            // « Je relance ta musique » dit avant même de la lancer : coupé, il parlerait par-dessus.
            if (dit.isNotBlank() && !Personnalite.attendUneReponse(phrase) && reponse.appels.all { CatalogueOutils.typeDe(it.nom)?.seVoit == true }) {
                parole.annuler()
                dit.clear()
            }
            val resultats = reponse.appels.map { appel ->
                when {
                    reecoute == null -> lancer(appel, phrase, suivi, confirmateur, lignes, lances)
                    // Ce qu'il voulait lancer partait d'une phrase mal entendue : rien ne se fait.
                    appel !== reecoute -> ResultatOutil(appel, false, "Pas lancé : la phrase était mal entendue.", aDire = "".takeIf { aRedire })
                    juste != null -> ResultatOutil(appel, true, "Il a vraiment dit : « $juste ». Réponds à cette phrase, sans parler de l'erreur.")
                    else -> ResultatOutil(appel, true, REDIS, aDire = REDIS)
                }
            }
            resultats.filter { !it.aDire.isNullOrEmpty() }.forEach {
                direct += it.aDire.orEmpty()
                pourLeFil += it.message
            }
            if (resultats.all { it.aDire != null }) {
                // Tout est déjà répondu. Le cerveau attend encore ces résultats : la conversation
                // en rouvrira un autre, à qui le fil sera rappelé.
                fini = true
                break
            }
            dit.clear()
            gardees.clear()
            enSilence = seVoit(phrase, lances, lignes)
            // Fait, et ça se voit : redemander au cerveau quoi dire prendrait une seconde, pour une phrase qui ne se dira pas.
            if (enSilence && Personnalite.uneSeuleChose(phrase) && lances.none { CatalogueOutils.typeDe(it.appel.nom) in PREMIER_PAS } && s.conclure(resultats, FAIT)) {
                reponse = Reponse(FAIT)
                break
            }
            suivi(EtapeIa.Reflechit(cerveau.nom))
            reponse = try {
                s.rendre(resultats, ::recu)
            } catch (e: ErreurCerveau) {
                // L'action est faite. Passer la phrase à un autre cerveau la referait : un second
                // minuteur, un second message. On conclut nous-mêmes, dans une session neuve.
                if (lignes.none { it.ok }) throw e
                Log.w(TAG, "${cerveau.nom} a lâché après l'action : ${e.message}")
                perdue = true
                Reponse("", emptyList())
            }
            phrases.terminer()
        }
        dernierUsage = horloge()

        // Il a une question : là, il faut la poser à voix haute.
        val demande = gardees.any { it.trimEnd().endsWith("?") }
        if (demande) gardees.forEach {
            dit.append(it).append(' ')
            parole.phrase(it)
        }
        val muet = enSilence && !demande && !fini && !aRedire && seVoit(phrase, lances, lignes)
        val suite = if (fini) "" else nettoyer(reponse.texte.ifBlank { conclusionParDefaut(lignes) })
        // Dit une fois le reste réglé, d'un bloc : la carte garde ainsi toute la réponse.
        direct.forEach { parole.phrase(it) }
        if (direct.isNotEmpty() && dit.isBlank() && suite.isNotEmpty()) parole.phrase(suite)
        val texte = if (direct.isEmpty()) suite else (if (dit.isBlank()) direct + suite else listOf(suite) + direct).filter { it.isNotBlank() }.joinToString(" ")
        val connu = if (direct.isEmpty()) texte else (pourLeFil + suite).filter { it.isNotBlank() }.joinToString(" ")
        if (curiosite != null && !fini && texte.trimEnd().endsWith("?")) env.curiositeSatisfaite()
        faits.clear()
        recents.forEach { fil.addLast(it.phrase to it.resultat) }
        fil.addLast(vraie to connu)
        while (fil.size > MAX_FIL) fil.removeFirst()
        poids += phrase.length + texte.length + PAR_ECHANGE
        // Le second essai n'a ni outils ni souvenir : la prochaine phrase repart normalement.
        if (fini || perdue || cerveau.carrure == Carrure.MINIMALE) {
            session?.close()
            session = null
            aRouvrir = true
            if (cerveau.carrure == Carrure.MINIMALE) cerveauSession = null
        }
        return ResultatIa(
            texte = texte,
            actions = lignes,
            cerveau = cerveau.nom,
            relancer = aRedire || env.conversationSuivie && !muet && Personnalite.attendLaSuite(vraie, texte, enchaine) &&
                // Une appli vient de s'ouvrir ou de la musique de partir : rouvrir le micro
                // capterait le son de l'appli, et l'utilisateur est passé à autre chose.
                lignes.none { it.ok && it.type in QUITTENT_L_ECRAN },
            dejaDit = dit.isNotBlank() || direct.isNotEmpty(),
            surTelephone = direct.isNotEmpty(),
            riche = if (direct.isEmpty()) reponse.texte.trim() else "",
            lances = lances,
            aRedire = aRedire,
            connu = connu,
            muet = muet,
            aRelire = lances.isEmpty() && !fini && !aRedire && !petite && !posee && texte.length <= A_RELIRE && !texte.trimEnd().endsWith('?') && Personnalite.seVerifie(vraie)
        )
    }

    /** Tout ce qui a été lancé a marché et se voit ou s'entend, et il n'avait rien demandé d'autre. */
    private fun seVoit(phrase: String, lances: List<Lance>, lignes: List<LigneAction>): Boolean =
        lances.isNotEmpty() && lignes.none { UN_GESTE_RESTE.containsMatchIn(it.detail) } && lances.all { it.ok && CatalogueOutils.typeDe(it.appel.nom)?.seVoit == true } && !Personnalite.attendUneReponse(phrase)

    /** Le fil de la conversation, pour un cerveau qui la prend en cours. */
    private fun rappel(court: Boolean): String {
        // Une recette entière rappelée mot pour mot ne laisserait plus de place à la suite.
        fun dire(t: String) = if (!court || t.length <= RAPPEL_COURT) t else t.take(RAPPEL_COURT).trimEnd() + "…"
        val garde = if (court) fil.takeLast(3) else fil
        return if (garde.isEmpty()) "" else garde.joinToString(
            separator = "\n", prefix = "\n\nLa conversation a déjà commencé. Derniers échanges :\n"
        ) { (lui, toi) -> "- Lui : ${dire(lui)}\n  Toi : ${dire(toi)}" }
    }

    private fun raconter(faits: List<Fait>): String = if (faits.isEmpty()) "" else faits.joinToString(
        separator = "\n", prefix = "[Déjà fait sur le téléphone juste avant, sans passer par toi. N'en reparle que si c'est utile.\n", postfix = "]\n"
    ) { "- Lui : « ${it.phrase} ». Toi : « ${it.resultat} »" }

    private fun demanderSur(theme: String?): String = if (theme == null) "" else
        "\n[Juste cette fois : si tu réponds sans lancer d'action et que le moment s'y prête, termine par UNE petite question naturelle sur $theme, " +
            "seulement si tu n'as pas déjà la réponse, et sur rien d'autre. Sinon, ignore cette note. N'en parle jamais.]"

    private fun autres(phrase: String, variantes: List<String>): String =
        variantes.map { it.trim() }.filter { it.isNotEmpty() && !it.equals(phrase, ignoreCase = true) }.distinct().take(3)
            .takeIf { it.isNotEmpty() }?.joinToString(" ; ", prefix = "\n[Autres transcriptions possibles : ", postfix = "]").orEmpty()

    private suspend fun lancer(
        demande: AppelOutil,
        phrase: String,
        suivi: (EtapeIa) -> Unit,
        confirmateur: Confirmateur,
        lignes: MutableList<LigneAction>,
        lances: MutableList<Lance>
    ): ResultatOutil {
        var appel = demande
        val outil = outilsSession.firstOrNull { it.nom == appel.nom }
        // Un outil ou un raccourci qu'on ne lui a pas proposé (à un invité, par exemple) ne se lance pas.
        val inconnu = outil == null || (outil.nom == CatalogueOutils.RACCOURCI &&
            outil.parametres.firstOrNull()?.choix.orEmpty().none { it.equals(appel.arguments["nom"]?.toString()?.trim(), ignoreCase = true) })
        if (inconnu) return ResultatOutil(appel, false, "Cet outil n'existe pas ici.")
        val libelle = outil?.libelle ?: appel.nom
        suivi(EtapeIa.Agit(libelle, outil?.type, surPlace = appel.nom in CatalogueOutils.SAVOIR))

        // Rien ne part vers quelqu'un sans un « oui » (choix de Nico).
        val verification = env.verifier(appel, outil)
        val question = verification?.question ?: if (outil?.aConfirmer == true) {
            val detail = appel.arguments.values.filterNotNull().joinToString(" ").take(80)
            Question("Je lance « $libelle »${if (detail.isNotBlank()) " : $detail" else ""} ?")
        } else null
        if (question != null) {
            if (verification != null) appel = verification.appel
            val accord = confirmateur.confirmer(question)
            if (accord != Accord.Oui) {
                lignes += LigneAction(libelle, outil?.type, false, "Annulé")
                lances += Lance(appel, libelle, false)
                return ResultatOutil(
                    appel, false,
                    if (accord is Accord.Corrige) "Rien n'est parti : à la question « ${question.texte} », il a répondu « non, ${accord.quoi.first()} ». Recommence avec cette correction."
                    else "L'utilisateur a refusé, ne réessaie pas."
                )
            }
        }

        val resultat = try {
            env.executer(appel, outil, phrase)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "$libelle : erreur imprévue", e)
            ResultatOutil(appel, false, "Ça n'a pas marché.")
        }
        lances += Lance(appel, libelle, resultat.ok)
        // Retenir un fait n'a pas sa place parmi les actions affichées ; une recherche se voit à ses cartes.
        if (appel.nom != CatalogueOutils.MEMORISER && appel.nom !in CatalogueOutils.SAVOIR) {
            lignes += LigneAction(libelle, outil?.type, resultat.ok, resultat.message)
        }
        return resultat
    }

    private fun conclusionParDefaut(lignes: List<LigneAction>): String = when {
        lignes.isEmpty() -> "Je n'ai pas de réponse à ça."
        lignes.all { it.ok } -> FAIT
        else -> "Je n'ai pas pu : ${lignes.first { !it.ok }.detail}."
    }

    companion object {
        private const val TAG = "NICO_IA"
        const val NOM_GEMINI = "Gemini"
        const val REDIS = "Je n'ai pas bien entendu. Tu peux redire ?"

        /** Le fil de la conversation se perd après ce délai sans parler. */
        const val FIL_MS = 5 * 60_000L

        private const val MAX_FIL = 5

        /** Place d'une discussion avec l'IA du téléphone, en lettres, avant d'en rouvrir une : environ 2 000 jetons. */
        private const val PLEINE = 6_000
        private const val PAR_ECHANGE = 150
        private const val SANS_OUTIL = "\nCette fois, tu n'as aucun outil : réponds seulement. S'il demande une action, dis que tu n'as pas réussi à la faire."
        private const val RAPPEL_COURT = 300

        /** Après un échec, délai avant de redonner sa chance au cerveau préféré. */
        const val REPRISE_MS = 30_000L
        const val REPRISE_QUOTA_MS = 5 * 60_000L

        /** Actions après lesquelles on ne relance pas l'écoute. */
        val QUITTENT_L_ECRAN = setOf(
            ActionType.LAUNCH_APP, ActionType.OPEN_URL, ActionType.SEARCH_WEB, ActionType.NAVIGATE_TO,
            ActionType.OPEN_SETTINGS, ActionType.CALL_NUMBER, ActionType.OPEN_WHATSAPP_CHAT, ActionType.OPEN_SNAP_CHAT, ActionType.SHARE_TEXT,
            ActionType.PLAY_MUSIC_SEARCH, ActionType.PLAY_MUSIC_UI, ActionType.MEDIA_CONTROL, ActionType.NCOS_APPELS
        )

        /** Souvent le début d'autre chose : ouvrir une appli, puis y toucher un bouton. */
        private val PREMIER_PAS = setOf(
            ActionType.LAUNCH_APP, ActionType.OPEN_URL, ActionType.OPEN_SETTINGS, ActionType.SEARCH_WEB, ActionType.GLOBAL_ACTION, ActionType.TAP_TEXT, ActionType.TYPE_TEXT,
            ActionType.WAIT, ActionType.COPY_TO_CLIPBOARD
        )
        private const val FAIT = "C'est fait."

        /** Au-delà, c'est un exposé : une petite erreur dedans ne vaut pas de l'interrompre. */
        private const val A_RELIRE = 600

        /** L'action n'a pu qu'ouvrir un écran : il faut dire à l'utilisateur quoi y toucher. */
        private val UN_GESTE_RESTE = Regex("^(?:Panneau|Réglages|Fenêtre|Autorise|Touche) |pré-rempli")

        /** Garde-fou : un modèle qui appelle des outils en boucle finit par devoir conclure. */
        const val MAX_TOURS = 6

        /** Ce qui ne se prononce pas (markdown, émojis) ne doit pas arriver à la synthèse vocale. */
        fun nettoyer(texte: String): String = texte
            .replace(Regex("\\*\\*|__|`+|^#+\\s*", RegexOption.MULTILINE), "")
            .replace(Regex("^\\s*[-*•]\\s+", RegexOption.MULTILINE), "")
            .replace(Regex("(?<![*\\w])\\*([^*\\n]+)\\*(?!\\w)"), "$1")
            .replace(Regex("[\\x{1F300}-\\x{1FAFF}\\x{2600}-\\x{27BF}]"), "")
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex("\\n{2,}"), "\n")
            .trim()
    }
}
