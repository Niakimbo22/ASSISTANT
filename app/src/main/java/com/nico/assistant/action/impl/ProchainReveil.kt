package com.nico.assistant.action.impl

import android.app.AlarmManager
import android.content.Context
import com.nico.assistant.core.moteur.Quantites
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Le prochain réveil tel qu'Android l'annonce, quelle que soit l'appli d'horloge. Sans Internet ni autorisation. */
object ProchainReveil {

    fun dire(context: Context): String = phrase(
        context.getSystemService(AlarmManager::class.java)?.nextAlarmClock?.triggerTime?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()) },
        ZonedDateTime.now()
    )

    internal fun phrase(reveil: ZonedDateTime?, maintenant: ZonedDateTime): String {
        if (reveil == null) return "Tu n'as aucun réveil prévu."
        val jour = when (val jours = ChronoUnit.DAYS.between(maintenant.toLocalDate(), reveil.toLocalDate())) {
            0L -> "aujourd'hui"
            1L -> "demain"
            in 2L..6L -> reveil.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.FRENCH)
            else -> "dans $jours jours"
        }
        return "Prochain réveil $jour à ${Quantites.direHeure(reveil.hour * 60 + reveil.minute)}."
    }
}
