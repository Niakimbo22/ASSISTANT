package com.nico.assistant.core.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OuiNonTest {

    @Test
    fun `oui est compris comme un oui`() {
        assertEquals(true, AssistantPipeline.readYesNo(listOf("oui")))
        assertEquals(true, AssistantPipeline.readYesNo(listOf("Oui vas-y")))
        assertEquals(true, AssistantPipeline.readYesNo(listOf("d'accord")))
        assertEquals(true, AssistantPipeline.readYesNo(listOf("Oui !")))
    }

    @Test
    fun `non est compris comme un non`() {
        assertEquals(false, AssistantPipeline.readYesNo(listOf("non")))
        assertEquals(false, AssistantPipeline.readYesNo(listOf("annule")))
        assertEquals(false, AssistantPipeline.readYesNo(listOf("non merci")))
    }

    @Test
    fun `une phrase ambigue ne donne rien`() {
        assertNull(AssistantPipeline.readYesNo(listOf("peut-être")))
    }

    @Test
    fun `une liste vide ne donne rien`() {
        assertNull(AssistantPipeline.readYesNo(emptyList()))
    }

    @Test
    fun `le non l emporte quand les hypotheses se contredisent`() {
        assertEquals(false, AssistantPipeline.readYesNo(listOf("oui", "non")))
        assertTrue(AssistantPipeline.readYesNo(listOf("blabla", "oui")) == true)
        assertFalse(AssistantPipeline.readYesNo(listOf("stop")) != false)
    }
}
