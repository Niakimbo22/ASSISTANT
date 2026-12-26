package com.nico.assistant.core.verrou

import android.app.KeyguardManager
import android.content.Context
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.impl.CancelAlarmAction
import com.nico.assistant.action.impl.GlobalAction
import com.nico.assistant.action.impl.NcosHorlogeAction
import com.nico.assistant.core.recette.choix
import com.nico.assistant.core.voix.Locuteur
import com.nico.assistant.core.voix.QuiParle
import com.nico.assistant.data.model.ActionSpec
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.ui.assist.AssistActivity

/**
 * Le téléphone verrouillé (choix de Nico) : l'inoffensif marche pour tout le monde, le reste
 * seulement s'il reconnaît sa voix, ou une fois le téléphone déverrouillé.
 */
interface Verrou {

    /** Le téléphone est verrouillé par un code, un schéma ou une empreinte. */
    val ferme: Boolean

    /** Cette voix suffit-elle à tout faire ? */
    fun reconnait(qui: Locuteur?): Boolean

    /** Ce que Talos dit quand il ne le fait pas. */
    fun raison(): String

    /** L'écran montre Talos : il peut demander le code tout de suite. */
    val peutDemanderLeCode: Boolean

    /** Demande le code, le schéma ou l'empreinte. @return vrai une fois le téléphone déverrouillé */
    suspend fun deverrouiller(): Boolean

    companion object {
        /** Jamais verrouillé : pour les tests et tout ce qui ne vient pas de la voix. */
        val OUVERT = object : Verrou {
            override val ferme = false
            override fun reconnait(qui: Locuteur?) = true
            override fun raison() = ""
            override val peutDemanderLeCode = false
            override suspend fun deverrouiller() = false
        }

        private val INOFFENSIFS = setOf(
            ActionType.TOGGLE_TORCH, ActionType.SET_VOLUME, ActionType.SET_BRIGHTNESS,
            ActionType.PLAY_MUSIC_SEARCH, ActionType.PLAY_MUSIC_UI, ActionType.MEDIA_CONTROL,
            ActionType.SET_TIMER, ActionType.SET_ALARM, ActionType.STOPWATCH, ActionType.NCOS_METEO,
            ActionType.SPEAK, ActionType.VIBRATE, ActionType.WAIT, ActionType.SHOW_TOAST
        )

        /** Ne montre rien, n'écrit à personne, ne coûte rien et ne fait rater aucun réveil. Dans le doute, non. */
        fun inoffensive(action: ActionSpec): Boolean = when (action.type) {
            ActionType.CANCEL_ALARM -> action.params[CancelAlarmAction.PARAM_QUOI].let { it.isNullOrBlank() || it == CancelAlarmAction.SONNE }
            ActionType.NCOS_HORLOGE -> action.params[NcosHorlogeAction.PARAM_COMMAND] in HORLOGE
            ActionType.GLOBAL_ACTION -> action.params[GlobalAction.PARAM_ACTION] == GlobalAction.LOCK
            // Poser la question ne risque rien ; tout dépend de ce que font les réponses.
            ActionType.ASK -> action.choix.all { c -> c.actions.all(::inoffensive) }
            else -> action.type in INOFFENSIFS
        }

        /** Les mêmes, pour choisir les outils confiés à l'IA. Leurs paramètres, eux, ne sont pas encore connus. */
        fun inoffensif(type: ActionType): Boolean = type in INOFFENSIFS

        private val HORLOGE = setOf(
            NcosHorlogeAction.ALARMES, NcosHorlogeAction.ARRETER, NcosHorlogeAction.REPETER, NcosHorlogeAction.MINUTEURS,
            NcosHorlogeAction.MINUTEUR_FAVORI, NcosHorlogeAction.MINUTEUR_PAUSE, NcosHorlogeAction.MINUTEUR_REPRENDRE, NcosHorlogeAction.MINUTEUR_ANNULER
        )

        fun estFerme(context: Context): Boolean = context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true
    }
}

class VerrouAndroid(context: Context) : Verrou {

    private val app = context.applicationContext

    override val ferme: Boolean get() = Verrou.estFerme(app)

    override fun reconnait(qui: Locuteur?): Boolean = qui == Locuteur.TOI && Prefs(app).verrouMaVoix

    override fun raison(): String = when {
        !Prefs(app).verrouMaVoix -> "Ton téléphone est verrouillé."
        !QuiParle.estActif(app) -> "Ton téléphone est verrouillé, et je ne connais pas encore ta voix."
        else -> "Ton téléphone est verrouillé, et je ne suis pas sûr de reconnaître ta voix."
    }

    override val peutDemanderLeCode: Boolean get() = AssistActivity.visible

    override suspend fun deverrouiller(): Boolean = AssistActivity.deverrouiller()
}
