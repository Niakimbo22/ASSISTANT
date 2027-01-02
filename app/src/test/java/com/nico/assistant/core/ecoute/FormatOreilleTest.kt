package com.nico.assistant.core.ecoute

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

class FormatOreilleTest {

    @Test
    fun `le son, tel que Google l attend`() {
        val son = shortArrayOf(0, 1, -1, 300, Short.MIN_VALUE, Short.MAX_VALUE)
        val audio = Json.parseToJsonElement(FormatOreille.son(son)).jsonObject["realtimeInput"]!!.jsonObject["audio"]!!.jsonObject
        assertEquals("audio/pcm;rate=16000", audio["mimeType"]!!.jsonPrimitive.content)
        val lu = ShortArray(son.size)
        ByteBuffer.wrap(Base64.getDecoder().decode(audio["data"]!!.jsonPrimitive.content)).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(lu)
        assertArrayEquals(son, lu)
    }

    @Test
    fun `les messages recus`() {
        assertTrue(FormatOreille.lire("{\"setupComplete\":{}}").prete)
        assertEquals("mets la", FormatOreille.lire("{\"serverContent\":{\"interimInputTranscription\":{\"text\":\" mets la \"}}}").provisoire)
        assertEquals("Mets la lampe.", FormatOreille.lire("{\"serverContent\":{\"inputTranscription\":{\"text\":\"Mets la lampe.\"}}}").definitif)
        for (m in listOf("", "{", "[]", "{\"usageMetadata\":{\"totalTokenCount\":3}}", "{\"serverContent\":{\"turnComplete\":true}}", "{\"serverContent\":{\"inputTranscription\":{\"text\":\"\"}}}")) {
            val r = FormatOreille.lire(m)
            assertFalse(m, r.prete)
            assertNull(m, r.definitif)
        }
    }

    @Test
    fun `deux morceaux d une meme phrase`() {
        assertEquals("Rappelle-moi d'acheter du pain.", FormatOreille.recoller(listOf("Rappelle-moi"), "d'acheter du pain."))
        assertEquals("Mets un minuteur de dix minutes", FormatOreille.recoller(listOf("Mets un minuteur de"), "minuteur de dix minutes"))
        assertEquals("Oui", FormatOreille.recoller(emptyList(), " Oui "))
        assertEquals("Oui", FormatOreille.recoller(listOf("Oui"), ""))
        assertEquals("", FormatOreille.recoller(emptyList(), ""))
    }

    @Test
    fun `combien de temps se passer de lui`() {
        assertEquals(0L, FormatOreille.pause(0, "connection reset"))
        assertEquals(0L, FormatOreille.pause(1000, ""))
        assertEquals(10 * 60_000L, FormatOreille.pause(1011, "You exceeded your current quota"))
        assertEquals(24 * 3_600_000L, FormatOreille.pause(1008, "models/x is not found for API version v1beta"))
        assertTrue(FormatOreille.pause(403, "") > 0)
        assertTrue(FormatOreille.pause(1007, "invalid argument") > 0)
        assertTrue(FormatOreille.pause(503, "") in 1..5 * 60_000L)
    }
}
