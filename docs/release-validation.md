# Build checks

The checks below were run on September 15, 2026, against the source included here. They give you a starting point for building and changing it.

| Component | Check | Result |
| --- | --- | --- |
| Gateway | Fresh locked dependency install, generated Worker types, TypeScript check and local protocol suite | 17 tests passed with Node 24.19.0 |
| Portable plugin | Connection-binding cases, manifest and skill validation | 4 tests passed; metadata checks passed |
| Android source | Compare copied files with the beta11 inventory; validate modules, tool hints, configuration, wrapper and native dependency notices | 612 copied source/build/test files checked, including 88 changed or new files relative to upstream |
| Android test fixture | Compile, package, sign and verify with the portable builder | Passed using cached Linux JDK 17, Android platform 37.0 and build tools 37.0.0 |
| MCP probe | Offline protocol cases: initialization/session, pagination, SSE, output handling, image opt-in and dropped-response behavior | 7 checks passed |
| Measurements | Recalculate nested handler intervals, request gaps and historical test totals; compare screenshot hashes | 5 traces, 6 historical suite totals and 3 images passed |
| Figures | Generate SVGs from recorded measurements and inspect the rendered output | Both figures checked |

The fixture build used an existing SDK installation. It did not install or run an app on a device. Gateway tests use local services and test doubles; they don't exercise a signed-in ChatGPT account or provision a live managed tunnel.

The Android controller itself was not rebuilt for this source release. Its last recorded build was the beta11 FOSS debug assembly used in the final emulator trials. No new beta11 JVM suite or GMS build was run. Earlier test totals and their failures are listed in [test coverage](testing.md).

## Run the checks

From the repository root:

```sh
python android/scripts/validate-research-export.py
python tools/check_evidence.py
node --test plugin/tests/bind-connection.test.mjs
cd gateway
npm ci --ignore-scripts
npm run typecheck
npm test
```

The [CI workflow](../.github/workflows/checks.yml) runs these source, evidence, plugin and gateway checks on pushes and pull requests. It doesn't deploy services or run phone tasks.

See [Android build](android-build.md) for the controller's dependencies and [reproduction](reproduction.md) for the fixture and MCP probe.
