import { json, HttpError } from "./http";
import { provisionForDevice } from "./provisioner";
import type { GrantProps } from "./types";

/** A single attempt at the configured native /mcp endpoint. Never follows redirects or retries. */
export async function forwardMcp(request: Request, env: Env, props: GrantProps): Promise<Response> {
  const state = await env.DEVICES.getByName(props.deviceId).checkBinding(props.bindingId, props.epoch);
  if (state === "revoked") return json({ error: "device_grant_revoked", outcome: "not_sent" }, 403);
  if (state === "offline") return json({ error: "device_offline", outcome: "not_sent" }, 503);
  const target = await provisionForDevice(env, props.deviceId);
  if (!target) return json({ error: "device_unprovisioned", outcome: "not_sent" }, 503);
  const url = new URL(request.url);
  if (url.pathname !== "/mcp" || url.search || !["GET", "POST", "DELETE"].includes(request.method)) {
    throw new HttpError(405, "unsupported_transport_request", "Use the MCP endpoint with no routing parameters.");
  }
  const headers = new Headers({ Authorization: `Bearer ${target.nativeBearer}` });
  for (const key of ["Content-Type", "Accept", "MCP-Protocol-Version", "MCP-Session-Id", "Last-Event-ID"]) {
    const value = request.headers.get(key);
    if (value) headers.set(key, value);
  }
  const timeout = Number(env.FORWARD_TIMEOUT_MS);
  if (!Number.isSafeInteger(timeout) || timeout < 0) throw new HttpError(503, "invalid_configuration", "FORWARD_TIMEOUT_MS must be a nonnegative integer; zero adds no gateway deadline.");
  try {
    const response = await fetch(target.mcpUrl, { method: request.method, headers, body: request.body, redirect: "manual", signal: timeout === 0 ? undefined : AbortSignal.timeout(timeout) });
    if (response.status >= 300 && response.status < 400) {
      await response.body?.cancel();
      return uncertain("downstream_redirect_rejected");
    }
    if (response.status === 401 || response.status === 403) {
      await response.body?.cancel();
      return json({ error: "native_credentials_rejected", outcome: "rejected_by_device" }, 502);
    }
    const outgoing = new Headers({ "Cache-Control": "no-store", "X-Content-Type-Options": "nosniff" });
    for (const key of ["Content-Type", "MCP-Protocol-Version", "MCP-Session-Id"]) {
      const value = response.headers.get(key);
      if (value) outgoing.set(key, value);
    }
    // Pass the stream through; image blocks, content arrays and structured results stay unchanged.
    return new Response(response.body, { status: response.status, headers: outgoing });
  } catch { return uncertain("device_response_unavailable"); }
}

function uncertain(error: string): Response {
  return json({ error, outcome: "unknown", retryable: false, message: "The request may have reached the phone, but completion could not be confirmed. Observe the phone before deciding the next action. This gateway did not retry." }, 502);
}
