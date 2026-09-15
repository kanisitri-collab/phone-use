import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { createServer } from "node:http";
import { randomUUID, randomBytes } from "node:crypto";
import path from "node:path";
import { localGateway, secret, hash, delay } from "./runtime.mjs";
import { root } from "../scripts/local-env.mjs";

const json = { "Content-Type": "application/json" };
const accountId = "a".repeat(32), zoneId = "b".repeat(32), apiToken = secret();
const tickets = Array.from({ length: 12 }, () => secret());
const calls = [], tunnels = new Map(), dns = new Map(), tokens = new Map();
let gateway, server, dropTunnel = false, dropDns = false, failTunnel = false;
const now = Date.now();
const retryTicketExpiresAt = now + 5000;

function enrollment(ticket, overrides = {}) {
  return { enrollment_ticket: ticket, installation_id: randomUUID(), device_credential: secret(), native_bearer: secret(), native_port: 8080, ...overrides };
}
const post = (body) => fetch(gateway.origin + "/devices/enroll", { method: "POST", headers: json, body: JSON.stringify(body) });
const devicePost = (body, operation, payload = {}) => fetch(`${gateway.origin}/devices/${body.installation_id}/${operation}`, {
  method: "POST", headers: { ...json, Authorization: `Device ${body.installation_id}.${body.device_credential}` }, body: JSON.stringify(payload),
});
const count = (method, suffix) => calls.filter((call) => call.method === method && call.pathname.endsWith(suffix)).length;
async function complete(body) {
  for (let n = 0; n < 20; n++) {
    const response = await post(body);
    if (response.status === 202) { await delay(50); continue; }
    assert.equal(response.status, 201, await response.clone().text());
    return response.json();
  }
  throw new Error("Managed enrollment did not complete");
}

before(async () => {
  server = createServer(async (request, response) => {
    assert.equal(request.headers.authorization, `Bearer ${apiToken}`);
    const url = new URL(request.url, "http://127.0.0.1");
    let raw = "";
    for await (const chunk of request) raw += chunk;
    const body = raw ? JSON.parse(raw) : undefined;
    calls.push({ pathname: url.pathname, method: request.method, body, query: Object.fromEntries(url.searchParams) });
    const send = (result) => response.writeHead(200, json).end(JSON.stringify({ success: true, result }));
    if (url.pathname === `/client/v4/accounts/${accountId}/cfd_tunnel`) {
      if (request.method === "GET") { send([...tunnels.values()].filter((tunnel) => tunnel.name === url.searchParams.get("name"))); return; }
      assert.equal(request.method, "POST"); assert.equal(body.config_src, "cloudflare");
      if (failTunnel) { failTunnel = false; request.socket.destroy(); return; }
      const tunnel = { id: randomUUID(), name: body.name, config_src: "cloudflare", deleted_at: null };
      tunnels.set(tunnel.id, tunnel); tokens.set(tunnel.id, secret());
      if (dropTunnel) { dropTunnel = false; request.socket.destroy(); return; }
      send(tunnel); return;
    }
    const resource = new RegExp(`^/client/v4/accounts/${accountId}/cfd_tunnel/([a-f0-9-]{36})/(configurations|token)$`).exec(url.pathname);
    if (resource) {
      assert.ok(tunnels.has(resource[1]));
      if (resource[2] === "token") { assert.equal(request.method, "GET"); send(tokens.get(resource[1])); return; }
      assert.equal(request.method, "PUT"); tunnels.get(resource[1]).configuration = body;
      send({ config: body.config }); return;
    }
    if (url.pathname === `/client/v4/zones/${zoneId}/dns_records`) {
      if (request.method === "GET") { send([...dns.values()].filter((entry) => entry.name === url.searchParams.get("name.exact"))); return; }
      assert.equal(request.method, "POST");
      const entry = { id: randomBytes(16).toString("hex"), ...body }; dns.set(entry.id, entry);
      if (dropDns) { dropDns = false; request.socket.destroy(); return; }
      send(entry); return;
    }
    response.writeHead(404).end();
  });
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  gateway = await localGateway([], {
    main: path.join(root, "test", "managed-worker.ts"),
    extraVars: { PROVISIONER_MODE: "cloudflare", MANAGED_ACCOUNT_ID: accountId, MANAGED_ZONE_ID: zoneId, MANAGED_ZONE_DOMAIN: "example.com",
      MANAGED_TUNNEL_PREFIX: "test-phone", MANAGED_DEVICE_CAPACITY: "8", CLOUDFLARE_API_ORIGIN: `http://127.0.0.1:${server.address().port}` },
    secretVars: { CLOUDFLARE_API_TOKEN: apiToken, MANAGED_ENROLLMENT_TICKETS_JSON: JSON.stringify(tickets.map((ticket, i) => ({ ticketHash: hash(ticket), expiresAt: i === 0 ? now - 1000 : i === 2 ? retryTicketExpiresAt : now + 60_000 }))) },
  });
});

after(async () => { await gateway?.stop(); if (server) await new Promise((resolve) => { server.closeAllConnections(); server.close(resolve); }); });

test("managed bootstrap rejects expired/wrong tickets, caller destinations and credential reuse before provider writes", async () => {
  assert.equal((await post(enrollment(tickets[0]))).status, 403);
  assert.equal((await post(enrollment(secret()))).status, 403);
  assert.equal((await post(enrollment(tickets[1], { mcp_url: "https://evil.example/mcp" }))).status, 400);
  const body = enrollment(tickets[1]); body.native_bearer = body.device_credential;
  assert.equal((await post(body)).status, 400); assert.equal(calls.length, 0);
});

test("concurrent enrollment uses one distinct tunnel; exact native config and credentials are bound to that device", async () => {
  const body = enrollment(tickets[1]);
  const first = await Promise.all([post(body), post(body)]);
  assert.ok(first.every((response) => [201, 202].includes(response.status)));
  const result = await complete(body);
  assert.equal(result.device_id, body.installation_id); assert.equal(result.device_credential, body.device_credential);
  assert.equal(result.provisioning, "cloudflare"); assert.equal(result.tunnel.provider, "CLOUDFLARE"); assert.equal(result.tunnel.mode, "TOKEN");
  assert.equal(result.tunnel.public_url, `https://p-${body.installation_id.replaceAll("-", "")}.example.com`);
  assert.equal(result.tunnel.local_port, 8080); assert.notEqual(result.tunnel.token, apiToken);
  assert.equal(count("POST", "/cfd_tunnel"), 1); assert.equal(count("POST", "/dns_records"), 1);
  const tunnel = [...tunnels.values()][0];
  assert.deepEqual(tunnel.configuration.config.ingress, [{ hostname: new URL(result.tunnel.public_url).hostname, service: "http://127.0.0.1:8080" }, { service: "http_status:404" }]);
  const route = await (await fetch(`${gateway.origin}/__test/route/${body.installation_id}`)).json();
  assert.equal(route.mcpUrl, result.tunnel.public_url + "/mcp"); assert.equal(route.nativeBearer, body.native_bearer);
  const collision = { ...body, device_credential: secret() }; assert.equal((await post(collision)).status, 409);
  const changedBearer = { ...body, native_bearer: secret() }; assert.equal((await post(changedBearer)).status, 409);
  assert.equal((await post(enrollment(tickets[1]))).status, 409);
});

test("lost tunnel and DNS create responses reconcile without duplicate resources or cross-device credentials", async () => {
  const body = enrollment(tickets[2], { native_port: 9090 });
  dropTunnel = true;
  assert.equal((await post(body)).status, 503);
  const beforeTunnel = count("POST", "/cfd_tunnel");
  dropDns = true;
  assert.equal((await post(body)).status, 503);
  const beforeDns = count("POST", "/dns_records");
  const result = await complete(body);
  assert.equal(count("POST", "/cfd_tunnel"), beforeTunnel); assert.equal(count("POST", "/dns_records"), beforeDns);
  const route = await (await fetch(`${gateway.origin}/__test/route/${body.installation_id}`)).json();
  assert.equal(route.nativeBearer, body.native_bearer); assert.equal(route.mcpUrl, result.tunnel.public_url + "/mcp");
  assert.equal(result.tunnel.local_port, 9090); assert.equal(new Set([...tokens.values()]).size, 2);
  const beforeRetry = calls.length;
  await delay(Math.max(0, retryTicketExpiresAt - Date.now() + 20));
  await gateway.restart();
  assert.ok(Date.now() > retryTicketExpiresAt); // A reserved request survives bootstrap expiry.
  assert.deepEqual(await complete(body), result); assert.equal(calls.length, beforeRetry);
  assert.equal((await devicePost(body, "revoke")).status, 200); assert.equal((await devicePost(body, "revoke")).status, 200);
  assert.equal((await devicePost({ ...body, device_credential: secret() }, "revoke")).status, 401);
  assert.equal((await devicePost(body, "availability", { available: true })).status, 401);
  assert.equal((await post(body)).status, 401); assert.equal(calls.length, beforeRetry);
});

test("an uncertain create with no visible resource never blindly creates another tunnel", async () => {
  const body = enrollment(tickets[3]); failTunnel = true;
  assert.equal((await post(body)).status, 503);
  const countBefore = count("POST", "/cfd_tunnel");
  const pending = await post(body); assert.equal(pending.status, 202); assert.equal((await pending.json()).error, "provisioning_pending");
  await gateway.restart();
  assert.equal((await post(body)).status, 202); assert.equal(count("POST", "/cfd_tunnel"), countBefore);
  assert.equal((await devicePost(body, "revoke")).status, 200); assert.equal((await post(body)).status, 401);
});

test("operator capacity reserves once and does not become a per-tool or per-device capability gate", async () => {
  const enrolled = [];
  for (let i = 4; i <= 8; i++) { const body = enrollment(tickets[i]); await complete(body); enrolled.push(body); }
  const before = calls.length;
  const extra = await post(enrollment(tickets[9])); assert.equal(extra.status, 503); assert.equal((await extra.json()).error, "enrollment_capacity_reached");
  assert.equal(calls.length, before);
  assert.equal((await devicePost(enrolled[0], "availability", { available: true })).status, 200);
  assert.equal((await devicePost(enrolled[0], "availability", { available: false })).status, 200);
  await complete(enrolled[0]); assert.equal(calls.length, before);
});
