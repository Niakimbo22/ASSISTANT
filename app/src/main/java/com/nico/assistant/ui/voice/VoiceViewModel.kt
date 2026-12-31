package com.nico.assistant.ui.voice

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.nico.assistant.core.matching.MatchResult
import com.nico.assistant.core.moteur.Accord
import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.core.session.AssistantSession
import kotlinx.coroutines.flow.StateFlow

/**
 * Pont entre l'écran et la session d'écoute unique du processus ([AssistantSession]) : un
 * appui sur le micro et le mot d'activation passent par le même pipeline, donc la carte
 * d'écoute montre aussi ce que fait Talos quand on l'appelle à la voix.
 */
class VoiceViewModel(application: Application) : AndroidViewModel(application) {

    init {
        AssistantSession.init(application)
    }

    val state: StateFlow<AssistantState> = AssistantSession.state

    fun listen() = AssistantSession.listen(getApplication())

    fun choose(result: MatchResult, heard: String) = AssistantSession.choose(result, heard)

    fun reset() = AssistantSession.cancel()

    fun reessayer() = AssistantSession.reessayer(getApplication())

    fun ranger() = AssistantSession.ranger()

    fun interrompre() = AssistantSession.interrompre()

    fun confirm(accord: Accord) = AssistantSession.confirm(accord)
}
