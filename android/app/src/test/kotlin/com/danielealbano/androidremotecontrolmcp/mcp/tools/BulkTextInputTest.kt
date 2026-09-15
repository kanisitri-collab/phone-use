@file:Suppress("DEPRECATION")

package com.danielealbano.androidremotecontrolmcp.mcp.tools

import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.SurroundingText
import com.danielealbano.androidremotecontrolmcp.mcp.McpToolException
import com.danielealbano.androidremotecontrolmcp.services.accessibility.AccessibilityServiceProvider
import com.danielealbano.androidremotecontrolmcp.services.accessibility.TypeInputController
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

@OptIn(ExperimentalCoroutinesApi::class)
class BulkTextInputTest {
    private val controller = mockk<TypeInputController>()

    private fun surrounding(
        text: String,
        offset: Int = 0,
    ): SurroundingText =
        mockk {
            every { this@mockk.text } returns text
            every { this@mockk.offset } returns offset
        }

    private fun focusedField(text: String): AccessibilityServiceProvider {
        val field = mockk<AccessibilityNodeInfo>(relaxed = true)
        every { field.isEditable } returns true
        every { field.text } returns text
        val root = mockk<AccessibilityNodeInfo>(relaxed = true)
        every { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } returns field
        return mockk(relaxed = true) {
            every { isReady() } returns true
            every { getAccessibilityWindows() } returns emptyList()
            every { getRootNode() } returns root
        }
    }

    @Test
    fun `only explicitly supplied pacing parameters select paced input`() {
        assertFalse(usesPacedTyping(null))
        assertFalse(usesPacedTyping(buildJsonObject { put("text", "hello") }))
        assertTrue(usesPacedTyping(buildJsonObject { put("typing_speed", 10) }))
        assertTrue(usesPacedTyping(buildJsonObject { put("typing_speed_variance", 0) }))
    }

    @Test
    fun `Unicode and multiline text is sent once with no artificial delay or verification reads`() =
        runTest {
            val text = "Hi 😀\n你好 e\u0301"
            every { controller.commitText(text, 1) } returns true
            commitBulkText(text, controller)
            verify(exactly = 1) { controller.commitText(text, 1) }
            verify(exactly = 0) { controller.getSurroundingText(any(), any(), any()) }
            assertEquals(0L, testScheduler.currentTime)
        }

    @Test
    fun `empty replacement does not issue a text commit`() =
        runTest {
            commitBulkText("", controller)
            verify(exactly = 0) { controller.commitText(any(), any()) }
        }

    @Test
    fun `unavailable input connection is a real dispatch failure`() =
        runTest {
            every { controller.commitText("X", 1) } returns false
            val error = assertThrows<McpToolException.ActionFailed> { commitBulkText("X", controller) }
            assertTrue(error.message!!.contains("bulk text was not sent"))
            verify(exactly = 1) { controller.commitText(any(), any()) }
        }

    @Test
    fun `ambiguous dispatch exception is never replayed`() =
        runTest {
            every { controller.commitText("X", 1) } throws IllegalStateException("connection changed")
            assertThrows<IllegalStateException> { commitBulkText("X", controller) }
            verify(exactly = 1) { controller.commitText(any(), any()) }
        }

    @Test
    fun `cancelled dispatch propagates without retry`() =
        runTest {
            every { controller.commitText("X", 1) } throws CancellationException("stopped")
            assertThrows<CancellationException> { commitBulkText("X", controller) }
            verify(exactly = 1) { controller.commitText(any(), any()) }
        }

    @Test
    fun `known offset uses the native input snapshot without another accessibility read`() {
        val provider = mockk<AccessibilityServiceProvider>()
        assertEquals(EditingText("abc", 20), editingText(surrounding("abc", 20), provider))
        verify(exactly = 0) { provider.getAccessibilityWindows() }
    }

    @Test
    fun `unknown offset uses full focused field text for absolute edit positions`() {
        val provider = focusedField("head 😀 tail")
        assertEquals(EditingText("head 😀 tail", 0), editingText(surrounding("tail", -1), provider))
        verify(exactly = 1) { provider.clearFrameworkNodeCache() }
    }

    @Test
    fun `unknown offset on an empty focused field starts at zero`() {
        assertEquals(EditingText("", 0), editingText(surrounding("", -1), focusedField("")))
    }

    @Test
    fun `unknown offset without focused editable field cannot position an edit`() {
        val provider = mockk<AccessibilityServiceProvider>(relaxed = true)
        every { provider.isReady() } returns true
        every { provider.getAccessibilityWindows() } returns emptyList()
        every { provider.getRootNode() } returns null
        assertNull(editingText(surrounding("tail", -1), provider))
    }

    @Test
    fun `observed empty target text is usable without a focused-node lookup`() {
        val provider = mockk<AccessibilityServiceProvider>()
        assertEquals(EditingText("", 0), editingText(surrounding("", -1), provider, ""))
        assertEquals(EditingText("", 0), editingText(null, provider, ""))
        verify(exactly = 0) { provider.getAccessibilityWindows() }
    }

    @Test
    fun `observed target text supplies full positions when the input snapshot has no absolute offset`() {
        val provider = mockk<AccessibilityServiceProvider>()
        assertEquals(EditingText("head tail", 0), editingText(surrounding("tail", -1), provider, "head tail"))
    }

    @Test
    fun `single observation can report unknown offset and transformed text`() =
        runTest {
            every { controller.commitText("hello", 1) } returns true
            every { controller.getSurroundingText(10000, 10000, 0) } returns surrounding("HELLO", -1)
            commitBulkText("hello", controller)
            assertEquals("HELLO", readFieldContent(controller))
            verify(exactly = 1) { controller.commitText(any(), any()) }
            verify(exactly = 1) { controller.getSurroundingText(any(), any(), any()) }
        }

    @Test
    fun `truncated observation does not trigger another commit or read`() =
        runTest {
            val text = "B".repeat(2000)
            val observed = "A".repeat(8000) + text
            every { controller.commitText(text, 1) } returns true
            every { controller.getSurroundingText(10000, 10000, 0) } returns surrounding(observed, 1000)
            commitBulkText(text, controller)
            assertEquals(observed, readFieldContent(controller))
            verify(exactly = 1) { controller.commitText(any(), any()) }
            verify(exactly = 1) { controller.getSurroundingText(any(), any(), any()) }
        }

    @Test
    fun `unavailable observation does not turn sent input into a failure or repeat it`() =
        runTest {
            every { controller.commitText("X", 1) } returns true
            every { controller.getSurroundingText(10000, 10000, 0) } returns null
            commitBulkText("X", controller)
            assertEquals("(unable to read field content)", readFieldContent(controller))
            verify(exactly = 1) { controller.commitText(any(), any()) }
            verify(exactly = 1) { controller.getSurroundingText(any(), any(), any()) }
        }

    @Test
    fun `failed observation remains best effort without replay`() =
        runTest {
            every { controller.commitText("X", 1) } returns true
            every { controller.getSurroundingText(10000, 10000, 0) } throws IllegalStateException("editor unavailable")
            commitBulkText("X", controller)
            assertEquals("(unable to read field content)", readFieldContent(controller))
            verify(exactly = 1) { controller.commitText(any(), any()) }
            verify(exactly = 1) { controller.getSurroundingText(any(), any(), any()) }
        }

    @Test
    fun `observation cancellation still propagates`() {
        every { controller.getSurroundingText(10000, 10000, 0) } throws CancellationException("stopped")
        assertThrows<CancellationException> { readFieldContent(controller) }
    }
}
