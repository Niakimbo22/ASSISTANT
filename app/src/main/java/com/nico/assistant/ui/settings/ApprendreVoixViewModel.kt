package com.nico.assistant.ui.settings

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nico.assistant.core.session.AssistantSession
import com.nico.assistant.core.session.MicArbiter
import com.nico.assistant.core.wake.ApprentissageVoix
import com.nico.assistant.core.wake.EssaiVoix
import com.nico.assistant.core.wake.PhraseAApprendre
import com.nico.assistant.core.wake.TalosService
import com.nico.assistant.core.wake.WakeWord
import com.nico.assistant.prefs.Prefs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

/**
 * La séance vit ici : une rotation ne la recommence pas, et quitter l'appli la met en pause sur
 * la phrase en cours sans perdre les précédentes.
 */
internal class ApprendreVoixViewModel(application: Application) : AndroidViewModel(application) {

    var etape by mutableStateOf<EtapeVoix>(EtapeVoix.Presentation)
        private set
    var niveau by mutableFloatStateOf(0f)
        private set

    private var seance: Job? = null
    private var coupure = CompletableDeferred<Unit>()
    private val present = MutableStateFlow(true)

    fun commencer(mot: WakeWord, phrases: List<PhraseAApprendre>) {
        val ancienne = seance
        ancienne?.cancel()
        present.value = true
        seance = viewModelScope.launch {
            ancienne?.join()
            apprendre(mot, phrases)
        }
    }

    fun pause() {
        present.value = false
        coupure.complete(Unit)
    }

    fun reprendre() {
        present.value = true
    }

    fun quitter() {
        seance?.cancel()
        present.value = true
        niveau = 0f
        etape = EtapeVoix.Presentation
    }

    /** Appli quittée : le micro est rendu jusqu'au retour. Renvoie le ticket qui le tient. */
    private suspend fun attendreLeRetour(ticket: Int): Int {
        if (present.value) return ticket
        niveau = 0f
        MicArbiter.giveBack(ticket)
        present.first { it }
        AssistantSession.cancel()
        return MicArbiter.borrow()
    }

    private suspend fun apprendre(mot: WakeWord, phrases: List<PhraseAApprendre>) {
        val context = getApplication<Application>()
        // Le micro ne sert qu'à un seul à la fois : l'écoute permanente s'arrête le temps de la séance.
        AssistantSession.cancel()
        var ticket = MicArbiter.borrow()
        try {
            val apprentissage = ApprentissageVoix(context, mot)
            phrases.forEachIndexed { i, phrase ->
                var essai = 0
                var remarque: String? = null
                etape = EtapeVoix.Phrase(i, ecoute = false)
                // Le temps de lire la consigne ; plus long quand il faut poser le téléphone.
                delay(if ("recule" in phrase.consigne) 4_000 else 900)
                while (true) {
                    ticket = attendreLeRetour(ticket)
                    coupure = CompletableDeferred()
                    etape = EtapeVoix.Phrase(i, remarque, ecoute = true)
                    val resultat: EssaiVoix? = coroutineScope {
                        val voix = async { apprentissage.ecouter(phrase) { niveau = it } }
                        select<EssaiVoix?> {
                            voix.onAwait { it }
                            coupure.onAwait {
                                voix.cancel()
                                null
                            }
                        }
                    }
                    if (resultat == null) {
                        etape = EtapeVoix.Phrase(i, remarque, ecoute = false)
                        continue
                    }
                    essai++
                    remarque = when (resultat) {
                        EssaiVoix.Compris -> null
                        EssaiVoix.MotAbsent -> "Je n'ai pas bien reconnu mon nom. Redis-la."
                        EssaiVoix.RienEntendu -> "Je n'ai rien entendu. Vas-y quand tu veux."
                        EssaiVoix.MicroIndisponible -> {
                            etape = EtapeVoix.Fin(false, "Le micro est indisponible. Vérifie l'autorisation, puis recommence.")
                            return
                        }
                    }
                    // Après trois essais, on passe : les autres phrases suffiront.
                    if (remarque == null || essai >= 3) break
                    etape = EtapeVoix.Phrase(i, remarque, ecoute = false)
                    delay(1_200)
                }
            }
            etape = EtapeVoix.Calcul
            // Deux choses à part : comment tu dis son nom, et ta voix. L'une peut marcher sans l'autre.
            val motAppris = apprentissage.terminer()
            val connu = apprentissage.reconnaitreLaPersonne()
            if (connu) Prefs(context).knowMe = true
            if (motAppris) Prefs(context).wakeMyVoice = true
            etape = if (motAppris || connu) {
                EtapeVoix.Fin(true, if (connu && motAppris) MESSAGE_CONNU else if (connu) MESSAGE_VOIX_SEULE else "Il sait comment tu l'appelles, et devrait beaucoup moins se réveiller pour rien. Tu peux couper ça ou recommencer dans les réglages.\n\nPar contre, le moteur vocal de ton téléphone ne lui laisse pas le son de tes phrases : il ne pourra pas savoir si c'est toi ou quelqu'un d'autre.")
            } else {
                EtapeVoix.Fin(false, "Je n'ai pas assez bien entendu « ${mot.label} ». Recommence dans un endroit calme, le téléphone à une trentaine de centimètres.")
            }
        } finally {
            niveau = 0f
            MicArbiter.giveBack(ticket)
            TalosService.restart(context)
        }
    }
}
