package com.nico.assistant.core.wake

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.nico.assistant.core.interruption.DetecteurInterruption
import com.nico.assistant.core.interruption.DetecteurVoix
import com.nico.assistant.core.stt.SpeechManager
import com.nico.assistant.core.voix.MoteurPartage
import com.nico.assistant.core.voix.PartageMicro
import com.nico.assistant.core.voix.QuiParle
import com.nico.assistant.prefs.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.Random
import kotlin.math.sqrt

/** Une phrase à dire pendant la séance. [avecMot] : elle contient le mot d'activation. */
data class PhraseAApprendre(val texte: String, val consigne: String, val avecMot: Boolean = true)

/** Ce qu'a donné une phrase dite par l'utilisateur. */
sealed interface EssaiVoix {
    data object Compris : EssaiVoix

    /** Le mot n'a pas été reconnu : à redire. */
    data object MotAbsent : EssaiVoix
    data object RienEntendu : EssaiVoix
    data object MicroIndisponible : EssaiVoix
}

/**
 * La séance où Talos apprend une voix. Trois sortes de phrases, chacune son rôle :
 * - le mot seul, sur plusieurs tons : à quoi il ressemble dans cette bouche ;
 * - de longues phrases qui commencent par le mot : comment il s'enchaîne avec la suite, et tout
 *   le reste de la phrase montre la voix normale, qui ne doit pas le réveiller ;
 * - des phrases sans le mot : encore de la voix normale.
 *
 * L'audio reste en mémoire le temps du calcul, puis disparaît.
 */
class ApprentissageVoix(private val context: Context, private val mot: WakeWord) {

    private val positifs = mutableListOf<FloatArray>()
    private val negatifs = mutableListOf<FloatArray>()
    private val hasard = Random(7)

    /** Les phrases longues, pour apprendre qui parle : texte attendu et son. */
    private val longues = linkedMapOf<String, ShortArray>()

    /**
     * Écoute une phrase jusqu'au silence, puis en tire les exemples.
     * @param surNiveau volume du micro (0..1), pour animer l'écran
     */
    suspend fun ecouter(phrase: PhraseAApprendre, surNiveau: (Float) -> Unit): EssaiVoix = withContext(Dispatchers.Default) {
        val audio = try {
            enregistrer(surNiveau)
        } catch (e: SecurityException) {
            null
        } ?: return@withContext EssaiVoix.MicroIndisponible
        ensureActive()
        if (audio.isEmpty()) return@withContext EssaiVoix.RienEntendu
        // Même si le mot d'activation est mal passé, la phrase montre qui parle. Redite, elle remplace.
        if (phrase.texte.length > 30) longues[phrase.texte] = audio
        analyser(audio, phrase.avecMot)
    }

    private fun analyser(audio: ShortArray, avecMot: Boolean): EssaiVoix {
        val nouveauxPositifs = mutableListOf<FloatArray>()
        val nouveauxNegatifs = mutableListOf<FloatArray>()
        // La même phrase, plus loin et dans le bruit : elle vaudra aussi ailleurs qu'ici.
        for ((volume, bruit) in listOf(1f to 0f, 0.35f to 40f, 0.7f to 150f)) {
            val trames = passer(audio, volume, bruit)
            if (!avecMot) {
                nouveauxNegatifs += trames.filterIndexed { i, _ -> i % 3 == 0 }.map { it.second }
                continue
            }
            val sommet = trames.indices.maxByOrNull { trames[it].first } ?: return EssaiVoix.RienEntendu
            if (trames[sommet].first < SCORE_MIN) {
                if (volume == 1f) return EssaiVoix.MotAbsent else continue
            }
            for (i in (sommet - 1)..(sommet + 1)) trames.getOrNull(i)?.let { nouveauxPositifs += it.second }
            // Le mot est passé depuis plus d'une seconde et demie : ce n'est plus que la voix.
            for (i in sommet + 20 until trames.size step 3) nouveauxNegatifs += trames[i].second
        }
        positifs += nouveauxPositifs
        negatifs += nouveauxNegatifs
        return EssaiVoix.Compris
    }

    /** Fait passer l'audio dans le modèle : le score et la fenêtre d'embeddings de chaque trame. */
    private fun passer(audio: ShortArray, volume: Float, bruit: Float): List<Pair<Float, FloatArray>> =
        WakePipeline.load(context, mot).use { modele ->
            val bloc = ShortArray(WakePipeline.CHUNK)
            fun echantillon(i: Int): Short {
                val propre = if (i in audio.indices) audio[i] * volume else 0f
                return (propre + hasard.nextGaussian() * (bruit + 3)).toInt().coerceIn(-32768, 32767).toShort()
            }
            // Du silence avant : le modèle démarre avec des tampons vides, comme après une pause.
            val avance = WakePipeline.CHUNK * 20
            buildList {
                for (depart in -avance until audio.size step WakePipeline.CHUNK) {
                    for (i in bloc.indices) bloc[i] = echantillon(depart + i)
                    val score = modele.push(bloc)
                    if (depart >= 0) add(score to modele.fenetre())
                }
            }
        }

    /** Calcule et enregistre la voix apprise. À appeler une fois toutes les phrases dites. */
    suspend fun terminer(): Boolean = withContext(Dispatchers.Default) {
        if (positifs.size < 9) return@withContext false
        val signature = SignatureVoix.apprendre(positifs, negatifs + VoixApprise.autres(context))
        ensureActive()
        VoixApprise.enregistrer(context, mot, signature)
        true
    }

    /**
     * Apprend à reconnaître la personne, sur ses phrases longues, puis vérifie que le moteur
     * vocal accepte le son de Talos : sans ça, impossible de savoir qui parle.
     */
    suspend fun reconnaitreLaPersonne(): Boolean {
        if (!QuiParle.apprendre(context, longues.values.toList())) return false
        // Une phrase bafouillée ferait croire que le moteur refuse le son : une deuxième chance.
        var partage = PartageMicro.NON
        for ((texte, audio) in longues.entries.sortedByDescending { it.value.size }.take(2)) {
            partage = MoteurPartage.tester(context, audio, texte) { SpeechManager(context).buildIntent() }
            if (partage.possible) break
        }
        Prefs(context).run {
            partageMicro = partage.name
            echecsPartage = 0
            souciPartage = ""
        }
        return partage.possible
    }

    /** @return l'audio de la phrase, vide si personne n'a parlé, `null` si le micro est refusé */
    @SuppressLint("MissingPermission") // SecurityException gérée par l'appelant.
    private suspend fun enregistrer(surNiveau: (Float) -> Unit): ShortArray? = withContext(Dispatchers.Default) {
        val min = AudioRecord.getMinBufferSize(WakeEngine.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return@withContext null
        // La même source que l'écoute permanente : la voix apprise est celle qu'il entendra.
        val micro = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, WakeEngine.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, WakeEngine.SAMPLE_RATE / 2)
        )
        try {
            if (micro.state != AudioRecord.STATE_INITIALIZED) return@withContext null
            micro.startRecording()
            if (micro.recordingState != AudioRecord.RECORDSTATE_RECORDING) return@withContext null
            DetecteurVoix(context).use { voix ->
                val blocs = ArrayList<ShortArray>()
                var debut = -1
                var derniere = -1
                while (isActive) {
                    val bloc = ShortArray(DetecteurInterruption.TRAME)
                    var lus = 0
                    while (lus < bloc.size) {
                        val n = micro.read(bloc, lus, bloc.size - lus)
                        if (n <= 0) return@withContext null
                        lus += n
                    }
                    blocs += bloc
                    val trame = FloatArray(bloc.size) { bloc[it] / 32768f }
                    surNiveau((sqrt(trame.fold(0f) { s, x -> s + x * x } / trame.size) * 8f).coerceIn(0f, 1f))
                    if (voix.probabilite(trame) > 0.5f) {
                        if (debut < 0) debut = blocs.lastIndex
                        derniere = blocs.lastIndex
                    }
                    if (debut < 0 && blocs.size > ATTENTE_MAX) return@withContext ShortArray(0)
                    val fini = debut >= 0 && (blocs.lastIndex - derniere >= SILENCE_FIN || blocs.size - debut > DUREE_MAX)
                    if (fini) {
                        val utiles = blocs.subList((debut - 15).coerceAtLeast(0), blocs.size)
                        return@withContext ShortArray(utiles.size * bloc.size) { utiles[it / bloc.size][it % bloc.size] }
                    }
                }
                ShortArray(0)
            }
        } finally {
            surNiveau(0f)
            runCatching { micro.stop() }
            micro.release()
        }
    }

    companion object {
        /** En trames de 32 ms : 8 s pour commencer, 1 s de silence pour finir, 14 s au plus. */
        private const val ATTENTE_MAX = 250
        private const val SILENCE_FIN = 31
        private const val DUREE_MAX = 440

        /** Sous ce score, même le modèle général n'a pas du tout reconnu le mot. */
        private const val SCORE_MIN = 0.08f

        fun phrases(mot: String): List<PhraseAApprendre> = listOf(
            PhraseAApprendre("« $mot »", "Normalement, comme si tu lui parlais."),
            PhraseAApprendre("« $mot, mets un minuteur de dix minutes et lance ma playlist. »", "D'une traite, sans pause."),
            PhraseAApprendre("« $mot »", "Plus vite."),
            PhraseAApprendre("« $mot, il va faire quel temps demain en fin d'après-midi ? »", "Comme tu le demanderais vraiment."),
            PhraseAApprendre("« $mot »", "Tout doucement, comme la nuit."),
            PhraseAApprendre("« $mot, envoie un message à maman pour lui dire que j'arrive. »", "Pose le téléphone et recule d'un mètre."),
            PhraseAApprendre("« $mot ! »", "Plus fort, comme si tu l'appelais d'une autre pièce."),
            PhraseAApprendre("« Hier soir j'ai regardé un film avec des potes, c'était franchement pas mal. »", "Sans dire son nom : il apprend ta voix normale.", avecMot = false),
            PhraseAApprendre("« $mot, rappelle-moi d'acheter du pain en rentrant ce soir. »", "D'une voix un peu fatiguée."),
            PhraseAApprendre("« Demain je prends le bus de huit heures, et après on mange ensemble à midi. »", "Sans dire son nom, encore une fois.", avecMot = false),
            PhraseAApprendre("« $mot »", "Une dernière fois, naturellement.")
        )
    }
}
