# Test inventory and coverage

Phone Use has JVM/unit tests, local mock-service tests, synthetic emulator checks, a development-model demonstration and ChatGPT host tasks. This page records the coverage and results of each, so you can choose the checks relevant to a change.

## Historical native suites

These totals belong to the named builds and include repeated executions across flavors and modules. They count test executions, not distinct end-user scenarios. Beta11 has not had a complete JVM rerun.

| Build | Scope | Cases | Passed | Failures | Skipped |
| --- | --- | ---: | ---: | ---: | ---: |
| Beta4 | Full attempted JVM suite | 4,728 | 4,721 | 2 | 5 |
| Beta5 | Focused | 414 | 414 | 0 | 0 |
| Beta6 | Focused | 262 | 262 | 0 | 0 |
| Beta8 | Focused | 322 | 322 | 0 | 0 |
| Beta9 | Focused | 154 | 154 | 0 | 0 |
| Beta10 | Focused | 164 | 164 | 0 | 0 |

Beta4 had two setup failures caused by missing ngrok credentials and skipped five optional privacy-model tests. Later focused suites covered the changed behavior at each build; their totals cannot be combined into a beta11 result. Beta11's FOSS debug assembly and emulator trials succeeded, but its capture change did not receive a new JVM run. [Machine-readable totals](../evidence/historical-tests.json)

The native tests cover URL/OAuth state, service Stop behavior, node identity and fallback matching, editable-field references, annotation layout, scrolling/reacquisition, text input, effect metadata, tool routing, grouping and gateway enrollment/approval/revocation/persistence. Find them in the [Android modules](../android/). The [build guide](android-build.md) lists additional inputs required by optional suites.

## Device and host checks

| Area | Executed method | Outcome and limit |
| --- | --- | --- |
| Basic control | MCP handshake/auth, Calculator, native note fixture, Settings, Compose state, scroll and rotation | Passed on the tested Android 16 emulators |
| Changed target | Change sample A to B in the same location, then act through the old reference | Reproduced an unsafe old-reference activation; rejected after the native fix |
| Editable field identity | Repeat append, replace and clear against the same editable field | The first identity fix broke ordinary follow-up edits; excluding the changing value corrected that regression |
| Scroll helper | Targets above/below the viewport and a partly clipped top field | A development-model run exposed the wrong direction/stale geometry; corrected helper passed the later device cases |
| Screenshot annotations | Calculator and fixture layouts, with collision/edge unit checks | Compact labels improved the tested layouts; annotation-heavy output remained distinct from later clean capture |
| Flexible input | Real mobile Chrome and native ChatGPT fields | Paced input and extracted-text gates caused delay/false errors; beta8's focused native `type_text` worked without an element-ID/equality requirement |
| Stop and permission loss | Native Stop, notification Stop, OS Stop and Accessibility revocation | Control stopped in the recorded configurations; restoration required explicit action |
| Reboot after deliberate Stop | Auto-start disabled, full emulator reboot, normal app reopen | Stayed stopped; this does not cover enabled auto-start, crashes or OEM battery management |
| Capture boundaries | Offline secure-window and sensitive-accessibility cases | Secure pixels and semantic sensitivity protect different channels; neither alone was treated as universal masking |
| Uncertain write | Drop response after one synthetic counter increment | Fresh observation found one increment; recovery sent no replay. This is not server exactly-once delivery or a test of ChatGPT retry policy |
| Direct public transport | Native outbound HTTPS tunnel, OAuth discovery, DCR/PKCE, matching-code approval, read and revoke | Passed; one DNS failure and a client-process-only resolver workaround were recorded, without disabling TLS |
| Native mobile host | Beta8 Work cross-app task, beta9 grouping, beta10 fresh task after update | Tasks passed using a separate test account; timings are in [results](results.md) |
| Gateway update persistence | In-place beta10 APK update, route update by operator, same grant/connection | Fresh Work task passed without re-pairing; route recovery still needed an operator |
| Clean capture and mappings | Beta11 clean image, action+image grouping, built-in cloud-browser viewer | Control worked; task time did not improve in these trials; the direct trial had an exact-value mismatch |

The [correctness records](../evidence/correctness.json) contain selected outcomes, and the [development log](research-log.md) explains the fixes they prompted. Some apparent failures came from test assumptions about Calculator clear behavior, native all-caps labels, notification shade visibility and strict field-value verification. Checking the resulting UI helped distinguish those harness problems from failed actions.

## Gateway and plugin checks

The gateway suite exercises OAuth, enrollment, grants and managed provisioning against local test doubles. Viewer checks cover authenticated access, origin rejection, action mapping, preserved image bytes, expiry and no replay after a dropped response. The portable plugin has four binding-helper cases. These run without a phone or external account; live Cloudflare provisioning, voice and public-directory acceptance need separate checks.

The gateway includes its tests and dependency lockfile. A shorter Windows test-directory prefix avoids SQLite sidecar paths exceeding the platform path limit in a deep checkout. [Repository validation](release-validation.md) records the checks run on this version, separately from the native build history above.

## Coverage and platform limits

- Physical-device coverage still needs Samsung S25 Ultra/One UI and other ARM64/OEM devices.
- Voice invocation and coordination between native screen sharing and plugin actions remain untested.
- The ordinary companion has not demonstrated arbitrary hidden-display/background app control. Android still governs secure-screen access and cross-app process termination; universal app support is not established.
- Long-running sessions, network transitions, competing writers and crash/battery recovery need broader testing.
- Unattended consumer enrollment, live managed tunnel provisioning and automatic route recovery remain unfinished.
- Google Play eligibility, public ChatGPT directory approval, production signing/updates and a service SLA are not in place.
- The timing record lacks a controlled latency distribution and per-layer host timings. The favorable guided sequence has not produced an automatic, repeatable speedup.

Start with the [offline fixture and local checks](reproduction.md). Device results, reproducible failures and alternative approaches are welcome contributions; include the build, environment, actions and observed outcome so others can compare them.
