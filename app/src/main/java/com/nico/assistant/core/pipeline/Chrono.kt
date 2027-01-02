package com.nico.assistant.core.pipeline

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Où passe le temps entre la fin d'une phrase et le premier son de la réponse. En millisecondes. */
data class TempsReponse(val ecoute: Long, val cerveau: Long, val voix: Long, val nomCerveau: String, val oreille: String = "") {
    val total: Long get() = ecoute + cerveau + voix
}

/**
 * Chronomètre d'un échange : fin de la parole → texte reconnu → premiers mots du cerveau →
 * premier son. Écrit dans le journal (`NICO_IA`) et affiché dans Réglages › Intelligence, pour
 * voir d'un coup d'œil ce qui ralentit.
 */
object Chrono {

    private const val TAG = "NICO_IA"
    private var finParole = 0L
    private var texte = 0L
    private var mots = 0L
    private var cerveau = ""
    private var oreille = ""

    private val _dernier = MutableStateFlow<TempsReponse?>(null)
    val dernier: StateFlow<TempsReponse?> = _dernier

    fun maintenant(): Long = SystemClock.elapsedRealtime()

    /**
     * @param fin instant estimé du dernier son de l'utilisateur
     * @param par qui a écrit la phrase
     */
    @Synchronized
    fun phraseReconnue(fin: Long, par: String = "Android") {
        texte = maintenant()
        oreille = par
        finParole = if (fin in 1..texte) fin else texte
        mots = 0L
    }

    @Synchronized
    fun premiersMots(nomCerveau: String) {
        if (texte == 0L || mots != 0L) return
        mots = maintenant()
        cerveau = nomCerveau
    }

    @Synchronized
    fun premierSon() {
        if (mots == 0L) return
        val t = TempsReponse(texte - finParole, mots - texte, maintenant() - mots, cerveau, oreille)
        texte = 0L
        mots = 0L
        _dernier.value = t
        Log.i(TAG, "Réponse en ${t.total} ms : écoute ${t.ecoute} (${t.oreille}), ${t.nomCerveau} ${t.cerveau}, voix ${t.voix}")
    }
}
