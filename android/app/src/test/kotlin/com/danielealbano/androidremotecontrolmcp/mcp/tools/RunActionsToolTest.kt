package com.danielealbano.androidremotecontrolmcp.mcp.tools

import com.danielealbano.androidremotecontrolmcp.data.model.ServerLogEntry
import com.danielealbano.androidremotecontrolmcp.data.model.ToolPermissionsConfig
import com.danielealbano.androidremotecontrolmcp.mcp.McpToolException
import com.danielealbano.androidremotecontrolmcp.testutil.RecordingServerLogRepository
import io.mockk.mockk
import io.modelcontextprotocol.kotlin.sdk.server.ClientConnection
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.IOException

class RunActionsToolTest {
    private val server =
        Server(
            Implementation(name = "sequence-test", version = "test"),
            ServerOptions(capabilities = ServerCapabilities(tools = ServerCapabilities.Tools(listChanged = false))),
        )
    private val log = RecordingServerLogRepository()
    private val registrar = LoggedToolRegistrar(server, log)
    private val connection = mockk<ClientConnection>()
    private val tool = RunActionsTool(server, "android_")

    @Test
    fun `actions keep the connection order arguments child images and structured results`() =
        runTest {
            val order = mutableListOf<String>()
            val image = ImageContent(data = "aW1hZ2U=", mimeType = "image/png")
            val data = json("""{"observed":"ready"}""")
            register("tap") { request ->
                assertSame(connection, this)
                assertEquals(json("""{"x":3,"y":4}"""), request.arguments)
                order += "tap-start"
                delay(20)
                order += "tap-end"
                ok("tap completed")
            }
            register("get_screen_state") { request ->
                assertSame(connection, this)
                assertEquals(null, request.arguments)
                order += "screen"
                CallToolResult(listOf(TextContent("observed text"), image), structuredContent = data)
            }
            val result =
                tool.execute(
                    json(
                        """{"actions":[{"tool":"android_tap","arguments":{"x":3,"y":4}},""" +
                            """{"tool":"android_get_screen_state"}]}""",
                    ),
                    connection,
                )

            assertEquals(listOf("tap-start", "tap-end", "screen"), order)
            assertFalse(result.isError == true)
            assertEquals(JsonPrimitive(2), result.structuredContent?.get("completed_count"))
            assertEquals(JsonPrimitive(1), result.structuredContent?.get("last_completed_index"))
            assertEquals(JsonNull, result.structuredContent?.get("failed_index"))
            assertTrue(result.content.contains(image))
            assertTrue(result.content.contains(TextContent("observed text")))
            assertEquals(
                data,
                result.structuredContent
                    ?.get("results")
                    ?.jsonArray
                    ?.get(1)
                    ?.jsonObject
                    ?.get("structured_content"),
            )
            assertTrue((result.content.first() as TextContent).text.startsWith(McpToolUtils.UNTRUSTED_CONTENT_WARNING))
            assertEquals(listOf("tap", "get_screen_state"), log.entries.map { it.toolName })
        }

    @Test
    fun `first error stops without replay and retains earlier and failing results`() =
        runTest {
            val attempted = mutableListOf<String>()
            register("tap") {
                attempted += "tap"
                ok("tap remains applied")
            }
            register("type_text") {
                attempted += "type"
                CallToolResult(listOf(TextContent("connection lost after dispatch")), isError = true)
            }
            register("press_home") {
                attempted += "home"
                ok("home")
            }

            val result = tool.execute(sequence("tap", "type_text", "press_home"), connection)

            assertEquals(listOf("tap", "type"), attempted)
            assertEquals(true, result.isError)
            assertEquals(JsonPrimitive(1), result.structuredContent?.get("completed_count"))
            assertEquals(JsonPrimitive(0), result.structuredContent?.get("last_completed_index"))
            assertEquals(JsonPrimitive(1), result.structuredContent?.get("failed_index"))
            assertEquals(JsonPrimitive(false), result.structuredContent?.get("replayed"))
            assertEquals(JsonPrimitive(false), result.structuredContent?.get("rolled_back"))
            assertTrue(result.content.contains(TextContent("tap remains applied")))
            assertTrue(result.content.contains(TextContent("connection lost after dispatch")))
            assertEquals(listOf("", "failed"), log.ofType(ServerLogEntry.Type.TOOL_CALL).map { it.message })
        }

    @Test
    fun `ordinary thrown failure becomes the indexed error and is not retried`() =
        runTest {
            var calls = 0
            register("tap") {
                calls++
                throw IOException("write uncertain")
            }
            val result = tool.execute(sequence("tap", "tap"), connection)
            assertEquals(1, calls)
            assertEquals(true, result.isError)
            assertEquals(JsonPrimitive(0), result.structuredContent?.get("failed_index"))
            assertEquals(JsonNull, result.structuredContent?.get("last_completed_index"))
            assertTrue(result.content.contains(TextContent("write uncertain")))
            assertEquals("failed", log.entries.single().message)
        }

    @Test
    fun `cancellation propagates and no subsequent action runs`() =
        runTest {
            val attempts = mutableListOf<String>()
            register("tap") {
                attempts += "tap"
                ok("done")
            }
            register("type_text") {
                attempts += "type"
                throw CancellationException("stopped")
            }
            register("press_home") {
                attempts += "home"
                ok("home")
            }
            assertThrows<CancellationException> { tool.execute(sequence("tap", "type_text", "press_home"), connection) }
            assertEquals(listOf("tap", "type"), attempts)
        }

    @Test
    fun `malformed structure and self calls fail before any dispatch`() =
        runTest {
            var calls = 0
            register("tap") {
                calls++
                ok("tap")
            }
            val invalid =
                listOf(
                    "{}",
                    """{"actions":[]}""",
                    """{"actions":{}}""",
                    """{"actions":[null]}""",
                    """{"actions":[{"tool":12}]}""",
                    """{"actions":[{"tool":""}]}""",
                    """{"actions":[{"tool":"android_tap","arguments":null}]}""",
                    """{"actions":[{"tool":"android_tap"},{"tool":"android_tap","arguments":[]}]}""",
                    """{"actions":[{"tool":"android_tap"},""" +
                        """{"tool":"android_run_actions","arguments":{"actions":[]}}]}""",
                )
            invalid.forEach { value ->
                assertThrows<McpToolException.InvalidParams> { tool.execute(json(value), connection) }
            }
            assertEquals(0, calls)
        }

    @Test
    fun `unknown and removed tools cannot bypass the current registry`() =
        runTest {
            var textCalls = 0
            register("type_text") {
                textCalls++
                ok("text")
            }
            register("tap") {
                server.removeTool("android_type_text")
                ok("tap")
            }
            val result = tool.execute(sequence("tap", "type_text"), connection)
            assertEquals(0, textCalls)
            assertEquals(true, result.isError)
            assertEquals(JsonPrimitive(1), result.structuredContent?.get("failed_index"))
            val unknown = tool.execute(sequence("unregistered"), connection)
            assertEquals(true, unknown.isError)
            assertEquals(JsonPrimitive(0), unknown.structuredContent?.get("completed_count"))
        }

    @Test
    fun `schema lists enabled prefixed tools and toggle removes sequence itself`() {
        register("tap") { ok("tap") }
        val perms = ToolPermissionsConfig(disabledTools = setOf("run_actions"))
        registerRunActionsTool(server, registrar, "android_", perms)
        assertFalse(server.tools.containsKey("android_run_actions"))
        tool.register(registrar)
        val schema =
            server.tools
                .getValue("android_run_actions")
                .tool.inputSchema
        val item =
            schema.properties
                ?.get("actions")
                ?.jsonObject
                ?.get("items")
                ?.jsonObject
        assertEquals(
            listOf(JsonPrimitive("android_tap")),
            item
                ?.get("properties")
                ?.jsonObject
                ?.get("tool")
                ?.jsonObject
                ?.get("enum")
                ?.jsonArray
                ?.toList(),
        )
        assertEquals(
            false,
            server.tools
                .getValue("android_run_actions")
                .tool.annotations
                ?.readOnlyHint,
        )
        assertEquals(
            true,
            server.tools
                .getValue("android_run_actions")
                .tool.annotations
                ?.destructiveHint,
        )
        assertEquals(
            true,
            server.tools
                .getValue("android_run_actions")
                .tool.annotations
                ?.openWorldHint,
        )
    }

    @Test
    fun `device slug names dispatch and reject their own nested sequence`() =
        runTest {
            registrar.addTool("tap", "android_pixel_tap", "test", ToolSchema()) { ok("slug tap") }
            val slugged = RunActionsTool(server, "android_pixel_")
            val result = slugged.execute(json("""{"actions":[{"tool":"android_pixel_tap"}]}"""), connection)
            assertFalse(result.isError == true)
            assertTrue(result.content.contains(TextContent("slug tap")))
            assertThrows<McpToolException.InvalidParams> {
                slugged.execute(json("""{"actions":[{"tool":"android_pixel_run_actions"}]}"""), connection)
            }
        }

    private fun register(
        name: String,
        handler: suspend ClientConnection.(CallToolRequest) -> CallToolResult,
    ) = registrar.addTool(name, "android_$name", "test", ToolSchema(), handler)

    private fun sequence(vararg tools: String): JsonObject =
        json("""{"actions":[${tools.joinToString(",") { """{"tool":"android_$it"}""" }}]}""")

    private fun json(value: String): JsonObject = Json.parseToJsonElement(value).jsonObject

    private fun ok(text: String): CallToolResult = CallToolResult(listOf(TextContent(text)))
}
