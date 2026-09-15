package com.danielealbano.androidremotecontrolmcp.mcp.tools

import android.view.inputmethod.SurroundingText
import com.danielealbano.androidremotecontrolmcp.mcp.McpToolException
import com.danielealbano.androidremotecontrolmcp.services.accessibility.AccessibilityServiceProvider
import com.danielealbano.androidremotecontrolmcp.services.accessibility.TypeInputController
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.coroutineContext

internal fun usesPacedTyping(arguments: JsonObject?): Boolean =
    arguments?.let { "typing_speed" in it || "typing_speed_variance" in it } == true

/** Text and its absolute start position, used only to prepare the requested native edit. */
internal data class EditingText(
    val text: String,
    val offset: Int,
)

internal fun editingText(
    surrounding: SurroundingText?,
    accessibilityServiceProvider: AccessibilityServiceProvider,
    observedText: String? = null,
): EditingText? =
    if (surrounding != null && surrounding.offset >= 0) {
        EditingText(surrounding.text.toString(), surrounding.offset)
    } else if (observedText != null) {
        // Empty text is a usable observation. Do not discard it as if it were missing.
        EditingText(observedText, 0)
    } else if (surrounding == null) {
        null
    } else {
        // Android permits offset=-1 when the input connection cannot report an absolute position.
        // The existing focused-node read supplies full field text, whose start is the document start.
        val focused = findFocusedEditableNode(accessibilityServiceProvider)
        try {
            focused?.text?.toString()?.let { EditingText(it, 0) }
        } finally {
            @Suppress("DEPRECATION")
            focused?.recycle()
        }
    }

/** Send once. The caller returns a best-effort observation; it never automatically replays the edit. */
internal suspend fun commitBulkText(
    text: String,
    controller: TypeInputController,
) {
    coroutineContext.ensureActive()
    if (text.isNotEmpty() && !controller.commitText(text, 1)) {
        throw McpToolException.ActionFailed("Input connection lost: commitText returned false; bulk text was not sent.")
    }
}
