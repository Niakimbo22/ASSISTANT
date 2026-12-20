package com.nico.assistant.core.wake

import android.app.Activity
import android.os.Bundle

/**
 * Activité invisible : un geste sur la notification « Talos est en pause » suffit à relancer
 * l'écoute. Android exige qu'une activité soit visible au moment où le service reprend le
 * micro ; celle-ci l'est le temps d'une image, puis se ferme.
 */
class TalosStartActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TalosService.start(this)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
