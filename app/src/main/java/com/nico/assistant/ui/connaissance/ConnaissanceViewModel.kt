package com.nico.assistant.ui.connaissance

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nico.assistant.core.session.AssistantSession
import com.nico.assistant.core.session.MicArbiter
import com.nico.assistant.core.stt.SpeechEvent
import com.nico.assistant.core.stt.SpeechManager
import com.nico.assistant.core.stt.Vocabulaire
import com.nico.assistant.ia.Cerveau
import com.nico.assistant.ia.Entretien
import com.nico.assistant.ia.EnvironnementAndroid
import com.nico.assistant.ia.MemoireTalos
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.tts.TtsManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

private enum class Geste { PASSER, FINIR, PAUSE }

/** On cherche ses mots quand on parle de soi : plus de patience que pour une commande. */
private const val SILENCE_MS = 1_900L

/**
 * La discussion vit ici et non dans l'écran : une rotation ne la coupe pas, et quitter l'appli
 * la met en pause sans perdre les réponses déjà données.
 */
internal class ConnaissanceViewModel(application: Application) : AndroidViewModel(application) {

    var etape by mutableStateOf<EtapeConnaissance>(EtapeConnaissance.Presentation)
    var niveau by mutableFloatStateOf(-2f)
        private set

    private var seance: Job? = null
    private var geste = CompletableDeferred<Geste>()
    private val present = MutableStateFlow(true)

    /** Remplaçables dans les tests, sans micro ni réseau. */
    var cerveaux: () -> List<Cerveau> = { EnvironnementAndroid.cerveaux(getApplication(), ReglagesIa(getApplication<Application>())) }
    var ecouter: suspend (EtapeConnaissance.Discussion) -> String = ::aVoix

    fun commencer() {
        val ancienne = seance
        ancienne?.cancel()
        present.value = true
        seance = viewModelScope.launch {
            ancienne?.join()
            discuter()
        }
    }

    fun passer() {
        geste.complete(Geste.PASSER)
    }

    fun finir() {
        geste.complete(Geste.FINIR)
    }

    fun pause() {
        present.value = false
        geste.complete(Geste.PAUSE)
    }

    fun reprendre() {
        present.value = true
    }

    /** On quitte l'écran : tout s'arrête, la prochaine visite repart du début. */
    fun quitter() {
        seance?.cancel()
        present.value = true
        niveau = -2f
        etape = EtapeConnaissance.Presentation
    }

    private suspend fun aVoix(q: EtapeConnaissance.Discussion): String {
        val context = getApplication<Application>()
        val tts = TtsManager.shared(context)
        if (Prefs(context).speakReplies) {
            tts.speak(q.question)
            tts.awaitSilence()
            delay(200)
        } else delay(400L + q.question.length * 45L)
        etape = q.copy(ecoute = true)
        var texte = ""
        SpeechManager(context).listen(silenceMs = SILENCE_MS).collect { e ->
            when (e) {
                is SpeechEvent.Level -> niveau = e.rms
                is SpeechEvent.Partial -> etape = q.copy(entendu = e.text, ecoute = true)
                is SpeechEvent.Final -> texte = Vocabulaire.noms(context).corriger(e.best)
                else -> Unit
            }
        }
        return texte
    }

    private suspend fun discuter() {
        val context = getApplication<Application>()
        val disponibles = cerveaux()
        if (disponibles.isEmpty()) {
            etape = EtapeConnaissance.Fin("Pas encore", "J'ai besoin de mon cerveau pour discuter : branche Gemini ou l'IA du téléphone, puis reviens.")
            return
        }
        val tts = TtsManager.shared(context)
        val entretien = Entretien(disponibles, ReglagesIa(context).appellation, MemoireTalos.de(context).souvenirs.value.map { it.texte })
        AssistantSession.cancel()
        var ticket = MicArbiter.borrow()
        try {
            var question: String? = entretien.question
            var silences = 0
            while (question != null) {
                val q = EtapeConnaissance.Discussion(entretien.numero, question)
                etape = q
                // Appli quittée : micro rendu, et la même question revient au retour.
                if (!present.value) {
                    MicArbiter.giveBack(ticket)
                    present.first { it }
                    AssistantSession.cancel()
                    ticket = MicArbiter.borrow()
                }
                geste = CompletableDeferred()
                // Une réponse, un bouton : le premier des deux.
                val reponse: Any = coroutineScope {
                    val voix = async { ecouter(q) }
                    val bouton = geste
                    select<Any> {
                        voix.onAwait { it }
                        bouton.onAwait {
                            voix.cancel()
                            it
                        }
                    }
                }
                tts.stop()
                niveau = -2f
                if (reponse == Geste.PAUSE) continue
                if (reponse == Geste.FINIR) break
                val texte = reponse as? String ?: ""
                silences = if (reponse is String && texte.isBlank()) silences + 1 else 0
                // Deux silences de suite : il est parti, ou n'a plus rien à dire.
                if (silences >= 2) break
                if (reponse is String && texte.isBlank()) continue
                etape = q.copy(entendu = texte, reflechit = true)
                question = entretien.repondre(texte)
            }
            etape = EtapeConnaissance.Resume
            val faits = entretien.bilan()
            etape = when {
                faits == null -> EtapeConnaissance.Fin("Ça a coupé", "Je n'ai pas réussi à résumer notre discussion, je n'ai rien noté. On réessaie ?", rejouable = true)
                faits.isEmpty() -> EtapeConnaissance.Fin("Une autre fois", "Je n'ai rien noté. Tu pourras me parler de toi quand tu veux, même en passant.", rejouable = true)
                else -> EtapeConnaissance.Bilan(faits.map { it to it })
            }
        } finally {
            entretien.fermer()
            tts.stop()
            MicArbiter.giveBack(ticket)
        }
    }
}
