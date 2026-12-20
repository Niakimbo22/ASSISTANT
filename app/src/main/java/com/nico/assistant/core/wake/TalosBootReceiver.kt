package com.nico.assistant.core.wake

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.nico.assistant.prefs.Prefs

/**
 * Après un redémarrage ou une mise à jour de l'app, l'écoute permanente s'est arrêtée.
 * Android interdit de rouvrir le micro sans geste de l'utilisateur : on poste une
 * notification « Touche pour relancer », seulement si l'écoute était activée.
 */
class TalosBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> if (Prefs(context).wakeEnabled) {
                TalosService.postReactivateNotification(context)
            }
        }
    }
}
