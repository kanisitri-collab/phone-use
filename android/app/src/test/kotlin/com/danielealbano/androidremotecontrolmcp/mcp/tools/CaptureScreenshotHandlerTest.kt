package com.danielealbano.androidremotecontrolmcp.mcp.tools

import android.graphics.Bitmap
import com.danielealbano.androidremotecontrolmcp.data.model.ScreenshotData
import com.danielealbano.androidremotecontrolmcp.mcp.McpToolException
import com.danielealbano.androidremotecontrolmcp.privacy.PrivacyToolGate
import com.danielealbano.androidremotecontrolmcp.privacy.ProcessedTree
import com.danielealbano.androidremotecontrolmcp.services.accessibility.AccessibilityServiceProvider
import com.danielealbano.androidremotecontrolmcp.services.accessibility.BoundsData
import com.danielealbano.androidremotecontrolmcp.services.accessibility.MultiWindowResult
import com.danielealbano.androidremotecontrolmcp.services.accessibility.ScreenInfo
import com.danielealbano.androidremotecontrolmcp.services.screencapture.ScreenCaptureProvider
import com.danielealbano.androidremotecontrolmcp.services.screencapture.ScreenshotEncoder
import com.danielealbano.androidremotecontrolmcp.services.screencapture.ScreenshotRedactor
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import javax.imageio.ImageIO

class CaptureScreenshotHandlerTest {
    private val capture = mockk<ScreenCaptureProvider>()
    private val service = mockk<AccessibilityServiceProvider>()
    private val encoder = mockk<ScreenshotEncoder>()
    private val gate = mockk<PrivacyToolGate>()
    private val redactor = mockk<ScreenshotRedactor>()
    private val raw = mockk<Bitmap>(relaxed = true)
    private val masked = mockk<Bitmap>(relaxed = true)
    private val tree = MultiWindowResult(emptyList())
    private var treeReads = 0
    private val screen = ScreenInfo(1440, 3120, 480, ScreenInfo.ORIENTATION_PORTRAIT)
    private val handler = CaptureScreenshotHandler(capture, service, encoder, gate, redactor) {
        treeReads++
        tree
    }

    private fun ready() {
        every { capture.isScreenCaptureAvailable() } returns true
        every { service.getScreenInfo() } returns screen
        coEvery { capture.captureScreenshotBitmap(null, null) } returns Result.success(raw)
        coEvery { gate.isEnabled() } returns false
        every { encoder.bitmapToScreenshotData(raw, ScreenCaptureProvider.DEFAULT_QUALITY) } returns
            ScreenshotData(data = "encoded-native-image", width = screen.width, height = screen.height)
    }

    @Test
    fun `disabled privacy captures native size without tree reads or masks`() = runTest {
        ready()
        val before = System.currentTimeMillis()
        val result = handler.execute(null)
        val after = System.currentTimeMillis()
        val metadata = requireNotNull(result.structuredContent)
        assertEquals(2, result.content.size)
        assertEquals("encoded-native-image", (result.content[1] as ImageContent).data)
        assertEquals("image/jpeg", (result.content[1] as ImageContent).mimeType)
        assertEquals(1440, metadata.getValue("device").jsonObject.getValue("width").jsonPrimitive.int)
        assertEquals(3120, metadata.getValue("image").jsonObject.getValue("height").jsonPrimitive.int)
        assertTrue(metadata.getValue("capture_completed_at_unix_ms").jsonPrimitive.long in before..after)
        assertFalse((result.content[0] as TextContent).text.contains("node_"))
        assertEquals(0, treeReads)
        coVerify(exactly = 0) { gate.tree(any()) }
        verify(exactly = 0) { redactor.mask(any(), any(), any(), any()) }
        verify(exactly = 0) { service.getAccessibilityWindows() }
        verify(exactly = 0) { service.clearFrameworkNodeCache() }
        coVerify(exactly = 1) { capture.captureScreenshotBitmap(null, null) }
        verify(exactly = 1) { raw.recycle() }
    }

    @Test
    fun `MCP image bytes retain a decodable image matching returned dimensions`() = runTest {
        ready()
        val bytes = ByteArrayOutputStream().use { stream ->
            ImageIO.write(BufferedImage(1440, 3120, BufferedImage.TYPE_INT_RGB), "jpeg", stream)
            stream.toByteArray()
        }
        val encoded = Base64.getEncoder().encodeToString(bytes)
        every { encoder.bitmapToScreenshotData(raw, ScreenCaptureProvider.DEFAULT_QUALITY) } returns
            ScreenshotData(data = encoded, width = 1440, height = 3120)
        val result = handler.execute(buildJsonObject {})
        val image = result.content.filterIsInstance<ImageContent>().single()
        val decoded = ImageIO.read(ByteArrayInputStream(Base64.getDecoder().decode(image.data)))
        assertEquals(1440, decoded.width)
        assertEquals(3120, decoded.height)
        assertEquals(encoded, image.data)
    }

    @Test
    fun `enabled privacy reads a fresh tree and encodes only the masked bitmap`() = runTest {
        ready()
        val bounds = listOf(BoundsData(10, 20, 300, 100))
        coEvery { gate.isEnabled() } returns true
        coEvery { gate.tree(tree) } returns ProcessedTree(tree, bounds)
        every { redactor.mask(raw, bounds, 1440, 3120) } returns masked
        every { encoder.bitmapToScreenshotData(masked, ScreenCaptureProvider.DEFAULT_QUALITY) } returns
            ScreenshotData(data = "masked-image", width = 1440, height = 3120)
        val result = handler.execute(null)
        assertEquals("masked-image", (result.content[1] as ImageContent).data)
        assertEquals(1, treeReads)
        coVerify(exactly = 1) { gate.tree(tree) }
        verify(exactly = 0) { encoder.bitmapToScreenshotData(raw, any()) }
        verify(exactly = 1) { redactor.mask(raw, bounds, 1440, 3120) }
        verify(exactly = 1) { raw.recycle() }
        verify(exactly = 1) { masked.recycle() }
    }

    @Test
    fun `unavailable privacy model fails before image capture`() = runTest {
        ready()
        coEvery { gate.isEnabled() } returns true
        coEvery { gate.tree(tree) } throws McpToolException.PrivacyModeUnavailable("Model unavailable")
        assertThrows<McpToolException.PrivacyModeUnavailable> { handler.execute(null) }
        coVerify(exactly = 0) { capture.captureScreenshotBitmap(any(), any()) }
        verify(exactly = 0) { encoder.bitmapToScreenshotData(any(), any()) }
    }

    @Test
    fun `Android screenshot permission failure does not inspect the tree or capture`() = runTest {
        every { capture.isScreenCaptureAvailable() } returns false
        assertThrows<McpToolException.PermissionDenied> { handler.execute(null) }
        assertEquals(0, treeReads)
        coVerify(exactly = 0) { gate.isEnabled() }
        coVerify(exactly = 0) { capture.captureScreenshotBitmap(any(), any()) }
    }

    @Test
    fun `capture failure propagates once without an image or replay`() = runTest {
        ready()
        val failure = McpToolException.ActionFailed("Secure screen or capture unavailable")
        coEvery { capture.captureScreenshotBitmap(null, null) } returns Result.failure(failure)
        assertSame(failure, assertThrows<McpToolException.ActionFailed> { handler.execute(null) })
        coVerify(exactly = 1) { capture.captureScreenshotBitmap(null, null) }
        verify(exactly = 0) { encoder.bitmapToScreenshotData(any(), any()) }
    }

    @Test
    fun `encoding failure recycles the captured bitmap`() = runTest {
        ready()
        every { encoder.bitmapToScreenshotData(raw, any()) } throws IllegalStateException("Encoder failure")
        assertThrows<IllegalStateException> { handler.execute(null) }
        verify(exactly = 1) { raw.recycle() }
    }

    @Test
    fun `mask failure never returns unmasked image and recycles input`() = runTest {
        ready()
        coEvery { gate.isEnabled() } returns true
        coEvery { gate.tree(tree) } returns ProcessedTree(tree, emptyList())
        every { redactor.mask(any(), any(), any(), any()) } throws IllegalStateException("Mask failed")
        assertThrows<IllegalStateException> { handler.execute(null) }
        verify(exactly = 0) { encoder.bitmapToScreenshotData(any(), any()) }
        verify(exactly = 1) { raw.recycle() }
    }

    @Test
    fun `cancellation propagates without capture retry`() = runTest {
        ready()
        coEvery { capture.captureScreenshotBitmap(null, null) } throws CancellationException("Cancelled")
        assertThrows<CancellationException> { handler.execute(null) }
        coVerify(exactly = 1) { capture.captureScreenshotBitmap(null, null) }
    }

    @Test
    fun `unsupported capture options are rejected before access`() = runTest {
        assertThrows<McpToolException.InvalidParams> {
            handler.execute(buildJsonObject { put("max_width", 700) })
        }
        verify(exactly = 0) { capture.isScreenCaptureAvailable() }
    }
}
