package com.danielealbano.androidremotecontrolmcp.integration

import com.danielealbano.androidremotecontrolmcp.data.model.PrivacyModeConfig
import com.danielealbano.androidremotecontrolmcp.data.model.ServerLogEntry
import com.danielealbano.androidremotecontrolmcp.data.model.ToolPermissionsConfig
import com.danielealbano.androidremotecontrolmcp.privacy.PiiCategory
import com.danielealbano.androidremotecontrolmcp.privacy.PrivacyModeStatus
import com.danielealbano.androidremotecontrolmcp.services.accessibility.AccessibilityNodeData
import com.danielealbano.androidremotecontrolmcp.services.accessibility.BoundsData
import com.danielealbano.androidremotecontrolmcp.services.accessibility.ScreenInfo
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.verify
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class RunActionsIntegrationTest {
    @BeforeEach
    fun setUp() = McpIntegrationTestHelper.mockAndroidLog()

    @AfterEach
    fun tearDown() = McpIntegrationTestHelper.unmockAndroidLog()

    @Test
    fun `one HTTP call dispatches tap then current-focus type and logs every child plus sequence`() =
        runTest {
            val deps = McpIntegrationTestHelper.createMockDependencies()
            val order = mutableListOf<String>()
            coEvery { deps.actionExecutor.tap(100f, 200f) } answers {
                order += "tap"
                Result.success(Unit)
            }
            every { deps.typeInputController.isReady() } returns true
            every { deps.typeInputController.commitText("Hello 😀", 1) } answers {
                order += "type"
                true
            }
            McpIntegrationTestHelper.withTestApplication(deps) { client, _ ->
                val result =
                    client.callTool(
                        "android_run_actions",
                        mapOf(
                            "actions" to
                                listOf(
                                    action("tap", mapOf("x" to 100, "y" to 200)),
                                    action("type_text", mapOf("text" to "Hello 😀")),
                                ),
                        ),
                    )
                assertFalse(result.isError == true)
                assertEquals(JsonPrimitive(2), result.structuredContent?.get("completed_count"))
                assertEquals(listOf("tap", "type"), order)
                val entries = deps.serverLog.ofType(ServerLogEntry.Type.TOOL_CALL)
                assertEquals(listOf("tap", "type_text", "run_actions"), entries.map { it.toolName })
                assertTrue(entries.all { it.message.isEmpty() })
            }
            verify(exactly = 1) { deps.typeInputController.commitText("Hello 😀", 1) }
            verify(exactly = 0) { deps.typeInputController.getSurroundingText(any(), any(), any()) }
        }

    @Test
    fun `child validation failure is indexed and later actions are not called`() =
        runTest {
            val deps = McpIntegrationTestHelper.createMockDependencies()
            coEvery { deps.actionExecutor.tap(10f, 20f) } returns Result.success(Unit)
            McpIntegrationTestHelper.withTestApplication(deps) { client, _ ->
                val result =
                    client.callTool(
                        "android_run_actions",
                        mapOf(
                            "actions" to
                                listOf(
                                    action("tap", mapOf("x" to 10, "y" to 20)),
                                    action("tap", mapOf("x" to -1, "y" to 20)),
                                    action("type_text", mapOf("text" to "must not type")),
                                ),
                        ),
                    )
                assertEquals(true, result.isError)
                assertEquals(JsonPrimitive(1), result.structuredContent?.get("completed_count"))
                assertEquals(JsonPrimitive(1), result.structuredContent?.get("failed_index"))
                val logs = deps.serverLog.ofType(ServerLogEntry.Type.TOOL_CALL)
                assertEquals(listOf("tap", "tap", "run_actions"), logs.map { it.toolName })
                assertEquals(listOf("", "failed", "failed"), logs.map { it.message })
            }
            coVerify(exactly = 1) { deps.actionExecutor.tap(any(), any()) }
            verify(exactly = 0) { deps.typeInputController.commitText(any(), any()) }
        }

    @Test
    fun `disabled child cannot be invoked through sequence`() =
        runTest {
            val deps = McpIntegrationTestHelper.createMockDependencies()
            val perms = ToolPermissionsConfig(disabledTools = setOf("tap"))
            McpIntegrationTestHelper.withTestApplication(deps, perms = perms) { client, _ ->
                val result =
                    client.callTool(
                        "android_run_actions",
                        mapOf("actions" to listOf(action("tap", mapOf("x" to 1, "y" to 2)))),
                    )
                assertEquals(true, result.isError)
                assertEquals(JsonPrimitive(0), result.structuredContent?.get("completed_count"))
            }
            coVerify(exactly = 0) { deps.actionExecutor.tap(any(), any()) }
        }

    @Test
    fun `child placeholder substitution and field-observation privacy remain intact`() =
        runTest {
            val deps = McpIntegrationTestHelper.createMockDependencies()
            McpIntegrationTestHelper.setPrivacy(
                deps,
                PrivacyModeConfig(
                    enabled = true,
                    disabledCategories = setOf(PiiCategory.NAMES, PiiCategory.ADDRESSES, PiiCategory.NATIONAL_IDS),
                ),
                PrivacyModeStatus.ReadyDeterministicOnly,
            )
            val email = "john@example.com"
            val placeholder = deps.privacyToolGate.text(email, "seed")!!
            every { deps.typeInputController.isReady() } returns true
            every { deps.typeInputController.commitText(email, 1) } returns true
            setupScreen(deps, email)
            val perms = ToolPermissionsConfig(disabledParams = mapOf("get_screen_state" to setOf("include_screenshot")))
            McpIntegrationTestHelper.withTestApplication(deps, perms = perms) { client, _ ->
                val result =
                    client.callTool(
                        "android_run_actions",
                        mapOf(
                            "actions" to
                                listOf(
                                    action("type_text", mapOf("text" to placeholder)),
                                    action("get_screen_state", mapOf("include_screenshot" to true)),
                                ),
                        ),
                    )
                assertFalse(result.isError == true)
                val texts = result.content.filterIsInstance<TextContent>().joinToString { it.text }
                assertFalse(texts.contains(email))
                assertTrue(texts.contains("EMAIL#"))
                assertTrue(result.content.all { it is TextContent })
                assertTrue(deps.serverLog.entries.none { it.message.contains(email) })
            }
            verify(exactly = 1) { deps.typeInputController.commitText(email, 1) }
            verify(exactly = 0) { deps.typeInputController.getSurroundingText(any(), any(), any()) }
            coVerify(exactly = 0) { deps.screenCaptureProvider.captureScreenshotBitmap(any(), any()) }
        }

    @Test
    fun `slugged registered sequence routes the exact slugged child`() =
        runTest {
            val deps = McpIntegrationTestHelper.createMockDependencies()
            coEvery { deps.actionExecutor.tap(1f, 2f) } returns Result.success(Unit)
            McpIntegrationTestHelper.withTestApplication(deps, deviceSlug = "pixel") { client, _ ->
                val result =
                    client.callTool(
                        "android_pixel_run_actions",
                        mapOf(
                            "actions" to
                                listOf(mapOf("tool" to "android_pixel_tap", "arguments" to mapOf("x" to 1, "y" to 2))),
                        ),
                    )
                assertFalse(result.isError == true)
            }
            coVerify(exactly = 1) { deps.actionExecutor.tap(1f, 2f) }
        }

    private fun action(
        name: String,
        arguments: Map<String, Any> = emptyMap(),
    ): Map<String, Any> = mapOf("tool" to "android_$name", "arguments" to arguments)

    private fun setupScreen(
        deps: MockDependencies,
        text: String,
    ) {
        McpIntegrationTestHelper.setupMultiWindowMock(
            deps,
            AccessibilityNodeData(
                id = "node_text",
                className = "android.widget.TextView",
                text = text,
                bounds = BoundsData(0, 0, 1080, 2400),
                visible = true,
                enabled = true,
            ),
            ScreenInfo(width = 1080, height = 2400, densityDpi = 420, orientation = "portrait"),
        )
    }
}
