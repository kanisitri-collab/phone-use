# Android controller

This is Phone Use's native Android controller, derived from
[Android Remote Control MCP](https://github.com/danielealbano/android-remote-control-mcp)
at commit `16f39717ce0969aa81a4ec132ba1cad861ba46cc`. It retains the upstream Kotlin,
Compose, AccessibilityService, MCP server, permissions, package names, and MIT notice.
It includes my changes through beta11; it is maintained separately from upstream.

The snapshot includes the changes through **beta11**. The original beta11 FOSS debug
APK was built as `0.0.0-phone-use-beta.11+16f39717`, version code `20000016`, with
SHA-256 `2fbb3e96ff2d7633c41975aba9d46bdda7e605a2e7072ec899048813f33964da`.
That is historical artifact identification; no APK or signing key is included here.
The source was checked against that build's inventory. Earlier test counts and device
results are listed by build in the [test record](../docs/testing.md).

## What I changed

- Corrected the general automation app's Accessibility declaration to
  `isAccessibilityTool=false`; added source and packaged-resource checks.
- Added a public HTTPS connection-URL action, with live OAuth readiness checks,
  and retained the existing direct OAuth connection path.
- Strengthened semantic node references and cached/fallback resolution against
  meaning-changed targets. Editable values do not invalidate their own field reference.
  These checks are helpers, not a guarantee against all UI races or descendant changes.
- Fixed `scroll_to_node` direction and target reacquisition, including a target
  clipped above the viewport. Compact screenshot markers retain full action IDs in
  the text table.
- Added the notification Stop action and suppressed stock upstream update prompts
  in derivative debug builds.
- Added explicit tool effect hints. They include the shared persistent execution log
  and its retention effects; they do not mean every tool edits application content.
  Corrected the Android 14+ `close_app` result to report the OS limitation honestly.
- Corrected privacy, camera, sharing, and location disclosures, and removed full
  download URLs and destination paths from two status-log messages.
- Added `type_text` for the current input connection. It sends one native commit at
  the current cursor, with no accessibility-node or text-equality gate. The existing
  append/insert/replace conveniences use bulk input by default and preserve explicitly
  requested pacing. Uncertain writes are not automatically replayed.
- Added `run_actions`, a model-chosen ordered sequence dispatched through the enabled
  registered handlers. It preserves child validation, permissions, privacy behavior,
  results, cancellation, and logs; stops on the first error; and reports partial
  progress without rollback, replay, recursive batches, or app-specific workflows.
- Added the companion gateway setup, pinned-origin enrollment, explicit native pairing
  approval, grant review/revocation, and confirmed gateway disconnect. The
  `phoneuse://pair` link carries only `pairing_id` and `approval_challenge`; arrival
  never approves a connection. Managed provisioning remains development setup and
  requires a separate explicit routing migration. Existing native credentials remain
  separate. The gateway starts unconfigured in this source.
- Added beta11's `capture_screenshot`: a clean native-resolution JPEG with dimensions,
  capture-completion timestamp, and sparse stage timings. With Privacy Mode disabled,
  it does not traverse the accessibility tree. The existing screenshot permissions and
  privacy path remain in place, alongside the semantic screen/node tools.

The current catalog contains 60 named tools when every optional group is enabled.
Availability still depends on Android permissions, hardware, settings, and OS behavior.
This source contains no action-planning model or model-provider API key; a compatible external MCP host
chooses actions. Hosting, ChatGPT availability, and device support are separate from
the source license.

## Contents and reproduction

- [Build and test instructions](../docs/android-build.md)
- [Licensing and third-party inputs](../docs/licensing.md)
- [Pinned native sources](vendor/README.md)
- [Source inventory](SOURCE-INVENTORY.json), with hashes and an indication of files
  changed from the upstream commit

The inventory covers the native, build and test files, including the two new capture
files added in beta11. Downloaded native dependencies, optional models, data and APK
fixtures have their own setup instructions in the build guide.

The upstream app identity and About links remain for attribution and source fidelity.
Use a debug build to try this version. The upstream release/update URLs and signing
configuration belong to upstream; Phone Use has not set up its own binary releases.
