package com.nico.assistant.ia

import android.content.Context
import com.nico.assistant.a11y.MusicAccessibilityService
import com.nico.assistant.action.ActionRegistry
import com.nico.assistant.action.Backend
import com.nico.assistant.core.executor.ActionExecutor
import com.nico.assistant.data.model.ActionSpec
import com.nico.assistant.data.model.Automation
import com.nico.assistant.data.repo.AutomationRepository
import com.nico.assistant.ia.gemini.CerveauGemini
import com.nico.assistant.ia.local.CerveauLocal
import com.nico.assistant.ia.local.ModeleLocal
import com.nico.assistant.shizuku.ShizukuManager

/** Branchement de l'agent sur le vrai téléphone : réglages, catalogue d'actions, executor. */
class EnvironnementAndroid(
    context: Context,
    private val executor: ActionExecutor,
    private val repository: AutomationRepository,
    private val horloge: () -> Long = System::currentTimeMillis
) : EnvironnementIa {

    private val app = context.applicationContext
    private val reglages = ReglagesIa(app)
    private val memoire = MemoireTalos.de(app)

    override val conversationSuivie: Boolean get() = reglages.conversation

    override fun cerveaux(): List<Cerveau> {
        val gemini = if (reglages.geminiPossible) CerveauGemini(reglages.cleGemini, modeleGemini()) else null
        val local = if (reglages.localVoulu && ModeleLocal.estPret(app)) CerveauLocal(app) else null
        return when (reglages.cerveau) {
            ChoixCerveau.AUCUN -> emptyList()
            ChoixCerveau.GEMINI -> listOfNotNull(gemini)
            ChoixCerveau.LOCAL -> listOfNotNull(local)
            ChoixCerveau.LES_DEUX -> listOfNotNull(gemini, local)
        }
    }

    /** Le modèle retenu, ou le premier préféré du mode en attendant la vérification. */
    private fun modeleGemini(): String = reglages.modeleGemini.ifBlank { reglages.modeGemini.preferes.first() }

    override suspend fun reparer(cerveau: Cerveau, erreur: ErreurCerveau): Cerveau? {
        if (cerveau !is CerveauGemini || erreur.type != ErreurCerveau.Type.MODELE) return null
        // Google a renommé ou retiré le modèle : on redemande la liste une fois.
        val nouveau = runCatching { CerveauGemini.choisirModele(reglages.cleGemini, reglages.modeGemini) }.getOrNull() ?: return null
        if (nouveau == reglages.modeleGemini) return null
        reglages.modeleGemini = nouveau
        return CerveauGemini(reglages.cleGemini, nouveau)
    }

    override suspend fun systeme(compact: Boolean, invite: Boolean): String = Personnalite.systeme(
        ProfilTalos(
            invite = invite,
            appellation = if (invite) "" else reglages.appellation,
            ton = reglages.ton,
            longueur = reglages.longueur,
            humour = reglages.humour,
            piloter = reglages.piloter,
            memoire = reglages.memoire && !invite,
            souvenirs = if (reglages.memoire && !invite) memoire.souvenirs.value.map { it.texte } else emptyList(),
            maintenant = horloge(),
            compact = compact
        )
    )

    override suspend fun outils(invite: Boolean): List<OutilIa> {
        val memoire = reglages.memoire && !invite
        if (!reglages.piloter) {
            return CatalogueOutils.construire(emptyList(), emptyList(), memoire)
        }
        val actions = ActionRegistry.all.filter { disponible(it.backend) || it.hasFallback }
        val raccourcis = runCatching { repository.enabledAutomations().map { it.name } }.getOrDefault(emptyList())
        return CatalogueOutils.construire(actions, raccourcis, memoire)
    }

    private fun disponible(backend: Backend): Boolean = when (backend) {
        Backend.INTENT, Backend.INTERNAL -> true
        Backend.SHIZUKU -> ShizukuManager.shared().isReady()
        Backend.ACCESSIBILITY -> MusicAccessibilityService.isEnabled(app)
    }

    override suspend fun executer(appel: AppelOutil, outil: OutilIa?, phrase: String): ResultatOutil {
        val arg = { cle: String -> appel.arguments[cle]?.toString()?.trim().orEmpty() }
        return when (appel.nom) {
            CatalogueOutils.MEMORISER ->
                if (memoire.retenir(arg("fait"))) ResultatOutil(appel, true, "retenu")
                else ResultatOutil(appel, true, "déjà connu")

            CatalogueOutils.OUBLIER -> {
                val n = memoire.oublier(arg("fait"))
                ResultatOutil(appel, n > 0, if (n > 0) "$n souvenir(s) oublié(s)" else "rien de tel en mémoire")
            }

            CatalogueOutils.RACCOURCI -> {
                val nom = arg("nom")
                val raccourci = repository.enabledAutomations().firstOrNull { it.name.equals(nom, ignoreCase = true) }
                    ?: return ResultatOutil(appel, false, "raccourci introuvable : $nom")
                val rapport = executor.run(raccourci, heardText = phrase, matchScore = 0f)
                ResultatOutil(appel, rapport.success, rapport.errorMessage ?: rapport.feedbackText())
            }

            else -> {
                val type = CatalogueOutils.typeDe(appel.nom)
                val action = type?.let { ActionRegistry.find(it) }
                    ?: return ResultatOutil(appel, false, "outil inconnu : ${appel.nom}")
                val automatisation = Automation(
                    name = outil?.libelle ?: action.label,
                    actions = listOf(ActionSpec(type = type, params = CatalogueOutils.parametresAction(action, appel.arguments), critical = true))
                )
                // Pas de conditions : c'est une demande directe, pas un raccourci programmé.
                val rapport = executor.run(automatisation, heardText = phrase, matchScore = 0f, checkConditions = false)
                val resultat = rapport.outcomes.firstOrNull()?.result
                val message = when (resultat) {
                    is com.nico.assistant.action.ActionResult.Success -> resultat.message ?: "fait"
                    is com.nico.assistant.action.ActionResult.Failure -> resultat.reason
                    null -> rapport.errorMessage ?: "rien n'a été fait"
                }
                ResultatOutil(appel, rapport.success, message)
            }
        }
    }
}
