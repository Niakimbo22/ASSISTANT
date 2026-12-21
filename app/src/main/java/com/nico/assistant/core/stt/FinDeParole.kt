package com.nico.assistant.core.stt

/** Temps de silence avant de considérer la phrase finie. */
enum class Reactivite(val titre: String, val silenceMs: Long?) {
    RAPIDE("Rapide", 700),
    NORMALE("Normale", 1_100),

    /** Le réglage d'origine : c'est le moteur vocal d'Android qui décide seul. */
    PATIENTE("Patiente", null);

    companion object {
        fun de(nom: String?): Reactivite = entries.firstOrNull { it.name == nom } ?: RAPIDE
    }
}

/**
 * Décide que l'utilisateur a fini de parler, sans attendre la longue marge du moteur vocal
 * d'Android (souvent 1,5 à 2 s) : plus aucun mot nouveau, et le niveau du micro est retombé
 * au bruit de fond. Logique pure : le temps est fourni par l'appelant.
 */
class FinDeParole(private val silenceMs: Long) {

    private var texte = ""
    private var dernierMot = 0L
    private var derniereVoix = 0L
    private var plancher = Float.NaN

    /** Dernier instant où quelque chose a été dit : le point de départ du temps de réponse. */
    val finEstimee: Long get() = maxOf(dernierMot, derniereVoix)

    val dernierTexte: String get() = texte

    fun partiel(nouveau: String, t: Long) {
        if (nouveau.isNotBlank() && nouveau != texte) {
            texte = nouveau
            dernierMot = t
        }
    }

    fun niveau(rms: Float, t: Long) {
        if (!rms.isFinite()) return
        plancher = when {
            plancher.isNaN() || rms < plancher -> rms
            // Le bruit de fond peut monter : le plancher le suit doucement.
            else -> plancher + 0.01f * (rms - plancher)
        }
        if (rms > plancher + MARGE_DB) derniereVoix = t
    }

    fun estFinie(t: Long): Boolean {
        if (texte.isBlank()) return false
        // Dans le bruit, le niveau ne retombe jamais : les mots seuls finissent par trancher.
        if (t - dernierMot >= silenceMs * 5 / 2) return true
        return t - finEstimee >= silenceMs
    }

    private companion object {
        const val MARGE_DB = 4f
    }
}
