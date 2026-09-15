import { createServer } from "node:http";
import { randomBytes, createHash } from "node:crypto";
import { spawn, spawnSync } from "node:child_process";
import { mkdir, mkdtemp, readFile, writeFile } from "node:fs/promises";
import { createWriteStream } from "node:fs";
import path from "node:path";
import { localEnv, root, wrangler } from "../scripts/local-env.mjs";

export const secret = () => randomBytes(32).toString("base64url");
export const hash = (value) => createHash("sha256").update(value).digest("hex");
export const delay = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function listen(server) {
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  return server.address().port;
}

export async function mockPhone(name) {
  const bearer = secret();
  const calls = [];
  let writes = 0;
  const image = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+j3ioAAAAASUVORK5CYII=";
  const imageResult = { content: [{ type: "text", text: `${name} screen` }, { type: "image", mimeType: "image/png", data: image }], structuredContent: { device: name, width: 1, height: 1 }, isError: false };
  const server = createServer(async (request, response) => {
    if (request.url !== "/mcp") { response.writeHead(404).end(); return; }
    if (request.headers.authorization !== `Bearer ${bearer}`) { response.writeHead(401).end(); return; }
    let raw = "";
    for await (const chunk of request) raw += chunk;
    let body;
    try { body = raw ? JSON.parse(raw) : {}; }
    catch {
      calls.push({ raw, headers: request.headers });
      response.writeHead(400, { "Content-Type": "application/json" }).end('{"error":"native_invalid_json"}');
      return;
    }
    calls.push({ body, raw, headers: request.headers });
    if (body.method === "notifications/initialized") { response.writeHead(202).end(); return; }
    const tool = body.params?.name;
    if (tool === "drop_after_write") { writes++; request.socket.destroy(); return; }
    if (tool === "redirect") { response.writeHead(302, { Location: "http://127.0.0.1:1/mcp" }).end(); return; }
    if (tool === "slow_after_write") { writes++; await delay(900); }
    if (response.destroyed) return;
    let result = { content: [{ type: "text", text: name }], structuredContent: { device: name, args: body.params?.arguments ?? null } };
    if (body.method === "initialize") result = { protocolVersion: "2025-03-26", capabilities: { tools: { listChanged: false } }, serverInfo: { name, version: name === "phone-a" ? "legacy" : "current" } };
    if (body.method === "tools/list") result = { tools: [
      { name: "get_screen_state", description: "Read screen", inputSchema: { type: "object" }, annotations: { readOnlyHint: true } },
      { name: "tap", description: "Tap screen", inputSchema: { type: "object" } },
      ...(name === "phone-b" ? [{ name: "run_actions", description: "Run generic actions", inputSchema: { type: "object" } }] : []),
    ] };
    if (tool === "image") result = imageResult;
    response.writeHead(200, { "Content-Type": "application/json", "Set-Cookie": "native-only=must-not-leak", "MCP-Protocol-Version": "2025-03-26" });
    response.end(JSON.stringify({ jsonrpc: "2.0", id: body.id ?? null, result }));
  });
  const port = await listen(server);
  return { name, bearer, mcpUrl: `http://127.0.0.1:${port}/mcp`, calls, imageResult, get writes() { return writes; }, close: () => new Promise((resolve) => { server.closeAllConnections(); server.close(resolve); }) };
}

export async function localGateway(phones, { ttlSeconds = 5, forwardTimeout = 400, extraVars = {}, secretVars = {}, main } = {}) {
  await mkdir(path.join(root, ".local"), { recursive: true });
  // Keep SQLite database/WAL paths short enough for Windows checkouts.
  const directory = await mkdtemp(path.join(root, ".local", "t-"));
  const portServer = createServer();
  const port = await listen(portServer);
  await new Promise((resolve) => portServer.close(resolve));
  const origin = `http://127.0.0.1:${port}`;
  const tickets = new Map(phones.map((phone) => [phone.name, secret()]));
  const config = JSON.parse(await readFile(path.join(root, "wrangler.jsonc"), "utf8"));
  config.main = main ?? path.join(root, "src", "index.ts");
  config.vars.PUBLIC_ORIGIN = origin;
  config.vars.PAIRING_TTL_SECONDS = String(ttlSeconds);
  config.vars.FORWARD_TIMEOUT_MS = String(forwardTimeout);
  Object.assign(config.vars, extraVars);
  config.dev.port = port;
  config.dev.inspector_port = 0;
  const configPath = path.join(directory, "wrangler.jsonc");
  await writeFile(configPath, JSON.stringify(config, null, 2));
  const destinations = phones.map((phone) => ({ deviceId: phone.name, ticketHash: hash(tickets.get(phone.name)), mcpUrl: phone.mcpUrl, nativeBearer: phone.bearer }));
  const variables = { LOCAL_PROVISIONING_JSON: JSON.stringify(destinations), ...secretVars };
  await writeFile(path.join(directory, ".dev.vars"), Object.entries(variables).map(([key, value]) => `${key}=${value}\n`).join(""));
  let child;
  const logfile = path.join(directory, "runtime.log");
  async function start() {
    const output = createWriteStream(logfile, { flags: "a" });
    child = spawn(process.execPath, [wrangler, "dev", "--local", "--config", configPath, "--persist-to", path.join(directory, "state"), "--show-interactive-dev-session=false"], { cwd: root, env: localEnv(path.basename(directory)), windowsHide: true, stdio: ["ignore", "pipe", "pipe"] });
    child.stdout.pipe(output, { end: false }); child.stderr.pipe(output, { end: false });
    child.on("exit", () => output.end());
    for (let i = 0; i < 100; i++) {
      if (child.exitCode !== null) throw new Error(`Wrangler exited ${child.exitCode}; inspect ${logfile}`);
      try { const response = await fetch(`${origin}/health`); if (response.ok) return; } catch {}
      await delay(100);
    }
    throw new Error(`Wrangler did not start; inspect ${logfile}`);
  }
  async function stop() {
    if (!child || child.exitCode !== null) return;
    const stopped = new Promise((resolve) => child.once("exit", resolve));
    if (process.platform === "win32") spawnSync("taskkill", ["/PID", String(child.pid), "/T", "/F"], { windowsHide: true, stdio: "ignore" });
    else child.kill("SIGTERM");
    await stopped;
    await delay(200);
  }
  try { await start(); } catch (error) { await stop(); throw error; }
  return { origin, directory, tickets, stop, restart: async ({ forwardTimeout: nextTimeout } = {}) => {
    await stop();
    if (nextTimeout !== undefined) { config.vars.FORWARD_TIMEOUT_MS = String(nextTimeout); await writeFile(configPath, JSON.stringify(config, null, 2)); }
    await start();
  } };
}
