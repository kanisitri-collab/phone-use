# Phone Use gateway

The gateway keeps one stable ChatGPT MCP connection paired to an Android companion. It handles OAuth and device routing, forwarding the native MCP requests and responses. You can run it with your own infrastructure; the model stays in ChatGPT.

**Implemented and tested locally:** OAuth dynamic client registration, PKCE S256, authorization codes, access/refresh tokens; device possession credentials; atomic single-use pairing approval and browser completion; per-device/per-grant revocation; two-device routing isolation; streamed native requests/results; offline and uncertain completion behavior; persistent state across gateway restart.

**Tested with ChatGPT:** an operator-configured HTTPS deployment passed Android companion pairing, a mobile Work task, and an in-place APK update using the same gateway URL and OAuth connection. The phone destination needed an operator update after its temporary tunnel URL changed. The optional browser viewer also completed a task through mobile Work's built-in cloud browser, though it didn't improve the pace.

**Optional managed provider:** distinct named Cloudflare tunnels, operator-controlled bootstrap reservations, and durable enrollment retries are implemented and tested against a local API double. See [managed provisioning and companion contract](MANAGED-PROVISIONING.md). Live automatic tunnel/DNS provisioning was not validated. Account-based lost-device recovery, unattended bootstrap issuance and tunnel offboarding remain open.

## Run locally

Requires Node.js 24 and npm. Dependencies are exact-pinned with `package-lock.json`.

```powershell
npm ci --ignore-scripts
npm run types
npm run typecheck
npm test
npm run dev
```

`npm run dev` starts Wrangler/workerd at `http://127.0.0.1:8787`. Without operator configuration the server has no enrollable devices. All npm cache, Wrangler config/logs and local state stay inside `.local/`; the dev command never deploys or requests account login.

`npm test` starts its own loopback mock phones and a real Wrangler/workerd gateway, creates temporary synthetic configuration, exercises the HTTP/OAuth flow, and stops only those child processes. It does not contact Android, an emulator, ChatGPT or a Cloudflare account. Synthetic state and logs remain in `.local/t-*` for inspection. Do not export `.local/` as source. Use a short checkout path on Windows: workerd's SQLite/WAL paths can exceed the platform filename limit in deeply nested directories. The test fixture prefix is intentionally short.

Wrangler/esbuild must be able to read the project and its ancestor directories. A restrictive execution sandbox can prevent entrypoint discovery or remove Durable Object type inference; run the local checks in a development environment with normal project access. No Cloudflare account is needed for these checks.

## Small module boundary

| File | Responsibility |
| --- | --- |
| `src/index.ts` | Maintained `workers-oauth-provider` wiring and canonical origin/resource |
| `src/authorization.ts` | Browser-bound pairing, consent details, completion |
| `src/devices.ts` | Enrollment, device possession and revoke/availability API |
| `src/state.ts` | SQLite-backed Durable Objects, one per device and one per pairing |
| `src/provisioner.ts` | Local fixture destinations and optional managed provider configuration |
| `src/provisioning-state.ts` | Durable managed enrollment reservations and per-installation provisioning progress |
| `src/cloudflare-provider.ts` | Narrow Cloudflare tunnel/DNS HTTP operations |
| `src/transport.ts` | One-attempt HTTP forwarding to the chosen native `/mcp` |
| `src/phone-viewer.ts` | Disabled-by-default private browser experiment using the existing native controls |

The OAuth library uses its own KV storage. Pairing state transitions and revocation enforcement use strongly consistent Durable Object storage. Every protected request and token exchange checks the device binding. A stale KV token therefore cannot bypass gateway device/grant revocation.

## Operator configuration, separate from user pairing

Set `PUBLIC_ORIGIN` in `wrangler.jsonc` to the exact canonical origin. HTTPS origins are supported. Plain HTTP is allowed only on loopback. Do not derive the public issuer from forwarded headers.

Put the following JSON value on one line in a private `.dev.vars` file for local work, or provide it as an operator-managed secret for an authorized hosted test. The example is schematic, not usable credentials:

```text
LOCAL_PROVISIONING_JSON=[{"deviceId":"test-phone","ticketHash":"SHA256_HEX_OF_RANDOM_ENROLLMENT_TICKET","mcpUrl":"https://operator-assigned-phone.example/mcp","nativeBearer":"UNIQUE_NATIVE_DEVICE_CREDENTIAL"}]
```

`PROVISIONER_MODE=local` means **operator-configured/mock provisioner**, not a loopback-only deployment. The sole destination source is this trusted configuration. Enrollment accepts no URL, hostname, native bearer, tunnel token or device selector. The enrollment ticket selects a preconfigured record and can be consumed once. Duplicate IDs/tickets and destinations with credentials, query strings or non-`/mcp` paths fail configuration validation.

The optional `cloudflare` provider allocates each device's named tunnel/hostname and returns its run token to the companion. Customers do not obtain Cloudflare account API credentials or manually create tunnels. Its [separate managed contract](MANAGED-PROVISIONING.md) supports resumable enrollment using proof saved on the phone first. Direct/native MCP and native OAuth remain untouched and usable for self-hosting.

`FORWARD_TIMEOUT_MS=0` (default) adds no gateway deadline. A positive integer sets an explicit operator deadline in milliseconds; there is no product-specific 120-second ceiling. Native, HTTP platform and MCP-client timeouts still apply. The gateway does not buffer or impose a new size/schema limit on MCP requests or results. Small gateway enrollment/OAuth form bodies are bounded separately.

## Companion API contract

All requests use the configured gateway origin. JSON endpoints require `Content-Type: application/json`; unknown fields are rejected. Persist the returned device credential in app-private protected storage. Never send it to ChatGPT, include it in a URL, or reuse the native MCP bearer as this credential.

### Enroll once

`POST /devices/enroll`

```json
{"enrollment_ticket":"one-time ticket from the local/operator provisioner"}
```

Returns `201`:

```json
{"device_id":"test-phone","device_credential":"256-bit opaque secret","provisioning":"operator_configured_local_fixture"}
```

Invalid tickets return `403`; used tickets return `409`. The ticket is a local fixture/bootstrap mechanism, not a Cloudflare credential or the proposed final consumer UI. A lost enrollment response requires a new operator ticket/device record in this implementation. A normal APK upgrade retains the installation credential and does not enroll again.

### Start authorization from ChatGPT

The OAuth library serves discovery, `/oauth/register` and `/oauth/token`. Its published `revocation_endpoint` is also `/oauth/token`: a revocation POST supplies `token` instead of `grant_type`. Clients should use discovery rather than infer endpoint paths. ChatGPT requests `/authorize` with its registered callback, `state`, PKCE S256, and canonical `resource=<PUBLIC_ORIGIN>/mcp`.

The gateway validates this request and creates a five-minute pairing by default (`PAIRING_TTL_SECONDS`, maximum ten minutes). It sets a per-pairing HttpOnly/SameSite cookie and shows a matching code, self-reported client name and the registered callback origin. There are no external client images or links.

The browser's Open Phone Use action carries only `pairing_id` and `approval_challenge` to the companion, using a package-targeted Android intent with the `phoneuse` scheme. `PAIRING_ANDROID_PACKAGE` selects the installed companion package. The high-entropy challenge is temporary. The short matching code alone cannot approve anything. The browser-only `browser_csrf` value stays in the browser.

For the local integration harness, `/authorize` with `Accept: application/json` returns `pairing_id`, `approval_challenge`, `confirmation_code`, `browser_csrf`, and `expires_at`, with the same cookie. The HTML page opens the companion and watches for approval before returning through the registered OAuth callback. Native end-to-end integration is verified separately from this HTTP test suite.

### Display and approve on the phone

Use `Authorization: Device <device_id>.<device_credential>` on these requests:

`POST /pairings/<pairing_id>/details`

```json
{"approval_challenge":"temporary challenge"}
```

Returns `client_name` (self-reported), `callback_origin` (taken from the validated registered redirect), `scopes`, `confirmation_code`, and `expires_at`. Display the destination and matching code before explicit user approval.

Only after that approval, call `POST /pairings/<pairing_id>/approve`:

```json
{"approval_challenge":"temporary challenge","confirmation_code":"123456"}
```

Returns `200` with `approved:true` and a `binding_id`. Exactly one approval can win. Invalid, expired or previously approved transactions return `409`; missing/wrong/revoked device credentials return `401`. A second phone cannot replace the winner.

### Complete in the original browser

`GET /pairings/<pairing_id>/status` requires the original cookie and returns `pending`, `approved`, or `consumed`; expired state returns `410`.

`POST /pairings/<pairing_id>/complete` requires that cookie, an exact same-origin `Origin` header, and JSON/form `browser_csrf`. It atomically consumes the approved transaction, creates the device binding, and uses the library to issue an OAuth authorization code. It redirects to the registered callback with the original state. Replaying completion cannot issue a second grant. If issuance fails after consumption, start a new authorization; approval is not silently replayed.

The native app does not handle or store ChatGPT access/refresh tokens. The gateway substitutes a separately configured native credential when forwarding MCP requests.

### Availability and revoke

All use the device possession Authorization header:

| Request | Body | Effect |
| --- | --- | --- |
| `POST /devices/<id>/availability` | `{"available":false}` or `true` | Mark the native session unavailable/available without destroying OAuth pairing |
| `GET /devices/<id>/grants` | None | List completed device bindings; no tokens or native credentials |
| `POST /devices/<id>/revoke-grant` | `{"binding_id":"..."}` | Immediately deny that completed binding, including refresh |
| `POST /devices/<id>/revoke` | `{}` | Immediately deny the device and every binding; repeats with the original valid proof return success, while other operations stay denied |

Availability is companion-reported; the gateway does not claim that an old `available:true` guarantees connectivity. A known unavailable device returns `503` with `outcome:not_sent`. Network failure, timeout or rejected redirect returns `502`, `outcome:unknown`, `retryable:false`: the action may have reached the phone. The gateway never retries and never queues actions for reconnection. A response stream that breaks after headers is likewise uncertain to the caller; no replay occurs.

Revocation at the gateway does not stop the native local server or provision/deprovision a Cloudflare tunnel. The existing native Stop/permission controls still act independently. OAuth KV entries expire under library TTLs; the immediate deny state lives in the device object. Revocation cannot undo an already executing action.

Uninstall/data reset loses the device credential and requires a new enrollment/pairing. There is no cloud identity or lost-device recovery secret in this local implementation. An optional recovery/revocation mechanism needs to be designed before consumer launch.

## Compatibility and remaining integration work

`initialize`, `tools/list`, tool requests and image/text/structured responses are forwarded without adding app-specific rules. Older companions can report fewer tools and continue using their existing ones. No mandatory update gate exists. This gateway does not yet translate device-specific tool prefixes into a canonical reviewed public catalog; public plugin metadata and that adapter must be finalized before publishing.

Existing native file capability URLs remain native URLs. With persistent named tunnels they continue to route directly to that phone. A future transport without per-phone public origins needs explicit download routing. Do not rewrite every native public URL to the universal gateway and accidentally break those links.

For Android UI behavior and ChatGPT operation, see the [live task results](../docs/gateway-and-plugin.md). Live managed provisioning, customer distribution, abuse controls, scale, physical-device battery use, voice and broader device compatibility still need work.

## Private browser viewer experiment

The optional `/phone-viewer` page exposes the phone image, coordinate taps/swipes, text entry, generic package launch and Android navigation. Each action invokes native `android_run_actions` with that action followed by `android_capture_screenshot`. It does not supply a JavaScript execution engine, video stream, fixed waits or automatic retries. The hardcoded `android_` prefix and clean-capture requirement match this companion; adapt those names when using another tool prefix or upstream version.

It is disabled when `PHONE_VIEWER_JSON` is empty, absent or expired. For a private experiment only, an operator can set a secret JSON object with `deviceId`, a random 32-byte base64url `accessKey`, and an absolute Unix-millisecond `expiresAt`. The browser uses a password form and an HttpOnly/SameSite cookie; HTTPS adds Secure. Removing or changing that secret revokes this separate access path. It is independent of MCP OAuth grant revocation. The native bearer stays server-side in the operator mapping. No secret for this feature is shipped.

The viewer buffers one native JSON screenshot result with a 16 MiB experiment limit; the ordinary MCP proxy remains streamed. An image captured immediately after an action can precede its rendered result. Refresh is explicit, and a failed response requires observation before another action. The local tests verify access denial, expiry, control mapping, image preservation and no retry after uncertain completion; they do not prove cloud-browser interaction.

## License

Original gateway code is MIT licensed; see [LICENSE](LICENSE). Generated runtime declarations retain their embedded copyright notices. Runtime and development dependencies keep their own licenses; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). Dependency packages, native binaries and Cloudflare account assets are not bundled.

## Sources and versions checked

- Published `@cloudflare/workers-oauth-provider` **0.10.3**. Its installed types/source control this implementation; GitHub main already documents newer 1.0 behavior.
- Wrangler **4.131.2**, workers-types **5.20260914.1**, TypeScript **7.0.2**.
- [OAuth provider](https://github.com/cloudflare/workers-oauth-provider)
- [Cloudflare authorization](https://developers.cloudflare.com/agents/model-context-protocol/protocol/authorization/)
- [Durable Object SQLite storage](https://developers.cloudflare.com/durable-objects/api/sqlite-storage-api/)
- [Workers best practices](https://developers.cloudflare.com/workers/best-practices/workers-best-practices/)
