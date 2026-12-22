package com.nico.assistant.core.stt

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.nico.assistant.core.pipeline.Chrono
import com.nico.assistant.core.voix.Locuteur
import com.nico.assistant.core.voix.MicroPartage
import com.nico.assistant.core.voix.MoteurPartage
import com.nico.assistant.core.voix.PartageMicro
import com.nico.assistant.core.voix.QuiParle
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.prefs.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Ce que la reconnaissance vocale rapporte, au fil de l'écoute. */
sealed interface SpeechEvent {
    data object Ready : SpeechEvent
    data class Level(val rms: Float) : SpeechEvent
    data class Partial(val text: String) : SpeechEvent

    /**
     * @param alternatives les hypothèses suivantes du STT. Les passer au moteur de matching
     * est ce qui règle l'essentiel du problème des noms propres mal reconnus.
     */
    data class Final(
        val best: String,
        val alternatives: List<String>,
        /** Qui a parlé, en cours de calcul ; `null` si la reconnaissance de personne est coupée. */
        val qui: Deferred<Locuteur?>? = null
    ) : SpeechEvent
    data class Failed(val code: Int, val message: String) : SpeechEvent {
        /** Personne n'a parlé (et non une panne). */
        val rienEntendu: Boolean
            get() = code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
    }
}

/**
 * Wrapper Flow autour de `SpeechRecognizer` (spec §8.2).
 *
 * Contrairement à la V1, les hypothèses secondaires ne sont pas jetées : elles descendent
 * jusqu'au moteur de matching.
 */
class SpeechManager(context: Context) {

    private val appContext = context.applicationContext

    val isAvailable: Boolean
        get() = SpeechRecognizer.isRecognitionAvailable(appContext)

    /**
     * Une session d'écoute. Le flux se termine de lui-même sur le résultat final ou sur erreur.
     *
     * `SpeechRecognizer` exige le thread principal, d'où le [flowOn].
     *
     * @param silenceMs au bout de ce silence, on conclut sans attendre la marge du moteur vocal ;
     * `null` : on le laisse décider.
     * @param avant début de phrase déjà capté pendant que Talos parlait
     */
    fun listen(preferOffline: Boolean = !Vocabulaire.enLigne(appContext), silenceMs: Long? = reactivite().silenceMs, avant: ShortArray = ShortArray(0)): Flow<SpeechEvent> = callbackFlow {
        if (!isAvailable) {
            trySend(SpeechEvent.Failed(-1, "Reconnaissance vocale indisponible"))
            close()
            return@callbackFlow
        }

        Vocabulaire.rafraichir(appContext)
        val fin = FinDeParole(silenceMs ?: Long.MAX_VALUE / 4)
        val prefs = Prefs(appContext)
        val partage = PartageMicro.de(prefs.partageMicro).takeIf { QuiParle.estActif(appContext) } ?: PartageMicro.NON
        // Pour savoir qui parle, Talos tient le micro et passe le son au moteur vocal.
        val micro = if (partage.possible) MicroPartage(avant) { niveau ->
            fin.niveau(niveau, Chrono.maintenant())
            trySend(SpeechEvent.Level(niveau))
        } else null
        val son = try {
            micro?.let { m -> withContext(Dispatchers.Default) { m.ouvrir() } }
        } catch (e: CancellationException) {
            // Annulé pendant l'ouverture : le micro ne doit pas rester pris.
            micro?.liberer()
            throw e
        }
        val recognizer = MoteurPartage.creer(appContext, partage)
        var arrete = false
        var qui: Deferred<Locuteur?>? = null
        // Lancé dès la fin de la phrase, en parallèle de la transcription : aucune attente en plus.
        fun reconnaitre() {
            if (qui == null && son != null) micro?.audio()?.let { audio -> qui = calculs.async { QuiParle.identifier(appContext, audio) } }
        }
        fun rendre(texte: String, autres: List<String>) {
            Chrono.phraseReconnue(fin.finEstimee)
            reconnaitre()
            trySend(SpeechEvent.Final(texte, autres, qui))
            close()
        }
        fun conclure(texte: String) = rendre(texte, emptyList())
        recognizer.setRecognitionListener(object : RecognitionListener {

            override fun onReadyForSpeech(params: Bundle?) {
                trySend(SpeechEvent.Ready)
            }

            override fun onRmsChanged(rmsdB: Float) {
                if (son != null) return
                fin.niveau(rmsdB, Chrono.maintenant())
                trySend(SpeechEvent.Level(rmsdB))
            }

            override fun onPartialResults(partialResults: Bundle?) {
                hypotheses(partialResults).firstOrNull()
                    ?.let {
                        fin.partiel(it, Chrono.maintenant())
                        trySend(SpeechEvent.Partial(it))
                    }
            }

            override fun onResults(results: Bundle?) {
                val all = hypotheses(results)
                if (all.isEmpty()) {
                    trySend(SpeechEvent.Failed(SpeechRecognizer.ERROR_NO_MATCH, "Rien entendu"))
                    close()
                } else {
                    Log.i(TAG, "Entendu : ${all.joinToString(" | ")}")
                    rendre(all.first(), all.drop(1))
                }
            }

            override fun onError(error: Int) {
                // Arrêté par nous en pleine phrase, certains moteurs répondent « rien compris »
                // alors qu'ils avaient déjà donné le texte : on garde ce qu'ils ont dit.
                if (arrete && fin.dernierTexte.isNotBlank()) {
                    conclure(fin.dernierTexte)
                    return
                }
                if (son != null && (error == SpeechRecognizer.ERROR_AUDIO || error == SpeechRecognizer.ERROR_CLIENT)) {
                    // Le moteur a changé d'avis (mise à jour) : on lui rend le micro pour la suite.
                    Log.w(TAG, "Son partagé refusé ($error)")
                    prefs.partageMicro = PartageMicro.NON.name
                }
                trySend(SpeechEvent.Failed(error, errorMessage(error)))
                close()
            }

            override fun onBeginningOfSpeech() = Unit
            override fun onEndOfSpeech() = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val demande = buildIntent(preferOffline)
        if (son != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) MoteurPartage.brancher(demande, son)
        recognizer.startListening(demande)
        if (son != null) {
            launch { QuiParle.prechauffer(appContext) }
            // Avec notre son, le moteur ne se lasse pas toujours tout seul.
            launch {
                delay(ATTENTE_MS)
                if (fin.dernierTexte.isBlank()) {
                    trySend(SpeechEvent.Failed(SpeechRecognizer.ERROR_SPEECH_TIMEOUT, errorMessage(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)))
                    close()
                }
            }
        }

        if (silenceMs != null) launch {
            while (!fin.estFinie(Chrono.maintenant())) delay(50)
            // Le résultat complet (avec ses variantes) arrive d'habitude dans la foulée.
            arrete = true
            reconnaitre()
            micro?.fermer()
            recognizer.stopListening()
            delay(RESULTAT_MS)
            conclure(fin.dernierTexte)
        }

        awaitClose {
            // Sans ça, le flux attendrait ces guetteurs pour se terminer.
            coroutineContext.cancelChildren()
            micro?.liberer()
            runCatching {
                recognizer.stopListening()
                recognizer.destroy()
            }
        }
    }.flowOn(Dispatchers.Main.immediate)

    private fun reactivite() = Reactivite.de(ReglagesIa(appContext).reactivite)

    internal fun buildIntent(preferOffline: Boolean = true): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, LANGUAGE)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, LANGUAGE)
            // Les noms propres anglais (artistes, applis) doivent passer.
            putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, MAX_RESULTS)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Vocabulaire.pour(enLigne = !preferOffline).takeIf { it.isNotEmpty() }?.let { putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, it) }
            }
        }

    private fun hypotheses(bundle: Bundle?): List<String> =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.filter { it.isNotBlank() }
            .orEmpty()

    private fun errorMessage(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Erreur audio"
        SpeechRecognizer.ERROR_CLIENT -> "Erreur client"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Permission micro manquante"
        SpeechRecognizer.ERROR_NETWORK -> "Erreur réseau"
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Délai réseau dépassé"
        SpeechRecognizer.ERROR_NO_MATCH -> "Je n'ai rien compris"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Reconnaissance occupée"
        SpeechRecognizer.ERROR_SERVER -> "Erreur serveur"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Je n'ai rien entendu"
        else -> "Erreur de reconnaissance ($code)"
    }

    private companion object {
        const val TAG = "NICO_STT"
        const val LANGUAGE = "fr-FR"

        /**
         * Délai laissé au moteur pour rendre son résultat une fois arrêté ; ensuite, on garde le
         * texte partiel, souvent moins juste et sans variantes. Un moteur rapide n'y perd rien.
         */
        const val RESULTAT_MS = 1_200L
        const val ATTENTE_MS = 9_000L

        /** Le calcul de la voix finit même une fois l'écoute refermée. */
        val calculs = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        /** Essentiel : le matching teste les 5 hypothèses, pas seulement la première. */
        const val MAX_RESULTS = 5
    }
}
