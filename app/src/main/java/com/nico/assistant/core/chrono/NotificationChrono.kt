package com.nico.assistant.core.chrono

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import com.nico.assistant.R
import com.nico.assistant.core.wake.TalosService

/** La notification discrète qui compte tant que le chrono tourne. */
internal object NotificationChrono {

    private const val CANAL = "chrono"
    const val ID = 4201

    fun actualiser(context: Context, chrono: Chronometre) {
        val gestionnaire = context.getSystemService(NotificationManager::class.java) ?: return
        if (chrono.etat != Chronometre.Etat.EN_COURS) {
            gestionnaire.cancel(ID)
            return
        }
        if (!TalosService.canNotify(context)) return
        gestionnaire.createNotificationChannel(
            NotificationChannel(CANAL, "Chronomètre", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
                setSound(null, null)
            }
        )
        val notification = NotificationCompat.Builder(context, CANAL)
            .setSmallIcon(R.drawable.ic_stat_talos)
            .setContentTitle("Chrono en cours")
            .setWhen(System.currentTimeMillis() - chrono.ecoule())
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .build()
        gestionnaire.notify(ID, notification)
    }
}
