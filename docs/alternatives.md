# Alternative architectures for Phone Use

I explored several ways to let a model work through the apps already on my Android phone, using my ChatGPT subscription. Phone Use's working implementation uses an Android-resident controller, a remote MCP connection, and an optional browser adapter. The most interesting alternative came from Android itself: its Computer Control framework already describes background app automation with existing local app data. Access to that framework, attachment to ChatGPT, and the pace of the agent loop are three separate problems.

This page follows those architectural choices. The [build log](research-log.md) records the implementation and experiments; [results](results.md) covers their measurements. Primary sources were checked on September 15, 2026.

## Background app control and platform permissions

An agent working on a separate app surface could leave the person's foreground screen free. [Android Computer Control](https://developer.android.com/ai/computer-control) provides that model for OEM-preloaded assistants: launch selected apps on a secure background virtual display, use their existing local context, capture images, inject taps/swipes/text, and hand control back to the person. Its documented flow supports one active session, with up to six target apps used sequentially. Target apps need no special integration code, although platform eligibility and user permission still apply.

The access requirements explain why I did not use this as Phone Use's first controller. The [`VirtualDeviceManager` reference](https://developer.android.com/reference/kotlin/android/companion/virtual/VirtualDeviceManager.html) specifies three sets of conditions:

- The device enables `android.software.activities_on_secondary_displays` and `config_enableVirtualDeviceManager`, and preloads both `com.android.extensions.computercontrol` and the platform `VirtualDeviceManager` application.
- The agent holds `ACCESS_COMPUTER_CONTROL`, satisfies the applicable policies, appears in the agent allowlist, and is the current `ASSISTANT` role holder.
- Each target appears in the target allowlist, is absent from the denylist, and has the person's explicit opt-in for that agent. Device implementations may restrict the target set further.

The guide identifies `ACCESS_COMPUTER_CONTROL` as privileged. Enabling Accessibility for a sideloaded companion does not supply this access. The documented route points toward an OEM or approved platform integration; I found no self-service enrollment process for Phone Use. Also, the `VirtualDeviceManager` class being introduced at API 34 does not mean Computer Control is generally available on every Android 14 device. Its configuration and preloads are separate requirements.

### Creating an ordinary virtual display

Creating a display does not grant permission to launch other apps on it. The [AOSP activity-launch policy](https://source.android.com/docs/core/display/multi_display/activity-launch) documents own-activity restrictions and specific exceptions: system components with `INTERNAL_SYSTEM_WINDOW`, or callers with `ACTIVITY_EMBEDDING` launching activities that opt in with `FLAG_ALLOW_EMBEDDED`. `ActivityOptions.setLaunchDisplayId` selects a destination; it does not remove those checks. The policy describes the Android 10 security model, rather than promising an unrestricted hidden-display route on later phones.

I therefore kept the default display for general interaction. The service can keep running while ChatGPT is backgrounded, but ordinary taps, typing, and screenshots share the visible phone UI. App-provided intents and notification actions remain useful for narrower background work. I researched hidden independent app sessions without implementing one.

### Remote support, Knox, and Google Play

The Rescue-style remote-support analogy was useful: a person can approve a connection, see when someone is controlling the phone, and stop it. Those interaction patterns informed the companion. Commercial remote support's permissions and distribution arrangements did not establish an autonomous assistant's eligibility.

Samsung Knox offers another platform route, with an enterprise boundary. Its [remote-control restrictions](https://docs.samsungknox.com/dev/knox-sdk/api-reference/restricted-api-methods/#remote-control-methods) limit the relevant APIs on Android 15/Knox 3.11 and later to device/profile-owner management or an authorized managed environment. That could suit an enterprise product, but it was not adopted for the personal-phone prototype.

Google Play has a separate policy boundary. On the review date, its [Accessibility policy](https://support.google.com/googleplay/android-developer/answer/10964491?hl=en) prohibited autonomous initiation, planning, and execution through that API, while distinguishing deterministic rule-based automation and genuine disability-focused accessibility tools. A general assistant did not qualify simply because some people with disabilities could benefit. Phone Use corrected the upstream `isAccessibilityTool` declaration and tested by direct APK installation; that change alone did not establish Play eligibility.

The source used minimum API 33 and target API 34. Google's [target-API policy](https://support.google.com/googleplay/android-developer/answer/11926878?hl=en) required new general Android submissions and updates to target API 36 from August 31, 2026, subject to its stated categories and extensions. That migration and a Play submission were left for a later distribution effort.

## The subscribed ChatGPT host and its attachment points

The [plugin documentation](https://learn.chatgpt.com/docs/plugins) supported account-available plugins on mobile Chat and Work. That route worked: native Android Work operated the controller, including from a fresh chat after an APK update. The model used the subscriber's host, while the phone ran the control service. Desktop-only plugins remained a separate category.

An early ordinary Chat attempt declined to control Calculator. Inspection of the installed “screen help” service showed screen-reading capabilities but did not establish a general action interface. Testing Work with the connected MCP tools resolved the product question more directly than inferring action support from a service name or screen-sharing feature.

Desktop [Computer Use](https://learn.chatgpt.com/docs/computer-use) also uses an MCP server and skill. Its documented local environment groups actions and observations in a persistent session. Phone Use's individual tools often returned a tap acknowledgement first, leaving another model request to obtain the resulting screen. This suggested changing the interaction contract before replacing the model or adding another protocol wrapper.

The reviewed [plugin server contract](https://developers.openai.com/plugins/build/mcp-server) and Computer Use documentation exposed no public hook for registering Android as ChatGPT's native Computer Use provider. This is a host-extension question, distinct from Google's permission to create a background app session. The [API computer-use integration pattern](https://developers.openai.com/api/docs/guides/tools-computer-use) supports custom environments in an API application; using that route would change the original subscription-only host requirement. Phone Use did not add a separate API agent.

Work's cloud Browser provided another usable attachment point. OpenAI's [Browser documentation](https://learn.chatgpt.com/docs/browser#use-chatgpt-work-to-get-things-done-across-the-web) describes web/mobile tasks operating authenticated sites through a cloud browser. A small phone-control page let that browser operate Android with no Phone Use MCP connection attached to the task. This adapter is working code and a useful comparison surface.

Neither that route nor direct action-plus-image grouping produced the intended pace. Both final trials still had gaps of about 12 seconds between requests. The browser trial took 120 seconds after sign-in and refreshed after each action. These gaps include work outside the phone handlers; their division among model generation, host orchestration, review, gateway, and network remains unresolved. A better host interface could matter, but the measurements do not assign the delay to one component.

Voice remains part of the ambition. It was deferred during emulator testing. The reviewed [ChatGPT Voice page](https://learn.chatgpt.com/docs/features/voice) describes desktop task coordination and paired iOS Remote access, which does not settle phone-only Android voice invocation. A future voice test needs to establish that exact route rather than infer it from dictation or API voice support.

## Open-source controller foundations

Reusing a controller let me spend more time on the interaction loop. The deciding question was where each project ran its controller and agent: on the phone, on a developer machine, or in a separate hosted service.

| Foundation | Capabilities and deployment | How it informed Phone Use |
|---|---|---|
| [Android Remote Control MCP](https://github.com/danielealbano/android-remote-control-mcp/tree/16f39717ce0969aa81a4ec132ba1cad861ba46cc) | An MIT Android-resident server with accessibility, screenshots, native input, OAuth/device approval, and outbound tunnels. | Chosen foundation. Existing control and authentication freed the work to improve target tracking, input, observations, and pairing. |
| [Mobile Next mobile-mcp](https://github.com/mobile-next/mobile-mcp) | An Apache-2.0 Node wrapper covering Android/iOS and virtual/physical devices. Android's local route uses ADB and authorized debugging; iOS uses simulator or trusted-device tooling. | Useful control vocabulary and developer tooling. The inspected route required a host; its cloud-device offering did not demonstrate this project's own-phone/subscribed-ChatGPT path. |
| [Appium](https://appium.io/docs/en/latest/quickstart/requirements/) with Android drivers or MCP adapters | A server on macOS, Linux, or Windows, with platform drivers and SDK prerequisites. | A possible test harness, adding a host runtime to a consumer design. It was assessed from source/docs, not benchmarked; individual adapters have separate licenses. |
| [CursorTouch Android-MCP](https://github.com/CursorTouch/Android-MCP) and similar wrappers | MIT Python/ADB tools for Android. | Examples of a small general tool surface, but not a solution to removing the consumer's ADB host. |
| [Droidrun / Mobilerun](https://github.com/droidrun/droidrun) | An MIT agent framework with Android/iOS tooling, a device Portal, local CLI/Python execution, provider configuration, and hosted offerings. | Relevant native-portal techniques. Adopting the stock framework would introduce another agent runtime; that route was not built or benchmarked. |
| [scrcpy](https://github.com/Genymobile/scrcpy) | Desktop Android mirroring and input. Normal mirroring/control uses debugging access; OTG has a different, non-mirroring role. | Used for developer viewing. The consumer MCP path reached the Android companion directly. |

### Check the backend license as well as the wrapper

The September 14 Mobile Next inspection traced `mobilecli` 1.0.9. Its package metadata declared MIT, but the inspected CLI and Linux ARM64 registry archives had no bundled LICENSE/COPYING file. Exact-artifact redistribution terms needed clarification. Separately, `mobilecli` source used [FSL 1.1 with an Apache-2.0 future license](https://github.com/mobile-next/mobilecli/blob/main/LICENSE), including commercial competing-use restrictions. The wrapper's Apache license did not settle the backend's terms, and later source terms could not simply be assigned to the older package.

The September 15 refresh of [`mobile-mcp` main's manifest](https://github.com/mobile-next/mobile-mcp/blob/main/package.json) declared `mobilewright` 0.0.57 instead. The `mobilecli` concern applies to the inspected version, not every later Mobile Next backend. Phone Use retained the independently licensed Android foundation; its notices are described in [licensing](licensing.md).

## Kotlin, React Native, and update frequency

I considered React Native to make companion UI updates easier to deliver. The chosen controller already had Kotlin services, permissions, input connections, authentication, and a Compose UI. Keeping those pieces let me focus on phone behavior. The portable skill could evolve separately, while compiled phone handlers and descriptions still needed an APK and host metadata refresh.

[Expo runtime versions](https://docs.expo.dev/eas-update/runtime-versions/) allow compatible JavaScript/assets to change while the native runtime stays fixed. An RN layer over the Kotlin engine could therefore help frequent UI work. Native modules, services, and permission changes would still need a build. Expo's [brownfield documentation](https://docs.expo.dev/brownfield/overview/) described existing-native-app integration as alpha at the review date, and extracting the service/Hilt-based engine would have added substantial work.

Two independent architecture reviews favored the existing Kotlin/Compose implementation for this phase. Neither found a measured control-speed benefit from changing UI frameworks. RN/OTA remains a presentation option, not an implemented optimization. Serving compatible descriptors independently from the gateway was also considered, but the phone remained their source.

## Connection service and alternative execution engines

Temporary phone URLs invalidated otherwise working ChatGPT connections. The gateway gave OAuth a stable public endpoint and bound approved grants to devices while leaving execution on Android. OpenAI's [submission documentation](https://developers.openai.com/plugins/deploy/submission#template-mcp-server-urls) favored a universal endpoint unless template URLs had specific approval. Pairing and an APK update worked through the deployed gateway. An operator still updated the destination after tunnel rotation; automatic managed provisioning had local API-double coverage only.

[Secure MCP Tunnel](https://developers.openai.com/plugins/deploy/connect-chatgpt#prepare-the-endpoint) was considered as a way to avoid running the public service. Its documented private development connections did not replace the public endpoint needed for plugin submission, and no Android embedding route was established. The ordinary HTTPS gateway was used instead.

Other execution and observation approaches are still open:

| Proposal | Intended benefit | What remains to establish |
|---|---|---|
| [AndroidX JavaScriptEngine](https://developer.android.com/jetpack/androidx/releases/javascriptengine) on the phone | Run dependent native operations inside one remote request. | A runtime/bridge and APK implementation, then a comparison against host grouping. |
| [Cloudflare Code Mode](https://developers.cloudflare.com/agents/tools/codemode/) or another server execution adapter | Consolidate host requests without changing the APK. | Correct native image handling and evidence that fewer host turns outweigh the added layer. |
| Continuous capture, MediaProjection, WebRTC, or a streaming viewer | Fresher frames and better human viewing. | A supported model-input path for continuous video. The working browser adapter uses individual images; a video display alone would not remove host gaps. |
| A second MCP wrapper | Reuse another host's interaction environment. | A useful change to the action/observation contract. Forwarding identical requests alone provides no such change. |
| A different model, effort, or speed setting | Shorter decisions between actions. | Matched model comparisons. The late trials held Astra Light/Standard and did not test this hypothesis. |

Phone Use is working code with room to become much better. I've paused product work for now, and contributions or other approaches are welcome. The most useful next step could come from platform access, a better host interaction contract, or a different execution model; the [open questions](future-work.md) connect those possibilities to the evidence so far.
