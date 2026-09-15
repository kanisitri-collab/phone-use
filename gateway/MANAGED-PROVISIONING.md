# Optional managed Cloudflare provisioning

This provider allocates a distinct remotely managed named tunnel and hostname for each installation. The consumer phone receives its own tunnel run token. The Cloudflare account API token stays at the gateway. The existing `local` fixture provider and direct/native MCP remain available.

The managed provider was tested with Wrangler/workerd and a loopback HTTP double of the Cloudflare API. It did not create live tunnels or DNS records. A separate operator-configured gateway deployment was exercised with Android and ChatGPT; that does not validate this automatic provider. The local managed tests do not certify public consumer onboarding.

## Operator setup

Use an existing Cloudflare account and a DNS zone whose apex is the configured `MANAGED_ZONE_DOMAIN`. Infrastructure setup is a separate, explicitly authorized operator step. Customers do not create a Cloudflare account or their own tunnel.

| Configuration | Meaning |
| --- | --- |
| `PUBLIC_ORIGIN` | Pinned HTTPS gateway origin, or loopback HTTP for development |
| `PROVISIONER_MODE=cloudflare` | Select this optional provider |
| `MANAGED_ACCOUNT_ID` | Account that owns the tunnels |
| `MANAGED_ZONE_ID` | Zone that owns the device hostnames |
| `MANAGED_ZONE_DOMAIN` | Zone apex, for example `example.com` |
| `MANAGED_TUNNEL_PREFIX` | Operator namespace for deterministic tunnel names, default `phone-use` |
| `MANAGED_DEVICE_CAPACITY` | Maximum durable allocation reservations, default `0` pauses new allocations |
| `MANAGED_ENROLLMENT_TICKETS_JSON` | Private array of `{ticketHash,expiresAt}`; SHA-256 hash of a random ticket, expiry as Unix milliseconds |
| `CLOUDFLARE_API_TOKEN` | Worker secret with tunnel write and DNS write rights scoped to the account/zone |
| `CLOUDFLARE_API_ORIGIN` | Fixed production API `https://api.cloudflare.com`; a loopback HTTP mock is accepted only by a loopback development gateway |

The domain is operator configuration, never supplied by enrollment. Device hosts are `p-<installation UUID without dashes>.<zone apex>`, a single subdomain level that fits ordinary wildcard certificate coverage. Configuring a deeper base domain requires the operator to arrange appropriate certificate coverage.

Each high-entropy bootstrap ticket can reserve one installation. Tickets are an initial controlled beta resource-allocation mechanism, not a charge, per-app restriction or capability gate. Capacity applies only to new infrastructure allocations. Existing grants, tools and enrollment retries continue at capacity. A public unattended ticket-issuance/abuse-control service is not implemented or represented as complete.

## Companion enrollment contract

Before the first request, atomically persist a fresh installation UUID v4 and a separate random 32-byte device possession secret encoded as unpadded base64url (43 characters). Retain these, the ticket and the unchanged native connection fields until setup completes. Request and response bodies contain secrets; never log or send them to ChatGPT.

`POST /devices/enroll`, `Content-Type: application/json`:

```json
{
  "enrollment_ticket": "operator-issued random bootstrap ticket",
  "installation_id": "00000000-0000-4000-8000-000000000001",
  "device_credential": "independently generated 43-character possession secret",
  "native_bearer": "the phone's current enabled native bearer",
  "native_port": 8080
}
```

These example strings are descriptive, not valid credentials. Unknown fields, URLs/hostnames, invalid UUIDs, invalid ports, and reusing the native bearer as the possession secret are rejected. The gateway accepts no client-selected downstream host. It builds remote ingress as `http://127.0.0.1:<native_port>` on that phone, followed by a catch-all 404 rule.

Completed setup and an identical successful retry return `201`:

```json
{
  "device_id": "00000000-0000-4000-8000-000000000001",
  "device_credential": "the same persisted possession secret",
  "provisioning": "cloudflare",
  "tunnel": {
    "provider": "CLOUDFLARE",
    "mode": "TOKEN",
    "token": "this installation's tunnel run token",
    "public_url": "https://p-00000000000040008000000000000001.example.com",
    "local_port": 8080
  }
}
```

Map `provider` to the existing native Cloudflare provider, `mode` to `CloudflareTunnelMode.TOKEN`, and `token` to `cloudflareTunnelToken`. The native provider already uses `cloudflared tunnel --output json run --token <token>` and reads the hostname from its remotely pushed ingress configuration. Do not add a `--url` argument to token mode. Every installation gets a different token.

This flow reuses the current **enabled** native bearer. It does not rotate it, modify the native OAuth signing key, disable OAuth, or overwrite a manual `publicUrlOverride`. If bearer authentication is disabled, the companion must explain and obtain the user's explicit choice to enable an appropriate credential. Gateway enrollment must not silently reset authentication. Switching the selected tunnel changes its public hostname; this is a one-time routing migration and old endpoint-specific clients may need reconnection. Native LAN/local clients and stored credentials stay intact.

Managed enrollment starts `available:false`. After the native server and selected tunnel are ready, send `POST /devices/<id>/availability` with `{"available":true}` and `Authorization: Device <device_id>.<device_credential>`. The same companion pairing/approval API documented in README then applies. Tunnel configuration is saved across service/APK restarts; those restarts do not allocate another tunnel.

| Enrollment response | Companion behavior |
| --- | --- |
| `201` | Persist the returned configuration; repeated request returns the same result |
| `202 provisioning_pending` | Resume the identical request after `Retry-After`; do not generate a new identity |
| `503 provider_*` / `provisioning_unavailable` | Show temporary setup failure; retry identical fields; persistent uncertainty needs operator reconciliation |
| `503 enrollment_capacity_reached` | Operator has paused new allocations; do not request a paid plan or alter capabilities |
| `403 invalid_enrollment_ticket` | Invalid/expired unreserved ticket; request a valid bootstrap ticket |
| `409 enrollment_conflict` | Ticket/installation/connection fields do not match the reservation; recover the persisted request rather than replacing the identity |
| `401 invalid_device_credential` | Installation was revoked or proof does not match; it cannot be revived through enrollment |

Once reserved, that same request can complete after the bootstrap ticket expires. Updating the native bearer/port during an established enrollment is deliberately not implicit; an authenticated connection-update API is a later companion integration task. The existing fixture-only body `{enrollment_ticket}` keeps its old one-use behavior, including its lost-response limitation.

## Durable retries and revocation

`EnrollmentLedger` atomically binds ticket, installation and possession-credential hash and reserves capacity. It is used only during enrollment. `ProvisioningState` is one object per installation, storing the validated native route and provisioning progress. Existing `DeviceState` remains authoritative for grant/installation revocation; there is no new generic state framework.

Cloudflare's documented create endpoints expose no idempotency key. Before each tunnel/DNS POST, the gateway durably records that an attempt may occur. A resumed request looks up the exact deterministic tunnel name or hostname and validates the resource. It does not blindly issue another POST. Repeating the same ingress configuration PUT is safe. A completed result, including the distinct tunnel token, is stored before it is returned, so a lost final response is recoverable without another provider call.

If a create request did not reach Cloudflare and later lookup still finds nothing, setup stays pending. The operator must reconcile it, for example by creating the exact expected remotely managed tunnel or matching DNS record after checking the account. The next identical enrollment resumes from that resource. Conflicting or preexisting unexpected infrastructure is never overwritten or adopted. No generic administrative resource-reset endpoint is exposed.

`POST /devices/<id>/revoke` is repeatable with the original correct possession credential and returns `{"revoked":true}` even if the first response was lost. All other operations and enrollment remain denied after revocation. Wrong credentials are still rejected. Revocation can also stop a pending installation from completing, although an already sent infrastructure operation may leave a resource for operator cleanup.

Gateway revocation denies MCP access immediately; it does **not** rotate the user's native bearer, stop direct/native OAuth, disconnect an existing cloudflared process, or delete tunnel/DNS resources. Cloudflare token rotation, connector cleanup and resource deletion require a deliberate offboarding implementation before unattended public service. Capacity reservations are retained until operator reconciliation, including revoked/uncertain allocations, so retries cannot exceed the configured resource budget. Lost installation storage requires new enrollment; no account recovery system was added.

## Local checks

```powershell
npm run typecheck
npm test
```

The managed tests launch only a local Cloudflare API double and workerd. They verify ticket expiry, concurrent reservation, per-device routes/credentials/tokens, native ingress shape, lost tunnel/DNS/final responses, persistence across workerd restarts, no duplicate POST after uncertainty, repeatable revoke, denial after revoke, and capacity behavior. The existing complete OAuth/two-phone MCP tests continue to run. A test-only Worker entrypoint inspects stored routes without DNS; it is never included by the production entrypoint/configuration. No claim is made that the generated hostnames have live DNS/TLS.

Current primary references:

- [Create/configure a remote tunnel and DNS](https://developers.cloudflare.com/cloudflare-one/networks/connectors/cloudflare-tunnel/get-started/create-remote-tunnel-api/)
- [List tunnels](https://developers.cloudflare.com/api/resources/zero_trust/subresources/tunnels/subresources/cloudflared/methods/list/)
- [List DNS records](https://developers.cloudflare.com/api/resources/dns/subresources/records/methods/list/)
- [Retrieve a tunnel token](https://developers.cloudflare.com/api/resources/zero_trust/subresources/tunnels/subresources/cloudflared/subresources/token/methods/get/)
- [Tunnel token rotation and connector implications](https://developers.cloudflare.com/tunnel/reference/tunnel-tokens/)
