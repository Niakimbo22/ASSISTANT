package com.nico.assistant.ui.editor

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nico.assistant.core.recette.Recit
import com.nico.assistant.core.recette.conversent
import com.nico.assistant.core.session.AssistantSession
import com.nico.assistant.core.session.MicArbiter
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.ui.actionpicker.appLabelOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nico.assistant.core.creation.Avancement
import com.nico.assistant.core.creation.Createur
import com.nico.assistant.core.creation.Creation
import com.nico.assistant.core.creation.Demande
import com.nico.assistant.core.creation.Phase
import com.nico.assistant.core.creation.Progres
import com.nico.assistant.core.executor.ActionExecutor
import com.nico.assistant.core.executor.ExecutionReport
import com.nico.assistant.core.executor.Speaker
import com.nico.assistant.core.condition.Condition
import com.nico.assistant.data.db.MatchMode
import com.nico.assistant.data.model.ActionSpec
import com.nico.assistant.data.model.Automation
import com.nico.assistant.data.repo.AutomationRepository
import com.nico.assistant.shizuku.ShizukuManager
import com.nico.assistant.tts.TtsManager
import com.nico.assistant.core.stt.SpeechEvent
import com.nico.assistant.core.stt.SpeechManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class EditorViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = AutomationRepository.from(application)
    private val ttsDelegate = lazy { TtsManager(application) }
    private val tts by ttsDelegate
    private val executor by lazy {
        ActionExecutor(
            appContext = application,
            speaker = Speaker { text -> tts.speak(text) },
            repository = repository,
            shizuku = ShizukuManager.shared()
        )
    }

    private val _draft = MutableStateFlow(EditorDraft.blank())
    val draft: StateFlow<EditorDraft> = _draft.asStateFlow()

    private val _saved = MutableStateFlow(false)
    val saved: StateFlow<Boolean> = _saved.asStateFlow()

    /** Rapport du bouton « Tester maintenant », affiché action par action. */
    private val _testReport = MutableStateFlow<ExecutionReport?>(null)
    val testReport: StateFlow<ExecutionReport?> = _testReport.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    /**
     * Dictée d'une phrase déclenchante : la reconnaissance vocale transcrit, la phrase est
     * ajoutée telle quelle. Aucun matching ici, on ne fait que remplir le champ.
     */
    private val _dictation = MutableStateFlow<Dictation?>(null)
    val dictation: StateFlow<Dictation?> = _dictation.asStateFlow()
    private var dictationJob: Job? = null
    private var derniereDictee: Job? = null

    /** Le brouillon tel qu'ouvert : ce qui en diffère serait perdu en quittant. */
    private var origine = _draft.value

    /** La phrase tapée mais pas encore ajoutée. */
    var saisie by mutableStateOf("")

    /** Faux dans un processus tout neuf : il n'y a alors aucun brouillon à réafficher. */
    var charge = false
        private set

    val modifie: Boolean get() = _draft.value.automation != origine.automation || saisie.isNotBlank() || description.isNotBlank()

    // --- « Dis-moi ce que tu veux » --------------------------------------------

    /** La demande en une phrase, tapée ou dictée. */
    var description by mutableStateOf("")

    /** Talos traduit la demande en raccourci. */
    var reflechit by mutableStateOf(false)
        private set

    /** Où il en est, pour patienter. `null` : il ne réfléchit pas. */
    var progres by mutableStateOf<Progres?>(null)
        internal set

    /** Ce qu'il n'a pas compris, ou ce qu'il faut faire à la place. */
    var remarque by mutableStateOf<String?>(null)
        private set

    /** Talos vient de remplir ou de corriger le raccourci : il redit ce qu'il a compris, pour vérifier. */
    var aRelire by mutableStateOf(false)
        private set

    /** Ce qu'il lui faut savoir pour finir. */
    var question by mutableStateOf<String?>(null)
        private set

    /** Ce qui a déjà été expliqué : une correction se comprend avec tout le reste. */
    private var explications = emptyList<String>()

    /** La demande a été dictée : la réponse se dit aussi. */
    private var dictee = false

    /** « Quand tu me dis…, je… », d'après les vraies actions du raccourci. */
    fun recit(): String = _draft.value.automation.let { a -> Recit.raconter(a.phrases, a.actions, a.conditions) { appLabelOf(getApplication(), it) } }

    private var composition: Job? = null

    /** Traduit une demande. Remplacé dans les tests. */
    internal var createur: suspend (Demande) -> Creation = { Createur(getApplication()).creer(it) }

    fun composer() {
        val texte = description.trim()
        if (texte.isEmpty() || reflechit) return
        stopDictation()
        remarque = null
        reflechit = true
        val dite = dictee.also { dictee = false }
        val actuel = _draft.value.enIdee()
        val phase = MutableStateFlow(Phase.REFLEXION)
        val demande = Demande(texte, actuel, question, explications, suivi = { phase.value = it })
        composition = viewModelScope.launch {
            val attente = launch { Avancement.de(demande, phase).flux().collect { progres = it } }
            try {
                val creation = createur(demande)
                val idee = creation.idee
                val compris = idee.actions.isNotEmpty() || idee.phrase != null || idee.question != null
                if (compris) {
                    update { if (creation.remplace) it.corrigePar(idee) else it.avec(idee) }
                    question = idee.question
                    explications = explications + texte
                    // Sinon, la phrase reste là, à corriger.
                    description = ""
                    aRelire = _draft.value.actions.isNotEmpty()
                }
                remarque = creation.remarque
                if (dite && Prefs(getApplication()).speakReplies) tts.speak(creation.remarque ?: "${recit()} C'est bien ça ?")
            } finally {
                attente.cancel()
                progres = null
                reflechit = false
            }
        }
    }

    private fun ouvrir(brouillon: EditorDraft) {
        stopDictation()
        _saved.value = false
        _testReport.value = null
        saisie = ""
        composition?.cancel()
        description = ""
        remarque = null
        question = null
        explications = emptyList()
        aRelire = false
        charge = true
        _draft.value = brouillon
        origine = brouillon
    }

    /**
     * @param automationId `null` pour une création.
     * @param initialPhrase phrase entendue mais non reconnue, pré-remplie depuis le NoMatch.
     */
    fun load(automationId: String?, initialPhrase: String? = null) {
        ouvrir(EditorDraft.blank(initialPhrase))
        if (automationId == null) return
        viewModelScope.launch {
            repository.getById(automationId)?.let { ouvrir(EditorDraft.of(it)) }
        }
    }

    /**
     * Ouverture depuis la liste : l'automatisation est déjà en mémoire, le brouillon est prêt
     * dès la première image — c'est ce qui permet au nom de glisser de la carte à l'éditeur.
     */
    fun edit(automation: Automation) = ouvrir(EditorDraft.of(automation))

    private fun update(transform: (EditorDraft) -> EditorDraft) {
        _draft.value = transform(_draft.value)
    }

    fun setName(value: String) = update { it.withName(value) }
    fun setMatchMode(mode: MatchMode) = update { it.withMatchMode(mode) }
    fun setFeedbackText(value: String) = update { it.withFeedbackText(value) }
    fun setEnabled(value: Boolean) = update { it.withEnabled(value) }
    fun setConfirmBeforeRun(value: Boolean) = update { it.withConfirmBeforeRun(value) }
    fun setPriority(value: Int) = update { it.withPriority(value) }

    fun addPhrase(phrase: String) = update { it.addPhrase(phrase) }
    fun removePhrase(index: Int) = update { it.removePhrase(index) }

    fun addAction(spec: ActionSpec) = update { it.addAction(spec) }
    fun replaceAction(index: Int, spec: ActionSpec) = update { it.replaceAction(index, spec) }
    fun removeAction(index: Int) = update { it.removeAction(index) }
    fun duplicateAction(index: Int) = update { it.duplicateAction(index) }
    fun moveAction(from: Int, to: Int) = update { it.moveAction(from, to) }

    fun addCondition(condition: Condition) = update { it.addCondition(condition) }
    fun removeCondition(index: Int) = update { it.removeCondition(index) }

    fun save() {
        val draft = _draft.value
        if (!draft.isValid) return
        viewModelScope.launch {
            repository.save(draft.nomme().automation)
            _saved.value = true
        }
    }

    /** Supprime le raccourci édité ; l'écran se ferme comme après un enregistrement. */
    fun delete() {
        val draft = _draft.value
        if (draft.isNew) return
        viewModelScope.launch {
            repository.delete(draft.automation.id)
            _saved.value = true
        }
    }

    fun consumeSaved() {
        _saved.value = false
    }

    /** Exécute la chaîne telle qu'elle est à l'écran, sans passer par la voix ni sauvegarder. */
    fun testNow() {
        if (_running.value) return
        if (_draft.value.actions.conversent()) {
            // Il faut poser la question et écouter la réponse : une vraie conversation, sur la carte.
            stopDictation()
            AssistantSession.essayer(getApplication(), _draft.value.nomme().automation)
            return
        }
        viewModelScope.launch {
            _running.value = true
            try {
                // Un test manuel doit se dérouler même hors de la plage horaire prévue.
                _testReport.value = executor.run(
                    automation = _draft.value.automation,
                    heardText = "Test manuel",
                    checkConditions = false
                )
            } finally {
                _running.value = false
            }
        }
    }

    /** @param idee dicte la demande entière, pas une phrase à dire */
    fun toggleDictation(idee: Boolean = false) {
        if (dictationJob?.isActive == true) {
            val dit = _dictation.value?.takeIf { it.idee }?.partial.orEmpty()
            stopDictation()
            // Toucher l'orbe veut dire « j'ai fini », pas « oublie ce que j'ai dit ».
            if (dit.isNotBlank()) {
                description = dit
                dictee = true
                composer()
            }
            return
        }
        taire()
        val precedente = derniereDictee
        dictationJob = viewModelScope.launch {
            // La précédente doit avoir rendu le micro avant qu'on le reprenne.
            precedente?.join()
            _dictation.value = Dictation(idee = idee)
            // L'écoute permanente lâche le micro le temps de la dictée.
            val ticket = MicArbiter.borrow()
            try {
                SpeechManager(getApplication<Application>()).let {
                    // On explique avec des pauses : ne pas couper à la première.
                    if (idee) it.listen(silenceMs = EXPLICATION_MS) else it.listen()
                }.collect { event ->
                    when (event) {
                        is SpeechEvent.Level -> _dictation.value = _dictation.value?.copy(level = event.rms)
                        is SpeechEvent.Partial -> _dictation.value = _dictation.value?.copy(partial = event.text)
                        is SpeechEvent.Final -> {
                            _dictation.value = null
                            if (idee) {
                                description = event.best
                                dictee = true
                                composer()
                            } else addPhrase(event.best)
                        }
                        is SpeechEvent.Failed -> _dictation.value = Dictation(error = event.message, idee = idee)
                        SpeechEvent.Ready -> Unit
                    }
                }
            } finally {
                MicArbiter.giveBack(ticket)
                if (_dictation.value?.error == null) _dictation.value = null
            }
        }
        derniereDictee = dictationJob
    }

    fun stopDictation() {
        dictationJob?.cancel()
        dictationJob = null
        _dictation.value = null
        taire()
    }

    private fun taire() {
        if (ttsDelegate.isInitialized()) tts.stop()
    }

    fun dismissTestReport() {
        _testReport.value = null
    }

    override fun onCleared() {
        super.onCleared()
        dictationJob?.cancel()
        // Ne pas réveiller le moteur TTS juste pour l'éteindre.
        if (ttsDelegate.isInitialized()) tts.shutdown()
    }

    private companion object {
        const val EXPLICATION_MS = 2_200L
    }
}

/** État de la dictée d'une phrase : niveau sonore, transcription partielle, ou erreur. */
data class Dictation(
    val partial: String = "",
    val level: Float = 0f,
    val idee: Boolean = false,
    val error: String? = null
)
