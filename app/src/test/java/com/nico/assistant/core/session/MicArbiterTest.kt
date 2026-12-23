package com.nico.assistant.core.session

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MicArbiterTest {

    private val journal = mutableListOf<String>()
    private val detection = object : MicArbiter.Holder {
        override fun pause() { journal += "pause" }
        override fun resume() { journal += "reprise" }
    }

    @After
    fun ranger() {
        MicArbiter.giveBack()
        MicArbiter.unregister(detection)
    }

    @Test
    fun `un echange annule ne rend pas le micro du suivant`() {
        MicArbiter.register(detection)
        val premier = MicArbiter.borrow()
        // Talos est rappelé pendant qu'il répondait : le premier échange se termine après coup.
        val second = MicArbiter.borrow()
        MicArbiter.giveBack(premier)
        assertEquals(listOf("pause", "pause"), journal)
        assertTrue(MicArbiter.tient(second))

        MicArbiter.giveBack(second)
        MicArbiter.giveBack(second)
        assertEquals(listOf("pause", "pause", "reprise"), journal)
    }

    @Test
    fun `une detection qui arrive pendant une ecoute attend son tour`() {
        val ticket = MicArbiter.borrow()
        MicArbiter.register(detection)
        MicArbiter.giveBack(ticket)
        assertEquals(listOf("pause", "reprise"), journal)
    }

    @Test
    fun `les arrets anormaux se racontent, les autres non`() {
        assertEquals("Talos ne répondait plus, Android l'a fermé", Plantages.cause(android.app.ApplicationExitInfo.REASON_ANR))
        assertNull(Plantages.cause(android.app.ApplicationExitInfo.REASON_USER_REQUESTED))
        val e = IllegalStateException("x", NullPointerException())
        assertTrue(Plantages.resumer(e).startsWith("NullPointerException dans MicArbiterTest, ligne "))
    }
}
