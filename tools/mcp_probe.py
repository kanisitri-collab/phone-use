#!/usr/bin/env python3
"""Inspect a Streamable HTTP MCP server or call one explicitly named tool.

Python 3.10+, standard library only. No automatic retries, redirects or raw logs.
SPDX-License-Identifier: MIT
"""
from __future__ import annotations

import argparse
import base64
import http.client
import json
from pathlib import Path
import sys
import time
from urllib.parse import urlsplit


PROTOCOL_VERSION = "2025-06-18"


class ProbeError(Exception):
    """A diagnostic that contains no response body, URL or credential."""


class Client:
    def __init__(self, endpoint: str, token: str, timeout: float, max_bytes: int):
        self.url = urlsplit(endpoint)
        if (self.url.scheme not in ("http", "https") or not self.url.hostname
                or self.url.username is not None or self.url.password is not None
                or self.url.fragment):
            raise ProbeError("Use an HTTP(S) endpoint without credentials or a fragment")
        try:
            self.port = self.url.port
        except ValueError:
            raise ProbeError("Invalid endpoint port") from None
        if not token or "\n" in token or "\r" in token:
            raise ProbeError("The token file must contain one nonempty bearer token")
        self.token, self.timeout, self.max_bytes = token, timeout, max_bytes
        self.session = None
        self.protocol = None
        self.next_id = 0
        self.tool_attempted = False
        self.tool_completed = False

    def _read_result(self, response: http.client.HTTPResponse, request_id: int) -> dict:
        content_type = response.getheader("Content-Type", "").split(";")[0].strip().lower()
        if content_type == "text/event-stream":
            total, data = 0, []
            deadline = time.monotonic() + self.timeout
            while time.monotonic() < deadline:
                line = response.readline(self.max_bytes - total + 1)
                total += len(line)
                if total > self.max_bytes:
                    raise ProbeError("Response exceeds --max-bytes")
                if not line:
                    raise ProbeError("Event stream ended before the requested result")
                line = line.decode("utf-8").rstrip("\r\n")
                if not line:
                    if data:
                        event = json.loads("\n".join(data))
                        data = []
                        if isinstance(event, dict) and event.get("id") == request_id:
                            return event
                elif line.startswith("data:"):
                    data.append(line[5:].removeprefix(" "))
            raise ProbeError("Event stream timed out")
        if content_type != "application/json":
            raise ProbeError("Expected a JSON or server-sent-event MCP response")
        raw = response.read(self.max_bytes + 1)
        if len(raw) > self.max_bytes:
            raise ProbeError("Response exceeds --max-bytes")
        result = json.loads(raw)
        if not isinstance(result, dict):
            raise ProbeError("Expected one JSON-RPC response object")
        return result

    def request(self, method: str, params: dict | None = None, *, notification: bool = False) -> tuple[dict, float]:
        self.next_id += 1
        request_id = self.next_id
        body = {"jsonrpc": "2.0", "method": method}
        if not notification:
            body["id"] = request_id
        if params is not None:
            body["params"] = params
        headers = {"Content-Type": "application/json", "Accept": "application/json, text/event-stream",
                   "Authorization": "Bearer " + self.token}
        if self.session:
            headers["Mcp-Session-Id"] = self.session
        if self.protocol:
            headers["MCP-Protocol-Version"] = self.protocol
        path = self.url.path or "/"
        if self.url.query:
            path += "?" + self.url.query
        connection_type = http.client.HTTPSConnection if self.url.scheme == "https" else http.client.HTTPConnection
        connection = connection_type(self.url.hostname, self.port, timeout=self.timeout)
        started = time.monotonic()
        try:
            encoded = json.dumps(body, allow_nan=False).encode("utf-8")
            if method == "tools/call":
                self.tool_attempted = True
            connection.request("POST", path, encoded, headers)
            response = connection.getresponse()
            if response.status not in (200, 202, 204):
                raise ProbeError(f"HTTP {response.status}; response body omitted")
            self.session = response.getheader("Mcp-Session-Id") or self.session
            if notification:
                return {}, (time.monotonic() - started) * 1000
            message = self._read_result(response, request_id)
            if message.get("jsonrpc") != "2.0" or message.get("id") != request_id:
                raise ProbeError("Mismatched JSON-RPC response")
            if "error" in message:
                error = message["error"]
                code = error.get("code") if isinstance(error, dict) else None
                suffix = f" {code}" if isinstance(code, int) else ""
                raise ProbeError(f"JSON-RPC error{suffix}; message and data omitted")
            result = message.get("result")
            if not isinstance(result, dict):
                raise ProbeError("Missing MCP result object")
            if method == "tools/call":
                self.tool_completed = True
            return result, (time.monotonic() - started) * 1000
        finally:
            connection.close()

    def initialize(self) -> None:
        result, _ = self.request("initialize", {
            "protocolVersion": PROTOCOL_VERSION, "capabilities": {},
            "clientInfo": {"name": "phone-use-research-probe", "version": "0.1"},
        })
        if result.get("protocolVersion") != PROTOCOL_VERSION:
            raise ProbeError("The server negotiated a protocol version this probe does not support")
        self.protocol = PROTOCOL_VERSION
        self.request("notifications/initialized", notification=True)

    def tools(self) -> list[dict]:
        tools, seen, params = [], set(), {}
        while True:
            result, _ = self.request("tools/list", params)
            page = result.get("tools")
            if not isinstance(page, list) or not all(isinstance(tool, dict) for tool in page):
                raise ProbeError("Invalid tool-discovery response")
            tools.extend(page)
            cursor = result.get("nextCursor")
            if cursor is None:
                return tools
            if not isinstance(cursor, str) or cursor in seen:
                raise ProbeError("Invalid or repeated discovery cursor")
            seen.add(cursor)
            params = {"cursor": cursor}


def save_images(content: list[dict], directory: Path) -> list[str]:
    suffixes = {"image/png": ".png", "image/jpeg": ".jpg", "image/webp": ".webp"}
    paths = []
    for index, block in enumerate(content, 1):
        if block.get("type") != "image":
            continue
        suffix = suffixes.get(block.get("mimeType"))
        if suffix is None:
            raise ProbeError("Result received, but an image has an unsupported MIME type")
        path = directory / f"image-{index}{suffix}"
        decoded = base64.b64decode(block["data"], validate=True)
        with path.open("xb") as stream:
            stream.write(decoded)
        paths.append(str(path))
    return paths


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--endpoint", required=True, help="Your MCP Streamable HTTP endpoint")
    parser.add_argument("--token-file", required=True, type=Path, help="Private file containing your bearer token")
    parser.add_argument("--timeout", type=float, default=30, help="Request/socket timeout in seconds (default: 30)")
    parser.add_argument("--max-bytes", type=int, default=32 * 1024 * 1024, help="Maximum response size (default: 32 MiB)")
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("list", help="List exact tool names; follows discovery pagination")
    describe = commands.add_parser("describe", help="Show one tool's schema, description and annotations")
    describe.add_argument("tool")
    call = commands.add_parser("call", help="Call one exact tool name once")
    call.add_argument("tool")
    call.add_argument("--args-file", type=Path, help="JSON object of tool arguments; omitted means {}")
    call.add_argument("--show-text", action="store_true", help="Print returned text, which can contain screen content")
    call.add_argument("--save-images", type=Path, help="Save returned images into a new directory you specify")
    args = parser.parse_args()
    if args.timeout <= 0 or args.max_bytes <= 0:
        parser.error("--timeout and --max-bytes must be positive")
    client = None
    try:
        arguments = {}
        if args.command == "call" and args.args_file:
            arguments = json.loads(args.args_file.read_text(encoding="utf-8-sig"))
            if not isinstance(arguments, dict):
                raise ProbeError("The argument file must contain one JSON object")
            json.dumps(arguments, allow_nan=False)
        if args.command == "call" and args.save_images:
            args.save_images.mkdir(parents=True, exist_ok=False)
        token = args.token_file.read_text(encoding="utf-8-sig").strip()
        client = Client(args.endpoint, token, args.timeout, args.max_bytes)
        client.initialize()
        if args.command in ("list", "describe"):
            tools = client.tools()
            if args.command == "list":
                output = {"tools": [tool.get("name") for tool in tools]}
            else:
                tool = next((tool for tool in tools if tool.get("name") == args.tool), None)
                if tool is None:
                    raise ProbeError("Requested tool was not found in discovery")
                output = {key: tool[key] for key in ("name", "title", "description", "inputSchema", "outputSchema", "annotations") if key in tool}
            failed = False
        else:
            result, elapsed = client.request("tools/call", {"name": args.tool, "arguments": arguments})
            content = result.get("content", [])
            if not isinstance(content, list) or not all(isinstance(block, dict) for block in content):
                raise ProbeError("Result received, but its content has an unsupported shape")
            failed = result.get("isError") is True
            output = {"tool": args.tool, "is_error": failed, "request_elapsed_ms": round(elapsed, 1),
                      "content_types": [block.get("type") for block in content],
                      "text_characters": sum(len(block.get("text", "")) for block in content if block.get("type") == "text")}
            if args.show_text:
                output["text"] = [block.get("text", "") for block in content if block.get("type") == "text"]
            if args.save_images:
                output["saved_images"] = save_images(content, args.save_images)
        output["protocol_version"] = client.protocol
        output["session_header_present"] = bool(client.session)
        print(json.dumps(output, ensure_ascii=False, indent=2))
        return 1 if failed else 0
    except (OSError, ValueError, KeyError, TypeError, http.client.HTTPException, ProbeError) as error:
        message = str(error) if isinstance(error, ProbeError) else f"Probe failed ({type(error).__name__}); details omitted"
        if client and client.tool_attempted and not client.tool_completed:
            message += ". The tool may have executed. Inspect fresh state before another action; nothing was retried."
        elif client and client.tool_completed:
            message += ". A result was already received; do not repeat the action to recover its output."
        print(json.dumps({"error": message}), file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        print("Interrupted; nothing was retried. If a tool was sent, inspect state before another action.", file=sys.stderr)
        return 130


if __name__ == "__main__":
    raise SystemExit(main())
