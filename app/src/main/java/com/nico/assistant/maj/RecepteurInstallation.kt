package com.nico.assistant.maj

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat

/**
 * Réponses de l'installateur système à la session ouverte par
 * [confierAInstallateur] : demande de confirmation, puis résultat.
 */
class RecepteurInstallation : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        PiloteMiseAJour.lier(context)
        when (val statut = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmation = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                PiloteMiseAJour.confirmationRequise(confirmation)
            }
            PackageInstaller.STATUS_SUCCESS -> PiloteMiseAJour.installationReussie()
            else -> PiloteMiseAJour.installationEchouee(statut)
        }
    }
}
