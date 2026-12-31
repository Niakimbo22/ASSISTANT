package com.nico.assistant.action.impl

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.provider.MediaStore
import android.view.KeyEvent
import com.nico.assistant.a11y.MusicAccessibilityService
import com.nico.assistant.action.Action
import com.nico.assistant.action.ActionCategory
import com.nico.assistant.action.ActionResult
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.Backend
import com.nico.assistant.action.ParamSpec
import com.nico.assistant.action.ParamType
import com.nico.assistant.apps.AppRepository
import com.nico.assistant.core.executor.ExecutionContext
import com.nico.assistant.musique.AppliMusique
import com.nico.assistant.musique.LanceurMusique
import com.nico.assistant.musique.Lancement
import com.nico.assistant.musique.TelephoneAndroid

/**
 * Stratégie A de la V1 : demander à l'app musique de chercher, par intent.
 *
 * Elle n'est plus couplée à la stratégie B par un `if` : la chaîne
 * « PLAY_MUSIC_SEARCH non critique → PLAY_MUSIC_UI » fait le repli, et se modifie
 * depuis le téléphone.
 */
class PlayMusicSearchAction : Action {

    override val type = ActionType.PLAY_MUSIC_SEARCH
    override val backend = Backend.INTENT
    override val label = "Mettre un titre ou un artiste"
    override val category = ActionCategory.MEDIA
    override val description = "Dans ton appli de musique"

    override val paramsSchema = listOf(
        ParamSpec(key = PARAM_APP, label = "Application musique", type = ParamType.APP_PICKER, required = false),
        ParamSpec(
            key = PARAM_QUERY,
            label = "Titre ou artiste",
            type = ParamType.TEXT,
            hint = "Accepte un {slot} : « mets {titre} »"
        )
    )

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        val pkg = resolvePackage(ctx, params) ?: return ActionResult.Failure("Application musique introuvable")
        val query = params.required(PARAM_QUERY) ?: return ActionResult.Failure("Rien à chercher")

        for (intent in searchIntents(pkg, query)) {
            val result = ctx.launch(intent)
            if (result is ActionResult.Success) return ActionResult.Success("Recherche « $query »")
            if ((result as ActionResult.Failure).reason == OUVERTURE_BLOQUEE) return result
        }
        return ActionResult.Failure("L'appli musique n'accepte pas la recherche")
    }

    companion object {
        const val PARAM_APP = "app"
        const val PARAM_QUERY = "query"

        /**
         * Le paquet peut arriver sous forme de libellé parlé ; on ne code jamais en dur
         * un nom de paquet, l'APK RVX étant sideloadé.
         */
        internal fun resolvePackage(ctx: ExecutionContext, params: Map<String, String>): String? {
            val wanted = params.required(PARAM_APP) ?: return AppliMusique.trouver(ctx.context)
            val apps = AppRepository(ctx.context)
            if (apps.launchIntentFor(wanted) != null) return wanted
            return apps.findBestMatch(wanted)?.packageName
        }

        /** Les trois tentatives de la V1, dans le même ordre. */
        internal fun searchIntents(pkg: String, query: String): List<Intent> = listOf(
            Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                setPackage(pkg)
                putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                putExtra(SearchManager.QUERY, query)
                putExtra(Intent.EXTRA_TEXT, query)
            },
            Intent(Intent.ACTION_SEARCH).apply {
                setPackage(pkg)
                putExtra(SearchManager.QUERY, query)
                putExtra(Intent.EXTRA_TEXT, query)
            },
            Intent(Intent.ACTION_VIEW).apply {
                setPackage(pkg)
                data = Uri.parse("https://music.youtube.com/search?q=${Uri.encode(query)}")
            }
        )
    }
}

/** Stratégie B de la V1 : piloter l'UI de l'app musique via le service d'accessibilité. */
class PlayMusicUiAction : Action {

    override val type = ActionType.PLAY_MUSIC_UI
    override val backend = Backend.ACCESSIBILITY
    override val label = "Piloter l'app musique"
    override val category = ActionCategory.MEDIA
    override val description = "Repli : tape la recherche dans l'interface"

    override val paramsSchema = listOf(
        ParamSpec(key = PlayMusicSearchAction.PARAM_APP, label = "Application musique", type = ParamType.APP_PICKER, required = false),
        ParamSpec(key = PlayMusicSearchAction.PARAM_QUERY, label = "Titre ou artiste", type = ParamType.TEXT)
    )

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        if (!MusicAccessibilityService.isEnabled(ctx.context)) {
            return ActionResult.Failure("Service d'accessibilité désactivé")
        }
        val pkg = PlayMusicSearchAction.resolvePackage(ctx, params)
            ?: return ActionResult.Failure("Application musique introuvable")
        val query = params.required(PlayMusicSearchAction.PARAM_QUERY)
            ?: return ActionResult.Failure("Rien à chercher")

        // L'app doit être au premier plan pour que le service ait une UI à piloter.
        AppRepository(ctx.context).launchIntentFor(pkg)?.let { ctx.launch(it) }
        MusicAccessibilityService.enqueue(pkg, query)
        return ActionResult.Success("Pilotage de $pkg")
    }
}

/**
 * Lecture / pause / piste suivante, par événement de touche média.
 *
 * `dispatchMediaKeyEvent` atteint l'app musique active sans aucune permission spéciale,
 * contrairement à `MediaSessionManager` qui exige l'accès aux notifications.
 */
class MediaControlAction : Action {

    override val type = ActionType.MEDIA_CONTROL
    override val backend = Backend.INTERNAL
    override val label = "Musique : lecture, pause, suivant"
    override val category = ActionCategory.MEDIA
    override val description = "Lecture lance ta musique"

    override val paramsSchema = listOf(
        ParamSpec(
            key = PARAM_COMMAND,
            label = "Commande",
            type = ParamType.ENUM,
            default = COMMAND_PLAY_PAUSE,
            options = listOf(
                COMMAND_PLAY_PAUSE to "Lecture / pause",
                COMMAND_PLAY to "Lancer de la musique",
                COMMAND_RESUME to "Remettre ce que j'écoutais",
                COMMAND_PAUSE to "Pause",
                COMMAND_NEXT to "Piste suivante",
                COMMAND_PREVIOUS to "Piste précédente",
                COMMAND_STOP to "Arrêter"
            )
        )
    )

    /** Relancer peut demander d'ouvrir l'appli musique et d'attendre qu'elle démarre. */
    override fun timeoutMs(params: Map<String, String>): Long = LanceurMusique.DELAI_MS

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        val command = params[PARAM_COMMAND]?.trim()?.lowercase() ?: COMMAND_PLAY_PAUSE
        val keyCode = KEY_CODES[command]
            ?: return ActionResult.Failure("Commande de lecture inconnue : $command")

        val audio = ctx.context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return ActionResult.Failure("Service audio indisponible")

        if (command == COMMAND_PLAY || command == COMMAND_RESUME) return relancer(ctx, auHasard = command == COMMAND_PLAY)
        appuyer(audio, keyCode)
        return ActionResult.Success()
    }

    private suspend fun relancer(ctx: ExecutionContext, auHasard: Boolean): ActionResult {
        val lanceur = LanceurMusique(TelephoneAndroid(ctx.context) { ctx.launch(it) })
        return when (val r = lanceur.lancer(AppliMusique.trouver(ctx.context), reprendre = true, auHasard = auHasard)) {
            Lancement.Joue -> ActionResult.Success()
            Lancement.Ouverte -> ActionResult.Failure(if (!auHasard) RIEN_A_REPRENDRE else "J'ai ouvert ton appli de musique, mais rien ne s'est lancé.")
            Lancement.SansAppli -> ActionResult.Failure("Je ne sais pas quelle appli de musique ouvrir. Choisis-la dans Réglages, Musique.")
            is Lancement.Bloque -> ActionResult.Failure(r.raison)
        }
    }

    private fun appuyer(audio: AudioManager, touche: Int) {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, touche))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, touche))
    }

    companion object {
        const val PARAM_COMMAND = "command"
        const val COMMAND_PLAY_PAUSE = "playpause"
        const val COMMAND_PLAY = "play"

        /** Le morceau d'avant, jamais autre chose : « remets ma musique ». */
        const val COMMAND_RESUME = "resume"
        const val COMMAND_PAUSE = "pause"
        const val COMMAND_NEXT = "next"
        const val COMMAND_PREVIOUS = "previous"
        const val COMMAND_STOP = "stop"

        const val RIEN_A_REPRENDRE = "Ton appli n'a pas repris ta musique. Je l'ai ouverte, lance ce que tu veux."

        private val KEY_CODES = mapOf(
            COMMAND_PLAY_PAUSE to KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            COMMAND_PLAY to KeyEvent.KEYCODE_MEDIA_PLAY,
            COMMAND_RESUME to KeyEvent.KEYCODE_MEDIA_PLAY,
            COMMAND_PAUSE to KeyEvent.KEYCODE_MEDIA_PAUSE,
            COMMAND_NEXT to KeyEvent.KEYCODE_MEDIA_NEXT,
            COMMAND_PREVIOUS to KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            COMMAND_STOP to KeyEvent.KEYCODE_MEDIA_STOP
        )
    }
}
