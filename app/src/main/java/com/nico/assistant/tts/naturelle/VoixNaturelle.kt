package com.nico.assistant.tts.naturelle

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.util.Log
import com.nico.assistant.core.pipeline.Chrono
import com.nico.assistant.tts.FocusVoix
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * La voix naturelle de Talos. Le texte est découpé en phrases : la première se joue pendant
 * que les suivantes se calculent, pour répondre vite. [dire] coupe ce qui précède, comme
 * `QUEUE_FLUSH` de la synthèse Android ; [ajouter] enchaîne, comme `QUEUE_ADD`.
 */
object VoixNaturelle {

    private const val TAG = "NICO_VOIX"
    private const val GARDE_MS = 10 * 60_000L
    private const val ETAPES = 8
    private const val ETAPES_VITE = 5

    /** Retard supposé du son quand Android ne donne pas l'heure exacte de sortie. */
    private const val RETARD_MS = 150
    private const val FIN_MS = 150L

    /** Après une réponse, il en vient souvent une autre tout de suite. */
    private const val CALME_MS = 4_000L

    /** Le temps laissé à la phrase qui suit un « Oui. » pour arriver : un quart de seconde. */
    private const val ATTENTE_TOURS = 10
    private const val ATTENTE_PAS_MS = 25L

    /** Sans horodatage d'Android, [joue] n'atteint jamais la fin : passé ce retard, elle est forcément dite. */
    private const val RETARD_MAX_NS = 400_000_000L

    /** Le retard d'une sortie Bluetooth lente, et un peu plus. */
    private const val MARGE_FIN_NS = 1_500_000_000L

    /** Rien n'est sorti depuis tout ce temps : la voix d'Android prend le relais. */
    private const val BLOCAGE_NS = 5_000_000_000L

    /**
     * Silence joué après le dernier mot. Certaines sorties (Bluetooth surtout) se disent finies
     * avant que le son soit sorti : ce qui se perd alors est ce silence, pas la fin de la phrase.
     */
    private const val QUEUE_MS = 350

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val verrou = Mutex()
    private var moteur: MoteurSupertonic? = null
    private var style: Pair<VoixSupertonic, StyleVoix>? = null
    @Volatile
    private var liberation: Job? = null

    /** Le modèle chargé finira-t-il par être rendu ? Pour les tests. */
    internal val liberationProgrammee: Boolean get() = liberation?.isActive == true

    /** La prise de parole à laquelle on peut encore ajouter des phrases. */
    private var lecture: Lecture? = null

    /** Celle qu'on entend (elle peut être déjà close, et finir de se jouer). */
    @Volatile
    private var audible: Lecture? = null
    private val niveaux = NiveauxJoues()
    private val son = SonJoue()

    /** Il se tait le temps de savoir si on lui parle ; sa phrase l'attend. */
    @Volatile
    private var enPause = false

    /** Le temps passé en pause depuis le début de la prise de parole : il ne compte pas comme du son. */
    private var pauses = 0L
    private var debutPause = 0L

    private val _erreur = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** Dernière raison d'un repli sur la voix d'Android, affichée dans les réglages ; `null` si tout va bien. */
    val erreur: kotlinx.coroutines.flow.StateFlow<String?> = _erreur

    /** Combien de morceaux de cette prise de parole ont commencé à se jouer : pour suivre une longue lecture. */
    val entames = kotlinx.coroutines.flow.MutableStateFlow(0)

    /** Vrai du début du calcul à la dernière milliseconde jouée. */
    @Volatile
    var parle: Boolean = false
        private set

    fun estDisponible(context: Context): Boolean = ModeleVoix.estPret(context)

    /**
     * Une prise de parole : des phrases qui arrivent au fil de l'eau, dites à la suite. Elle
     * reste ouverte (micro fermé, donc) jusqu'à [finir], même si la phrase suivante tarde.
     */
    private class Lecture(val surEchec: (String) -> Unit, val groupee: Boolean) {
        val phrases = Channel<String>(Channel.UNLIMITED)

        /** Phrases reçues mais pas encore jouées, à confier à la voix de secours en cas de panne. */
        val restantes = ConcurrentLinkedQueue<String>()
        var job: Job? = null

        @Volatile
        var piste: AudioTrack? = null

        @Volatile
        var enPanne = false

        /** Quand le son a commencé, et où finit le dernier mot : après, ce n'est plus que du silence. */
        @Volatile
        var debut = 0L

        @Volatile
        var finParole = Long.MAX_VALUE

        /** Ce qui se joue : ces phrases, à partir de cet échantillon, sur cette durée. */
        @Volatile
        var souffle: Triple<List<String>, Long, Int>? = null
    }

    /** Coupe ce qui est en cours et dit [texte]. */
    fun dire(context: Context, texte: String, voix: VoixSupertonic, vitesse: Float, surEchec: (String) -> Unit) {
        // Le focus reste pris d'une phrase à l'autre : la musique ne remonte pas entre les deux.
        if (texte.isBlank()) return arreter()
        taire()
        ajouter(context, texte, voix, vitesse, surEchec = surEchec)
        finir()
    }

    /**
     * Ajoute [texte] à la suite, en ouvrant une prise de parole si besoin.
     *
     * @param surEchec appelé si la voix naturelle n'a pas pu parler (modèle abîmé, mémoire), avec
     * tout ce qui n'a pas été dit : l'appelant se rabat alors sur la synthèse Android.
     * @param groupee les phrases en attente se disent d'un même souffle ; faux pour suivre une
     * lecture ligne par ligne avec [entames]
     */
    @Synchronized
    fun ajouter(context: Context, texte: String, voix: VoixSupertonic, vitesse: Float, groupee: Boolean = true, surEchec: (String) -> Unit) {
        if (texte.isBlank()) return
        val l = lecture ?: ouvrir(context.applicationContext, voix, vitesse, groupee, surEchec)
        if (l.enPanne) return surEchec(texte)
        TexteSupertonic.morceaux(texte).forEach {
            l.restantes += it
            l.phrases.trySend(it)
        }
    }

    /** Plus rien à ajouter : la lecture se termine d'elle-même. */
    @Synchronized
    fun finir() {
        lecture?.phrases?.close()
        lecture = null
    }

    private fun ouvrir(app: Context, voix: VoixSupertonic, vitesse: Float, groupee: Boolean, surEchec: (String) -> Unit): Lecture {
        // Une prise de parole terminée mais encore audible ne se mélange pas à la nouvelle.
        audible?.let(::couper)
        val l = Lecture(surEchec, groupee)
        lecture = l
        audible = l
        parle = true
        enPause = false
        pauses = 0L
        entames.value = 0
        FocusVoix.prendre(app, this)
        l.job = scope.launch {
            try {
                lire(l, app, voix, vitesse)
                _erreur.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Coupé pendant une écriture : l'erreur vient de la coupure, la voix de secours ne doit pas prendre le relais.
                if (!isActive) throw CancellationException("Coupé")
                Log.e(TAG, "Voix naturelle indisponible", e)
                _erreur.value = if (e is OutOfMemoryError) "Pas assez de mémoire libre sur le téléphone." else "Si ça revient, supprime la voix et retélécharge-la."
                l.enPanne = true
                val reste = generateSequence { l.restantes.poll() }.joinToString(" ")
                if (reste.isNotBlank()) surEchec(reste)
            } finally {
                val p = l.piste
                l.piste = null
                // Coupée, elle s'éteint en un instant avant de rendre la sortie audio.
                if (p != null && !isActive) withContext(NonCancellable) { delay(FONDU_MS + 30) }
                p?.let { runCatching { it.pause(); it.flush() }; runCatching { it.release() } }
                synchronized(this@VoixNaturelle) {
                    // Une lecture coupée ne doit pas annoncer la fin de la suivante.
                    if (audible === l) {
                        audible = null
                        parle = false
                        FocusVoix.rendre(this@VoixNaturelle)
                        preparerAttente(app, voix, vitesse)
                    }
                }
                garder()
            }
        }
        return l
    }

    private suspend fun lire(l: Lecture, app: Context, voix: VoixSupertonic, vitesse: Float) = coroutineScope {
        val (m, s) = preparer(app, voix)
        val ondes = Channel<Pair<List<String>, FloatArray>>(capacity = 2)
        // Le calcul avance pendant que la lecture joue le morceau précédent.
        launch(Dispatchers.Default) {
            try {
                var premier = true
                while (true) {
                    val souffle = souffle(l, premier) ?: break
                    // La première phrase fixe le temps de réaction : un peu moins de passes de finition.
                    val etapes = if (premier) ETAPES_VITE else ETAPES
                    premier = false
                    ondes.send(souffle to Rythme.rogner(m.synthetiser(souffle.joinToString(" "), s, vitesse = 1.05f * vitesse, etapes = etapes), m.frequence))
                }
            } finally {
                ondes.close()
            }
        }
        val p = piste(m.frequence).also { l.piste = it }
        niveaux.vider(m.frequence)
        son.vider(m.frequence)
        // Un peu de silence avant de lancer la piste : le temps que la sortie audio (Bluetooth
        // surtout) s'ouvre, sinon le premier mot passe à la trappe.
        ecrire(p, FloatArray(m.frequence * 15 / 100))
        // « Je réfléchis. » : il finit sa phrase avant de répondre.
        ClipsAttente.attendreLaFin()
        if (!enPause) p.play()
        val debut = System.nanoTime()
        l.debut = debut
        var avant: String? = null
        for ((souffle, onde) in ondes) {
            avant?.let { ecrire(p, FloatArray(m.frequence * Rythme.pauseApres(it) / 1000)) } ?: Chrono.premierSon()
            avant = souffle.last()
            entames.value += souffle.size
            l.souffle = Triple(souffle, niveaux.ecrits, onde.size)
            ecrire(p, onde)
            souffle.forEach(l.restantes::remove)
        }
        l.finParole = niveaux.ecrits
        ecrire(p, FloatArray(m.frequence * QUEUE_MS / 1000))
        // Laisser la fin sortir vraiment du haut-parleur avant d'annoncer le silence. La position
        // donnée par Android peut être en avance : le son dure au moins sa propre durée.
        while (enPause) delay(20)
        val fin = finAuPlusTot(debut, niveaux.ecrits, m.frequence) + pauses
        // Sans horodatage d'Android, [joue] reste 150 ms en retard et n'atteint jamais la fin :
        // sans limite, Talos se croirait toujours en train de parler et ignorerait son nom.
        val limite = maxOf(fin, System.nanoTime() + p.bufferSizeInFrames * 1_000_000_000L / m.frequence) + MARGE_FIN_NS
        val deja = pauses
        while (isActive && (enPause || finEnAttente(System.nanoTime() - (pauses - deja), joue(p), niveaux.ecrits, fin, limite))) delay(20)
        delay(FIN_MS)
    }

    /**
     * Ce qui se calcule d'un coup. Dites une par une, les phrases d'une réponse changeaient de ton et
     * de débit à chaque point : celles qui attendent déjà se disent ensemble. La première part seule,
     * pour répondre vite, sauf un « Oui. » qui sonnerait haché tout seul.
     * @return `null` quand il n'y a plus rien à dire
     */
    private suspend fun souffle(l: Lecture, premier: Boolean): List<String>? {
        val phrases = mutableListOf(l.phrases.receiveCatching().getOrNull() ?: return null)
        if (!l.groupee) return phrases
        if (premier) {
            var tours = if (phrases[0].length < Rythme.TROP_COURT) ATTENTE_TOURS else 0
            while (tours-- > 0) {
                val suite = l.phrases.tryReceive()
                suite.getOrNull()?.let { return phrases + it }
                if (suite.isClosed) break
                delay(ATTENTE_PAS_MS)
            }
            return phrases
        }
        while (phrases.sumOf { it.length + 1 } < Rythme.SOUFFLE) phrases += l.phrases.tryReceive().getOrNull() ?: break
        return phrases
    }

    /** Un son commencé à [debut] (ns) ne peut pas être fini avant d'avoir duré ses [echantillons]. */
    internal fun finAuPlusTot(debut: Long, echantillons: Long, frequence: Int): Long =
        debut + echantillons * 1_000_000_000L / frequence

    /** Faut-il encore attendre ? Oui tant que tout n'est pas joué, jamais après [limite]. */
    internal fun finEnAttente(maintenant: Long, joues: Long, ecrits: Long, fin: Long, limite: Long): Boolean =
        maintenant < limite && (joues < ecrits || maintenant < fin)

    /** Son dernier mot est sorti du haut-parleur : on peut déjà lui répondre, il ne reste que du silence à jouer. */
    fun dernierMotDit(): Boolean {
        val l = audible ?: return true
        val p = l.piste ?: return false
        if (enPause || l.finParole == Long.MAX_VALUE) return false
        return System.nanoTime() >= finAuPlusTot(l.debut, l.finParole, p.sampleRate) + pauses && runCatching { joue(p) >= l.finParole }.getOrDefault(false)
    }

    /** Tout ce qu'on lui a confié est dit, même si la suite peut encore arriver. */
    fun aToutDit(): Boolean {
        val l = audible ?: return true
        val p = l.piste ?: return false
        if (enPause || l.restantes.isNotEmpty() || l.debut == 0L) return false
        return runCatching { joue(p) >= niveaux.ecrits }.getOrDefault(true) || System.nanoTime() > finAuPlusTot(l.debut, niveaux.ecrits, p.sampleRate) + pauses + RETARD_MAX_NS
    }

    /** Écrit par petits blocs, sans jamais bloquer : une coupure se fait aussitôt, et une sortie audio figée se remarque. */
    private suspend fun ecrire(p: AudioTrack, onde: FloatArray) {
        val bloc = p.sampleRate / 25
        var i = 0
        var avance = System.nanoTime()
        while (i < onde.size) {
            currentCoroutineContext().ensureActive()
            val n = p.write(onde, i, minOf(bloc, onde.size - i), AudioTrack.WRITE_NON_BLOCKING)
            if (n < 0) throw IllegalStateException("AudioTrack : erreur $n")
            // Tampon plein : on attend qu'un bout soit joué. Piste en pause : l'annulation arrive juste après.
            if (n == 0) {
                if (enPause) avance = System.nanoTime()
                check(System.nanoTime() - avance < BLOCAGE_NS) { "La sortie audio ne joue plus" }
                delay(10)
                continue
            }
            avance = System.nanoTime()
            niveaux.ajouter(onde, i, n)
            son.ajouter(onde, i, n)
            i += n
        }
    }

    /** Se tait aussitôt, ou reprend exactement où il en était. */
    @Synchronized
    fun pauser(oui: Boolean) {
        if (oui == enPause || oui && audible == null) return
        enPause = oui
        if (oui) debutPause = System.nanoTime() else pauses += System.nanoTime() - debutPause
        audible?.piste?.let { runCatching { if (oui) it.pause() else it.play() } }
    }

    /** Ce qui n'a pas encore été dit, phrase coupée comprise. */
    @Synchronized
    fun reste(): List<String> {
        val l = audible ?: return emptyList()
        val (phrases, debut, taille) = l.souffle ?: return l.restantes.toList()
        val joue = l.piste?.let { runCatching { joue(it) }.getOrNull() } ?: debut
        return aRedire(l.restantes.toList(), phrases, (joue - debut).toFloat() / taille)
    }

    /**
     * Plusieurs phrases se calculent d'un coup : celles déjà entendues ne se redisent pas.
     * @param part ce qui a été joué de [souffle], de 0 à 1
     */
    internal fun aRedire(restantes: List<String>, souffle: List<String>, part: Float): List<String> {
        if (restantes.take(souffle.size) != souffle) return restantes
        val total = souffle.sumOf { it.length }
        var fin = 0
        return restantes.drop(souffle.count { p -> fin += p.length; fin <= part * total + 3 })
    }

    /**
     * Remplit [trame] avec ce que joue le haut-parleur en ce moment, à 16 kHz.
     * @return faux si Talos ne parle pas avec cette voix
     */
    fun sonJoue(trame: FloatArray): Boolean {
        val p = audible?.piste ?: return false
        if (enPause) trame.fill(0f) else son.extraire(runCatching { joue(p) }.getOrDefault(0L), trame)
        return true
    }

    /** Tait Talos immédiatement. */
    @Synchronized
    fun arreter() {
        taire()
        FocusVoix.rendre(this)
    }

    private fun taire() {
        lecture = null
        enPause = false
        audible?.let(::couper)
        audible = null
        parle = false
    }

    private fun couper(l: Lecture) {
        l.phrases.close()
        l.piste?.fondre()
        l.job?.cancel()
    }

    /**
     * Volume (0..1) de ce que le haut-parleur joue en ce moment, au plus fort des [fenetreMs]
     * dernières millisecondes : pour distinguer l'écho de Talos d'une vraie voix.
     */
    fun volumeJoue(fenetreMs: Int = 300): Float {
        val p = audible?.piste ?: return 0f
        return niveaux.maximum(runCatching { joue(p) }.getOrDefault(0L), fenetreMs)
    }

    /**
     * L'échantillon qui sort du haut-parleur en ce moment. La position de lecture d'Android est en
     * avance sur le son réel (le Bluetooth plus encore) : sans cette correction, l'écho de Talos
     * passait pour une voix et il se coupait lui-même.
     */
    private fun joue(p: AudioTrack): Long {
        val t = AudioTimestamp()
        if (runCatching { p.getTimestamp(t) }.getOrDefault(false) && t.nanoTime > 0) {
            val depuis = (System.nanoTime() - t.nanoTime).coerceAtLeast(0L)
            return minOf(t.framePosition + depuis * p.sampleRate / 1_000_000_000L, p.playbackHeadPosition.toLong())
        }
        return (p.playbackHeadPosition - p.sampleRate * RETARD_MS / 1000).coerceAtLeast(0).toLong()
    }

    /** Charge le modèle à l'avance (ouverture de la carte d'écoute) : la réponse part plus vite. */
    fun prechauffer(context: Context, voix: VoixSupertonic) {
        val app = context.applicationContext
        if (!estDisponible(app)) return
        scope.launch {
            runCatching { preparer(app, voix) }
            // Sans cela, un modèle chargé sans que Talos parle ensuite restait en mémoire.
            garder()
        }
    }

    private suspend fun preparer(app: Context, voix: VoixSupertonic): Pair<MoteurSupertonic, StyleVoix> = verrou.withLock {
        liberation?.cancel()
        // Les modèles sont dans le sous-dossier onnx/ : c'était la cause de la voix robotique
        // du build 39 (fichiers introuvables → repli silencieux sur la voix d'Android).
        val m = moteur ?: MoteurSupertonic(ModeleVoix.dossierModele(app)).also {
            moteur = it
            Log.i(TAG, "Voix naturelle chargée")
        }
        val s = style?.takeIf { it.first == voix }?.second
            ?: MoteurSupertonic.lireStyle(ModeleVoix.fichierStyle(app, voix)).also { style = voix to it }
        m to s
    }

    private fun piste(frequence: Int): AudioTrack {
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setSampleRate(frequence)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val minimum = AudioTrack.getMinBufferSize(frequence, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(minimum * 4, frequence * 4 / 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    /** Le modèle occupe ~400 Mo : libéré après quelques minutes sans parler. */
    @Synchronized
    private fun garder() {
        liberation?.cancel()
        liberation = scope.launch {
            delay(GARDE_MS)
            liberer()
        }
    }

    /** Une fois tranquille, il prépare ses petites phrases d'attente : elles doivent partir à l'instant voulu. */
    private fun preparerAttente(app: Context, voix: VoixSupertonic, vitesse: Float) {
        scope.launch {
            delay(CALME_MS)
            runCatching {
                // Une par une : une réponse qui arrive n'attend pas après elles.
                for (texte in ClipsAttente.manquantes(app, voix, vitesse)) verrou.withLock {
                    val m = moteur
                    val s = style?.takeIf { it.first == voix }?.second
                    if (parle || m == null || s == null) return@launch
                    ClipsAttente.preparer(app, texte, m, s, voix, vitesse)
                }
            }.onFailure { Log.w(TAG, "Phrases d'attente", it) }
        }
    }

    fun liberer() {
        scope.launch {
            verrou.withLock {
                moteur?.close()
                moteur = null
                style = null
            }
        }
    }
}
