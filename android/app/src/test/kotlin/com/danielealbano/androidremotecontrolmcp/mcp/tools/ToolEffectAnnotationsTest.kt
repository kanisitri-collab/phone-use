package com.danielealbano.androidremotecontrolmcp.mcp.tools

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ToolEffectAnnotationsTest {
    @Test
    fun `observation hints include the persistent log and retention effects`() {
        val annotations = toolEffectAnnotations("get_screen_state")
        assertEquals(false, annotations.readOnlyHint)
        assertEquals(true, annotations.destructiveHint)
        assertEquals(false, annotations.openWorldHint)
    }

    @Test
    fun `platform geocoding and capability-link sharing are open world`() {
        listOf("get_location", "get_shared_content", "share_file_via_web").forEach { name ->
            assertEquals(true, toolEffectAnnotations(name).openWorldHint)
        }
    }

    @Test
    fun `a new unaudited tool cannot silently inherit or omit effect hints`() {
        assertThrows<IllegalStateException> { toolEffectAnnotations("new_unaudited_tool") }
    }
}
