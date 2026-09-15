package com.danielealbano.androidremotecontrolmcp.mcp.tools

import com.danielealbano.androidremotecontrolmcp.data.model.ToolPermissionsConfig
import com.danielealbano.androidremotecontrolmcp.mcp.McpToolException
import io.modelcontextprotocol.kotlin.sdk.server.ClientConnection
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.ContentBlock
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.coroutines.coroutineContext

/** Runs an ordered sequence through the same enabled, logged handlers used by individual calls. */
class RunActionsTool(
    private val server: Server,
    private val toolNamePrefix: String,
) {
    suspend fun execute(
        arguments: JsonObject?,
        connection: ClientConnection,
    ): CallToolResult {
        val actions = parseActions(arguments)
        val results = mutableListOf<ActionResult>()
        for ((index, action) in actions.withIndex()) {
            coroutineContext.ensureActive()
            val result = dispatch(action, connection)
            results += ActionResult(index, action.name, result)
            if (result.isError == true) break
        }
        return sequenceResult(actions.size, results)
    }

    private fun parseActions(arguments: JsonObject?): List<CallToolRequest> {
        val actions = arguments?.get("actions") as? JsonArray
        if (actions.isNullOrEmpty()) {
            throw McpToolException.InvalidParams("Parameter 'actions' must be a non-empty array")
        }
        return actions.mapIndexed { index, element ->
            val action = element as? JsonObject
            val name = actionName(action, index)
            val params = action?.get("arguments")
            if (params != null && params !is JsonObject) {
                throw McpToolException.InvalidParams("Action $index 'arguments' must be an object when supplied")
            }
            CallToolRequest(CallToolRequestParams(name = name, arguments = params))
        }
    }

    private fun actionName(
        action: JsonObject?,
        index: Int,
    ): String {
        val name = action?.get("tool") as? JsonPrimitive
        if (name == null || !name.isString || name.content.isBlank()) {
            throw McpToolException.InvalidParams("Action $index requires a non-empty string 'tool'")
        }
        if (name.content == "$toolNamePrefix$TOOL_NAME") {
            throw McpToolException.InvalidParams("Nested $TOOL_NAME calls are not supported")
        }
        return name.content
    }

    private suspend fun dispatch(
        request: CallToolRequest,
        connection: ClientConnection,
    ): CallToolResult =
        runCatching {
            val registered =
                server.tools[request.name]
                    ?: throw McpToolException.InvalidParams("Tool '${request.name}' is not enabled or registered")
            registered.handler(connection, request)
        }.getOrElse { error ->
            if (error is CancellationException || error !is Exception) throw error
            CallToolResult(
                content = listOf(TextContent(text = error.message ?: "Tool execution failed")),
                isError = true,
            )
        }

    fun register(registrar: LoggedToolRegistrar) {
        registrar.addTool(
            toolName = TOOL_NAME,
            name = "$toolNamePrefix$TOOL_NAME",
            description =
                "Prefer this tool for already-known consecutive taps, typing, gestures or navigation. " +
                    "Run a short model-chosen sequence of enabled tools in order, " +
                    "avoiding a round trip between actions. " +
                    "Use exact MCP tool names and their ordinary arguments. Each call keeps its existing validation, " +
                    "permissions, privacy handling and execution log. Stops on the first error; returns zero-based " +
                    "completed/failed indexes and each attempted tool's content. Earlier effects remain; " +
                    "nothing is replayed or rolled back. No implicit waits or UI verification are added. " +
                    "Include observation or wait tools when needed, then assess the returned UI. " +
                    "Concurrent separate requests can interleave. Nested run_actions calls are not supported.",
            inputSchema = actionSchema(),
        ) { request -> execute(request.arguments, this) }
    }

    private fun actionSchema(): ToolSchema =
        ToolSchema(
            properties =
                buildJsonObject {
                    putJsonObject("actions") {
                        put("type", "array")
                        put("minItems", 1)
                        putJsonObject("items") {
                            put("type", "object")
                            put("required", JsonArray(listOf(JsonPrimitive("tool"))))
                            putJsonObject("properties") {
                                putJsonObject("tool") {
                                    put("type", "string")
                                    put(
                                        "description",
                                        "Exact enabled MCP tool name, including its Android/device prefix",
                                    )
                                    val names =
                                        server.tools.keys
                                            .filter { it != "$toolNamePrefix$TOOL_NAME" }
                                            .sorted()
                                    if (names.isNotEmpty()) put("enum", JsonArray(names.map(::JsonPrimitive)))
                                }
                                putJsonObject("arguments") {
                                    put("type", "object")
                                    put(
                                        "description",
                                        "Ordinary arguments for the selected tool; omit for no arguments",
                                    )
                                }
                            }
                        }
                    }
                },
            required = listOf("actions"),
        )

    companion object {
        const val TOOL_NAME = "run_actions"
    }
}

private data class ActionResult(
    val index: Int,
    val tool: String,
    val result: CallToolResult,
)

private fun sequenceResult(
    total: Int,
    results: List<ActionResult>,
): CallToolResult {
    val failure = results.lastOrNull()?.takeIf { it.result.isError == true }
    val completed = results.size - if (failure == null) 0 else 1
    val summary =
        buildJsonObject {
            put("total_actions", total)
            put("completed_count", completed)
            put("last_completed_index", if (completed > 0) JsonPrimitive(completed - 1) else JsonNull)
            put("failed_index", failure?.index?.let(::JsonPrimitive) ?: JsonNull)
            put("replayed", false)
            put("rolled_back", false)
            put(
                "results",
                buildJsonArray {
                    results.forEach { action ->
                        add(
                            buildJsonObject {
                                put("index", action.index)
                                put("tool", action.tool)
                                put("is_error", action.result.isError == true)
                                action.result.structuredContent?.let { put("structured_content", it) }
                            },
                        )
                    }
                },
            )
        }
    val content = mutableListOf<ContentBlock>(TextContent(text = summary.toString()))
    results.forEach { action ->
        content += TextContent(text = "Action ${action.index}: ${action.tool}")
        content += action.result.content
    }
    return McpToolUtils.untrustedResult(content).copy(structuredContent = summary, isError = failure != null)
}

fun registerRunActionsTool(
    server: Server,
    registrar: LoggedToolRegistrar,
    toolNamePrefix: String,
    perms: ToolPermissionsConfig = ToolPermissionsConfig(),
) {
    if (perms.isToolEnabled(RunActionsTool.TOOL_NAME)) {
        RunActionsTool(server, toolNamePrefix).register(registrar)
    }
}
