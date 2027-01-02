package com.nico.assistant.core.stt

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionPart
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.nico.assistant.core.ecoute.EcouteMaison
import com.nico.assistant.core.ecoute.Ecoutes
import com.nico.assistant.core.ecoute.Ouie
import com.nico.assistant.core.pipeline.Chrono
import com.nico.assistant.core.voix.Locuteur
import com.nico.assistant.core.voix.MicroPartage
import com.nico.assistant.core.voix.MoteurPartage
import com.nico.assistant.core.voix.PartageMicro
import com.nico.assistant.core.voix.QuiParle
import com.nico.assistant.core.voix.RelaisMicro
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
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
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
        val qui: Deferred<Locuteur?>? = null,
        /** Ce que le moteur vocal pense de sa transcription, de 0 à 1 ; `null` s'il ne le dit pas. */
        val confiance: Float? = null,
        /** Le son de la phrase, quand c'est Talos qui tenait le micro. Il reste en mémoire vive. */
        val son: (() -> ShortArray)? = null,
        /** Qui a écrit cette phrase : on n'en doute pas de la même façon. */
        val oreille: Ouie = Ouie.ANDROID
    ) : SpeechEvent

    /** Une phrase enregistrée sans moteur vocal, à faire transcrire ensuite. Voir [SpeechManager.enregistrer]. */
    class Enregistre(val son: ShortArray, val qui: Deferred<Locuteur?>?) : SpeechEvent
    data class Failed(val code: Int, val message: String) : SpeechEvent {
        /** Personne n'a parlé (et non une panne). */
        val rienEntendu: Boolean
            get() = code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT

        /** Le moteur vocal n'était pas prêt : recommencer suffit. */
            val passager: Boolean
                get() = code == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || code == SpeechRecognizer.ERROR_CLIENT || code == DECONNECTE || code == TROP_DE_DEMANDES

            /** Quelqu'un a bien parlé : se refermer sans rien dire ferait croire à une panne. */
        val pasCompris: Boolean get() = code == PAS_COMPRIS

        companion object {
            const val PAS_COMPRIS = -2

            // Constantes d'Android 12, écrites en clair : l'appli marche dès Android 8.
            private const val TROP_DE_DEMANDES = 10
            private const val DECONNECTE = 11
        }
    }
}

/**
 * L'écoute d'une phrase. Par les oreilles de Talos ([EcouteMaison]) dès qu'il en a une ; sinon par le
 * moteur vocal d'Android, `SpeechRecognizer` (spec §8.2).
 *
 * Contrairement à la V1, les hypothèses secondaires ne sont pas jetées : elles descendent
 * jusqu'au moteur de matching.
 */
class SpeechManager(context: Context) {

    private val appContext = context.applicationContext

    val isAvailable: Boolean
        get() = SpeechRecognizer.isRecognitionAvailable(appContext)

    /** Talos écoute avec ses propres oreilles : une phrase mal entendue se redit simplement. */
    val parSesOreilles: Boolean get() = Ecoutes.aLesSiennes(appContext)

    /**
     * Une session d'écoute. Le flux se termine de lui-même sur le résultat final ou sur erreur.
     *
     * `SpeechRecognizer` exige le thread principal, d'où le [flowOn].
     *
     * @param silenceMs au bout de ce silence, on conclut sans attendre la marge du moteur vocal ;
     * `null` : on le laisse décider.
     * @param avant début de phrase déjà capté pendant que Talos parlait
     */
    fun listen(
        preferOffline: Boolean = !Vocabulaire.enLigne(appContext), silenceMs: Long? = reactivite().silenceMs, avant: ShortArray = ShortArray(0),
        /** Il explique quelque chose : une pause n'est pas la fin. */
        explication: Boolean = false,
        /** Un texte à garder tel quel (message, note) : la ponctuation passe avant la vitesse. */
        dictee: Boolean = false,
        /** Au bout de ce blanc, personne ne parlera ; `null` : la patience habituelle. */
        patienceMs: Long? = null,
        /** Talos vient de dire son dernier mot : sa voix résonne peut-être encore. */
        apresTalos: Boolean = false
    ): Flow<SpeechEvent> = flow {
        val silence = if (explication) silenceMs?.coerceAtLeast(EXPLICATION_MS) else silenceMs
        Ecoutes.oreilles(appContext)?.let { o ->
            return@flow emitAll(EcouteMaison(o, calculs).ecouter(silence ?: PATIENT_MS, avant, patienceMs ?: ATTENTE_MS, if (apresTalos && avant.isEmpty()) ECHO_MS else 0))
        }
        RelaisMicro.jeter()
        var essai = 0
        while (true) {
            var encore = false
            var entendu = false
            val debut = Chrono.maintenant()
            ecouter(preferOffline, silence, avant, soigne = explication || dictee, patienceMs = patienceMs).collect { e ->
                if (e is SpeechEvent.Partial) entendu = true
                // Le moteur vocal d'Android se remet parfois mal de l'écoute précédente. Sans ça,
                // Talos réveillé affichait une erreur au lieu d'écouter.
                if (e is SpeechEvent.Failed && e.passager && !entendu && essai < MAX_REPRISES && Chrono.maintenant() - debut < PASSAGER_MS) encore = true
                else emit(e)
            }
            if (!encore) return@flow
            essai++
            Log.w(TAG, "Moteur vocal pas prêt, nouvel essai ($essai)")
            delay(REPRISE_MS * essai)
        }
    }

    /**
     * Écoute sans le moteur vocal : il vient de se tromper sur cette phrase, il se tromperait
     * encore. Talos enregistre, et rend le son.
     */
    fun enregistrer(avant: ShortArray = ShortArray(0)): Flow<SpeechEvent> = callbackFlow {
        RelaisMicro.jeter()
        val fin = FinDeParole(Long.MAX_VALUE / 4)
        val micro = MicroPartage(avant) { niveau ->
            fin.niveau(niveau, Chrono.maintenant())
            trySend(SpeechEvent.Level(niveau))
        }
        val ouvert = try {
            withContext(Dispatchers.Default) { micro.enregistrer() }
        } catch (e: CancellationException) {
            micro.liberer()
            throw e
        }
        if (!ouvert) {
            trySend(SpeechEvent.Failed(SpeechRecognizer.ERROR_AUDIO, errorMessage(SpeechRecognizer.ERROR_AUDIO)))
            close()
        } else {
            trySend(SpeechEvent.Ready)
            launch {
                val debut = Chrono.maintenant()
                while (true) {
                    delay(50)
                    val t = Chrono.maintenant()
                    if (fin.voixFinie(t, SILENCE_ENREGISTRE_MS) || t - debut >= (if (fin.aParle) ENREGISTRE_MAX_MS else ATTENTE_MS)) break
                }
                micro.fermer()
                Chrono.phraseReconnue(fin.finEstimee)
                val audio = micro.audio()
                // Un bruit de fond transcrit donnerait une phrase inventée.
                if (!fin.aParle || QuiParle.secondesDeVoix(appContext, audio) < VOIX_MIN_S) {
                    trySend(SpeechEvent.Failed(SpeechRecognizer.ERROR_SPEECH_TIMEOUT, errorMessage(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)))
                } else {
                    trySend(SpeechEvent.Enregistre(audio, calculs.async { QuiParle.identifier(appContext, audio) }))
                }
                close()
            }
        }
        awaitClose {
            coroutineContext.cancelChildren()
            micro.liberer()
        }
    }.flowOn(Dispatchers.Main.immediate)

    private fun ecouter(preferOffline: Boolean, silenceMs: Long?, avant: ShortArray, soigne: Boolean, patienceMs: Long?): Flow<SpeechEvent> = callbackFlow {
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
        var enSecours = false
        var qui: Deferred<Locuteur?>? = null
        // Lancé dès la fin de la phrase, en parallèle de la transcription : aucune attente en plus.
        fun reconnaitre() {
            if (qui == null && son != null) micro?.audio()?.let { audio ->
                qui = calculs.async { QuiParle.identifier(appContext, audio).also { prefs.partageEnCours = false } }
            }
        }
        fun rendre(texte: String, autres: List<String>, confiance: Float? = null) {
            Chrono.phraseReconnue(fin.finEstimee)
            reconnaitre()
            if (son != null && !enSecours) prefs.echecsPartage = 0
            trySend(SpeechEvent.Final(texte, autres, qui, confiance, if (son != null) micro?.let { m -> m::audio } else null))
            close()
        }
        fun conclure(texte: String) = rendre(texte, emptyList())
        /**
         * On a tenu le micro, entendu parler, et le moteur ne rend rien ([cause]). Se taire
         * laisserait croire que Talos est cassé : on lui repasse la phrase, et si ça se répète, on
         * lui rend le micro pour de bon.
         * @return faux s'il n'y a rien à rattraper
         */
        fun secourir(cause: String, moteur: SpeechRecognizer): Boolean {
            if (enSecours) return true
            if (son == null || micro == null || fin.dernierTexte.isNotBlank() || !fin.aParle) return false
            enSecours = true
            Log.w(TAG, "Rien rendu en direct ($cause) : je repasse la phrase")
            micro.fermer()
            launch {
                runCatching { moteur.destroy() }
                val audio = micro.audio()
                delay(150)
                val textes = MoteurPartage.repasser(appContext, partage, audio, buildIntent(preferOffline || !Vocabulaire.enLigne(appContext)))
                if (textes.isNotEmpty()) {
                    if (Vocabulaire.enLigne(appContext) || preferOffline) prefs.echecsPartage += 1
                    if (prefs.echecsPartage >= MAX_ECHECS) MoteurPartage.couper(prefs, "le moteur vocal ne répondait pas en direct ($cause)")
                    rendre(textes.first(), textes.drop(1))
                } else if (QuiParle.secondesDeVoix(appContext, audio) >= VOIX_CLAIRE_S) {
                    MoteurPartage.couper(prefs, "le moteur vocal n'a rien compris au son que je lui passe ($cause)")
                    trySend(SpeechEvent.Failed(SpeechEvent.Failed.PAS_COMPRIS, "Je t'ai entendu, mais pas compris. Redis-moi ?"))
                    close()
                } else {
                    trySend(SpeechEvent.Failed(SpeechRecognizer.ERROR_NO_MATCH, "Rien entendu"))
                    close()
                }
            }
            return true
        }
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
                if (enSecours) return
                val all = hypotheses(results)
                if (all.isEmpty() && fin.dernierTexte.isNotBlank()) {
                    conclure(fin.dernierTexte)
                } else if (all.isEmpty()) {
                    if (secourir("réponse vide", recognizer)) return
                    trySend(SpeechEvent.Failed(SpeechRecognizer.ERROR_NO_MATCH, "Rien entendu"))
                    close()
                } else {
                    Log.i(TAG, "Entendu : ${all.joinToString(" | ")}")
                    rendre(all.first(), all.drop(1), confiance(results))
                }
            }

            override fun onError(error: Int) {
                if (enSecours) return
                // Certains moteurs finissent par « rien compris » alors qu'ils avaient déjà donné le
                // texte (arrêtés par nous, ou au bout de notre son) : on garde ce qu'ils ont dit.
                val muet = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                if ((arrete || son != null || muet) && fin.dernierTexte.isNotBlank()) {
                    conclure(fin.dernierTexte)
                    return
                }
                val reseau = !preferOffline && error in PANNES_RESEAU
                if (reseau) Vocabulaire.internetALache()
                if (son != null && (error == SpeechRecognizer.ERROR_AUDIO || error == SpeechRecognizer.ERROR_CLIENT)) {
                    // Le moteur a changé d'avis (mise à jour) : on lui rend le micro pour la suite.
                    Log.w(TAG, "Son partagé refusé ($error)")
                    MoteurPartage.couper(prefs, "le moteur vocal a refusé mon son (erreur $error)")
                }
                if (secourir("erreur $error", recognizer)) return
                trySend(
                    if (reseau) SpeechEvent.Failed(SpeechEvent.Failed.PAS_COMPRIS, "Internet a lâché. Redis-moi, j'écoute sur le téléphone.")
                    else SpeechEvent.Failed(error, errorMessage(error))
                )
                close()
            }

            override fun onBeginningOfSpeech() = Unit
            override fun onEndOfSpeech() = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val demande = buildIntent(preferOffline, soigne)
        if (son != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) MoteurPartage.brancher(demande, son)
        if (son != null) prefs.partageEnCours = true
        recognizer.startListening(demande)
        // Il a coupé Talos sans rien ajouter : inutile de laisser un long blanc.
        if (patienceMs != null) launch {
            val debut = Chrono.maintenant()
            while (Chrono.maintenant() - maxOf(debut, fin.finEstimee) < patienceMs) delay(100)
            if (fin.dernierTexte.isBlank() && !enSecours) {
                trySend(SpeechEvent.Failed(SpeechRecognizer.ERROR_SPEECH_TIMEOUT, errorMessage(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)))
                close()
            }
        }
        // Un moteur vocal qui ne répond plus du tout garderait le micro, et Talos n'entendrait plus son nom.
        if (son == null) launch {
            delay(BLOQUE_MS)
            if (fin.dernierTexte.isBlank()) {
                Log.w(TAG, "Le moteur vocal ne répond pas : j'arrête d'attendre")
                trySend(SpeechEvent.Failed(SpeechRecognizer.ERROR_SPEECH_TIMEOUT, errorMessage(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)))
                close()
            }
        }
        if (son != null) {
            launch { QuiParle.prechauffer(appContext) }
            // Avec notre son, le moteur ne se lasse pas toujours tout seul.
            launch {
                delay(ATTENTE_MS)
                if (fin.dernierTexte.isBlank() && !secourir("trop long", recognizer)) {
                    trySend(SpeechEvent.Failed(SpeechRecognizer.ERROR_SPEECH_TIMEOUT, errorMessage(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)))
                    close()
                }
            }
            // Certains moteurs ne donnent aucun mot tant que le son n'est pas terminé : c'est donc
            // à nous de voir que la phrase est finie, et de fermer le tuyau pour qu'ils répondent.
            launch {
                while (!fin.estSansReponse(Chrono.maintenant())) delay(50)
                arrete = true
                micro?.fermer()
                delay(SANS_MOT_MS)
                if (fin.dernierTexte.isBlank()) secourir("aucun mot", recognizer)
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
            if (!enSecours) conclure(fin.dernierTexte)
        }

        awaitClose {
            // Sans ça, le flux attendrait ces guetteurs pour se terminer.
            coroutineContext.cancelChildren()
            micro?.liberer()
            // Sinon, c'est la fin du calcul de la voix qui le retire.
            if (son != null && qui == null) prefs.partageEnCours = false
            runCatching {
                recognizer.stopListening()
                recognizer.destroy()
            }
        }
    }.flowOn(Dispatchers.Main.immediate)

    /** Quand la réponse s'écrit, rien ne presse : on lui laisse chercher ses mots. */
    private fun reactivite() = Reactivite.de(ReglagesIa(appContext).reactivite)
        .let { if (it == Reactivite.RAPIDE && !Prefs(appContext).speakReplies) Reactivite.NORMALE else it }

    internal fun buildIntent(preferOffline: Boolean = true, soigne: Boolean = false): Intent =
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
            // Le doute se juge mot par mot : un seul mot raté se noie dans la note de la phrase.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) putExtra(RecognizerIntent.EXTRA_REQUEST_WORD_CONFIDENCE, true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // Points, virgules et majuscules : sans le demander, on ne reçoit que des mots à la file.
                putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, if (soigne) RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY else RecognizerIntent.FORMATTING_OPTIMIZE_LATENCY)
                putExtra(RecognizerIntent.EXTRA_HIDE_PARTIAL_TRAILING_PUNCTUATION, true)
                Vocabulaire.pour(appContext, enLigne = !preferOffline).takeIf { it.isNotEmpty() }?.let { putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, it) }
            }
        }

    private fun hypotheses(bundle: Bundle?): List<String> =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.filter { it.isNotBlank() }
            .orEmpty()

    /** La note de la phrase, ou une note basse si un de ses mots est donné pour douteux. */
    private fun confiance(resultats: Bundle?): Float? {
        val note = resultats?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)?.firstOrNull()?.takeIf { it > 0f }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return note
        val mots = runCatching { resultats?.getParcelableArrayList(SpeechRecognizer.RECOGNITION_PARTS, RecognitionPart::class.java) }.getOrNull().orEmpty()
        val rate = mots.any { it.rawText.length > 3 && it.confidenceLevel in RecognitionPart.CONFIDENCE_LEVEL_LOW..RecognitionPart.CONFIDENCE_LEVEL_MEDIUM_LOW }
        return if (rate) minOf(note ?: MOT_DOUTEUX, MOT_DOUTEUX) else note
    }

    private fun errorMessage(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Le micro est pris par une autre appli"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Il me faut l'accès au micro"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> "Internet ne répond pas"
        SpeechRecognizer.ERROR_NO_MATCH -> "Je n'ai rien compris"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Je n'ai rien entendu"
        12, 13 -> "Le français manque à la dictée. Télécharge-le dans les réglages de Google, partie Voix."
        else -> "Le moteur vocal a eu un souci. Redis-moi ?"
    }

    private companion object {
        const val TAG = "NICO_STT"
        const val LANGUAGE = "fr-FR"

        /**
         * Délai laissé au moteur pour rendre son résultat une fois arrêté ; ensuite, on garde le
         * texte partiel, souvent moins juste et sans variantes. Un moteur rapide n'y perd rien.
         */
        const val EXPLICATION_MS = 2_000L

        /** Réglage « Patiente » : là où Android décidait seul. */
        const val PATIENT_MS = 1_600L

        /** La voix de Talos met un instant à s'éteindre dans la pièce. */
        const val ECHO_MS = 300L
        const val RESULTAT_MS = 1_200L
        const val ATTENTE_MS = 9_000L
        const val BLOQUE_MS = 15_000L

        /** Un moteur pas prêt le dit tout de suite ; plus tard, c'est une vraie panne. */
        const val PASSAGER_MS = 2_500L
        const val MAX_REPRISES = 2
        const val REPRISE_MS = 250L
        val PANNES_RESEAU = setOf(SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER)

        /** Son terminé, le moteur a ce délai pour rendre un premier mot. */
        const val SANS_MOT_MS = 2_000L
        const val MAX_ECHECS = 2
        const val VOIX_CLAIRE_S = 0.6f

        /** Sans les mots pour savoir si la phrase est finie, on laisse un peu plus de temps. */
        const val SILENCE_ENREGISTRE_MS = 1_000L
        const val ENREGISTRE_MAX_MS = 15_000L
        const val VOIX_MIN_S = 0.25f
        const val MOT_DOUTEUX = 0.3f

        /** Le calcul de la voix finit même une fois l'écoute refermée. */
        val calculs = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        /** Essentiel : le matching teste les 5 hypothèses, pas seulement la première. */
        const val MAX_RESULTS = 5
    }
}
