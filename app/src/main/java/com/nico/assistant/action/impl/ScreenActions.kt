package com.nico.assistant.action.impl

import android.accessibilityservice.AccessibilityService
import android.os.Build
import com.nico.assistant.a11y.MusicAccessibilityService
import com.nico.assistant.action.Action
import com.nico.assistant.action.ActionCategory
import com.nico.assistant.action.ActionResult
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.Backend
import com.nico.assistant.action.ParamSpec
import com.nico.assistant.action.ParamType
import com.nico.assistant.core.executor.ExecutionContext
import com.nico.assistant.util.TextUtils

/** Message commun quand le service d'accessibilité n'est pas utilisable. */
internal const val SERVICE_ECRAN_INACTIF = "Service d'accessibilité désactivé"

/** Un champ de recherche ou une barre d'adresse : y valider n'envoie rien à personne. */
internal fun estChampRecherche(indice: CharSequence?, description: CharSequence?, identifiant: String?): Boolean {
    // Sans le nom du paquet : « quicksearchbox » ferait de tous ses champs une recherche.
    val tout = TextUtils.normalize("${indice ?: ""} ${description ?: ""} ${identifiant?.substringAfter(":id/") ?: ""}")
    return listOf("search", "recherch", "query", "url").any { it in tout }
}

/** Vrai si le texte à écrire irait dans une recherche. Au moindre doute, faux. */
internal fun champActifEstRecherche(): Boolean {
    val champ = MusicAccessibilityService.champActif() ?: return false
    return estChampRecherche(champ.hintText, champ.contentDescription, champ.viewIdResourceName)
}

/**
 * Capture d'écran. Le service d'accessibilité s'en charge (Android 9+) ;
 * à défaut, Shizuku simule la touche de capture (`input keyevent 120`).
 */
class TakeScreenshotAction : Action {

    override val type = ActionType.TAKE_SCREENSHOT
    override val backend = Backend.ACCESSIBILITY
    override val label = "Capture d'écran"
    override val category = ActionCategory.ECRAN
    override val hasFallback = true
    override val description = "Prend une capture de ce qui est affiché"
    override val paramsSchema: List<ParamSpec> = emptyList()

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            MusicAccessibilityService.performGlobal(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
        ) {
            return ActionResult.Success("Capture d'écran prise")
        }
        if (ctx.shizuku.isReady()) {
            val result = ctx.shizuku.exec("input keyevent 120")
            if (result.isSuccess) return ActionResult.Success("Capture d'écran prise")
        }
        return if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            ActionResult.Failure("Capture d'écran impossible avant Android 9")
        } else {
            ActionResult.Failure(SERVICE_ECRAN_INACTIF)
        }
    }
}

/** Gestes système : retour, accueil, notifications, verrouillage… */
class GlobalAction : Action {

    override val type = ActionType.GLOBAL_ACTION
    override val backend = Backend.ACCESSIBILITY
    override val label = "Geste système"
    override val category = ActionCategory.ECRAN
    override val description = "Retour, accueil, notifications, verrouillage…"

    override val paramsSchema = listOf(
        ParamSpec(
            key = PARAM_ACTION,
            label = "Geste",
            type = ParamType.ENUM,
            default = BACK,
            options = listOf(
                BACK to "Retour",
                HOME to "Accueil",
                RECENTS to "Applis récentes",
                NOTIFICATIONS to "Notifications",
                QUICK_SETTINGS to "Réglages rapides",
                LOCK to "Verrouiller l'écran",
                POWER to "Menu marche/arrêt"
            )
        )
    )

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        val choice = params[PARAM_ACTION]?.trim()?.lowercase()?.ifEmpty { null } ?: BACK
        val code = CODES[choice] ?: return ActionResult.Failure("Geste inconnu : $choice")
        if (choice == LOCK && Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return ActionResult.Failure("Verrouiller l'écran exige Android 9 ou plus")
        }
        val label = paramsSchema.first().options.first { it.first == choice }.second
        return if (MusicAccessibilityService.performGlobal(code)) {
            ActionResult.Success(label)
        } else {
            ActionResult.Failure(SERVICE_ECRAN_INACTIF)
        }
    }

    companion object {
        const val PARAM_ACTION = "action"
        const val BACK = "back"
        const val HOME = "home"
        const val RECENTS = "recents"
        const val NOTIFICATIONS = "notifications"
        const val QUICK_SETTINGS = "quick_settings"
        const val LOCK = "lock"
        const val POWER = "power"

        /** `GLOBAL_ACTION_LOCK_SCREEN` n'existe qu'à partir de l'API 28, d'où la valeur littérale. */
        private const val LOCK_SCREEN_CODE = 8

        private val CODES = mapOf(
            BACK to AccessibilityService.GLOBAL_ACTION_BACK,
            HOME to AccessibilityService.GLOBAL_ACTION_HOME,
            RECENTS to AccessibilityService.GLOBAL_ACTION_RECENTS,
            NOTIFICATIONS to AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS,
            QUICK_SETTINGS to AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS,
            LOCK to LOCK_SCREEN_CODE,
            POWER to AccessibilityService.GLOBAL_ACTION_POWER_DIALOG
        )
    }
}

/** Touche l'élément de l'écran qui affiche un texte donné. */
class TapTextAction : Action {

    override val type = ActionType.TAP_TEXT
    override val backend = Backend.ACCESSIBILITY
    override val label = "Toucher un texte"
    override val category = ActionCategory.ECRAN
    override val description = "Touche le bouton ou le lien qui affiche ce texte"

    override val paramsSchema = listOf(
        ParamSpec(
            key = PARAM_TEXT,
            label = "Texte à toucher",
            type = ParamType.TEXT,
            hint = "Accepte les {slots}"
        )
    )

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        val text = params.required(PARAM_TEXT) ?: return ActionResult.Failure("Aucun texte à toucher")
        if (!MusicAccessibilityService.isRunning()) return ActionResult.Failure(SERVICE_ECRAN_INACTIF)
        return if (MusicAccessibilityService.tapText(text)) {
            ActionResult.Success("Touché « $text »")
        } else {
            ActionResult.Failure("Rien trouvé à l'écran pour « $text »")
        }
    }

    companion object {
        const val PARAM_TEXT = "text"
    }
}

/** Écrit du texte dans le champ de saisie actif. */
class TypeTextAction : Action {

    override val type = ActionType.TYPE_TEXT
    override val backend = Backend.ACCESSIBILITY
    override val label = "Écrire du texte"
    override val category = ActionCategory.ECRAN
    override val description = "Écrit ce texte dans le champ en cours de saisie"

    override val paramsSchema = listOf(
        ParamSpec(
            key = PARAM_TEXT,
            label = "Texte à écrire",
            type = ParamType.TEXT,
            hint = "Accepte les {slots}"
        ),
        ParamSpec(
            key = PARAM_SUBMIT,
            label = "Valider ensuite",
            type = ParamType.ENUM,
            required = false,
            default = NO,
            options = listOf(NO to "Non", YES to "Oui")
        )
    )

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        val text = params.required(PARAM_TEXT) ?: return ActionResult.Failure("Aucun texte à écrire")
        if (!MusicAccessibilityService.isRunning()) return ActionResult.Failure(SERVICE_ECRAN_INACTIF)
        val submit = params[PARAM_SUBMIT]?.trim()?.lowercase() == YES
        return if (MusicAccessibilityService.typeText(text, submit)) {
            ActionResult.Success("Texte écrit")
        } else {
            ActionResult.Failure("Aucun champ de saisie trouvé à l'écran")
        }
    }

    companion object {
        const val PARAM_TEXT = "text"
        const val PARAM_SUBMIT = "submit"
        const val NO = "no"
        const val YES = "yes"
    }
}
