import { AuthorizationError } from "@cloudflare/workers-oauth-provider";
import { authenticateDevice } from "./devices";
import { equalHash, fields, hash, HttpError, json, limitedText, objectBody, secret, stringField } from "./http";
import { pairingPage } from "./pairing-page";
import { publicOrigin } from "./provisioner";
import type { GrantProps, PairingRecord } from "./types";

function cookieName(pairingId: string): string { return `phone_use_pair_${pairingId}`; }

function cookieValue(request: Request, pairingId: string): string {
  const name = `${cookieName(pairingId)}=`;
  const entry = (request.headers.get("Cookie") ?? "").split(";").map((v) => v.trim()).find((v) => v.startsWith(name));
  const value = entry?.slice(name.length);
  if (!value || !/^[a-zA-Z0-9_-]{43}$/.test(value)) throw new HttpError(403, "browser_binding_required", "Return to the browser that started this connection.");
  return value;
}

function cookie(env: Env, pairingId: string, value: string, ttl: number): string {
  const secure = publicOrigin(env).startsWith("https:") ? "; Secure" : "";
  return `${cookieName(pairingId)}=${value}; Path=/pairings/${pairingId}; HttpOnly; SameSite=Lax; Max-Age=${ttl}${secure}`;
}

export async function beginAuthorization(request: Request, env: Env): Promise<Response> {
  let authRequest;
  try { authRequest = await env.OAUTH_PROVIDER.parseAuthRequest(request); }
  catch (error) {
    if (error instanceof AuthorizationError) return json({ error: error.code, message: error.description }, 400);
    throw error;
  }
  if (authRequest.codeChallengeMethod !== "S256" || !authRequest.codeChallenge) throw new HttpError(400, "pkce_required", "Use PKCE S256.");
  if (authRequest.scope.some((scope) => !["mcp", "offline_access"].includes(scope))) throw new HttpError(400, "invalid_scope", "Unsupported OAuth scope.");
  if (authRequest.scope.length === 0) authRequest.scope = ["mcp"];
  if (!authRequest.scope.includes("mcp")) throw new HttpError(400, "invalid_scope", "The mcp scope is required.");
  const client = await env.OAUTH_PROVIDER.lookupClient(authRequest.clientId);
  if (!client) throw new HttpError(400, "invalid_client", "Unknown OAuth client.");
  const callback = new URL(authRequest.redirectUri);
  // Chrome checks form redirects too. Permit this validated callback without allowing CSP delimiter injection.
  const callbackSource = (callback.origin === "null" ? callback.protocol : callback.origin).replace(/[;\s]/g, encodeURIComponent);
  const pairingId = crypto.randomUUID();
  const browserSecret = secret();
  const approvalChallenge = secret();
  const ttl = Math.max(1, Math.min(600, Number(env.PAIRING_TTL_SECONDS) || 300));
  // This short code is only for matching screens; the 256-bit challenge and device credential authorize approval.
  const confirmationCode = String(crypto.getRandomValues(new Uint32Array(1))[0]! % 1_000_000).padStart(6, "0");
  const record: PairingRecord = {
    request: authRequest,
    clientName: client.clientName ?? "MCP client",
    browserHash: await hash(browserSecret),
    approvalHash: await hash(approvalChallenge),
    confirmationCode,
    expiresAt: Date.now() + ttl * 1000,
    status: "pending",
  };
  if (!await env.PAIRINGS.getByName(pairingId).create(record)) throw new HttpError(503, "pairing_unavailable", "Start a new connection.");
  const nonce = secret();
  const headers = new Headers({
    // no-referrer makes browser form POSTs send Origin:null. Keep only the origin, never URL parameters.
    "Cache-Control": "no-store", "Referrer-Policy": "strict-origin", "X-Content-Type-Options": "nosniff",
    "Set-Cookie": cookie(env, pairingId, browserSecret, ttl),
    "Content-Security-Policy": `default-src 'none'; script-src 'nonce-${nonce}'; style-src 'nonce-${nonce}'; connect-src 'self'; form-action 'self' ${callbackSource}; frame-ancestors 'none'; base-uri 'none'`,
  });
  if (request.headers.get("Accept")?.includes("application/json")) {
    headers.set("Content-Type", "application/json");
    return new Response(JSON.stringify({ pairing_id: pairingId, approval_challenge: approvalChallenge, confirmation_code: confirmationCode, browser_csrf: browserSecret, expires_at: record.expiresAt }), { headers });
  }
  headers.set("Content-Type", "text/html; charset=utf-8");
  return new Response(pairingPage({ pairingId, approvalChallenge, confirmationCode, clientName: record.clientName, callbackOrigin: new URL(authRequest.redirectUri).origin, browserSecret, androidPackage: env.PAIRING_ANDROID_PACKAGE, nonce }), { headers });
}

export async function pairingRoute(request: Request, env: Env, pairingId: string, operation: string): Promise<Response> {
  const stub = env.PAIRINGS.getByName(pairingId);
  if (operation === "status" && request.method === "GET") {
    const status = await stub.browserStatus(await hash(cookieValue(request, pairingId)));
    if (!status) throw new HttpError(410, "pairing_expired", "Start a new connection.");
    return json(status);
  }
  if (request.method !== "POST") throw new HttpError(405, "method_not_allowed", "Use POST.");
  if (operation === "details" || operation === "approve") {
    const device = await authenticateDevice(request, env);
    const body = await objectBody(request);
    fields(body, operation === "details" ? ["approval_challenge"] : ["approval_challenge", "confirmation_code"]);
    const challengeHash = await hash(stringField(body, "approval_challenge"));
    if (operation === "details") {
      const details = await stub.details(challengeHash);
      if (!details) throw new HttpError(410, "pairing_unavailable", "The pairing is invalid, expired or already approved.");
      return json({ client_name: details.clientName, callback_origin: details.callbackOrigin, scopes: details.scope, confirmation_code: details.confirmationCode, expires_at: details.expiresAt });
    }
    const bindingId = await stub.approve(challengeHash, stringField(body, "confirmation_code", 6), device.deviceId, device.record.epoch);
    if (!bindingId) throw new HttpError(409, "pairing_not_pending", "The pairing is invalid, expired or already approved.");
    return json({ approved: true, binding_id: bindingId });
  }
  if (operation !== "complete") throw new HttpError(404, "not_found", "Unknown pairing operation.");
  if (request.headers.get("Origin") !== publicOrigin(env)) throw new HttpError(403, "origin_mismatch", "Complete the request in the originating browser.");
  const browserSecret = cookieValue(request, pairingId);
  let csrf: string;
  if (request.headers.get("Content-Type")?.startsWith("application/json")) {
    const body = await objectBody(request); fields(body, ["browser_csrf"]); csrf = stringField(body, "browser_csrf");
  } else if (request.headers.get("Content-Type")?.startsWith("application/x-www-form-urlencoded")) {
    csrf = new URLSearchParams(await limitedText(request, 16 * 1024)).get("browser_csrf") ?? "";
  } else throw new HttpError(415, "unsupported_content_type", "Use JSON or a form.");
  const browserHash = await hash(browserSecret);
  if (!equalHash(browserHash, await hash(csrf))) throw new HttpError(403, "csrf_mismatch", "Browser confirmation is invalid.");
  // Consume first. A failure later cannot create a second grant by replaying this approval.
  const record = await stub.consume(browserHash);
  if (!record?.deviceId || record.epoch === undefined || !record.bindingId) throw new HttpError(409, "pairing_not_approved", "Pairing is pending, expired or already consumed.");
  const added = await env.DEVICES.getByName(record.deviceId).addBinding({ id: record.bindingId, epoch: record.epoch, clientName: record.clientName, revoked: false });
  if (!added) throw new HttpError(403, "device_revoked", "This phone was revoked. Start a new connection.");
  const props: GrantProps = { deviceId: record.deviceId, epoch: record.epoch, bindingId: record.bindingId, scopes: record.request.scope };
  const { redirectTo } = await env.OAUTH_PROVIDER.completeAuthorization({
    request: record.request, userId: record.deviceId, metadata: { bindingId: record.bindingId, clientName: record.clientName },
    scope: record.request.scope, props,
  });
  return new Response(null, { status: 302, headers: { Location: redirectTo, "Set-Cookie": cookie(env, pairingId, "", 0), "Cache-Control": "no-store", "Referrer-Policy": "no-referrer" } });
}
