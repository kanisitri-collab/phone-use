package com.danielealbano.androidremotecontrolmcp.mcp.tools

import io.modelcontextprotocol.kotlin.sdk.types.ToolAnnotations

private val OPEN_WORLD_TOOLS =
    setOf(
        "run_actions",
        "press_back",
        "tap",
        "long_press",
        "double_tap",
        "swipe",
        "scroll",
        "pinch",
        "custom_gesture",
        "click_node",
        "long_click_node",
        "tap_node",
        "scroll_to_node",
        "type_text",
        "type_append_text",
        "type_insert_text",
        "type_replace_text",
        "type_clear_text",
        "press_key",
        "download_from_url",
        "open_app",
        "send_intent",
        "open_uri",
        "notification_open",
        "notification_action",
        "notification_reply",
        "get_location",
        "get_shared_content",
        "share_file_via_web",
    )

private val CLOSED_WORLD_TOOLS =
    setOf(
        "find_nodes",
        "get_screen_state",
        "capture_screenshot",
        "press_home",
        "press_recents",
        "open_notifications",
        "open_quick_settings",
        "dismiss_keyboard",
        "get_clipboard",
        "set_clipboard",
        "wait_for_node",
        "wait_for_idle",
        "get_node_details",
        "list_storage_locations",
        "list_files",
        "read_file",
        "write_file",
        "append_file",
        "file_replace",
        "delete_file",
        "list_apps",
        "close_app",
        "list_cameras",
        "list_camera_photo_resolutions",
        "list_camera_video_resolutions",
        "take_camera_photo",
        "save_camera_photo",
        "save_camera_video",
        "notification_list",
        "notification_dismiss",
        "notification_snooze",
    )

/**
 * Effect hints describe the whole logged invocation, not only the core operation. Every call appends
 * to the visible persistent server log; retention can delete its oldest segments. Thus read-only is
 * false and destructive is true even for an observation whose core operation does not edit content.
 * The explicit inventory makes an unaudited new registration fail rather than silently omit hints.
 */
internal fun toolEffectAnnotations(toolName: String): ToolAnnotations =
    ToolAnnotations(
        readOnlyHint = false,
        destructiveHint = true,
        openWorldHint =
            when (toolName) {
                in OPEN_WORLD_TOOLS -> true
                in CLOSED_WORLD_TOOLS -> false
                else -> error("Missing effect annotations for tool '$toolName'")
            },
    )
