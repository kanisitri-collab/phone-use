# Building Phone Use

I wanted using my phone through ChatGPT to feel as natural as browser use: describe a task and let the model work through the apps already installed, using my existing subscription. Phone Use grew into an Android controller, a plugin, a pairing gateway, and a browser-to-phone adapter. It can complete cross-app tasks, but its pace and setup still fall short of that ambition.

The work on September 14–15, 2026 produced several discoveries that shaped the design:

- **Android already has a background-agent framework.** Computer Control can give an assistant a separate app surface with existing local context. Its OEM, privileged-permission, role, and allowlist requirements made platform access the limiting factor for that route. [Background control and access](alternatives.md#background-app-control-and-platform-permissions)
- **The subscription-only control path works.** Native ChatGPT Work drove an Android-resident MCP server across app changes. The controller needed neither a customer-operated desktop nor another model API.
- **General input needs more than an accessibility tree.** Real fields could accept native text while exposing incomplete semantic information. Allowing screenshots, coordinates, and focused input made the controller more flexible than requiring node identifiers and exact readbacks for every step.
- **ChatGPT's cloud Browser can also drive the phone.** A small page translated browser actions to the same native controls. This supplied a second working attachment point without replacing the Android engine.
- **Fast phone primitives are only part of a fast agent loop.** Clean capture removed expensive tree work, while long gaps between host requests remained. The final experiments pointed beyond screenshot speed to action/observation contracts and orchestration.

This log follows how those findings emerged, including the failures that changed the code. The [measured results](results.md) and [evidence](../evidence/) contain the timing record. Beta numbers identify development builds and their test scopes. I checked the external documentation on September 15, 2026.

## September 14: define the product and choose a foundation

I wanted to ask by voice to set an alarm or inspect my own apps. Control had to work from ChatGPT on that same phone, across apps, without root access or a catalog of prescribed workflows. A Samsung S25 Ultra was the intended first physical device, with broader Android use in mind. Development and host tests used emulators; the physical phone remained a later step.

A desktop-controlled first version would not satisfy that experience. I accepted direct installation of a companion APK for the beta and considered Google Play separately. Open source offered a way to get useful control primitives quickly and improve them as the tests exposed problems. I also considered optional paid hosting, while leaving pricing and billing outside this build.

I compared Mobile Next, Appium and ADB-based MCP wrappers, Droidrun, and Android-resident companions. I chose [Android Remote Control MCP at revision `16f39717`](https://github.com/danielealbano/android-remote-control-mcp/tree/16f39717ce0969aa81a4ec132ba1cad861ba46cc), under its [MIT license](https://github.com/danielealbano/android-remote-control-mcp/blob/16f39717ce0969aa81a4ec132ba1cad861ba46cc/LICENSE.md). Its existing MCP server, accessibility controls, screenshots, native input, tunnels, OAuth, on-device approval and visible activity state supplied the starting point. The alternatives and their licensing qualifications are recorded in [Alternatives considered](alternatives.md).

Rescue-style remote support suggested a familiar experience: approve a connection, show that control is active, and let the person stop it. Research into its platform parallels also exposed a distribution issue. General autonomous assistants face a different Google Play policy from human remote support or disability-focused tools. The reused service's `isAccessibilityTool=true` declaration did not fit this general-purpose product, so it was corrected. Store eligibility needed its own route.

### Keep the native engine; separate instruction updates

React Native and Expo were considered to reduce how often users would need an APK for UI changes. Two independent architecture reviews favored retaining the Kotlin controller and Compose UI for the experiment. The existing accessibility service, screenshot provider, input connection, foreground service, authentication, and tool registrations were native. Replacing the presentation framework would add integration work without an established benefit to those operations.

The resulting split was an Android controller plus a separately editable plugin skill. Instruction changes could avoid an APK; changing the phone's compiled handlers or descriptors could not. Compatible Expo JavaScript and asset updates were a possible later UI route, while native-runtime changes would still require a build. No React Native shell or OTA loader was implemented. The [Expo runtime compatibility documentation](https://docs.expo.dev/eas-update/runtime-versions/) supports that distinction.

### Package the plugin and its operating guidance

A portable manifest, operating skill, connection reference, and binding helper were prepared. Binding a known host connection was kept separate from the portable package. Independent review caught malformed extension-container handling, assumptions about bound fixtures, and misleading Stop wording. After those corrections, four Node checks and the manifest/skill validators passed.

Simulated instruction checks covered a lost acknowledgement after an approved send, untrusted instructions in screen content, and a dropped route after the person changed screens. They led to guidance to observe before retrying and refresh state after reconnection. App content was treated as an observation, not a source of authority.

The live Work experiments used custom MCP connections, which exposed the tools without automatically installing the portable skill. Their behavior came from the tool descriptions and supplied prompts as well as the host. The portable package remained available for separate binding and installation.

## September 14: establish a controller baseline, then fix its failures

Testing began on an official Android 16/API 36 emulator with synthetic native and Compose fixtures. The first build exposed 44 enabled tools from an upstream inventory of 57. Local checks exercised Calculator, a saved note, scrolling, rotation, Compose updates, and Settings. Missing credentials returned an authentication error. Revoking accessibility permission blocked the dependent reads and actions; restoring it restored control.

The initial public-transport check exercised HTTPS discovery, dynamic OAuth client registration, PKCE, matching-code approval on Android, token exchange, and an authenticated screen read. Client revocation rejected the old token, and stopping the native server closed the route. With transport and device approval working, ChatGPT host invocation became the next integration question.

### Beta2: stale targets, Stop access, and derivative update identity

The first fixture exposed a wrong-target failure: a button changed from label A to label B at the same position, yet the old node identifier still clicked B. Structural position alone did not preserve what the model had observed.

Beta2 bound node identifiers to length-delimited semantic, package, and structural information. A refreshed cached node with a different identity was rejected. Review then found a fallback path that could still reacquire a changed candidate, so the fallback also compared live identity with the original observation. Private observation metadata supported that comparison without becoming part of the serialized result. Tests and the emulator reproduced the old failure and verified rejection after the fix. An older hexadecimal-only test parser was updated to accept opaque identifiers.

The fix validates the target's identity. Changes elsewhere on the screen, descendant-only changes, and the interval between validation and dispatch remain possible sources of stale state.

QA also found that stopping control required opening the companion and that a derivative debug build offered an upstream release as an update. The existing Stop action was exposed in the foreground notification. Debug builds stopped checking or displaying upstream release prompts; release behavior was preserved.

### Beta3: allow ordinary editing and make image labels readable

The stronger identifiers introduced an editing regression. Typing changed an editable field's value, which changed its identifier and prevented ordinary follow-up editing. Beta3 excluded the changing value of an editable field while retaining its role, hints, descriptions, package, window, and other identity information. Appending, clearing, replacing, and the original relabeled-button case were checked together.

Long opaque identifiers also made screenshot labels overlap or clip. The annotator kept full identifiers as action keys but drew compact prefixes, expanding them when prefixes collided and keeping labels within the image. Tool guidance told the model to use the corresponding full identifiers from text. Rendering and collision tests accompanied emulator inspection.

A model-guided two-app demonstration then used 22 MCP calls to read a Settings value and save it in a synthetic note. A partially clipped note field exposed another controller bug: `scroll_to_node` scrolled downward when the field was partly above the viewport. The model recovered with ordinary upward scrolling and completed the note, leaving a clear direction/reacquisition bug to fix.

### Beta4: recover scrolling without accepting a different target

The scroll helper began choosing direction relative to the nearest scrollable container. It reacquired the target by the original window and structural path as scrolling changed geometry-dependent identifiers, then returned the fresh identifier. Review found that the first semantic comparison omitted state fields. A shared normalized semantic fingerprint closed that gap, including checked/selected state, state description, and the node's own package and window.

Regression checks covered targets above and below the container, repeated movement, the partly clipped field, and changed or missing targets. The final public OAuth check passed 17 assertions. A test-client DNS lookup problem was handled inside that client, with TLS verification preserved.

Additional fixtures separated three other questions:

- A completed increment followed by a deliberately lost response was recovered by reading the screen. The recovery sent no second increment. This tested the observe-before-retry procedure, not server-side exactly-once execution or ChatGPT's retry behavior.
- With auto-start disabled, Stop persisted through reboot and opening the companion. Explicit Start restored control. This did not cover every crash, battery policy, or OEM.
- `FLAG_SECURE` hid screenshot pixels while ordinary accessibility text remained readable. Marking accessibility descendants sensitive hid those nodes while ordinary screenshot pixels remained visible. Pixel protection and semantic protection were separate channels.

The beta4 full JVM run recorded 4,728 cases: 4,721 passed, two failed because the external ngrok credential prerequisite was absent, and five optional privacy-model cases were skipped. Lint, builds, signatures, alignment, and the scoped emulator checks passed. Later builds used focused checks rather than rerunning this entire suite.

### Beta5: make metadata and capability claims match behavior

A submission-oriented source review found no explicit tool-effect annotations or `outputSchema` in the 57 registrations. Beta5 added audited Boolean hints at the shared registration boundary and checked the raw wire inventory, including optional groups and device-prefixed names. All wrapped tools wrote a persistent execution log, whose retention could remove old segments. The conservative classification was therefore `readOnlyHint=false` and `destructiveHint=true`; 27 tools were classified open-world. These hints described the complete wrapped call, not a claim that a screen read edits the screen.

The same review found that `close_app` could report closure that Android did not permit. Beta5 returned an explicit unsupported result for another package on API 34 and above. On supported paths it acknowledged a background-process termination request rather than verified closure. The emulator confirmed the error and continued ordinary Calculator control. Android's [documented API boundary](https://developer.android.com/reference/android/app/ActivityManager#killBackgroundProcesses(java.lang.String)) was rechecked for this report.

Privacy copy was narrowed to the channels the implementation filtered, with exclusions for original storage/shared bytes, camera content, and precise location. Camera overwrite/audio behavior, sharing behavior, and possible reverse-geocoding network use were described more accurately. Two download-completion diagnostics stopped including URLs or paths. These changes improved disclosure while retaining general app control. Further masking work was later set aside to focus on core functionality and latency.

The beta5 focused JVM checks passed. Its emulator inventory still had 44 enabled tools, with explicit hints verified on the received JSON. Optional registrations had source-test coverage; they were not all exercised on the device. Structured output schemas remained open work.

## September 14: repair the test setup and resolve host ambiguity

The Play-enabled emulator was initially headless in a Linux container. Its temporary browser viewer layered VNC over a scrcpy display. That added a viewing pipeline that was unnecessary for the controller and made human login and inspection cumbersome. The viewer was replaced with direct desktop scrcpy while keeping the saved emulator data. MCP tests already talked to the Android server directly; VNC was never the phone-control transport.

Memory and rendering were checked separately. Increasing the container's limit had not increased Android's guest allocation. The guest was using 4 GB of RAM and swap, so it was restarted with 8 GB and six cores. Software rendering remained. A native Windows emulator using the workstation GPU was considered, but would have required enabling a disabled hypervisor feature and migrating the running setup; it was not pursued. Chromium-related render-thread crashes recurred even after a Vulkan workaround. Recovery reused the saved device and logins. These changes made testing possible; they did not establish a controlled product-speed improvement.

The custom-connection setup used ChatGPT in the phone's browser, whose login was separate from the native app's session. A subscribed test account was used for both. Separating host setup from Android control made it easier to tell an unavailable connection from a failed phone action.

The installed ChatGPT “screen help” service advertised screen content and screenshots, without an advertised gesture-injection capability. That left its action support uncertain. An ordinary Chat attempt declined a harmless Calculator-control request. Official [mobile plugin documentation](https://learn.chatgpt.com/docs/plugins) pointed to another route: connect the MCP tools and use Work. The later device runs resolved that question.

## Betas6–8: stop making text verification a prerequisite for text entry

An initial short prompt took about 29 seconds despite explicit fast pacing. Source inspection found synchronous surrounding-text work for each code point. Beta6 made one native `InputConnection` commit the default when neither pacing argument was supplied; an explicit pacing argument retained the old behavior.

The first bulk implementation checked exact surrounding text and offsets with bounded read-only retries, without repeating the write. Window clipping was corrected in tests, but a live Compose field returned Android's valid unknown offset. In the paired 195-character trial, paced input took 18.872 seconds and returned success. Bulk input took 1.817 seconds and left the correct text visible, yet returned an error. The faster commit exposed a verification rule that rejected valid input.

Beta7 replaced the exact-equality gate with one commit and a best-effort observation. It retained pre-dispatch checks, serialization, privacy substitution, explicit paced compatibility, and the no-replay rule. The result acknowledged that input was sent. A related emptiness calculation was corrected. The model, rather than a universal string-equality rule, would assess the resulting screen.

Chrome then exposed another assumption: a usable input connection need not come with a focused editable accessibility node. Beta8 added `type_text(text)` as a general tap/focus-then-type primitive. It required neither a node identifier nor extracted text/readback, committed once, and did not add Enter. Semantic append/insert helpers remained available for cases where their positioning contract could be satisfied.

The operating guidance became observe, act, and inspect the result, with semantic helpers available when useful. Current element bounds or screenshots supplied coordinates in custom UIs, and short known sequences were permitted on stable screens. The model could choose how to use the general controls instead of following a prescribed app workflow. Permission checks and authorization for consequential actions remained in place.

### Beta8: the phone-only Work path works

Emulator graphics crashes initially pushed host testing into Chrome on Android. After installing the target Calculator app, ChatGPT Work completed `18 × 7 = 126` in the mobile browser, with a displayed task time of 58 seconds. A subsequent existing Work conversation opened in the native ChatGPT Android app read Android version 16 in Settings and calculated `16 × 9 = 144`, taking 134 seconds. The controller and outbound tunnel ran on Android; developer ADB was used for setup and observations, not to execute the host's phone actions.

These runs used different tasks, the account's selected Sol configuration, and developer observations. They established working host paths, rather than a matched latency comparison. The native run was an existing-conversation follow-up; beta10 later tested a fresh native Work chat. Beta8 exposed 58 tools, including `type_text`, and passed 322 scoped JVM cases. The host used the ChatGPT subscription throughout.

Voice testing was deferred until there was a better way to exercise that interaction. Calling the controller from Android live voice remained a separate integration question.

## September 15: beta9 groups model-chosen actions

Successful tasks still had long gaps between short native operations. Beta9 added `run_actions`, an ordered list of ordinary enabled tool calls. It reused the existing handlers and permissions, preserved results and logs, stopped at the first failure with partial progress, and rejected nested invocation. It added no automatic replay, rollback, implicit sleeps, or per-app workflows. A sequence was not a whole-device transaction; other requests could still interleave.

A direct six-action Calculator sequence completed correctly in about 2.1 seconds. The 154 focused JVM cases passed. Through native ChatGPT with Astra Light and Standard speed, an ordinary Calculator prompt took 65 seconds and did not use the new helper. A prior Astra Calculator baseline had taken 67 seconds. A follow-up with explicit general grouping guidance took 28 seconds and used one outer call containing eight child operations. Its native interval was 1.833 seconds, including the children.

That one guided trial showed why fewer host requests could help a known sequence. Whether the model would choose such grouping consistently across apps remained open. The ordinary prompt's failure to use it mattered as much as the favorable follow-up. [Measured results](results.md) retains the per-run context.

The background-control question produced one of the most useful architectural discoveries. Android Computer Control already described an assistant operating apps on a separate display with their existing local context. Its privileged assistant access and eligible-app requirements kept it outside this companion's permissions. Ordinary virtual-display creation did not remove the other-app launch restrictions. Phone Use kept shared-screen control, while the platform route remained a substantial alternative. [Background control and access](alternatives.md#background-app-control-and-platform-permissions) records the APIs and requirements.

## Beta10: stable connection identity, with operator-managed routing

Temporary phone tunnel URLs made an installed ChatGPT connection fragile across restarts. A Cloudflare Worker gateway was built to own a stable public MCP endpoint, OAuth, and the mapping from an approved grant to a device. It forwarded the existing native protocol without adding a model host. Local integration checks covered enrollment, approval, revocation, routing isolation, persistence, and request/result forwarding. Source for an optional managed Cloudflare provider added named-tunnel provisioning and resumable enrollment, but was exercised against an API double. Those tests did not provision live managed tunnels.

The native companion gained enrollment, a matching-code approval screen, and grant controls. Early gateway checks used synthetic HTTP approval against an emulator and were not counted as native pairing. Later local browser-to-Android tests found two integration defects: the approval activity returned to the companion instead of the browser, and a `no-referrer` policy caused an `Origin: null` form submission. Activity task affinity was corrected, and the gateway switched to `strict-origin` while retaining its exact-origin, cookie, and CSRF checks. Enrollment, explicit approval, automatic callback, update persistence, and UI revocation then worked in the local flow.

An operator-configured public deployment subsequently passed ChatGPT pairing and a native Work Calculator task, producing `23 × 6 = 138`. The displayed 73 seconds is contaminated by a concurrent developer screen read and cannot isolate host or gateway overhead.

The final beta10 APK was installed in place. Native credentials, enrollment, and the ChatGPT grant survived. After the phone's temporary tunnel rotated, the operator updated its private destination mapping. A fresh native Work chat selected the same installed connection, started and paused Clock, and correctly reported 13.69 seconds. It required no OAuth re-pair or plugin reinstall. Its 79-second task time involved a different task from Calculator, six top-level calls, and 10.515 seconds inside native handler intervals. No developer MCP calls overlapped that run.

Beta10 passed 164 focused tests and exposed 59 tools on the installed build. Stable connection identity and retained authorization worked. Unattended managed provisioning, lost-device recovery, and consumer bootstrap issuance remained the next connection-service problems.

## September 15: isolate capture from tree processing

The slow experience prompted an architectural diagnosis. Some developer-origin local and direct-tunnel reads completed below one second. The full authenticated ChatGPT gateway route still needed separate timing, so those samples alone could not explain the task's pace.

A host orchestration probe reported code execution but still performed discovery and three phone reads. The outer program was not visible enough to independently establish the claimed single-invocation structure. It did expose 17.149- and 18.836-second native reads without competing developer MCP calls. In a third read, about 20.866 seconds occurred before the screenshot branch; its end overlapped a developer observation. Subsequent settled reads were much shorter.

Source inspection located substantial work before image capture: fresh all-window accessibility traversal, cache clearing, root refreshes, and virtual-child refreshes. The precise expensive Binder call, lock, or CPU stage was not profiled. Optional privacy masking was disabled on the test phone, so its NER processing was not a supported explanation. Removing VNC or adding a faster image encoder could not by itself resolve that pre-capture work.

The host's write/destructive labels matched the explicit wire annotations for persistent logging. Additional approval overhead was a plausible contributor, but the trace did not measure it. The implementation and hints were left consistent while the capture path was investigated.

### Beta11: native images are cheaper; the task is still slow

The narrow FOSS beta11 experiment added `capture_screenshot`: a genuine native-resolution image with small metadata, independent of accessibility-tree work when optional masking was off. Semantic tools and the prior combined observation remained available. Existing enabled-masking behavior was retained; further privacy work was stopped. No new local execution engine was added.

One paired idle-screen observation fell from 1,245.1 ms to 208.0 ms. The returned image increased from 315 × 700 to 1080 × 2400, while accompanying text fell from 67,753 to 564 characters. This was a useful primitive-level result, not a distribution or whole-task benchmark.

The installed connection was refreshed to discover the added tool. A fresh native Work/Astra Light Clock task correctly reported a paused 14.90 seconds. It took 100 seconds and made ten top-level calls, with 1.513 seconds inside native handlers. Four clean image calls were fast, and an optional semantic search also worked. The previous 79-second task used six top-level calls and batches, so the changed call pattern confounded attribution. Whole-task speed had not improved. Beta11 had an experimental FOSS build/install, not a fresh GMS build or broad regression-suite result.

### Compare direct action-plus-image with the built-in cloud Browser

I compared the installed desktop guidance and official Computer Use documentation with Phone Use's interface. They used MCP tools and skills too, so the protocol alone did not explain the difference in pace. The desktop examples grouped an action with its observation. Separate phone tools often returned an acknowledgement and needed another host request for the image.

No public registration hook was found for making Android a replacement provider inside ChatGPT's native Computer Use runtime. The two small experiments therefore tested available interfaces rather than claiming such an integration.

The direct trial reused beta11 `run_actions` to pair an action with a clean screenshot. It took 129 seconds with nine top-level requests and 6.241 seconds inside native handlers. The model still made additional semantic reads. It reported 25.45 seconds while the settled paused Clock showed 25.47, so exact final-value verification failed. An immediate post-action image was not necessarily the final rendered state.

The second trial added a minimal authenticated phone-viewer page to the existing gateway. It displayed native images and mapped browser clicks, swipes, text, app launch, and navigation to the same controller. Each action requested its image in the same native group. There was no video stream, app script library, new Android build, or separate model API. Type checking and two focused access/control tests passed; the deployed frame endpoint rejected unauthenticated access.

Native ChatGPT Work's built-in cloud Browser operated that page with no Phone Use MCP connection attached to the task. It required first-use website approval and a separate secure browser sign-in. After that setup, the displayed continuation took 120 seconds, spanning 114.106 seconds between the first and last phone request. Four action-and-image groups were followed by additional refreshes. The final 27.62-second paused result was correct; native handlers occupied 3.901 seconds. A separate developer-origin image fetch after completion was not the cloud Browser's round-trip measurement.

The direct and browser trials each ran once. Both retained gaps of about 12 seconds between requests, despite their different interfaces. The [documented cloud Browser route](https://learn.chatgpt.com/docs/browser#use-chatgpt-work-to-get-things-done-across-the-web) had become a working phone-control adapter. A larger browser or streaming build would need a new explanation for those gaps, rather than assuming that changing transport surfaces had solved them.

## Where the build stands

Phone Use has working general controls, two ChatGPT attachment paths, and pairing that survived an APK update. It is still below its intended potential: shared-screen operation, substantial gaps between decisions, and operator-assisted routing make it less convenient than the original idea.

I've paused product work, but would welcome contributions and different approaches, especially around Android platform access, host interaction, and reliable action-result observations. Voice, the physical Samsung target, broader device reliability, live managed provisioning, and distribution remain open. The [alternative architectures](alternatives.md) distinguish implemented paths from proposals, and [open questions](future-work.md) describe ways to take the work further.
