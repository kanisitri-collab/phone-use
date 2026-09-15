package com.danielealbano.androidremotecontrolmcp.mcp.tools

import android.util.Log
import com.danielealbano.androidremotecontrolmcp.mcp.McpToolException
import com.danielealbano.androidremotecontrolmcp.privacy.PrivacyToolGate
import com.danielealbano.androidremotecontrolmcp.services.accessibility.AccessibilityServiceProvider
import com.danielealbano.androidremotecontrolmcp.services.accessibility.MultiWindowResult
import com.danielealbano.androidremotecontrolmcp.services.screencapture.ScreenCaptureProvider
import com.danielealbano.androidremotecontrolmcp.services.screencapture.ScreenshotEncoder
import com.danielealbano.androidremotecontrolmcp.services.screencapture.ScreenshotRedactor
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Clean native pixels; accessibility traversal is reserved for the user-enabled privacy path. */
class CaptureScreenshotHandler(
    private val screenCaptureProvider: ScreenCaptureProvider,
    private val accessibilityServiceProvider: AccessibilityServiceProvider,
    private val screenshotEncoder: ScreenshotEncoder,
    private val privacyToolGate: PrivacyToolGate,
    private val screenshotRedactor: ScreenshotRedactor,
    private val freshTreeForPrivacy: () -> MultiWindowResult,
) {
    suspend fun execute(arguments: JsonObject?): CallToolResult {
        if (!arguments.isNullOrEmpty()) throw McpToolException.InvalidParams("capture_screenshot takes no parameters")
        if (!screenCaptureProvider.isScreenCaptureAvailable()) {
            throw McpToolException.PermissionDenied("Screen capture is unavailable. Enable the accessibility service.")
        }
        val privacyStart = System.nanoTime()
        val privacyEnabled = privacyToolGate.isEnabled()
        val flaggedBounds =
            if (privacyEnabled) privacyToolGate.tree(freshTreeForPrivacy()).flaggedBounds else emptyList()
        val privacyMs = elapsedMs(privacyStart)
        val captureStart = System.nanoTime()
        // Null limits preserve the provider's full native bitmap; no annotations or scaling are added.
        val bitmap = screenCaptureProvider.captureScreenshotBitmap(maxWidth = null, maxHeight = null).getOrThrow()
        val capturedAtMs = System.currentTimeMillis()
        val captureMs = elapsedMs(captureStart)
        var output = bitmap
        try {
            if (privacyEnabled) {
                val screen = accessibilityServiceProvider.getScreenInfo()
                output = screenshotRedactor.mask(bitmap, flaggedBounds, screen.width, screen.height)
            }
            val encodeStart = System.nanoTime()
            val screenshot = screenshotEncoder.bitmapToScreenshotData(output, ScreenCaptureProvider.DEFAULT_QUALITY)
            val encodeMs = elapsedMs(encodeStart)
            val metadata = buildJsonObject {
                put("capture_completed_at_unix_ms", capturedAtMs)
                put("privacy_mode_enabled", privacyEnabled)
                putJsonObject("device") {
                    put("width", bitmap.width)
                    put("height", bitmap.height)
                }
                putJsonObject("image") {
                    put("width", screenshot.width)
                    put("height", screenshot.height)
                    put("mime_type", "image/jpeg")
                }
                putJsonObject("timing_ms") {
                    put("privacy", privacyMs)
                    put("capture", captureMs)
                    put("encode", encodeMs)
                }
            }
            Log.d(TAG, "capture_screenshot: privacy_ms=$privacyMs capture_ms=$captureMs encode_ms=$encodeMs")
            return McpToolUtils.untrustedTextAndImageResult(metadata.toString(), screenshot.data, "image/jpeg")
                .copy(structuredContent = metadata)
        } finally {
            if (output !== bitmap) output.recycle()
            bitmap.recycle()
        }
    }

    fun register(registrar: LoggedToolRegistrar, toolNamePrefix: String) {
        registrar.addTool(
            toolName = TOOL_NAME,
            name = "$toolNamePrefix$TOOL_NAME",
            description = "Capture a clean, full-resolution image of the current phone display without node boxes or " +
                "labels. Returns the genuine image, device/image pixel dimensions and capture-completion Unix timestamp " +
                "in milliseconds. Use it to visually observe the screen before coordinate taps, typing or gestures. " +
                "Privacy Mode keeps its existing masks; when disabled, this tool does not inspect the accessibility tree. " +
                "Android secure-screen and screenshot permission limits still apply.",
            inputSchema = ToolSchema(properties = buildJsonObject {}, required = emptyList()),
        ) { request -> execute(request.arguments) }
    }

    companion object {
        const val TOOL_NAME = "capture_screenshot"
        private const val TAG = "MCP:CleanScreenshot"
        private const val NANOS_PER_MS = 1_000_000L

        private fun elapsedMs(start: Long): Long = (System.nanoTime() - start) / NANOS_PER_MS
    }
}
