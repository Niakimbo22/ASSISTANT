package com.nico.assistant.ia

import com.nico.assistant.ia.savoir.Carte
import com.nico.assistant.ia.savoir.Cartes
import com.nico.assistant.ia.savoir.ChercheurImages
import com.nico.assistant.ia.savoir.Dessinateur
import com.nico.assistant.ia.savoir.GoogleMaps
import com.nico.assistant.ia.savoir.LieuxProches
import com.nico.assistant.ia.savoir.MeteoWeb
import com.nico.assistant.core.position.Localisateur
import com.nico.assistant.core.position.Position
import com.nico.assistant.ia.savoir.Recherche
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import android.content.Context
import com.nico.assistant.a11y.MusicAccessibilityService
import com.nico.assistant.action.ActionRegistry
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.Backend
import com.nico.assistant.action.impl.CallNumberAction
import com.nico.assistant.action.impl.CancelAlarmAction
import com.nico.assistant.action.impl.NavigateToAction
import com.nico.assistant.action.impl.NcosAction
import com.nico.assistant.action.impl.NcosAppelsAction
import com.nico.assistant.action.impl.NcosMessagesAction
import com.nico.assistant.action.impl.SendSmsAction
import com.nico.assistant.action.impl.TapTextAction
import com.nico.assistant.action.impl.TypeTextAction
import com.nico.assistant.action.impl.champActifEstRecherche
import com.nico.assistant.core.apprentissage.Liens
import com.nico.assistant.core.apprentissage.Lieux
import com.nico.assistant.core.apprentissage.Reperes
import com.nico.assistant.core.apprentissage.Sorte
import com.nico.assistant.core.executor.ActionExecutor
import com.nico.assistant.core.noms.MesMots
import com.nico.assistant.core.recette.Recit
import com.nico.assistant.core.recette.conversent
import com.nico.assistant.core.noms.MotAppris
import com.nico.assistant.data.model.ActionSpec
import com.nico.assistant.data.model.Automation
import com.nico.assistant.data.repo.AutomationRepository
import com.nico.assistant.ia.gemini.CerveauGemini
import com.nico.assistant.ia.local.CerveauLocal
import com.nico.assistant.ia.local.ModeleLocal
import com.nico.assistant.ncos.ClientNcos
import com.nico.assistant.shizuku.ShizukuManager
import com.nico.assistant.core.moteur.Arbitrage
import com.nico.assistant.core.moteur.ContactTel
import com.nico.assistant.core.moteur.Noms
import com.nico.assistant.core.moteur.Phrase
import com.nico.assistant.core.moteur.PhrasesUtiles
import com.nico.assistant.core.moteur.Proche
import com.nico.assistant.core.moteur.Question
import com.nico.assistant.core.moteur.RepertoireAndroid
import com.nico.assistant.core.stt.Vocabulaire
import com.nico.assistant.core.verrou.Verrou
import com.nico.assistant.util.ContactResolver

/** Branchement de l'agent sur le vrai téléphone : réglages, catalogue d'actions, executor. */
class EnvironnementAndroid(
    context: Context,
    private val executor: ActionExecutor,
    private val repository: AutomationRepository,
    private val horloge: () -> Long = System::currentTimeMillis,
    private val champRecherche: () -> Boolean = ::champActifEstRecherche
) : EnvironnementIa {

    private val app = context.applicationContext
    private val reglages = ReglagesIa(app)
    private val memoire = MemoireTalos.de(app)
    private val reperes = Reperes.de(app)
    private val repertoire = RepertoireAndroid(app)
    private val localisateur = Localisateur(app)

    override val conversationSuivie: Boolean get() = reglages.conversation

    override fun curiosite(): String? = Curiosite.theme(reglages, horloge()).takeIf { reglages.memoire && reglages.conversation }

    override fun curiositeSatisfaite() = Curiosite.noter(reglages, horloge())

    override fun cerveaux(): List<Cerveau> = cerveaux(app, reglages)

    override fun cerveaux(pose: Boolean): List<Cerveau> = cerveaux().map { if (pose && reglages.reflechirALEcrit && it is CerveauGemini) it.pose() else it }

    override fun enLigne(): Boolean = Vocabulaire.internet(app)

    override suspend fun demanderAGoogle(question: String): String? {
        if (!reglages.geminiPossible) return null
        val t = Recherche(reglages.cleGemini).surGoogle(question, SimpleDateFormat("EEEE d MMMM yyyy", Locale.FRANCE).format(Date(horloge()))) ?: return null
        Cartes.montrer(Carte.Sources(t.sources, t.suggestions))
        return t.texte
    }

    override suspend fun relire(question: String, reponse: String, avant: Pair<String, String>?): String? {
        // Réglé sur « Malin », il a déjà répondu avec ce qu'il a de mieux.
        if (!reglages.geminiPossible || reglages.modeGemini != ModeGemini.RAPIDE || !enLigne()) return null
        val relecteur = CerveauGemini(reglages.cleGemini, ModeGemini.MALIN.preferes.first()).relecteur()
        return withTimeoutOrNull(RELECTURE_MS) {
            Relecture.lire(relecteur.ouvrir(Relecture.consigne(SimpleDateFormat("EEEE d MMMM yyyy", Locale.FRANCE).format(Date(horloge()))), emptyList()).envoyer(Relecture.demande(question, reponse, avant)).texte)
        }
    }

    override suspend fun reparer(cerveau: Cerveau, erreur: ErreurCerveau): Cerveau? {
        if (cerveau is CerveauLocal) return cerveau.leger(erreur)
        if (cerveau !is CerveauGemini || erreur.type != ErreurCerveau.Type.MODELE) return null
        // Google a renommé ou retiré le modèle : on redemande la liste une fois.
        val nouveau = runCatching { CerveauGemini.choisirModele(reglages.cleGemini, reglages.modeGemini) }.getOrNull() ?: return null
        if (nouveau == reglages.modeleGemini) return null
        reglages.modeleGemini = nouveau
        return CerveauGemini(reglages.cleGemini, nouveau, secours = reglages.modeGemini.ordre)
    }

    override suspend fun systeme(compact: Boolean, invite: Boolean, verrouille: Boolean): String = Personnalite.systeme(
        ProfilTalos(
            invite = invite,
            verrouille = verrouille,
            // Ni leur nom ni leur adresse ne partent chez Google : le téléphone fait la correspondance.
            reperes = reperes.tous.value.mapNotNull { it.pourIa }.map { "« $it »" },
            appellation = if (invite) "" else reglages.appellation,
            ton = reglages.ton,
            longueur = reglages.longueur,
            humour = reglages.humour,
            piloter = reglages.piloter,
            memoire = reglages.memoire && !invite,
            souvenirs = if (reglages.memoire && !invite) memoire.souvenirs.value.map { it.texte } else emptyList(),
            maintenant = horloge(),
            compact = compact,
            horsLigne = !enLigne(),
            relais = compact && enLigne() && reglages.geminiPossible && reglages.cerveau == ChoixCerveau.LES_DEUX,
            reecoute = reecoutable(invite, verrouille)
        )
    )

    /** Sa voix à lui seulement : celle de quelqu'un d'autre n'a pas donné son accord. */
    private fun reecoutable(invite: Boolean, verrouille: Boolean) =
        !invite && !verrouille && reglages.geminiPossible && reglages.reecoute != ChoixReecoute.NON

    override suspend fun outils(invite: Boolean, verrouille: Boolean): List<OutilIa> {
        val memoire = reglages.memoire && !invite
        if (!reglages.piloter) {
            return CatalogueOutils.construire(emptyList(), emptyList(), memoire, savoir = true, schemas = reglages.geminiPossible, meteo = true, reecoute = reecoutable(invite, verrouille))
        }
        // Une appli pas encore raccordée est proposée aussi : Talos dira comment faire.
        val installees = ClientNcos.installees(app)
        val actions = ActionRegistry.all.filter { disponible(it.backend) || it.hasFallback }
            .filter { it !is NcosAction || it.app in installees }
            // Ses messages ne se lisent pas à la voix d'un autre.
            .filter { !invite || it.type != ActionType.NCOS_MESSAGES }
            .filter { !verrouille || Verrou.inoffensif(it.type) }
        val raccourcis = runCatching { raccourcis(invite, verrouille).map { it.name } }.getOrDefault(emptyList())
        return CatalogueOutils.construire(
            actions, raccourcis, memoire,
            savoir = true, schemas = reglages.geminiPossible, meteo = com.nico.assistant.ncos.AppNcos.BRUME !in installees,
            reecoute = reecoutable(invite, verrouille)
        )
    }

    private suspend fun raccourcis(invite: Boolean, verrouille: Boolean) = repository.enabledAutomations()
        .filterNot { invite && Arbitrage.litDesMessages(it, repository::getById) }
        .filterNot { verrouille && !Arbitrage.inoffensif(it, repository::getById) }

    /** « ma copine » : la personne que Talos connaît, sinon le nom du carnet. */
    private fun personne(nom: String): ContactTel? {
        val lien = Liens.lire(Phrase.normer(nom)) ?: return ContactResolver.find(app, nom).singleOrNull()
        val connu = reperes.tous.value.firstOrNull { it.sorte == Sorte.PERSONNE && it.dit == lien.cle }
            ?: return ContactResolver.find(app, lien.nom.ifEmpty { nom }).singleOrNull()
        return ContactResolver.find(app, connu.vaut).let { c -> c.firstOrNull { it.cle == connu.cle } ?: c.singleOrNull() }
    }

    private fun disponible(backend: Backend): Boolean = when (backend) {
        Backend.INTENT, Backend.INTERNAL -> true
        Backend.SHIZUKU -> ShizukuManager.shared().isReady()
        Backend.ACCESSIBILITY -> MusicAccessibilityService.isEnabled(app)
    }

    override suspend fun verifier(appel: AppelOutil, outil: OutilIa?): Verification? {
        fun arg(cle: String) = appel.arguments[cle]?.toString()?.trim().orEmpty()
        if (appel.nom == CatalogueOutils.MEMORISER) {
            // Un mot mal entendu ne doit pas devenir un souvenir : Talos relit avant de noter (choix de Nico).
            val fait = arg("fait")
            return if (fait.isEmpty() || memoire.connait(fait)) null else Verification(Question("Je note : « ${fait.trimEnd('.')} » ?"), appel)
        }
        if (appel.nom == CatalogueOutils.RETENIR_MOT) {
            return if (arg("ecrit").isEmpty()) null else Verification(Question("Je retiens le nom « ${arg("ecrit")} » ?", "Écrit comme ça à chaque fois que je l'entends"), appel)
        }
        if (appel.nom == CatalogueOutils.RACCOURCI) {
            val raccourci = repository.enabledAutomations().firstOrNull { it.name.equals(arg("nom"), ignoreCase = true) } ?: return null
            // Celui-là se déroule outil par outil : chaque appel ou message aura sa propre question.
            val engagement = if (raccourci.actions.conversent()) null else Arbitrage.engagement(raccourci, repository::getById)
            if (engagement != null) return Verification(Arbitrage.question(raccourci, engagement, emptyMap()), appel)
            return if (raccourci.confirmBeforeRun) Verification(Question("Je lance « ${raccourci.name} » ?"), appel) else null
        }
        if (CatalogueOutils.typeDe(appel.nom) == ActionType.CANCEL_ALARM) {
            return if (arg(CancelAlarmAction.PARAM_QUOI) == CancelAlarmAction.TOUT) Verification(Question(PhrasesUtiles.TOUT_ANNULER), appel) else null
        }
        if (CatalogueOutils.typeDe(appel.nom) == ActionType.TAP_TEXT) {
            val texte = arg(TapTextAction.PARAM_TEXT)
            return if (CatalogueOutils.engage(texte)) Verification(Question("Je touche « $texte » ?"), appel) else null
        }
        if (CatalogueOutils.typeDe(appel.nom) == ActionType.TYPE_TEXT) {
            val texte = arg(TypeTextAction.PARAM_TEXT)
            val valide = arg(TypeTextAction.PARAM_SUBMIT).lowercase() == TypeTextAction.YES
            return if (!valide || texte.isEmpty() || champRecherche()) null else Verification(Question("J'envoie : « $texte » ?"), appel)
        }
        if (CatalogueOutils.typeDe(appel.nom) == ActionType.NCOS_APPELS) {
            // Refuser en écrivant, c'est aussi envoyer un message à quelqu'un.
            val message = arg(NcosAppelsAction.PARAM_MESSAGE)
            return if (message.isEmpty() || arg(NcosAppelsAction.PARAM_COMMAND) != NcosAppelsAction.REFUSER) null
            else Verification(Question("Je refuse l'appel et j'écris : « $message » ?"), appel)
        }
        val video = CatalogueOutils.typeDe(appel.nom) == ActionType.NCOS_MESSAGES && arg(NcosMessagesAction.PARAM_COMMAND) == NcosMessagesAction.VIDEO
        val type = CatalogueOutils.typeDe(appel.nom)?.takeIf { it in Arbitrage.ENGAGENT || video } ?: return null
        val numero = arg(CallNumberAction.PARAM_NUMBER)
        val contact = if (numero.isNotEmpty()) null else {
            val nom = arg(CallNumberAction.PARAM_CONTACT)
            // Un numéro dicté à la place du nom.
            if (nom.any { it.isDigit() } && nom.none { it.isLetter() }) ContactTel("le $nom", nom)
            else personne(nom) ?: return null
        }
        val qui = contact?.nom ?: "le $numero"
        val message = arg(SendSmsAction.PARAM_MESSAGE)
        val question = when (type) {
            ActionType.CALL_NUMBER -> "J'appelle $qui${if (arg(CallNumberAction.PARAM_SPEAKER) == "on") " en haut-parleur" else ""} ?"
            ActionType.NCOS_MESSAGES -> "J'appelle $qui en vidéo ?"
            ActionType.SEND_SMS -> "J'envoie à $qui : « $message » ?"
            else -> "J'écris à $qui sur WhatsApp${if (message.isEmpty()) "" else " : « $message »"} ?"
        }
        // Le numéro vérifié est celui qui servira, sans nouvelle recherche.
        val arguments = appel.arguments + (CallNumberAction.PARAM_NUMBER to (contact?.numero ?: numero)) +
            if (type == ActionType.SEND_SMS) mapOf(SendSmsAction.PARAM_DIRECT to "on") else emptyMap()
        val appele = contact?.takeIf { type == ActionType.CALL_NUMBER }?.let { Proche(it.nom, it.cle) }
        return Verification(Question(question, contact?.lisible, appele), appel.copy(arguments = arguments))
    }

    override suspend fun executer(appel: AppelOutil, outil: OutilIa?, phrase: String): ResultatOutil {
        val arg = { cle: String -> appel.arguments[cle]?.toString()?.trim().orEmpty() }
        return when (appel.nom) {
            CatalogueOutils.MEMORISER -> {
                // « Sa copine s'appelle Angelina » : il saura aussi l'appeler.
                Liens.dansUnSouvenir(arg("fait")) { nom -> Noms.contacts(nom, repertoire.contacts().orEmpty()).singleOrNull() }?.let(reperes::apprendre)
                if (memoire.retenir(arg("fait"))) ResultatOutil(appel, true, "retenu")
                else ResultatOutil(appel, true, "déjà connu")
            }

            CatalogueOutils.RETENIR_MOT -> {
                // Un mot courant seul (« et », « la ») ne doit jamais être remplacé partout.
                val entendu = arg("entendu").takeIf { it.length >= 4 }
                MesMots.de(app).apprendre(MotAppris(arg("ecrit"), listOfNotNull(entendu)))
                ResultatOutil(appel, true, "retenu")
            }

            CatalogueOutils.RECHERCHER -> coroutineScope {
                val photos = arg("sujet_image").takeIf { it.isNotBlank() }?.let { async { ChercheurImages().chercher(it) } }
                val trouve = Recherche(reglages.cleGemini.takeIf { reglages.geminiPossible }.orEmpty())
                    .chercher(arg("question").ifBlank { phrase }, arg("profondeur") == "approfondie", SimpleDateFormat("EEEE d MMMM yyyy", Locale.FRANCE).format(Date(horloge())))
                photos?.await()?.takeIf { it.isNotEmpty() }?.let { Cartes.montrer(Carte.Images(it)) }
                if (trouve == null) ResultatOutil(appel, false, RIEN_TROUVE)
                else {
                    Cartes.montrer(Carte.Sources(trouve.sources, trouve.suggestions))
                    ResultatOutil(appel, true, trouve.texte)
                }
            }

            CatalogueOutils.IMAGES -> {
                val images = ChercheurImages().chercher(arg("sujet"))
                if (images.isNotEmpty()) Cartes.montrer(Carte.Images(images))
                ResultatOutil(appel, images.isNotEmpty(), if (images.isEmpty()) "aucune image trouvée, réponds sans en parler" else "${images.size} photos affichées : ${images.joinToString(", ") { it.titre }}")
            }

            CatalogueOutils.SCHEMA -> {
                Dessinateur.dessiner(reglages.cleGemini, arg("titre"), arg("description"))
                ResultatOutil(appel, true, "le schéma se dessine et s'affiche dans quelques secondes ; explique pendant ce temps")
            }

            CatalogueOutils.METEO -> {
                val position = if (arg("ville").isEmpty()) ici() else null
                if (position != null && position !is Position.Trouvee) return ResultatOutil(appel, false, sansPosition(position))
                val m = if (position is Position.Trouvee) MeteoWeb().ici(position.point) else MeteoWeb().pour(arg("ville"))
                if (m != null) Cartes.montrer(Carte.Meteo(m))
                ResultatOutil(appel, m != null, m?.enTexte() ?: "ville introuvable ou Internet absent")
            }

            CatalogueOutils.LIEUX -> {
                val quoi = arg("quoi")
                val ou = if (arg("ville").isEmpty()) when (val p = ici()) {
                    is Position.Trouvee -> p.point
                    else -> return ResultatOutil(appel, false, sansPosition(p))
                } else MeteoWeb().ville(arg("ville")) ?: return ResultatOutil(appel, false, "Ville introuvable ou Internet absent. Dis-le en une phrase.")
                val trouves = LieuxProches(adresseDe = localisateur::adresseDe).chercher(quoi, ou)
                when {
                    trouves == null -> ResultatOutil(appel, false, "Le service des lieux ne répond pas. Dis en une phrase que tu n'as pas pu vérifier, sans donner d'horaire ni d'adresse.")
                    trouves.isEmpty() -> ResultatOutil(appel, false, "Aucun « $quoi » trouvé autour${if (ou.commune.isBlank()) " de lui" else " de ${ou.commune}"}. Dis-le en une phrase.")
                    else -> {
                        val maintenant = LocalDateTime.ofInstant(Instant.ofEpochMilli(horloge()), ZoneId.systemDefault())
                        // Le nom et l'adresse des magasins partent chez Google, pas sa position.
                        val maps = GoogleMaps(reglages.cleGemini.takeIf { reglages.geminiPossible }.orEmpty()).horaires(trouves, maintenant)
                        Cartes.montrer(Carte.Sources(LieuxProches.sources(trouves, maps?.sources.orEmpty())))
                        ResultatOutil(appel, true, LieuxProches.enTexte(quoi, trouves, ou, maintenant, maps?.texte))
                    }
                }
            }

            CatalogueOutils.OUBLIER -> {
                val n = memoire.oublier(arg("fait"))
                ResultatOutil(appel, n > 0, if (n > 0) "$n souvenir(s) oublié(s)" else "rien de tel en mémoire")
            }

            CatalogueOutils.RACCOURCI -> {
                val nom = arg("nom")
                val raccourci = repository.enabledAutomations().firstOrNull { it.name.equals(nom, ignoreCase = true) }
                    ?: return ResultatOutil(appel, false, "réflexe introuvable : $nom")
                if (raccourci.actions.conversent()) return ResultatOutil(
                    appel, true,
                    "Rien n'est encore fait : ce réflexe se déroule en parlant. Fais-le toi-même maintenant, avec tes outils, en posant ses questions : " +
                        Recit.raconter(emptyList(), raccourci.actions, raccourci.conditions)
                )
                val prive = Arbitrage.litDesMessages(raccourci, repository::getById)
                val rapport = executor.run(raccourci, heardText = phrase, matchScore = 0f)
                resultat(appel, rapport.success, rapport.errorMessage ?: rapport.feedbackText(), prive)
            }

            else -> {
                val type = CatalogueOutils.typeDe(appel.nom)
                val action = type?.let { ActionRegistry.find(it) }
                    ?: return ResultatOutil(appel, false, "outil inconnu : ${appel.nom}")
                if (type in Arbitrage.ENGAGENT && arg(CallNumberAction.PARAM_NUMBER).isEmpty() && Liens.lire(Phrase.normer(arg(CallNumberAction.PARAM_CONTACT)))?.nom == "") {
                    return ResultatOutil(appel, false, "Le téléphone ne sait pas encore qui c'est. Demande-lui le nom de cette personne dans ses contacts.")
                }
                val params = CatalogueOutils.parametresAction(action, appel.arguments)
                val lieu = if (type != ActionType.NAVIGATE_TO) null else Lieux.lire(Phrase.normer(params[NavigateToAction.PARAM_DESTINATION].orEmpty()))?.let { l ->
                    reperes.tous.value.firstOrNull { it.sorte == Sorte.LIEU && it.dit == l.cle }
                }
                val spec = ActionSpec(type = type, params = if (lieu == null) params else params + (NavigateToAction.PARAM_DESTINATION to lieu.vaut), critical = true)
                val automatisation = Automation(name = outil?.libelle ?: action.label, actions = listOf(spec))
                // Pas de conditions : c'est une demande directe, pas un raccourci programmé.
                val rapport = executor.run(automatisation, heardText = phrase, matchScore = 0f, checkConditions = false)
                val resultat = rapport.outcomes.firstOrNull()?.result
                val message = when (resultat) {
                    is com.nico.assistant.action.ActionResult.Success -> resultat.message ?: "fait"
                    is com.nico.assistant.action.ActionResult.Failure -> resultat.reason
                    null -> rapport.errorMessage ?: "rien n'a été fait"
                }
                resultat(appel, rapport.success, message, Arbitrage.litDesMessages(spec))
            }
        }
    }

    /** Sa position, demandée au besoin ; jamais sur un téléphone verrouillé, où personne ne verrait la fenêtre. */
    private suspend fun ici(): Position = localisateur.trouver(demander = !Verrou.estFerme(app))

    private fun sansPosition(p: Position): String = when (p) {
        Position.Eteinte -> "La localisation du téléphone est coupée. Dis-lui de l'activer, ou de te dire dans quelle ville il cherche."
        Position.Introuvable -> "Le téléphone n'arrive pas à savoir où il est. Demande-lui dans quelle ville il cherche."
        else -> "Il n'a pas autorisé sa position. Demande-lui dans quelle ville il cherche, et dis-lui que ça s'autorise dans tes réglages, à « Autorisations »."
    }

    /** Le contenu des messages ne part pas chez Google : Talos le dit, le cerveau sait juste que c'est fait. */
    private fun resultat(appel: AppelOutil, ok: Boolean, texte: String, prive: Boolean) =
        if (!prive) ResultatOutil(appel, ok, texte)
        else ResultatOutil(appel, ok, if (ok) MESSAGES_LUS else "Messages pas lus.", aDire = texte)

    companion object {
        /** Les cerveaux utilisables maintenant, le préféré d'abord. */
        fun cerveaux(app: Context, reglages: ReglagesIa): List<Cerveau> {
            // Le modèle retenu, ou le premier préféré du mode en attendant la vérification.
            val modele = reglages.modeleGemini.ifBlank { reglages.modeGemini.preferes.first() }
            val gemini = if (reglages.geminiPossible) CerveauGemini(reglages.cleGemini, modele, secours = reglages.modeGemini.ordre) else null
            val local = if (reglages.localVoulu && ModeleLocal.estPret(app)) CerveauLocal(app) else null
            return when (reglages.cerveau) {
                ChoixCerveau.AUCUN -> emptyList()
                ChoixCerveau.GEMINI -> listOfNotNull(gemini)
                ChoixCerveau.LOCAL -> listOfNotNull(local)
                ChoixCerveau.LES_DEUX -> listOfNotNull(gemini, local)
            }
        }

        const val RIEN_TROUVE = "Rien trouvé en ligne. Si tu connais la réponse, donne-la simplement, sans parler de la recherche. " +
            "Pour une actualité, un prix ou un horaire, dis en une phrase que tu n'as pas pu vérifier."
        const val MESSAGES_LUS = "Messages lus à voix haute."

        /** Plus tard, il est passé à autre chose. */
        private const val RELECTURE_MS = 15_000L
    }
}
