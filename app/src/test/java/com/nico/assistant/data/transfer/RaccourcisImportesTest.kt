package com.nico.assistant.data.transfer

import com.nico.assistant.action.ActionType
import com.nico.assistant.data.model.ActionSpec
import com.nico.assistant.data.model.Automation
import org.junit.Assert.assertEquals
import org.junit.Test

class RaccourcisImportesTest {

    @Test
    fun `les raccourcis importes se retrouvent entre eux`() {
        fun lance(id: String) = ActionSpec(type = ActionType.RUN_AUTOMATION, params = mapOf("automationId" to id))
        val enfant = Automation(name = "Enfant")
        val parent = Automation(name = "Parent", actions = listOf(lance(enfant.id), lance("ailleurs")))

        val (p, e) = AutomationTransfer.import(AutomationTransfer.export(listOf(parent, enfant)), regenerateIds = true).getOrThrow()

        assertEquals(e.id, p.actions[0].params["automationId"])
        assertEquals("ailleurs", p.actions[1].params["automationId"])
    }
}
