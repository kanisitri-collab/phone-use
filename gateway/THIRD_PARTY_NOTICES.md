# Gateway dependencies and notices

The gateway's original source is provided under the MIT license in [LICENSE](LICENSE). It uses these exact direct dependencies from the checked-in lockfile:

| Package | Version | Role | Declared license |
| --- | --- | --- | --- |
| `@cloudflare/workers-oauth-provider` | 0.10.3 | Runtime OAuth protocol, registration, token and KV machinery | MIT |
| `wrangler` | 4.131.2 | Development/local Workers tooling and generated runtime types | MIT OR Apache-2.0 |
| `@cloudflare/workers-types` | 5.20260914.1 | Development type declarations | MIT OR Apache-2.0 |
| `typescript` | 7.0.2 | Development type checker | Apache-2.0 |

Dependency packages and their transitive dependencies are not vendored. `npm ci` retrieves them from the public npm registry. Their license files and notices remain authoritative; this repository's license does not relicense them. The generated `worker-configuration.d.ts` contains upstream copyright and license notices that must be retained when copying it. No dependency runtime bundle is included in this source snapshot.

The native controller is the separately licensed [Android Remote Control MCP](https://github.com/danielealbano/android-remote-control-mcp) by Daniele Albano and contributors. Its Android APIs, native MCP schemas and tunnel behavior are dependencies of this experiment. Keep the native source's original MIT notice when redistributing it. Cloudflare, ChatGPT and Android are external platforms; their account access and hosted-service terms are not granted by this source license.

Primary package sources: [OAuth provider](https://github.com/cloudflare/workers-oauth-provider), [Workers SDK](https://github.com/cloudflare/workers-sdk), [Workers types](https://github.com/cloudflare/workerd), [TypeScript](https://github.com/microsoft/TypeScript).
