package com.nico.assistant.core.ecoute

import android.speech.SpeechRecognizer
import android.util.Log
import com.nico.assistant.core.interruption.DetecteurInterruption
import com.nico.assistant.core.pipeline.AssistantPipeline
import com.nico.assistant.core.pipeline.Chrono
import com.nico.assistant.core.stt.SpeechEvent
import com.nico.assistant.core.voix.Locuteur
import com.nico.assistant.core.voix.MicroPartage
import com.nico.assistant.core.voix.RelaisMicro
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicReference

/** L'oreille du téléphone, vue de l'écoute. */
interface OreilleLocale {
    /** Déjà en mémoire. */
    val chargee: Boolean
    suspend fun prechauffer(): Boolean

    /** En millisecondes, le temps qu'elle mettra à peu près à écrire ce son. */
    fun cout(echantillons: Int): Long = 0

    /** @return les lectures possibles, la meilleure d'abord ; `null` : en panne */
    suspend fun ecrire(son: ShortArray): List<String>?
}

/** De quoi écouter sans le moteur vocal d'Android. */
class Oreilles(
    /** Ouvre l'écoute en direct de Google ; `null` : pas voulue, pas d'Internet ou pas de clé. */
    val enLigne: ((surTexte: (String) -> Unit) -> EcouteEnLigne?)?,
    val locale: OreilleLocale?,
    /** Réécoute le son d'un bloc, quand l'écoute en direct a lâché. */
    val rattraper: (suspend (ShortArray, List<String>) -> String?)? = null,
    /** Dernier recours : le moteur vocal d'Android, à qui on repasse le son. */
    val secours: (suspend (ShortArray) -> List<String>)? = null,
    /** La probabilité qu'une trame de 32 ms contienne une voix ; `null` : on juge au volume. */
    val voix: () -> ((FloatArray) -> Float)? = { null },
    val noms: () -> Collection<String> = { emptyList() },
    /** Qui parle, d'après le son de la phrase. */
    val quiParle: (suspend (ShortArray) -> Locuteur?)? = null,
    /** Met la musique en pause le temps de la phrase, puis la rend. */
    val calme: (Boolean) -> Unit = {},
    /** Il a parlé et rien n'a pu l'écrire : mieux vaut se passer d'Internet un moment. */
    val surPanne: () -> Unit = {}
)

/**
 * Talos tient le micro et fait écrire la phrase par ses propres oreilles : Google en direct quand il y
 * a Internet, Parakeet sur le téléphone sinon, et pour les noms que Google ne connaît pas. Dès qu'il se
 * tait, le texte se termine pendant qu'on s'assure qu'il a bien fini : quand c'est sûr, il est déjà là.
 */
class EcouteMaison(private val oreilles: Oreilles, private val calculs: CoroutineScope, private val horloge: () -> Long = Chrono::maintenant) {

    /** Comment finit une écoute : [texte], ou rien qu'un bruit, ou une phrase que personne n'a pu écrire. */
    private class Issue(val texte: Entendu? = null, val perdue: Boolean = false)

    /**
     * @param avant début de phrase déjà capté pendant que Talos parlait
     * @param patienceMs au bout de ce blanc, personne ne parlera
     * @param echoMs Talos finit tout juste de parler : pendant ce temps, le micro l'entend peut-être encore
     */
    fun ecouter(silenceMs: Long, avant: ShortArray, patienceMs: Long, echoMs: Long = 0): Flow<SpeechEvent> = callbackFlow {
        val fin = FinDePhrase(silenceMs)
        val debut = horloge()
        val relais = RelaisMicro.prendre()
        oreilles.calme(true)
        var enLigne: EcouteEnLigne? = null
        var tri: Tri? = null
        val micro = MicroPartage(relais?.debut ?: avant, relais?.micro, surBloc = { tri?.bloc(it) }) { niveau -> trySend(SpeechEvent.Level(niveau)) }
        val ouvert = try {
            withContext(Dispatchers.Default) {
                enLigne = oreilles.enLigne?.invoke { texte ->
                    fin.mots(texte, horloge())
                    trySend(SpeechEvent.Partial(texte))
                }
                tri = Tri(Vigie(oreilles.voix()), fin, enLigne, horloge, echoMs, sonNom = relais != null)
                micro.enregistrer()
            }
        } catch (e: CancellationException) {
            micro.liberer()
            enLigne?.close()
            oreilles.calme(false)
            throw e
        }
        if (!ouvert) {
            enLigne?.close()
            oreilles.calme(false)
            trySend(SpeechEvent.Failed(SpeechRecognizer.ERROR_AUDIO, "Le micro est pris par une autre appli"))
            close()
            awaitClose { }
            return@callbackFlow
        }
        trySend(SpeechEvent.Ready)
        val ligne = enLigne
        fun son(): ShortArray = micro.audio().let { it.copyOfRange(minOf(tri!!.saut, it.size), it.size) }
        oreilles.locale?.let { launch { it.prechauffer() } }

        /** L'écriture du téléphone, lancée dès qu'il se tait ; jetée s'il reprend. */
        var locale: Deferred<List<String>?>? = null
        var prepare = false

        /** La dernière relecture de la phrase en cours, et quand elle a commencé. */
        val relecture = AtomicReference<Pair<Long, Deferred<List<String>?>>?>(null)

        // Sans Internet, rien ne s'écrirait avant la fin : le téléphone relit la phrase au fur et à mesure. Pas
        // s'il est lent : la dernière relecture serait encore en route quand la phrase est finie.
        val brouillons: Job? = oreilles.locale?.takeIf { ligne == null }?.let { oreille ->
            launch(Dispatchers.Default) {
                var lu = 0
                while (true) {
                    delay(BROUILLON_MS)
                    val s = son()
                    if (prepare || !fin.aParle || !oreille.chargee || s.size - lu < BROUILLON_MIN || oreille.cout(s.size) > BROUILLON_MAX_MS) continue
                    lu = s.size
                    val quand = horloge()
                    val r = calculs.async { oreille.ecrire(s) }
                    relecture.set(quand to r)
                    r.await()?.firstOrNull()?.takeIf { it.isNotBlank() && !prepare }?.let {
                        fin.mots(it, horloge())
                        trySend(SpeechEvent.Partial(it))
                    }
                }
            }
        }

        /** Dès qu'il se tait, tout le monde finit d'écrire ; s'il reprend, ce n'était qu'une respiration. */
        fun preparer(t: Long) {
            if (!prepare && fin.peutPreparer(t)) {
                prepare = true
                ligne?.conclure()
                val l = oreilles.locale ?: return
                // En ligne, le téléphone ne sert que si Google a lâché, ou bute sur un nom.
                if (ligne == null || ligne.perdue || l.chargee && Arbitre.nomInconnu(ligne.texte, oreilles.noms()) && l.cout(son().size) < VERIFIER_MS) {
                    // Une relecture commencée après son dernier mot a déjà toute la phrase.
                    val entiere = relecture.get()?.takeIf { (quand, _) -> quand >= fin.finEstimee + APRES_LE_MOT_MS }?.second
                    locale = calculs.async {
                        (entiere?.await() ?: l.ecrire(son()))?.also { lus -> if (ligne?.texte.isNullOrBlank()) fin.mots(lus.firstOrNull().orEmpty(), horloge()) }
                    }
                }
            } else if (prepare && fin.silence(t) < FinDePhrase.PREPARER_MS) {
                prepare = false
                locale?.cancel()
                locale = null
            }
        }

        launch {
            var issue = Issue()
            while (true) {
                delay(PAS_MS)
                val t = horloge()
                preparer(t)
                if (fin.estFinie(t)) {
                    issue = conclure(ligne, locale, ::son)
                    val rien = issue.texte == null && !issue.perdue || issue.texte?.let { AssistantPipeline.seulementSonNom(it.texte, NOMS) } == true
                    if (!rien) break
                    // Une porte qui claque, ou « Talos » et puis plus rien : on attend toujours sa phrase.
                    issue = Issue()
                    fin.oublier()
                    prepare = false
                    locale = null
                }
                if (!fin.aParle && t - debut >= patienceMs) break
            }
            brouillons?.cancel()
            micro.fermer()
            oreilles.calme(false)
            val entendu = issue.texte
            if (entendu != null) {
                Chrono.phraseReconnue(fin.finEstimee, entendu.oreille.nom)
                Log.i(TAG, "Entendu (${entendu.oreille}) : ${(listOf(entendu.texte) + entendu.autres).joinToString(" | ")}")
                val s = son()
                val qui = oreilles.quiParle?.let { q -> calculs.async { q(s) } }
                trySend(SpeechEvent.Final(entendu.texte, entendu.autres, qui, son = { s }, oreille = entendu.oreille))
            } else if (issue.perdue) {
                if (ligne != null) oreilles.surPanne()
                trySend(SpeechEvent.Failed(SpeechEvent.Failed.PAS_COMPRIS, if (ligne != null) "Internet a lâché. Redis-moi ?" else "Je n'ai pas réussi à t'écouter. Redis-moi ?"))
            } else {
                trySend(SpeechEvent.Failed(SpeechRecognizer.ERROR_SPEECH_TIMEOUT, "Je n'ai rien entendu"))
            }
            close()
        }

        awaitClose {
            coroutineContext.cancelChildren()
            locale?.cancel()
            ligne?.close()
            micro.liberer()
            oreilles.calme(false)
        }
    }.flowOn(Dispatchers.Main.immediate)

    /** La phrase est finie. Google d'abord ; s'il tarde ou a lâché, le téléphone, qui a déjà commencé. */
    private suspend fun conclure(ligne: EcouteEnLigne?, locale: Deferred<List<String>?>?, son: () -> ShortArray): Issue {
        fun lire(): Deferred<List<String>?>? = locale ?: oreilles.locale?.let { l -> calculs.async { l.ecrire(son()) } }
        val definitif = ligne?.terminer(FINALE_MS) == true
        val google = ligne?.texte?.takeIf { it.isNotBlank() }
        val coupee = ligne != null && (ligne.perdue || !ligne.prete)
        val prete = oreilles.locale?.chargee == true
        if (google != null && (definitif || !coupee && !prete)) {
            // Un nom que Google n'a pas su écrire : le téléphone, lui, connaît tout le carnet.
            val tel = if (prete && Arbitre.nomInconnu(google, oreilles.noms()) && oreilles.locale!!.cout(son().size) < VERIFIER_MS) lire()?.let { withTimeoutOrNull(VERIFIER_MS) { it.await() } }.orEmpty() else emptyList()
            return Issue(Arbitre.choisir(google, tel, oreilles.noms()))
        }
        // La ligne a lâché, ou n'a rien entendu : ce qu'elle a écrit peut s'arrêter au milieu de la phrase.
        val tel = lire()?.let { withTimeoutOrNull(LOCALE_MS) { it.await() } }
        Arbitre.choisir(null, tel.orEmpty())?.let { return Issue(it) }
        // Une oreille qui marche n'a entendu personne.
        if (google == null && (tel != null || ligne != null && !coupee)) return Issue()
        val rattrape = if (ligne == null) null else oreilles.rattraper?.let { r -> withTimeoutOrNull(RATTRAPER_MS) { r(son(), listOfNotNull(google)) } }?.takeIf { it.isNotBlank() }
        (rattrape ?: google)?.let { return Issue(Entendu(it, emptyList(), Ouie.GOOGLE)) }
        val secours = oreilles.secours?.invoke(son()).orEmpty().filter { it.isNotBlank() }
        return if (secours.isEmpty()) Issue(perdue = true) else Issue(Entendu(secours.first(), secours.drop(1), Ouie.ANDROID))
    }

    /**
     * Ce qui sort du micro, trié sur son fil : ce qui est à lui part aux oreilles. Juste après la voix de
     * Talos, ses derniers échos n'en font pas partie, sauf si la voix continue : il répond du tac au tac.
     *
     * @param sonNom le premier morceau de son est l'appel (« Talos ») : il s'écrit avec la phrase, mais ce n'est pas elle
     */
    private class Tri(
        private val vigie: Vigie, private val fin: FinDePhrase, private val ligne: EcouteEnLigne?, private val horloge: () -> Long, echoMs: Long, private var sonNom: Boolean
    ) {
        private var echo = (echoMs * 16).toInt()
        private val retenus = ArrayList<ShortArray>()
        private var recus = 0
        private var debutVoix = -1

        /** Combien d'échantillons du début ne comptent pas. */
        @Volatile
        var saut = 0
            private set

        fun bloc(son: ShortArray) {
            val voix = vigie.entend(son) && !sonNom
            sonNom = false
            if (echo == 0) return passer(son, voix, son.size)
            retenus += son
            if (!voix) debutVoix = -1 else if (debutVoix < 0) debutVoix = recus
            recus += son.size
            if (recus < echo) return
            echo = 0
            saut = if (debutVoix < 0) recus else maxOf(0, debutVoix - MARGE)
            var i = 0
            retenus.forEach { b ->
                if (i + b.size > saut) passer(if (i >= saut) b else b.copyOfRange(saut - i, b.size), voix, if (voix) b.size else 0)
                i += b.size
            }
            retenus.clear()
        }

        private fun passer(son: ShortArray, voix: Boolean, duree: Int) {
            fin.voix(voix, duree / 16L, horloge())
            ligne?.envoyer(son, voix)
        }

        private companion object {
            /** Le début d'un mot est plus doux que la suite : un vingtième de seconde de plus. */
            const val MARGE = 800
        }
    }

    /** Dit si un bloc de micro contient une voix. */
    private class Vigie(private val probabilite: ((FloatArray) -> Float)?) {
        private val reste = ShortArray(DetecteurInterruption.TRAME)
        private var n = 0
        private var voix = false
        private var plancher = Float.NaN

        fun entend(bloc: ShortArray): Boolean {
            val p = probabilite ?: return auVolume(bloc)
            var presente = false
            for (x in bloc) {
                reste[n++] = x
                if (n < reste.size) continue
                n = 0
                val v = runCatching { p(FloatArray(reste.size) { reste[it] / 32768f }) }.getOrDefault(0f)
                // Un peu d'élan : une consonne douce au milieu d'un mot n'est pas un silence.
                voix = v > if (voix) 0.35f else 0.5f
                if (voix) presente = true
            }
            return presente || voix
        }

        private fun auVolume(bloc: ShortArray): Boolean {
            val niveau = MicroPartage.niveau(bloc)
            plancher = if (plancher.isNaN() || niveau < plancher) niveau else plancher + 0.01f * (niveau - plancher)
            return niveau > plancher + MARGE_DB
        }
    }

    private companion object {
        const val TAG = "NICO_OREILLE"
        const val PAS_MS = 30L

        /** Google rend son texte en 0,1 à 0,4 s ; il l'a commencé avant la fin du silence. */
        const val FINALE_MS = 1_200L

        /** Le temps laissé au téléphone pour retrouver un nom que Google a mal écrit. */
        const val VERIFIER_MS = 1_200L
        const val LOCALE_MS = 9_000L
        const val RATTRAPER_MS = 5_000L

        /** Entre deux relectures de la phrase en cours, sans Internet. */
        const val BROUILLON_MS = 250L
        const val BROUILLON_MIN = 16_000

        /** Une relecture plus longue retarderait la dernière, la seule qui compte. */
        const val BROUILLON_MAX_MS = 400L

        /** Le temps que le son du dernier mot arrive jusqu'ici. */
        const val APRES_LE_MOT_MS = 80L
        const val MARGE_DB = 4f
        val NOMS = listOf("talos", "jarvis")
    }
}
