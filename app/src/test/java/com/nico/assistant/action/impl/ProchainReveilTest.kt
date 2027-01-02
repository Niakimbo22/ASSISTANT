package com.nico.assistant.action.impl

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class ProchainReveilTest {

    /** Samedi 2 janvier 2027, 2 h 36. */
    private val nuit = ZonedDateTime.of(2027, 1, 2, 2, 36, 0, 0, ZoneId.of("Europe/Paris"))

    @Test
    fun `le jour se dit comme on le dit`() {
        fun dit(jours: Long, h: Int, min: Int = 0) = ProchainReveil.phrase(nuit.plusDays(jours).withHour(h).withMinute(min), nuit)
        assertEquals("Prochain réveil aujourd'hui à 7 h 30.", dit(0, 7, 30))
        assertEquals("Prochain réveil demain à midi.", dit(1, 12))
        assertEquals("Prochain réveil lundi à 6 h 45.", dit(2, 6, 45))
        assertEquals("Prochain réveil dans 9 jours à 8 h.", dit(9, 8))
        assertEquals("Tu n'as aucun réveil prévu.", ProchainReveil.phrase(null, nuit))
    }
}
