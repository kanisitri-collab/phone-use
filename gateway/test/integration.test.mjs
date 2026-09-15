import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { mockPhone, localGateway, secret, delay } from "./runtime.mjs";

let a, b, c, runtime, deviceA, deviceB, deviceC, client;
const jsonHeaders = { "Content-Type": "application/json" };
const request = (path, options) => fetch(runtime.origin + path, { redirect: "manual", ...options });
const deviceHeader = (device) => `Device ${device.device_id}.${device.device_credential}`;
const devicePost = (device, path, body) => request(path, { method: "POST", headers: { ...jsonHeaders, Authorization: deviceHeader(device) }, body: JSON.stringify(body) });

async function enroll(name) {
  const response = await request("/devices/enroll", { method: "POST", headers: jsonHeaders, body: JSON.stringify({ enrollment_ticket: runtime.tickets.get(name) }) });
  assert.equal(response.status, 201); return response.json();
}

async function begin() {
  const verifier = secret();
  const challenge = createHash("sha256").update(verifier).digest("base64url");
  const params = new URLSearchParams({ response_type: "code", client_id: client.client_id, redirect_uri: "http://127.0.0.1/callback", scope: "mcp offline_access", state: secret(), code_challenge: challenge, code_challenge_method: "S256", resource: runtime.origin + "/mcp" });
  const response = await request("/authorize?" + params, { headers: { Accept: "application/json" } });
  assert.equal(response.status, 200, await failureText(response));
  const body = await response.json();
  return { ...body, verifier, authorizationPath: "/authorize?" + params, state: params.get("state"), cookie: response.headers.get("Set-Cookie").split(";")[0] };
}

async function failureText(response) { return response.ok ? "" : response.clone().text(); }
const approve = (pair, device) => devicePost(device, `/pairings/${pair.pairing_id}/approve`, { approval_challenge: pair.approval_challenge, confirmation_code: pair.confirmation_code });
const complete = (pair, overrides = {}) => request(`/pairings/${pair.pairing_id}/complete`, { method: "POST", headers: { ...jsonHeaders, Origin: runtime.origin, Cookie: pair.cookie, ...overrides }, body: JSON.stringify({ browser_csrf: pair.browser_csrf }) });
const tokenRequest = (params) => request("/oauth/token", { method: "POST", headers: { "Content-Type": "application/x-www-form-urlencoded" }, body: new URLSearchParams(params) });

async function exchange(pair, response) {
  assert.equal(response.status, 302, await failureText(response));
  const redirect = new URL(response.headers.get("Location"));
  assert.equal(redirect.origin + redirect.pathname, "http://127.0.0.1/callback");
  assert.equal(redirect.searchParams.get("state"), pair.state);
  const params = { grant_type: "authorization_code", client_id: client.client_id, redirect_uri: "http://127.0.0.1/callback", code_verifier: pair.verifier, code: redirect.searchParams.get("code"), resource: runtime.origin + "/mcp" };
  const token = await tokenRequest(params);
  assert.equal(token.status, 200, await failureText(token));
  return { ...await token.json(), codeParams: params };
}

async function connect(device) {
  const pair = await begin();
  const approval = await approve(pair, device);
  assert.equal(approval.status, 200, await failureText(approval));
  const { binding_id } = await approval.json();
  return { ...await exchange(pair, await complete(pair)), binding_id };
}

const rpc = (token, method = "tools/call", params = { name: "get_screen_state", arguments: {} }, extra = {}) => request("/mcp", { method: "POST", headers: { ...jsonHeaders, Accept: "application/json, text/event-stream", Authorization: `Bearer ${token}`, "MCP-Protocol-Version": "2025-03-26", ...extra }, body: JSON.stringify({ jsonrpc: "2.0", id: 7, method, params }) });

before(async () => {
  a = await mockPhone("phone-a"); b = await mockPhone("phone-b"); c = await mockPhone("phone-c");
  runtime = await localGateway([a, b, c]);
  deviceA = await enroll(a.name); deviceB = await enroll(b.name); deviceC = await enroll(c.name);
  const registration = await request("/oauth/register", { method: "POST", headers: jsonHeaders, body: JSON.stringify({ client_name: "ChatGPT <unverified>", redirect_uris: ["http://127.0.0.1/callback"], token_endpoint_auth_method: "none", grant_types: ["authorization_code", "refresh_token"], response_types: ["code"] }) });
  assert.equal(registration.status, 201, await failureText(registration)); client = await registration.json();
});

after(async () => { await runtime?.stop(); await Promise.all([a?.close(), b?.close(), c?.close()]); });

test("public discovery, DCR and PKCE; unauthenticated MCP and malformed enrollment fail closed", async () => {
  const metadata = await request("/.well-known/oauth-authorization-server");
  assert.equal(metadata.status, 200); const m = await metadata.json();
  assert.ok(m.code_challenge_methods_supported.includes("S256")); assert.equal(m.token_endpoint, runtime.origin + "/oauth/token");
  assert.equal((await rpc("wrong")).status, 401);
  const injection = await request("/devices/enroll", { method: "POST", headers: jsonHeaders, body: JSON.stringify({ enrollment_ticket: runtime.tickets.get(a.name), mcp_url: "http://127.0.0.1:1/mcp" }) });
  assert.equal(injection.status, 400);
  const reuse = await request("/devices/enroll", { method: "POST", headers: jsonHeaders, body: JSON.stringify({ enrollment_ticket: runtime.tickets.get(a.name) }) });
  assert.equal(reuse.status, 409);
  assert.equal((await request(`/authorize?response_type=code&client_id=${client.client_id}&redirect_uri=http%3A%2F%2F127.0.0.1%2Fcallback`)).status, 400);
});

test("device proof, browser binding and atomic approval prevent cross-phone pairing/replay", async () => {
  const pair = await begin();
  assert.equal((await complete(pair)).status, 409);
  assert.equal((await devicePost(deviceA, `/pairings/${pair.pairing_id}/approve`, { approval_challenge: "wrong", confirmation_code: pair.confirmation_code })).status, 409);
  assert.equal((await approve(pair, { ...deviceA, device_credential: secret() })).status, 401);
  const detail = await devicePost(deviceA, `/pairings/${pair.pairing_id}/details`, { approval_challenge: pair.approval_challenge });
  assert.equal(detail.status, 200); const details = await detail.json(); assert.equal(details.confirmation_code, pair.confirmation_code);
  assert.equal(details.client_name, "ChatGPT <unverified>"); assert.equal(details.callback_origin, "http://127.0.0.1");
  const review = await request(pair.authorizationPath, { headers: { Accept: "text/html" } }); const html = await review.text();
  assert.ok(html.includes("Client name (self-reported)</dt><dd>ChatGPT &lt;unverified&gt;"));
  assert.ok(html.includes("Callback destination</dt><dd>http://127.0.0.1</dd>"));
  assert.ok(!html.includes("<unverified>"));
  const nonce = /<script nonce="([a-zA-Z0-9_-]{43})">/.exec(html)?.[1];
  assert.ok(nonce); assert.ok(review.headers.get("Content-Security-Policy").includes(`script-src 'nonce-${nonce}'`));
  const intent = /href="(intent:[^"]+)"/.exec(html)?.[1]?.replaceAll("&amp;", "&");
  assert.ok(intent?.endsWith("#Intent;scheme=phoneuse;package=com.danielealbano.androidremotecontrolmcp.foss.debug;end"));
  const appLink = new URL(intent);
  assert.equal(appLink.hostname, "pair");
  assert.deepEqual([...appLink.searchParams.keys()].sort(), ["approval_challenge", "pairing_id"]);
  assert.match(appLink.searchParams.get("approval_challenge"), /^[a-zA-Z0-9_-]{43}$/);
  const responses = await Promise.all([approve(pair, deviceA), approve(pair, deviceB)]);
  assert.deepEqual(responses.map((r) => r.status).sort(), [200, 409]);
  const winningPhone = responses[0].status === 200 ? a : b;
  assert.equal((await complete(pair, { Cookie: pair.cookie.split("=")[0] + "=" + secret() })).status, 403);
  assert.equal((await complete(pair, { Origin: "https://evil.example" })).status, 403);
  const completions = await Promise.all([complete(pair), complete(pair)]);
  assert.deepEqual(completions.map((r) => r.status).sort(), [302, 409]);
  const token = await exchange(pair, completions.find((r) => r.status === 302));
  const response = await rpc(token.access_token); assert.equal(response.status, 200);
  assert.equal((await response.json()).result.structuredContent.device, winningPhone.name);
  assert.equal((await tokenRequest(token.codeParams)).status, 400);
});

test("two device grants route independently and caller headers/query cannot select another device", async () => {
  const ta = await connect(deviceA); const tb = await connect(deviceB);
  const ra = await rpc(ta.access_token, "tools/call", { name: "tap", arguments: { x: 9, y: 12 } }, { "X-Device-Id": b.name, Cookie: "user-cookie=not-forwarded" });
  const rb = await rpc(tb.access_token);
  assert.equal((await ra.json()).result.structuredContent.device, a.name);
  assert.equal((await rb.json()).result.structuredContent.device, b.name);
  assert.equal(a.calls.at(-1).headers.cookie, undefined); assert.equal(a.calls.at(-1).headers["x-device-id"], undefined);
  assert.equal(a.calls.at(-1).headers.authorization, `Bearer ${a.bearer}`);
  const injection = await request(`/mcp?device_id=${b.name}`, { method: "POST", headers: { ...jsonHeaders, Authorization: `Bearer ${ta.access_token}` }, body: '{"jsonrpc":"2.0","id":1,"method":"tools/list"}' });
  assert.equal(injection.status, 405);
  assert.equal((await devicePost(deviceA, `/devices/${b.name}/availability`, { available: false })).status, 401);
});

test("native image blocks/results and older companion tool discovery pass through unchanged", async () => {
  const ta = await connect(deviceA); const tb = await connect(deviceB);
  const image = await rpc(ta.access_token, "tools/call", { name: "image", arguments: {} });
  assert.equal(image.status, 200); assert.deepEqual((await image.json()).result, a.imageResult); assert.equal(image.headers.get("Set-Cookie"), null);
  const old = await rpc(ta.access_token, "initialize", {}); assert.equal((await old.json()).result.serverInfo.version, "legacy");
  const oldTools = await rpc(ta.access_token, "tools/list", {}); const newTools = await rpc(tb.access_token, "tools/list", {});
  assert.ok(!(await oldTools.json()).result.tools.some((t) => t.name === "run_actions"));
  assert.ok((await newTools.json()).result.tools.some((t) => t.name === "run_actions"));
  const initialized = await request("/mcp", { method: "POST", headers: { ...jsonHeaders, Authorization: `Bearer ${ta.access_token}` }, body: '{"jsonrpc":"2.0","method":"notifications/initialized"}' });
  assert.equal(initialized.status, 202); assert.equal(await initialized.text(), "");
});

test("MCP request bytes stream without a gateway size/schema limit; native validation remains authoritative", async () => {
  const token = await connect(deviceA);
  const large = JSON.stringify({ jsonrpc: "2.0", id: 8, method: "tools/call", params: { name: "image", arguments: { data: "x".repeat(4 * 1024 * 1024 + 100) } } });
  const response = await request("/mcp", { method: "POST", headers: { ...jsonHeaders, Authorization: `Bearer ${token.access_token}` }, body: large });
  assert.equal(response.status, 200); assert.equal(a.calls.at(-1).raw.length, large.length); assert.equal(a.calls.at(-1).raw, large);
  const malformed = await request("/mcp", { method: "POST", headers: { ...jsonHeaders, Authorization: `Bearer ${token.access_token}` }, body: "{not json" });
  assert.equal(malformed.status, 400); assert.equal(await malformed.text(), '{"error":"native_invalid_json"}');
});

test("known offline state does not send, while dropped/timeout responses are uncertain and never retried", async () => {
  const token = await connect(deviceA);
  assert.equal((await devicePost(deviceA, `/devices/${a.name}/availability`, { available: false })).status, 200);
  const count = a.calls.length; const offline = await rpc(token.access_token);
  assert.equal(offline.status, 503); assert.equal((await offline.json()).outcome, "not_sent"); assert.equal(a.calls.length, count);
  await devicePost(deviceA, `/devices/${a.name}/availability`, { available: true });
  const before = a.writes;
  for (const name of ["drop_after_write", "slow_after_write"]) {
    const response = await rpc(token.access_token, "tools/call", { name, arguments: {} });
    assert.equal(response.status, 502); const body = await response.json(); assert.equal(body.outcome, "unknown"); assert.equal(body.retryable, false);
  }
  await delay(1100); assert.equal(a.writes, before + 2);
  const redirected = await rpc(token.access_token, "tools/call", { name: "redirect", arguments: {} });
  assert.equal(redirected.status, 502); assert.equal((await redirected.json()).error, "downstream_redirect_rejected");
});

test("OAuth refresh cannot change resource, and device/grant revocation blocks access and refresh immediately", async () => {
  const token = await connect(deviceC);
  const wrongResource = await tokenRequest({ grant_type: "refresh_token", refresh_token: token.refresh_token, client_id: client.client_id, resource: runtime.origin + "/other" });
  assert.equal(wrongResource.status, 400);
  const refresh = await tokenRequest({ grant_type: "refresh_token", refresh_token: token.refresh_token, client_id: client.client_id, resource: runtime.origin + "/mcp" });
  assert.equal(refresh.status, 200); const refreshed = await refresh.json(); assert.equal((await rpc(refreshed.access_token)).status, 200);
  assert.equal((await devicePost(deviceC, `/devices/${c.name}/revoke-grant`, { binding_id: token.binding_id })).status, 200);
  assert.equal((await rpc(refreshed.access_token)).status, 403);
  const afterRevoke = await tokenRequest({ grant_type: "refresh_token", refresh_token: refreshed.refresh_token, client_id: client.client_id });
  assert.equal(afterRevoke.status, 400); assert.equal((await afterRevoke.json()).error, "invalid_grant");
  const second = await connect(deviceC);
  await devicePost(deviceC, `/devices/${c.name}/revoke`, {});
  assert.equal((await rpc(second.access_token)).status, 403);
  assert.equal((await devicePost(deviceC, `/devices/${c.name}/availability`, { available: true })).status, 401);
});

test("pairings expire without issuing a grant", async () => {
  const pair = await begin(); await delay(5200);
  assert.equal((await approve(pair, deviceA)).status, 409);
  const status = await request(`/pairings/${pair.pairing_id}/status`, { headers: { Cookie: pair.cookie } }); assert.equal(status.status, 410);
  assert.equal((await complete(pair)).status, 409);
});

test("standard OAuth token revocation rejects the old access and refresh credentials", async () => {
  const token = await connect(deviceA);
  const metadata = await (await request("/.well-known/oauth-authorization-server")).json();
  const revoked = await request(new URL(metadata.revocation_endpoint).pathname, { method: "POST", headers: { "Content-Type": "application/x-www-form-urlencoded" }, body: new URLSearchParams({ token: token.refresh_token, client_id: client.client_id, token_type_hint: "refresh_token" }) });
  assert.equal(revoked.status, 200);
  assert.equal((await rpc(token.access_token)).status, 401);
  const refresh = await tokenRequest({ grant_type: "refresh_token", refresh_token: token.refresh_token, client_id: client.client_id }); assert.equal(refresh.status, 400);
});

test("persisted enrollment and OAuth grants survive local gateway restart", async () => {
  const token = await connect(deviceB);
  await runtime.restart({ forwardTimeout: 0 });
  assert.equal((await rpc(token.access_token)).status, 200);
  const refresh = await tokenRequest({ grant_type: "refresh_token", refresh_token: token.refresh_token, client_id: client.client_id }); assert.equal(refresh.status, 200);
  const grants = await request(`/devices/${b.name}/grants`, { headers: { Authorization: deviceHeader(deviceB) } }); assert.equal(grants.status, 200);
  assert.ok((await grants.json()).grants.some((grant) => grant.id === token.binding_id));
  // Operator-configured zero means no added gateway deadline; the preceding runtime used 400 ms.
  const longer = await rpc(token.access_token, "tools/call", { name: "slow_after_write", arguments: {} }); assert.equal(longer.status, 200);
});
