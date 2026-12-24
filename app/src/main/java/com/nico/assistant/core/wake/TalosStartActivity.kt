package com.nico.assistant.core.wake

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/**
 * Activité invisible qui relance l'écoute. Android exige qu'une fenêtre soit visible au moment où
 * le service reprend le micro : celle-ci le demande une fois affichée, puis se ferme. Ouverte par
 * la notification « Talos est en pause », ou toute seule après une mise à jour.
 */
class TalosStartActivity : Activity() {

    private val fil = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Écran éteint, elle ne s'affichera pas : qu'elle ne surgisse pas des heures plus tard.
        fil.postDelayed(::fermer, ATTENTE_MAX_MS)
    }

    override fun onResume() {
        super.onResume()
        TalosService.reparer(this)
        fil.postDelayed(::fermer, VISIBLE_MS)
    }

    override fun onDestroy() {
        fil.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun fermer() {
        if (isFinishing) return
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private companion object {
        /** Le temps que le service passe au premier plan. */
        const val VISIBLE_MS = 400L
        const val ATTENTE_MAX_MS = 5_000L
    }
}
