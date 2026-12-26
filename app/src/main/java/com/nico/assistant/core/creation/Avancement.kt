package com.nico.assistant.core.creation

import com.nico.assistant.core.matching.TextNormalizer
import com.nico.assistant.core.moteur.Phrase
import com.nico.assistant.core.moteur.Quantites
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Où en est vraiment le cerveau. Il ne dit rien tant qu'il réfléchit, puis son plan arrive d'un coup. */
enum class Phase { REFLEXION, ECRITURE, REPRISE, VERIFICATION, APPROFONDIR, SECOURS }

/** @param faites les étapes passées, dans l'ordre */
data class Progres(val faites: List<String>, val enCours: String)

/**
 * Ce que Talos montre pendant qu'il réfléchit à un raccourci. Les étapes parlent de la demande
 * elle-même (ses heures, sa question, la météo…) et suivent la réflexion demandée au cerveau ;
 * la fin, elle, attend les vrais signaux : le plan qui s'écrit, puis sa vérification.
 */
class Avancement(private val lignes: List<String>, private val phase: StateFlow<Phase>, private val vite: Boolean = false) {

    fun flux(): Flow<Progres> = channelFlow {
        val faites = mutableListOf<String>()
        var enCours = lignes.first()
        suspend fun passer(suivante: String) {
            if (suivante == enCours) return
            faites += enCours
            enCours = suivante
            send(Progres(faites.toList(), enCours))
        }
        send(Progres(emptyList(), enCours))
        val rythme = launch {
            lignes.drop(1).forEachIndexed { i, ligne ->
                delay(if (vite) VITE_MS + i * RALENTI_MS / 2 else RYTHME_MS + i * RALENTI_MS)
                passer(ligne)
            }
            delay(LONG_MS)
            passer(LONG)
        }
        phase.first { it != Phase.REFLEXION }
        rythme.cancel()
        phase.collect {
            when (it) {
                Phase.REFLEXION -> Unit
                Phase.ECRITURE -> passer(ECRIT)
                Phase.REPRISE -> passer(REPREND)
                Phase.VERIFICATION -> passer(VERIFIE)
                Phase.APPROFONDIR -> passer(APPROFONDIT)
                Phase.SECOURS -> passer(SECOURT)
            }
        }
    }

    companion object {
        /** Chaque étape dure un peu plus que la précédente : la dernière tombe vers vingt secondes. */
        private const val RYTHME_MS = 2_200L
        private const val RALENTI_MS = 700L
        private const val VITE_MS = 700L
        private const val LONG_MS = 12_000L

        const val ECRIT = "J'écris ton réflexe"
        const val REPREND = "Je corrige ce que je viens d'écrire"
        const val VERIFIE = "Je vérifie chaque étape"
        const val APPROFONDIT = "C'est subtil, j'y réfléchis mieux"
        const val SECOURT = "Je m'y prends autrement"
        const val LONG = "C'est plus long que d'habitude, je continue"

        fun de(demande: Demande, phase: MutableStateFlow<Phase>) = Avancement(lignes(demande), phase, demande.vite)

        /** Les étapes de cette demande-là, de quatre à sept. */
        fun lignes(demande: Demande): List<String> {
            val n = Phrase.normer(demande.texte)
            fun parle(mots: String) = Regex("\\b(?:$mots)\\b").containsMatchIn(n)
            val heures = heures(n)
            val reponse = demande.question != null
            val sujets = listOfNotNull(
                when {
                    heures.size > 1 -> "Je note les heures : ${heures.dropLast(1).joinToString(", ")} et ${heures.last()}"
                    heures.size == 1 -> "Je note l'heure : ${heures.single()}"
                    else -> null
                },
                "Je prépare la question à te poser".takeIf { parle("demande|demander|demandes") },
                "Je note les jours".takeIf { parle("semaine|week end|weekend|lundi|mardi|mercredi|jeudi|vendredi|samedi|dimanche|tous les jours") },
                "Je prévois de regarder la météo".takeIf { parle("meteo|pleut|pluie|parapluie|neige|temperature|froid|chaud") },
                "Je pense à ta musique".takeIf { parle("musique|chanson|playlist|deezer|spotify") },
                "Je prépare l'appel".takeIf { parle("appelle|appeler|telephone a") },
                "Je prépare le message".takeIf { parle("message|sms|whatsapp|ecris|envoie") },
                "Je règle le son".takeIf { parle("son|volume|silencieux|muet") },
                "Je cherche l'appli à ouvrir".takeIf { parle("ouvre|ouvrir|lance l appli") },
                "Je regarde les réglages à changer".takeIf { parle("wi fi|wifi|bluetooth|mode avion|economie|economiseur|mode sombre|localisation|donnees mobiles|nfc|partage de connexion") },
                "Je pense à la lumière".takeIf { parle("lampe|luminosite|lumiere") }
            ).take(3)
            val cas = parle("si|sinon|selon|en fonction|ou|soit|sauf|depend")
            return buildList {
                add(if (reponse) "Je lis ta réponse" else if (demande.actuel != null) "Je relis ton réflexe" else "Je relis ce que tu m'as dit")
                if (demande.actuel != null) add("Je cherche ce qui doit changer") else if (!reponse) add("Je cherche la phrase que tu me diras")
                addAll(sujets)
                if (cas) add("Je sépare chaque cas")
                add(if (cas) "Je joue la scène pour chaque cas" else "Je joue la scène du début à la fin")
            }
        }

        /** « 7h30 », « 7 heures » → « 7 h 30 », « 7 h » : comme il les a dites. */
        internal fun heures(norme: String): List<String> =
            Regex("\\b(\\d{1,2}) h(?:eures?)?(?: (\\d{2})\\b)?").findAll(TextNormalizer.wordsToDigits(norme)).mapNotNull { m ->
                val h = m.groupValues[1].toInt()
                val min = m.groupValues[2].toIntOrNull() ?: 0
                if (h > 23 || min > 59) null else Quantites.direHeure(h * 60 + min)
            }.distinct().take(3).toList()
    }
}
