import { equalHash, escapeHtml, fields, hash, HttpError, limitedText, objectBody, secret } from "./http";
import { provisionForDevice } from "./provisioner";

const BASE = "/phone-viewer";
const COOKIE = "phone_viewer";
type ViewerConfig = { deviceId: string; accessKey: string; expiresAt: number };
type NativeAction = { tool: string; arguments?: Record<string, unknown> };
type NativeResult = { isError?: boolean; content?: { type: string; data?: string; mimeType?: string }[]; structuredContent?: Record<string, unknown> };

/** Private, opt-in experiment; deliberately separate from the existing OAuth grants. */
export async function phoneViewer(request: Request, env: Env): Promise<Response> {
  const url = new URL(request.url);
  const config = configuration(env.PHONE_VIEWER_JSON);
  if (!config) throw new HttpError(404, "not_found", "Not found.");
  if (request.method === "POST" && request.headers.get("Origin") !== env.PUBLIC_ORIGIN) {
    throw new HttpError(403, "origin_required", "Use the viewer on this gateway.");
  }
  const session = await hash(`phone-viewer:${config.deviceId}:${config.expiresAt}:${config.accessKey}`);
  const authenticated = equalHash(cookie(request), session);
  if (url.pathname === `${BASE}/login` && request.method === "POST") {
    if (!request.headers.get("Content-Type")?.startsWith("application/x-www-form-urlencoded")) throw new HttpError(415, "form_required", "Use the sign-in form.");
    const supplied = new URLSearchParams(await limitedText(request, 2048)).get("password") ?? "";
    if (!equalHash(await hash(supplied), await hash(config.accessKey))) return page("Invalid or expired experiment password.", false, 401);
    return new Response(null, { status: 303, headers: { Location: BASE, "Cache-Control": "no-store", "Set-Cookie": sessionCookie(session, config.expiresAt, url) } });
  }
  if (url.pathname === `${BASE}/logout` && request.method === "POST") {
    return new Response(null, { status: 303, headers: { Location: BASE, "Cache-Control": "no-store", "Set-Cookie": sessionCookie("", 0, url) } });
  }
  if (url.pathname === BASE && request.method === "GET") return page("", authenticated);
  if (!authenticated) throw new HttpError(401, "viewer_sign_in_required", "Sign in to this private experiment.");
  if (url.pathname === `${BASE}/frame` && request.method === "GET") return capture(env, config);
  if (url.pathname === `${BASE}/action` && request.method === "POST") return capture(env, config, action(await objectBody(request)));
  throw new HttpError(404, "not_found", "Not found.");
}

function configuration(raw: string | undefined): ViewerConfig | null {
  try {
    const value = JSON.parse(raw ?? "") as Partial<ViewerConfig> | null;
    if (!value || typeof value.deviceId !== "string" || !/^[a-zA-Z0-9_-]{1,100}$/.test(value.deviceId) ||
        typeof value.accessKey !== "string" || !/^[a-zA-Z0-9_-]{32,128}$/.test(value.accessKey) ||
        typeof value.expiresAt !== "number" || !Number.isSafeInteger(value.expiresAt) || value.expiresAt <= Date.now()) return null;
    return value as ViewerConfig;
  } catch { return null; }
}

function cookie(request: Request): string {
  const values = (request.headers.get("Cookie") ?? "").split(";").map((value) => value.trim()).filter((value) => value.startsWith(`${COOKIE}=`));
  return values.length === 1 ? values[0]!.slice(COOKIE.length + 1) : "";
}

function sessionCookie(value: string, expiresAt: number, url: URL): string {
  return `${COOKIE}=${value}; Path=${BASE}; HttpOnly; SameSite=Strict; Max-Age=${Math.max(0, Math.floor((expiresAt - Date.now()) / 1000))}${url.protocol === "https:" ? "; Secure" : ""}`;
}

function action(body: Record<string, unknown>): NativeAction {
  const invalid = () => new HttpError(400, "invalid_action", "Use a supported viewer control.");
  const number = (name: string) => {
    const value = body[name];
    if (typeof value !== "number" || !Number.isFinite(value) || value < 0) throw invalid();
    return value;
  };
  if (body.type === "tap") {
    fields(body, ["type", "x", "y"]);
    return { tool: "android_tap", arguments: { x: number("x"), y: number("y") } };
  }
  if (body.type === "swipe") {
    fields(body, ["type", "x1", "y1", "x2", "y2", "duration"]);
    return { tool: "android_swipe", arguments: { x1: number("x1"), y1: number("y1"), x2: number("x2"), y2: number("y2"), duration: number("duration") } };
  }
  if (body.type === "text" || body.type === "open") {
    fields(body, ["type", "value"]);
    if (typeof body.value !== "string" || !body.value) throw invalid();
    return body.type === "text" ? { tool: "android_type_text", arguments: { text: body.value } } : { tool: "android_open_app", arguments: { package_id: body.value } };
  }
  fields(body, ["type"]);
  const tools: Record<string, string> = { back: "android_press_back", home: "android_press_home", recents: "android_press_recents", keyboard: "android_dismiss_keyboard" };
  const tool = typeof body.type === "string" && Object.hasOwn(tools, body.type) ? tools[body.type] : undefined;
  if (!tool) throw invalid();
  return { tool };
}

async function capture(env: Env, config: ViewerConfig, operation?: NativeAction): Promise<Response> {
  const target = await provisionForDevice(env, config.deviceId);
  if (!target) throw new HttpError(503, "viewer_device_unavailable", "This experiment's phone is unavailable.");
  const observation = { tool: "android_capture_screenshot" };
  const params = operation ? { name: "android_run_actions", arguments: { actions: [operation, observation] } } : { name: observation.tool, arguments: {} };
  const timeout = Number(env.FORWARD_TIMEOUT_MS);
  if (!Number.isSafeInteger(timeout) || timeout < 0) throw new HttpError(503, "invalid_configuration", "Invalid forwarding configuration.");
  let response: Response;
  try {
    response = await fetch(target.mcpUrl, { method: "POST", redirect: "manual", signal: timeout ? AbortSignal.timeout(timeout) : undefined,
      headers: { Authorization: `Bearer ${target.nativeBearer}`, "Content-Type": "application/json", Accept: "application/json, text/event-stream" },
      body: JSON.stringify({ jsonrpc: "2.0", id: crypto.randomUUID(), method: "tools/call", params }) });
  } catch { throw uncertain(); }
  if (!response.ok || !response.headers.get("Content-Type")?.includes("application/json")) {
    await response.body?.cancel();
    throw uncertain();
  }
  let result: NativeResult | undefined;
  try {
    // One bounded native screenshot result; never expose its bearer or textual tool output.
    const body = await limitedText(new Request("https://native.invalid/result", { method: "POST", body: response.body }), 16 * 1024 * 1024);
    const rpc = JSON.parse(body) as { error?: unknown; result?: NativeResult };
    if (rpc.error || rpc.result?.isError) throw uncertain();
    result = rpc.result;
  } catch { throw uncertain(); }
  const image = result?.content?.slice().reverse().find((item) => item.type === "image" && ["image/jpeg", "image/png"].includes(item.mimeType ?? ""));
  if (!image?.data || !image.mimeType) throw uncertain();
  let bytes: Uint8Array;
  try { bytes = Uint8Array.from(atob(image.data), (value) => value.charCodeAt(0)); } catch { throw uncertain(); }
  const metadata = result?.structuredContent;
  const results = metadata?.results;
  const captured = Array.isArray(results) ? (results.at(-1) as { structured_content?: Record<string, unknown> })?.structured_content : metadata;
  const headers = new Headers({ "Content-Type": image.mimeType, "Cache-Control": "no-store", "X-Content-Type-Options": "nosniff", "X-Frame-Options": "DENY" });
  if (typeof captured?.capture_completed_at_unix_ms === "number") headers.set("X-Phone-Captured-At", String(captured.capture_completed_at_unix_ms));
  return new Response(bytes, { headers });
}

function uncertain(): HttpError {
  return new HttpError(502, "phone_result_unconfirmed", "The phone request may have taken effect. No retry was sent. Refresh the screen before another action.");
}

function page(message: string, authenticated: boolean, status = 200): Response {
  const nonce = secret();
  const login = `<h1>Phone viewer</h1><p>Private experiment</p><form method="post" action="${BASE}/login"><label>Experiment password <input name="password" type="password" autocomplete="current-password" required></label><button>Sign in</button></form><p>${escapeHtml(message)}</p>`;
  const controls = `<header><strong>Phone viewer</strong><span id="status" role="status">Loading screen…</span><form method="post" action="${BASE}/logout"><button>Sign out</button></form></header>
<nav><button id="refresh">Refresh screen</button><button data-action="back">Back</button><button data-action="home">Home</button><button data-action="recents">Recent apps</button><button data-action="keyboard">Hide keyboard</button></nav>
<div class="forms"><form id="open"><label>Package <input name="value" placeholder="App package name" required autocapitalize="none" spellcheck="false"></label><button>Open app</button></form><form id="text"><label>Text <input name="value" placeholder="Text for focused phone field" required></label><button>Type on phone</button></form></div>
<p class="hint">Click the phone image to tap. Drag to swipe. Each action returns a new image; Refresh screen observes changes.</p><main><img id="screen" alt="Current phone screen" draggable="false"></main>
<script nonce="${nonce}">
const screen = document.querySelector('#screen'), status = document.querySelector('#status');
let busy = false, ready = false, imageUrl, down;
function point(event) { const r = screen.getBoundingClientRect(); return { x: Math.max(0, Math.min(screen.naturalWidth - 1, Math.round((event.clientX-r.left)*screen.naturalWidth/r.width))), y: Math.max(0, Math.min(screen.naturalHeight - 1, Math.round((event.clientY-r.top)*screen.naturalHeight/r.height))) }; }
async function update(operation) {
  if (busy || (operation && !ready)) return;
  busy = true; ready = false; screen.style.opacity = '0.55'; status.textContent = operation ? 'Acting…' : 'Refreshing…';
  document.querySelectorAll('button').forEach(button => button.disabled = true);
  try {
    const response = await fetch('${BASE}/' + (operation ? 'action' : 'frame'), operation ? { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(operation) } : { cache: 'no-store' });
    if (!response.ok) { if (response.status === 401 || response.status === 404) { location.reload(); return; } throw new Error('Request unconfirmed. Refresh before continuing.'); }
    const next = URL.createObjectURL(await response.blob()); screen.src = next; await screen.decode();
    if (imageUrl) URL.revokeObjectURL(imageUrl); imageUrl = next; ready = true; screen.style.opacity = '1';
    const captured = Number(response.headers.get('X-Phone-Captured-At'));
    status.textContent = captured ? 'Captured ' + new Date(captured).toLocaleTimeString() : 'Screen ready';
  } catch (error) { status.textContent = error.message; }
  finally { busy = false; document.querySelectorAll('button').forEach(button => button.disabled = false); }
}
screen.addEventListener('pointerdown', event => { if (!ready || busy || event.button !== 0) return; event.preventDefault(); down = { ...point(event), time: performance.now(), id: event.pointerId }; screen.setPointerCapture(event.pointerId); });
screen.addEventListener('pointerup', event => { if (!down || down.id !== event.pointerId) return; const start = down, end = point(event); down = undefined; const moved = Math.hypot(end.x-start.x,end.y-start.y); update(moved > 12 ? { type:'swipe', x1:start.x,y1:start.y,x2:end.x,y2:end.y,duration:Math.max(1,Math.min(60000,Math.round(performance.now()-start.time))) } : { type:'tap',x:end.x,y:end.y }); });
screen.addEventListener('pointercancel', () => { down = undefined; });
document.querySelector('#refresh').addEventListener('click', () => update());
document.querySelectorAll('[data-action]').forEach(button => button.addEventListener('click', () => update({type:button.dataset.action})));
for (const type of ['text','open']) document.querySelector('#'+type).addEventListener('submit', event => { event.preventDefault(); update({type,value:new FormData(event.target).get('value')}); });
update();
</script>`;
  const html = `<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Phone viewer</title>
<style nonce="${nonce}">*{box-sizing:border-box}body{margin:12px;background:#f4f5f6;color:#17202a;font:14px system-ui}header,nav,.forms,form{display:flex;align-items:center;gap:8px;flex-wrap:wrap}header{justify-content:space-between}nav,.forms{margin-top:8px}form{margin:0}label{display:flex;align-items:center;gap:6px}input,button{font:inherit;padding:7px 10px;border:1px solid #bac3cd;border-radius:5px}button{background:white;cursor:pointer}button:disabled{opacity:.5}main{display:flex;justify-content:center}#screen{display:block;max-height:calc(100dvh - 190px);max-width:100%;width:auto;height:auto;touch-action:none;user-select:none;background:#202020}.hint{margin:8px 0;color:#4b5563}#status{font-size:12px}</style><body>${authenticated ? controls : login}</body></html>`;
  return new Response(html, { status, headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store", "X-Content-Type-Options": "nosniff", "Referrer-Policy": "strict-origin", "X-Frame-Options": "DENY",
    "Content-Security-Policy": `default-src 'none'; script-src 'nonce-${nonce}'; style-src 'nonce-${nonce}'; img-src 'self' blob:; connect-src 'self'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'` } });
}
