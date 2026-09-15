# Gateway and plugin

The gateway connects a ChatGPT MCP session to an approved Android phone. It owns pairing, grant state and routing; the Android companion performs the actions. The plugin supplies operating instructions and a helper for associating them with a configured connection.

## What is included

- [gateway](../gateway/README.md): a TypeScript Cloudflare Worker, OAuth/pairing storage, operator-configured forwarding, an optional managed tunnel provider, and a private browser-viewer experiment.
- [plugin](../plugin/README.md): portable manifests, an operating skill, a local connection-binding helper and its tests.

The Android control engine derives from Daniele Albano's MIT-licensed Android Remote Control MCP. The gateway calls its generic tools across apps, including the Clock and Calculator used in testing. ChatGPT supplied the model in the mobile sessions; the gateway and plugin have no model-provider API client or API key.

## Execution and authentication

```mermaid
flowchart LR
  C[ChatGPT mobile Work] -->|MCP and OAuth| G[Gateway]
  G -->|One configured native route| T[Phone outbound tunnel]
  T --> N[Native Android MCP controls]
  C -->|Optional cloud Browser| V[Private phone viewer]
  V -->|Action then image| N
```

The gateway's OAuth provider library handles dynamic client registration, PKCE S256, authorization codes and token lifecycle using KV. A browser authorization creates a short-lived pairing transaction. The companion proves possession with its installation credential and shows the requesting callback origin and matching code before approval. Durable Objects make approval and browser completion single-use. The resulting OAuth grant binds one device, one binding ID and one revocation epoch.

Each MCP request checks that binding before substituting the operator's native bearer and forwarding to the configured phone. The ordinary MCP proxy streams requests and responses, retaining genuine image blocks and structured results. It makes one forwarding attempt; an unavailable response may mean an action reached the phone. It does not queue or replay uncertain actions.

The optional browser page provides another way to control the phone. Its operator secret has an absolute expiry and produces an HttpOnly browser cookie; deleting or changing that secret revokes access. This access is independent of MCP OAuth grants and their revocation. The native bearer stays on the server. Browser controls invoke the companion's `android_` tools and return a new image; the viewer has no WebRTC/video stream or autonomous script engine.

## What survived an update

The live deployment completed companion approval, a mobile ChatGPT Work task, and a fresh mobile task after an in-place APK update using the existing ChatGPT connection. The installation data, gateway origin, OAuth KV and Durable Object records were retained, so re-pairing was unnecessary.

The phone's temporary tunnel hostname changed after the APK update. An operator changed that phone's destination in the gateway configuration, preserving the stable ChatGPT-facing connection. Uninstalling or resetting application data loses the device proof and requires enrollment again. Account-based recovery is not implemented.

## Enrolling phones

`PROVISIONER_MODE=local` means operator-configured destinations; it can run with an HTTPS origin. Each high-entropy enrollment ticket selects a preconfigured device and native route. Customers cannot supply a downstream URL. The simple ticket-only enrollment path is one-use and cannot recover a lost first response without operator intervention.

The optional managed provider reserves an installation durably, creates a distinct named tunnel and hostname, and returns only that installation's tunnel run token. Its account API token stays at the operator. It preserves native bearer/OAuth credentials and uses persisted installation proof for retries. See the [full contract](../gateway/MANAGED-PROVISIONING.md).

Managed provisioning was tested against a local Cloudflare API double, including uncertain resource-creation responses and duplicate prevention. Live automatic tunnel/DNS creation, tunnel offboarding, unattended bootstrap issuance, account recovery and general consumer onboarding remain unfinished.

## What has been tested

| Area | Result |
| --- | --- |
| OAuth, pairing, routing and revoke | Reproducible local HTTP integration tests with synthetic phones and local workerd |
| Managed Cloudflare provider | Passed with a local API double; live tunnel/DNS provisioning remains untested |
| Pairing and APK-update continuity | Verified in the live beta10 deployment and fresh native Work task |
| Native cloud Browser mapping | One mobile Work task completed through the private viewer without the Phone Use MCP plugin attached |
| Speed | Neither action/image grouping nor the browser route established a material end-to-end improvement |
| Viewer auth and control mapping | Passed focused local tests, in addition to the cloud-browser task above |
| Physical devices, voice, scale, consumer release | Not validated |

The browser experiment still made extra screen reads, and an immediately captured image could precede the rendered effect of an action. The developer-origin HTTP frame check measured a different path from the ChatGPT task. The timing records did not identify which remaining host, inference, network or observation layer dominated the delay.

## Reproduce locally

From `gateway/`, with Node.js 24 and npm:

```sh
npm ci --ignore-scripts
npm run types
npm run typecheck
npm test
```

From `plugin/`:

```sh
node --test tests/bind-connection.test.mjs
```

Gateway tests use local mock services, synthetic credentials and temporary state under `.local/`; they need no Android device, ChatGPT connection, public gateway or Cloudflare account. The plugin tests use temporary synthetic manifests. For a live setup, configure your own device, credentials, endpoint and host permissions. The checked-in configuration starts with no enrollable devices, zero managed allocation capacity and the viewer disabled.

[Gateway verification](../gateway/VERIFICATION.md) records these commands and results. Its test counts cover the gateway and plugin; Android build and JVM results are recorded separately.

Original gateway/plugin code is MIT licensed. Retain the dependency and generated-type notices listed in [gateway attribution](../gateway/THIRD_PARTY_NOTICES.md) and [plugin attribution](../plugin/THIRD_PARTY_NOTICES.md). OpenAI and Cloudflare hosted-service access is not supplied by the source license.
