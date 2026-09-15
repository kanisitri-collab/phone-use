# Local verification

Checked September 15, 2026 using Node.js 24.19.0 on Windows. Dependencies were installed from the lockfile in a fresh validation directory.

| Check | Result |
| --- | --- |
| `npm ci --ignore-scripts` | Passed; 38 packages installed from the public registry |
| `npm run types` | Passed; Wrangler generated typed Durable Object bindings |
| `npm run typecheck` | Passed |
| `npm test` | 17 passed, 0 failed; about 30 seconds |
| Plugin `node --test tests/bind-connection.test.mjs` | 4 passed, 0 failed |
| Codex compatibility-manifest and skill validators | Passed |

The gateway suite covers 10 OAuth/pairing/proxy tests, 5 managed-provider tests using a local Cloudflare API double, and 2 private-viewer auth/control tests. These check gateway behavior with synthetic responses, including a one-pixel image that verifies byte preservation independently of Android capture. Live ChatGPT, Android behavior and managed tunnel/DNS creation need their own checks. Android JVM/build results, including the earlier 164-test run, are recorded separately.

## Windows test-path correction

The first run in a deeply nested Windows directory failed when Durable Object SQLite paths reached 255–257 characters and journal/WAL sidecar paths crossed the platform filename limit. Shortening the fixture prefix from `.local/integration-` to `.local/t-` fixed the enrollment case, then all 17 tests passed. The correction changes only the test helper. Refreshed generated types differ only in Wrangler's header hash; runtime source matches the original working gateway. Use a reasonably short checkout path on Windows.

Wrangler type discovery also requires permission to traverse the project directories. Restricted execution sandboxes may prevent that discovery; the successful check used ordinary project filesystem access. The generic Wrangler suggestion to install Node type declarations was not required by the existing TypeScript configuration, which passed without another dependency.

The tested copy and this repository contain the same runtime, script and test code.
