package com.nico.assistant.core.ecoute

import com.nico.assistant.core.creation.Compositeur
import com.nico.assistant.core.moteur.Phrase
import com.nico.assistant.core.stt.FinDeParole

/**
 * A-t-il fini de parler ? Talos entend lui-même quand la voix s'arrête, sans attendre les mots : ceux
 * de Google arrivent une demi-seconde après. Logique pure : le temps est fourni par l'appelant.
 *
 * @param silenceMs le blanc qui termine une phrase entière
 */
class FinDePhrase(private val silenceMs: Long) {

    private var debutVoix = 0L
    private var derniereVoix = 0L
    private var dureeVoix = 0L
    private var dernierMot = 0L
    private var explique = false

    @Volatile
    var texte = ""
        private set

    /** Assez de voix pour que ce soit une phrase, pas une porte qui claque. */
    val aParle: Boolean get() = dureeVoix >= VOIX_MIN_MS

    /** Le dernier instant où il parlait : le point de départ du temps de réponse. */
    val finEstimee: Long get() = derniereVoix

    /** @param duree de ce morceau de son, en millisecondes */
    @Synchronized
    fun voix(presente: Boolean, duree: Long, t: Long) {
        if (!presente) return
        if (debutVoix == 0L) debutVoix = t
        derniereVoix = t
        dureeVoix += duree
    }

    @Synchronized
    fun mots(nouveau: String, t: Long) {
        if (nouveau.isBlank()) return
        val memes = Phrase.normer(nouveau) == Phrase.normer(texte)
        texte = nouveau
        if (memes) return
        dernierMot = t
        explique = Compositeur.explique(nouveau)
        // Une voix si douce que Talos ne l'entend pas, mais dont les mots arrivent : ils parlent pour elle.
        if (!aParle) {
            if (debutVoix == 0L) debutVoix = t
            dureeVoix = VOIX_MIN_MS
            derniereVoix = t
        }
    }

    fun silence(t: Long): Long = if (derniereVoix == 0L) 0L else t - derniereVoix

    /** Il s'est tu depuis un instant : on fait écrire la phrase, sans encore lui couper la parole. */
    fun peutPreparer(t: Long): Boolean = aParle && silence(t) >= PREPARER_MS

    @Synchronized
    fun estFinie(t: Long): Boolean {
        if (!aParle) return false
        // « Mets un minuteur de… » : il cherche ses mots. « Quand je te dis… » : il explique, avec des pauses.
        val attendu = if (explique || FinDeParole.enSuspens(texte)) silenceMs * 5 / 2 else silenceMs
        if (silence(t) >= attendu) return true
        // La télé ou des gens à côté : la voix ne s'arrête jamais, mais plus aucun mot n'est pour lui.
        return texte.isNotBlank() && t - dernierMot >= maxOf(BROUHAHA_MS, attendu * 2) || t - debutVoix >= TROP_LONG_MS
    }

    /** Ce n'était qu'un bruit : on attend toujours sa phrase. */
    @Synchronized
    fun oublier() {
        debutVoix = 0L
        derniereVoix = 0L
        dureeVoix = 0L
        dernierMot = 0L
        explique = false
        texte = ""
    }

    companion object {
        const val PREPARER_MS = 280L
        private const val VOIX_MIN_MS = 160L
        private const val BROUHAHA_MS = 4_000L

        /** Une explication tient largement dans une minute. */
        private const val TROP_LONG_MS = 60_000L
    }
}
