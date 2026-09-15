import { escapeHtml, HttpError } from "./http";

interface PairingPage {
  pairingId: string;
  approvalChallenge: string;
  confirmationCode: string;
  clientName: string;
  callbackOrigin: string;
  browserSecret: string;
  androidPackage: string;
  nonce: string;
}

/** The link only selects a transaction. The installed app uses its own pinned service and asks for approval. */
export function pairingPage(page: PairingPage): string {
  if (!/^([a-zA-Z][a-zA-Z0-9_]*\.)+[a-zA-Z][a-zA-Z0-9_]*$/.test(page.androidPackage)) {
    throw new HttpError(503, "pairing_not_configured", "Phone pairing is not configured. Please try again later.");
  }
  const query = new URLSearchParams({ pairing_id: page.pairingId, approval_challenge: page.approvalChallenge });
  const appLink = `intent://pair?${query}#Intent;scheme=phoneuse;package=${page.androidPackage};end`;
  return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <meta name="color-scheme" content="light dark">
  <title>Connect your phone · Phone Use</title>
  <style nonce="${page.nonce}">
    :root{font:16px/1.5 system-ui,-apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif;color:#202522;background:#fafbf9;--muted:#58615b;--line:#d7ded8;--accent:#24633c;--wash:#edf3ee;--on-accent:#fff}
    *{box-sizing:border-box}body{margin:0;min-height:100svh;display:grid;place-items:center;padding:32px 24px}main{width:100%;max-width:420px}h1{font-size:clamp(28px,7vw,34px);line-height:1.15;letter-spacing:-.025em;font-weight:650;margin:0 0 16px;text-wrap:balance}p{margin:0;color:var(--muted)}.lead{font-size:17px}dl{margin:28px 0 0;padding:20px 0;border-block:1px solid var(--line)}dt{font-size:13px;color:var(--muted);margin-top:14px}dt:first-child{margin-top:0}dd{margin:3px 0 0;overflow-wrap:anywhere;font-weight:550}.matching{margin:28px 0}.matching p{font-size:14px}.code{display:block;font-size:40px;font-weight:550;line-height:1.4;letter-spacing:.18em;font-variant-numeric:tabular-nums;margin:4px 0 8px}.action,button{display:flex;align-items:center;justify-content:center;min-height:52px;width:100%;padding:12px 20px;border:0;border-radius:12px;background:var(--accent);color:var(--on-accent);font:inherit;font-weight:600;text-decoration:none;cursor:pointer}.action:hover,button:hover{filter:brightness(1.1)}.action:focus-visible,button:focus-visible,summary:focus-visible{outline:3px solid var(--accent);outline-offset:4px}.action[aria-disabled="true"]{background:var(--line);color:var(--muted);cursor:default;filter:none}.status{display:flex;gap:10px;align-items:baseline;margin:18px 0 0;font-size:14px;min-height:42px}.status-dot{width:7px;height:7px;border-radius:50%;background:var(--muted);flex-shrink:0}.status[data-state="approved"] .status-dot{background:var(--accent)}details{margin-top:24px;font-size:14px;color:var(--muted)}summary{cursor:pointer;width:fit-content;text-underline-offset:3px}details p{margin-top:10px}.footnote{margin-top:28px;padding-top:18px;border-top:1px solid var(--line);font-size:13px}noscript button{margin-top:12px;background:var(--wash);color:var(--accent)}::selection{background:var(--accent);color:var(--on-accent)}
    @media(prefers-color-scheme:dark){:root{color:#e7eee9;background:#171c19;--muted:#b0bcb3;--line:#3b473e;--accent:#9bd4ac;--wash:#263a2c;--on-accent:#142a1b}}
    @media(max-height:680px){body{place-items:start center;padding-block:28px}}
  </style>
</head>
<body>
<main>
  <h1>Connect your phone</h1>
  <p class="lead">Open Phone Use to review and approve this connection.</p>
  <dl>
    <dt>Client name (self-reported)</dt><dd>${escapeHtml(page.clientName)}</dd>
    <dt>Callback destination</dt><dd>${escapeHtml(page.callbackOrigin)}</dd>
  </dl>
  <div class="matching">
    <p>Matching code</p>
    <strong class="code" aria-label="${page.confirmationCode.split("").join(" ")}">${page.confirmationCode}</strong>
    <p>Check that Phone Use shows this same code.</p>
  </div>
  <a class="action" id="open-phone" href="${escapeHtml(appLink)}">Open Phone Use</a>
  <div class="status" id="connection-status" data-state="pending" role="status" aria-live="polite">
    <span class="status-dot" aria-hidden="true"></span><p id="status-text">Waiting for your approval in Phone Use.</p>
  </div>
  <form id="complete-pairing" method="post" action="/pairings/${page.pairingId}/complete">
    <input type="hidden" name="browser_csrf" value="${page.browserSecret}">
    <noscript><p>After approving in Phone Use, return here to continue.</p><button type="submit">Continue after approving</button></noscript>
  </form>
  <details><summary>Phone Use didn’t open?</summary><p>Open this page in Chrome on the Android phone you want to connect. Phone Use must be installed and connected to this service.</p></details>
  <p class="footnote">You can disconnect this client later in Phone Use. To cancel now, close this page.</p>
</main>
<script nonce="${page.nonce}">
(() => {
  const status = document.getElementById('connection-status');
  const message = document.getElementById('status-text');
  const link = document.getElementById('open-phone');
  const form = document.getElementById('complete-pairing');
  let timer, controller, finished = false, submitting = false, failures = 0;
  function display(state, text) { status.dataset.state = state; message.textContent = text; }
  function disableLink() { link.removeAttribute('href'); link.setAttribute('aria-disabled', 'true'); }
  function stop(state, text) { finished = true; clearTimeout(timer); disableLink(); display(state, text); }
  function schedule(ms = 1500) { clearTimeout(timer); if (!finished && !document.hidden) timer = setTimeout(check, ms); }
  async function check() {
    if (finished || controller || document.hidden) return;
    controller = new AbortController();
    const timeout = setTimeout(() => controller?.abort(), 10000);
    try {
      const response = await fetch('/pairings/${page.pairingId}/status', { credentials: 'same-origin', cache: 'no-store', redirect: 'error', signal: controller.signal });
      if (response.status === 410) { stop('expired', 'This connection request expired. Return to ChatGPT and connect again.'); return; }
      if (response.status === 403) { stop('unavailable', 'This browser no longer has the connection request. Return to ChatGPT and connect again.'); return; }
      if (!response.ok) throw new Error('status_unavailable');
      const result = await response.json();
      failures = 0;
      if (result.status === 'approved') {
        if (submitting) return;
        submitting = true; stop('approved', 'Approved. Returning to your client…');
        form.submit(); return;
      }
      if (result.status === 'consumed') { stop('used', 'This approval has already been used. Check ChatGPT; if it did not connect, start a new connection.'); return; }
      if (result.status !== 'pending') throw new Error('status_unavailable');
      display('pending', 'Waiting for your approval in Phone Use.');
    } catch (error) {
      if (!document.hidden) { failures++; display('offline', 'Couldn’t check the connection. We’ll try again shortly.'); }
    } finally {
      clearTimeout(timeout); controller = null; schedule(Math.min(10000, 1500 * 2 ** Math.min(failures, 3)));
    }
  }
  document.addEventListener('visibilitychange', () => {
    if (document.hidden) { clearTimeout(timer); controller?.abort(); } else { schedule(0); }
  });
  window.addEventListener('pagehide', () => { clearTimeout(timer); controller?.abort(); });
  window.addEventListener('pageshow', (event) => { if (event.persisted) { finished = false; submitting = false; schedule(0); } });
  schedule(0);
})();
</script>
</body>
</html>`;
}
