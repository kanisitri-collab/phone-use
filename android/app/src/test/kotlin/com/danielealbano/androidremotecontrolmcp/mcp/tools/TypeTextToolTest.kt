package com.danielealbano.androidremotecontrolmcp.mcp.tools

import com.danielealbano.androidremotecontrolmcp.mcp.McpToolException
import com.danielealbano.androidremotecontrolmcp.services.accessibility.TypeInputController
import com.danielealbano.androidremotecontrolmcp.testutil.PrivacyToolTestDoubles
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

@OptIn(ExperimentalCoroutinesApi::class)
class TypeTextToolTest {
    private val controller = mockk<TypeInputController>()
    private val tool = TypeTextTool(controller, PrivacyToolTestDoubles.identitySubstitutor())

    @Test
    fun `current focus accepts Unicode and long text in one commit without any field read`() =
        runTest {
            val text = "A".repeat(12000) + "😀\n你好"
            every { controller.isReady() } returns true
            every { controller.commitText(text, 1) } returns true
            val result = tool.execute(buildJsonObject { put("text", text) })
            assertEquals(
                "Input sent: ${text.length} characters to the current focus.",
                (result.content[0] as TextContent).text,
            )
            verify(exactly = 1) { controller.commitText(text, 1) }
            verify(exactly = 0) { controller.getSurroundingText(any(), any(), any()) }
            verify(exactly = 0) { controller.setSelection(any(), any()) }
            assertEquals(0L, testScheduler.currentTime)
        }

    @Test
    fun `missing or empty text is rejected before input access`() =
        runTest {
            assertThrows<McpToolException.InvalidParams> { tool.execute(null) }
            assertThrows<McpToolException.InvalidParams> { tool.execute(buildJsonObject { put("text", "") }) }
            verify(exactly = 0) { controller.isReady() }
            verify(exactly = 0) { controller.commitText(any(), any()) }
        }

    @Test
    fun `unavailable input connection reports how to focus an editor`() =
        runTest {
            every { controller.isReady() } returns false
            val error =
                assertThrows<McpToolException.ActionFailed> {
                    tool.execute(buildJsonObject { put("text", "hello") })
                }
            assertTrue(error.message!!.contains("Tap an editable field first"))
            verify(exactly = 0) { controller.commitText(any(), any()) }
        }

    @Test
    fun `dispatch failure is not presented as sent or retried`() =
        runTest {
            every { controller.isReady() } returns true
            every { controller.commitText("hello", 1) } returns false
            assertThrows<McpToolException.ActionFailed> { tool.execute(buildJsonObject { put("text", "hello") }) }
            verify(exactly = 1) { controller.commitText("hello", 1) }
            verify(exactly = 0) { controller.getSurroundingText(any(), any(), any()) }
        }

    @Test
    fun `ambiguous native exception is never replayed`() =
        runTest {
            every { controller.isReady() } returns true
            every { controller.commitText("hello", 1) } throws IllegalStateException("connection changed")
            assertThrows<IllegalStateException> { tool.execute(buildJsonObject { put("text", "hello") }) }
            verify(exactly = 1) { controller.commitText("hello", 1) }
        }

    @Test
    fun `current-focus typing uses the existing operation mutex`() =
        runTest {
            every { controller.isReady() } returns true
            every { controller.commitText("hello", 1) } returns true
            typeOperationMutex.lock()
            try {
                val operation = launch { tool.execute(buildJsonObject { put("text", "hello") }) }
                runCurrent()
                verify(exactly = 0) { controller.commitText(any(), any()) }
                typeOperationMutex.unlock()
                operation.join()
                verify(exactly = 1) { controller.commitText("hello", 1) }
            } finally {
                if (typeOperationMutex.isLocked) typeOperationMutex.unlock()
            }
        }
}
