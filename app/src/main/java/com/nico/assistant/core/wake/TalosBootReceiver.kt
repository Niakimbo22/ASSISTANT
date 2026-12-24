package com.nico.assistant.core.wake

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.nico.assistant.prefs.Prefs

/**
 * Après un redémarrage ou une mise à jour de l'app, l'écoute permanente s'est arrêtée, et Android
 * interdit de rouvrir le micro sans fenêtre visible. Talos en ouvre une, invisible, s'il en a le
 * droit ; si l'écoute n'est pas repartie quelques secondes après, une notification le demande.
 */
class TalosBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (!Prefs(context).wakeEnabled) return
        val app = context.applicationContext
        if (!TalosService.ouvrirSansGeste(app)) return TalosService.postReactivateNotification(app)
        // Le temps de vérifier : sans ça, Android pourrait arrêter l'appli avant.
        val attente = goAsync()
        Handler(Looper.getMainLooper()).postDelayed({
            if (TalosService.status.value is TalosStatus.Off) TalosService.postReactivateNotification(app)
            attente?.finish()
        }, VERIFIER_MS)
    }

    private companion object {
        const val VERIFIER_MS = 6_000L
    }
}
