package com.nico.assistant.core.chrono

import android.content.Context
import android.content.SharedPreferences
import com.nico.assistant.core.moteur.Quantites

/**
 * Le chronomètre, gardé sur le téléphone : il survit à l'arrêt de l'appli. Il suit l'heure du
 * téléphone, seule à traverser aussi un redémarrage.
 */
class Chronometre(private val prefs: SharedPreferences, private val maintenant: () -> Long) {

    enum class Etat { ARRETE, EN_COURS, EN_PAUSE }

    val etat: Etat
        get() = when {
            prefs.contains(DEPART) -> Etat.EN_COURS
            prefs.contains(CUMUL) -> Etat.EN_PAUSE
            else -> Etat.ARRETE
        }

    /** Temps compté, en millisecondes. */
    fun ecoule(): Long {
        val cumul = prefs.getLong(CUMUL, 0)
        if (etat != Etat.EN_COURS) return cumul
        // Une heure du téléphone reculée ne donne jamais un temps négatif.
        return cumul + (maintenant() - prefs.getLong(DEPART, 0)).coerceAtLeast(0)
    }

    fun demarrer() {
        prefs.edit().putLong(CUMUL, 0).putLong(DEPART, maintenant()).apply()
    }

    fun pause() {
        if (etat == Etat.EN_COURS) prefs.edit().putLong(CUMUL, ecoule()).remove(DEPART).apply()
    }

    fun reprendre() {
        if (etat == Etat.EN_PAUSE) prefs.edit().putLong(DEPART, maintenant()).apply()
    }

    fun effacer() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val FICHIER = "chronometre"
        private const val DEPART = "depart"
        private const val CUMUL = "cumul"

        fun de(context: Context, maintenant: () -> Long = System::currentTimeMillis) =
            Chronometre(context.getSharedPreferences(FICHIER, Context.MODE_PRIVATE), maintenant)

        /** « 2 minutes 13 » ; au-delà d'une heure, les secondes ne comptent plus. */
        fun dire(millis: Long): String {
            val secondes = (millis / 1000).toInt()
            if (secondes <= 0) return "0 seconde"
            if (secondes < 3600) return Quantites.dire(secondes)
            val heures = Quantites.dire(secondes - secondes % 3600)
            val minutes = secondes % 3600 / 60
            return if (minutes == 0) heures else "$heures ${Quantites.dire(minutes * 60)}"
        }
    }
}
