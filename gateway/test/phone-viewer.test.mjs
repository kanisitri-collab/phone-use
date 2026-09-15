import test from "node:test";
import assert from "node:assert/strict";
import { createServer } from "node:http";
import { localGateway, secret } from "./runtime.mjs";

test("private viewer authenticates, preserves image bytes, maps controls, and never retries", async (t) => {
  const bearer = secret(), accessKey = secret(), calls = [];
  const image = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+j3ioAAAAASUVORK5CYII=";
  let drop = false;
  const server = createServer(async (request, response) => {
    assert.equal(request.headers.authorization, `Bearer ${bearer}`);
    let raw = "";
    for await (const chunk of request) raw += chunk;
    const body = JSON.parse(raw); calls.push(body);
    if (drop) { request.socket.destroy(); return; }
    const captured = { capture_completed_at_unix_ms: 1700000000000 };
    response.writeHead(200, { "Content-Type": "application/json", "Set-Cookie": "native-secret=must-not-leak" });
    response.end(JSON.stringify({ jsonrpc: "2.0", id: body.id, result: {
      content: [{ type: "text", text: "native-private-result-marker" }, { type: "image", data: image, mimeType: "image/png" }],
      structuredContent: body.params.name === "android_run_actions" ? { results: [{}, { structured_content: captured }] } : captured,
    } }));
  });
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  t.after(() => new Promise((resolve) => { server.closeAllConnections(); server.close(resolve); }));
  const gateway = await localGateway([{ name: "viewer-phone", bearer, mcpUrl: `http://127.0.0.1:${server.address().port}/mcp` }], {
    secretVars: { PHONE_VIEWER_JSON: JSON.stringify({ deviceId: "viewer-phone", accessKey, expiresAt: Date.now() + 60_000 }) },
  });
  t.after(() => gateway.stop());
  const request = (path, options) => fetch(`${gateway.origin}/phone-viewer${path}`, { redirect: "manual", ...options });
  const login = (password, origin = gateway.origin) => request("/login", { method: "POST", headers: { Origin: origin, "Content-Type": "application/x-www-form-urlencoded" }, body: new URLSearchParams({ password }) });
  assert.equal((await request("/frame")).status, 401);
  assert.equal((await login(accessKey, "https://unrelated.example")).status, 403);
  assert.equal((await login(secret())).status, 401);
  assert.equal(calls.length, 0);
  const accepted = await login(accessKey);
  assert.equal(accepted.status, 303);
  const cookie = accepted.headers.get("Set-Cookie").split(";")[0];
  assert.match(accepted.headers.get("Set-Cookie"), /HttpOnly; SameSite=Strict; Max-Age=/);
  assert.ok(!cookie.includes(accessKey));
  const page = await request("", { headers: { Cookie: cookie } });
  const html = await page.text();
  assert.ok(!html.includes(bearer) && !html.includes(accessKey));
  assert.match(page.headers.get("Content-Security-Policy"), /frame-ancestors 'none'/);
  new Function(html.match(/<script nonce="[^"]+">([\s\S]*?)<\/script>/)[1]);
  const frame = await request("/frame", { headers: { Cookie: cookie } });
  assert.deepEqual(Buffer.from(await frame.arrayBuffer()), Buffer.from(image, "base64"));
  assert.equal(frame.headers.get("Set-Cookie"), null);
  assert.equal(frame.headers.get("X-Phone-Captured-At"), "1700000000000");
  const control = (body) => request("/action", { method: "POST", headers: { Cookie: cookie, Origin: gateway.origin, "Content-Type": "application/json" }, body: JSON.stringify(body) });
  const denied = await control({ type: "tap", x: 20, y: 30, mcpUrl: "https://untrusted.example/mcp" });
  assert.equal(denied.status, 400);
  assert.equal((await control({ type: "constructor" })).status, 400);
  assert.equal(calls.length, 1);
  const operations = [
    [{ type: "tap", x: 20, y: 30 }, "android_tap", { x: 20, y: 30 }],
    [{ type: "swipe", x1: 20, y1: 30, x2: 40, y2: 50, duration: 300 }, "android_swipe", { x1: 20, y1: 30, x2: 40, y2: 50, duration: 300 }],
    [{ type: "text", value: "Viewer test" }, "android_type_text", { text: "Viewer test" }],
    [{ type: "open", value: "com.example.anyapp" }, "android_open_app", { package_id: "com.example.anyapp" }],
    [{ type: "home" }, "android_press_home", undefined],
  ];
  for (const [input, tool, args] of operations) {
    const result = await control(input);
    assert.equal(result.status, 200);
    assert.deepEqual(Buffer.from(await result.arrayBuffer()), Buffer.from(image, "base64"));
    assert.equal(calls.at(-1).params.name, "android_run_actions");
    assert.deepEqual(calls.at(-1).params.arguments.actions, [{ tool, ...(args ? { arguments: args } : {}) }, { tool: "android_capture_screenshot" }]);
  }
  const before = calls.length; drop = true;
  const uncertain = await control({ type: "back" });
  assert.equal(uncertain.status, 502);
  assert.equal((await uncertain.json()).error, "phone_result_unconfirmed");
  assert.equal(calls.length, before + 1);
  const logout = await request("/logout", { method: "POST", headers: { Cookie: cookie, Origin: gateway.origin } });
  assert.match(logout.headers.get("Set-Cookie"), /Max-Age=0/);
});

test("expired viewer configuration fails closed without calling a phone", async (t) => {
  const gateway = await localGateway([], { secretVars: { PHONE_VIEWER_JSON: JSON.stringify({ deviceId: "viewer-phone", accessKey: secret(), expiresAt: Date.now() - 1 }) } });
  t.after(() => gateway.stop());
  assert.equal((await fetch(`${gateway.origin}/phone-viewer`)).status, 404);
  assert.equal((await fetch(`${gateway.origin}/phone-viewer/frame`)).status, 404);
});
