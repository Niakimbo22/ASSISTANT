package com.nico.assistant.action.impl

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.AlarmClock
import android.widget.Toast
import com.nico.assistant.action.Action
import com.nico.assistant.action.ActionCategory
import com.nico.assistant.action.ActionResult
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.Backend
import com.nico.assistant.action.ParamSpec
import com.nico.assistant.action.ParamType
import com.nico.assistant.core.chrono.Chronometre
import com.nico.assistant.core.chrono.Chronometre.Etat
import com.nico.assistant.core.chrono.NotificationChrono
import com.nico.assistant.core.executor.ExecutionContext
import com.nico.assistant.core.moteur.Quantites
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Calendar

/** Fait parler l'assistant. Les slots sont résolus avant d'arriver ici : « Il est {heure} ». */
class SpeakAction : Action {

    override val type = ActionType.SPEAK
    override val backend = Backend.INTERNAL
    override val label = "Dire quelque chose"
    override val category = ActionCategory.UTILITAIRES

    override val paramsSchema = listOf(
        ParamSpec(
            key = PARAM_TEXT,
            label = "Texte à prononcer",
            type = ParamType.TEXT,
            hint = "« Il est {heure} », « Bonne route »"
        )
    )

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        val text = params.required(PARAM_TEXT) ?: return ActionResult.Failure("Rien à dire")
        ctx.speaker.speak(text)
        return ActionResult.Success(text)
    }

    companion object {
        const val PARAM_TEXT = "text"
    }
}

/** Message éphémère à l'écran, pratique pour déboguer une chaîne sans TTS. */
class ShowToastAction : Action {

    override val type = ActionType.SHOW_TOAST
    override val backend = Backend.INTERNAL
    override val label = "Afficher un message"
    override val category = ActionCategory.UTILITAIRES

    override val paramsSchema = listOf(
        ParamSpec(key = PARAM_TEXT, label = "Message", type = ParamType.TEXT)
    )

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        val text = params.required(PARAM_TEXT) ?: return ActionResult.Failure("Message vide")
        // Toast exige le thread principal.
        withContext(Dispatchers.Main) {
            Toast.makeText(ctx.context, text, Toast.LENGTH_SHORT).show()
        }
        return ActionResult.Success(text)
    }

    companion object {
        const val PARAM_TEXT = "text"
    }
}

/** Retour haptique. */
class VibrateAction : Action {

    override val type = ActionType.VIBRATE
    override val backend = Backend.INTERNAL
    override val label = "Vibrer"
    override val category = ActionCategory.UTILITAIRES

    override val paramsSchema = listOf(
        ParamSpec(
            key = PARAM_PATTERN,
            label = "Motif",
            type = ParamType.ENUM,
            default = PATTERN_SHORT,
            options = listOf(
                PATTERN_SHORT to "Court",
                PATTERN_DOUBLE to "Double",
                PATTERN_LONG to "Long"
            )
        )
    )

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        val vibrator = vibrator(ctx.context)
            ?: return ActionResult.Failure("Pas de vibreur sur cet appareil")
        if (!vibrator.hasVibrator()) return ActionResult.Failure("Pas de vibreur sur cet appareil")

        val pattern = params[PARAM_PATTERN]?.trim()?.lowercase() ?: PATTERN_SHORT
        val effect = when (pattern) {
            PATTERN_DOUBLE -> VibrationEffect.createWaveform(longArrayOf(0, 60, 90, 60), -1)
            PATTERN_LONG -> VibrationEffect.createOneShot(400, VibrationEffect.DEFAULT_AMPLITUDE)
            else -> VibrationEffect.createOneShot(90, VibrationEffect.DEFAULT_AMPLITUDE)
        }
        vibrator.vibrate(effect)
        return ActionResult.Success()
    }

    private fun vibrator(context: Context): Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            manager?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }.getOrNull()

    companion object {
        const val PARAM_PATTERN = "pattern"
        const val PATTERN_SHORT = "court"
        const val PATTERN_DOUBLE = "double"
        const val PATTERN_LONG = "long"
    }
}

/**
 * Pause dans la chaîne — laisser une app s'ouvrir avant de la piloter, par exemple.
 *
 * Seule action à repousser le délai maximum : sinon une attente de 15 s serait abandonnée
 * par la garde des 10 s de l'executor.
 */
class WaitAction : Action {

    override val type = ActionType.WAIT
    override val backend = Backend.INTERNAL
    override val label = "Attendre"
    override val category = ActionCategory.UTILITAIRES

    override val paramsSchema = listOf(
        ParamSpec(
            key = PARAM_MS,
            label = "Durée (ms)",
            type = ParamType.DURATION,
            default = "1000"
        )
    )

    override fun timeoutMs(params: Map<String, String>): Long =
        durationOf(params) + TIMEOUT_MARGIN_MS

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        val duration = durationOf(params)
        if (duration <= 0) return ActionResult.Failure("Durée invalide")
        delay(duration)
        return ActionResult.Success()
    }

    private fun durationOf(params: Map<String, String>): Long =
        params[PARAM_MS]?.trim()?.toLongOrNull()?.coerceIn(0, MAX_WAIT_MS) ?: DEFAULT_WAIT_MS

    companion object {
        const val PARAM_MS = "ms"
        private const val DEFAULT_WAIT_MS = 1_000L
        private const val MAX_WAIT_MS = 60_000L
        private const val TIMEOUT_MARGIN_MS = 1_000L
    }
}

/**
 * Annule un réveil, ou arrête celui qui sonne, en le demandant à l'appli Horloge. Elle n'obéit pas
 * toujours (celle de Google refuse un réveil prévu dans plus de 24 h) : son message, dit tel quel,
 * vient de ce qu'Android annonce comme prochain réveil.
 */
class CancelAlarmAction(private val verifierMs: Long = 3_000L) : Action {

    override val type = ActionType.CANCEL_ALARM
    override val backend = Backend.INTENT
    override val label = "Annuler un réveil"
    override val category = ActionCategory.UTILITAIRES
    override val description = "Demander à l'horloge d'annuler des réveils ou d'arrêter l'alarme qui sonne"

    override val paramsSchema = listOf(
        ParamSpec(
            key = PARAM_QUOI,
            label = "Quoi",
            type = ParamType.ENUM,
            // Sans précision, le moins destructeur : faire taire ce qui sonne.
            default = SONNE,
            options = listOf(SONNE to "L'alarme qui sonne", HEURE to "Le réveil d'une heure donnée", TOUT to "Tous les réveils")
        ),
        ParamSpec(key = PARAM_TIME, label = "Heure (HH:mm), pour un réveil précis", type = ParamType.TEXT, required = false, hint = "07:30")
    )

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        val intent = Intent(AlarmClock.ACTION_DISMISS_ALARM)
        val quoi = params.required(PARAM_QUOI) ?: SONNE
        val alarmes = ctx.context.getSystemService(AlarmManager::class.java)
        fun prochain(): Long? = alarmes?.nextAlarmClock?.triggerTime
        val avant = prochain()
        var minutes = 0
        when (quoi) {
            SONNE -> Unit
            TOUT -> intent.putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_ALL)
            HEURE -> {
                val heure = HHMM.matchEntire(params.required(PARAM_TIME).orEmpty())
                val h = heure?.groupValues?.get(1)?.toInt()
                val min = heure?.groupValues?.get(2)?.toInt()
                // Une heure mal comprise ne doit pas annuler un autre réveil.
                if (h == null || min == null || h !in 0..23 || min !in 0..59) return ActionResult.Failure("Je n'ai pas compris l'heure du réveil.")
                minutes = h * 60 + min
                intent.putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_TIME)
                    .putExtra(AlarmClock.EXTRA_HOUR, h)
                    .putExtra(AlarmClock.EXTRA_MINUTES, min)
                    .putExtra(AlarmClock.EXTRA_IS_PM, h >= 12)
            }
            else -> return ActionResult.Failure("Je ne sais pas quel réveil annuler.")
        }
        if (quoi != SONNE && avant == null) return ActionResult.Success("Tu n'as aucun réveil prévu.")
        val resultat = ctx.lancerHorloge(intent, "Demande envoyée à l'horloge")
        if (resultat is ActionResult.Failure) return if (resultat.reason == OUVERTURE_BLOQUEE) resultat else ActionResult.Failure(
            if (quoi == SONNE) "Aucune appli de ton téléphone ne sait arrêter l'alarme à ma demande."
            else "Aucune appli de ton téléphone ne sait annuler un réveil à ma demande."
        )

        suspend fun attendre(fait: () -> Boolean): Boolean {
            var t = 0L
            while (!fait() && t < verifierMs) {
                delay(150)
                t += 150
            }
            return fait()
        }
        val heure = Quantites.direHeure(minutes)
        return ActionResult.Success(
            when {
                quoi == SONNE -> "J'ai demandé à ton horloge de l'arrêter."
                quoi == TOUT -> if (attendre { prochain() == null }) "Tous tes réveils sont annulés." else "Il en reste. Je t'ai ouvert l'horloge, éteins-les d'un geste."
                // Android n'annonce que le prochain : pour un autre, impossible de vérifier.
                minutesDuJour(avant!!) != minutes -> "J'ai demandé à ton horloge d'annuler le réveil de $heure. Jette un œil pour être sûr."
                attendre { prochain() != avant } -> "Le prochain réveil de $heure ne sonnera pas."
                else -> "Ton horloge ne veut pas l'annuler toute seule. Je te l'ai ouverte."
            }
        )
    }

    private fun minutesDuJour(quand: Long): Int = Calendar.getInstance().run {
        timeInMillis = quand
        get(Calendar.HOUR_OF_DAY) * 60 + get(Calendar.MINUTE)
    }

    companion object {
        const val PARAM_QUOI = "quoi"
        const val PARAM_TIME = "time"
        const val TOUT = "tout"
        const val HEURE = "heure"
        const val SONNE = "sonne"
        private val HHMM = Regex("(\\d{1,2}):(\\d{2})")
    }
}

/** Le chronomètre de Talos. Son message est la phrase à dire telle quelle. */
class StopwatchAction(private val horloge: () -> Long = System::currentTimeMillis) : Action {

    override val type = ActionType.STOPWATCH
    override val backend = Backend.INTERNAL
    override val label = "Chronomètre"
    override val category = ActionCategory.UTILITAIRES

    override val paramsSchema = listOf(
        ParamSpec(
            key = PARAM_COMMANDE,
            label = "Commande",
            type = ParamType.ENUM,
            default = LIRE,
            options = listOf(
                LANCER to "Lancer", PAUSE to "Mettre en pause", REPRENDRE to "Reprendre",
                ARRETER to "Arrêter", LIRE to "Dire le temps", ZERO to "Remettre à zéro"
            )
        )
    )

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        val chrono = Chronometre.de(ctx.context, horloge)
        val commande = params.required(PARAM_COMMANDE) ?: LIRE
        if (commande !in paramsSchema.single().options.map { it.first }) return ActionResult.Failure("Je ne connais pas cette commande de chrono.")
        val etat = chrono.etat
        fun temps() = Chronometre.dire(chrono.ecoule())
        val dit = when {
            commande == LANCER && etat == Etat.ARRETE -> {
                chrono.demarrer()
                "Chrono lancé."
            }
            etat == Etat.ARRETE -> "Aucun chrono en cours."
            // « Lance le chrono » pendant une pause : reprendre, sans rien perdre.
            commande == LANCER || commande == REPRENDRE ->
                if (etat == Etat.EN_PAUSE) {
                    chrono.reprendre()
                    "Chrono repris à ${temps()}."
                } else "Le chrono tourne déjà : ${temps()}."
            commande == PAUSE ->
                if (etat == Etat.EN_PAUSE) "Le chrono est déjà en pause à ${temps()}."
                else {
                    chrono.pause()
                    "Chrono en pause à ${temps()}."
                }
            commande == ARRETER -> "Chrono arrêté à ${temps()}.".also { chrono.effacer() }
            commande == ZERO -> "Chrono remis à zéro.".also { chrono.effacer() }
            else -> temps() + if (etat == Etat.EN_PAUSE) ", en pause." else "."
        }
        NotificationChrono.actualiser(ctx.context, chrono)
        return ActionResult.Success(dit)
    }

    companion object {
        const val PARAM_COMMANDE = "commande"
        const val LANCER = "lancer"
        const val PAUSE = "pause"
        const val REPRENDRE = "reprendre"
        const val ARRETER = "arreter"
        const val LIRE = "lire"
        const val ZERO = "zero"
    }
}
