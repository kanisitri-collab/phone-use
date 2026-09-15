# Phone Use

I wanted phone use to feel as natural as browser use: ask ChatGPT to do something, and let it work through the apps already on the phone. Set an alarm, navigate settings, enter information, move between apps. The model would run through the existing ChatGPT subscription, without a separate API key, a personal computer in the control path, or an integration built for every app.

Phone Use connects an Android controller to ChatGPT through a plugin, with a pairing gateway and an alternative browser-to-phone adapter. It builds on [Android Remote Control MCP](https://github.com/danielealbano/android-remote-control-mcp). ChatGPT on Android successfully used it to navigate Settings, calculate, type and operate Clock, using the existing subscription.

**It works, but it isn't yet the fluid experience I want.** I'm pausing my own development here and sharing the implementation and everything I learned. Contributions, different approaches and collaboration are welcome.

## What I found

**Android already has a framework for the background experience I wanted. Access is restricted.** [Android Computer Control](https://developer.android.com/ai/computer-control) lets OEM-preloaded assistants operate selected apps on a secure background display, using their existing accounts and local context, while leaving the main screen to the person. The documented route requires privileged permission, the current assistant role and approved agents and targets. An ordinary third-party companion APK cannot get this by requesting Accessibility access. This was a platform access barrier, not something another wrapper or faster screenshot could fix. The [API reference](https://developer.android.com/reference/kotlin/android/companion/virtual/VirtualDeviceManager) spells out those requirements.

**Connecting phone tools to ChatGPT worked; joining its native computer-use loop was a different problem.** The [documented Computer Use plugin](https://learn.chatgpt.com/docs/computer-use) operates macOS and Windows. I found no public way to register Android as another native provider. I tried general MCP tools, actions that return images, and a webpage that let Work's built-in browser see and control the phone. The browser route worked too, but neither mapping brought the responsiveness I was after. [What each host route exposed](docs/alternatives.md#the-subscribed-chatgpt-host-and-its-attachment-points).

**Accessibility made broad phone control possible, but Google Play distribution is another barrier.** The controller can interact with the visible screen without a separate integration for each app. Google's [Accessibility policy](https://support.google.com/googleplay/android-developer/answer/10964491?hl=en) prohibits general autonomous planning and execution through that API. The policy distinguishes genuine disability-focused tools and deterministic automation; this general assistant does not become eligible just by adding a confirmation prompt. I used a directly installed beta. [Permissions and distribution](docs/alternatives.md#remote-support-knox-and-google-play).

**Flexible controls helped more than forcing every action through a rigid script.** A stale element reference could hit the wrong target. Fixing that initially broke ordinary editing. Strict text readback then produced false failures even when typing worked. I kept semantic controls, added focused native input, and separated clean screenshots from expensive tree reads so the model could choose what it needed. [The input and observation changes](docs/research-log.md).

These are different problems: Android access determines whether a companion can work in the background; the host integration determines how it sees and acts; the control implementation determines whether those actions work. The build log follows all three, including the routes I set aside.

## The control stack

The Android app exposes general observations and actions through the Model Context Protocol (MCP): screenshots, accessibility elements, taps, swipes, focused text entry, navigation and app discovery. ChatGPT chooses how to use them. The phone runs the controller and its outbound connection while the hosted task continues across foreground app changes.

```mermaid
flowchart TB
    C[ChatGPT on Android] <-->|MCP tools| G[Pairing and routing gateway]
    C <-->|Cloud browser| V[Phone-control webpage]
    G <--> P[Android controller]
    V <--> P
    P <-->|Screen, elements and input| A[Android apps]
```

My changes to the Kotlin/Compose controller include target-tracking and scrolling fixes, more flexible text input, notification Stop, gateway pairing, grouped actions and clean native capture. A tested APK update retained the phone's pairing and the existing ChatGPT connection.

<a href="evidence/images/calculator-144.png"><img src="evidence/images/calculator-144.png" alt="Calculator shows 144 after ChatGPT navigated Settings and completed a calculation" width="200"></a>
<a href="evidence/images/synthetic-note.jpg"><img src="evidence/images/synthetic-note.jpg" alt="The Android test app shows a saved note, scrollable rows and compact element labels" width="200"></a>
<a href="evidence/images/clock-27-62.png"><img src="evidence/images/clock-27-62.png" alt="Clock is paused at 27.62 seconds after the native cloud-browser route operated it" width="200"></a>

*Three moments from the build: a native ChatGPT cross-app task, the note-and-scroll fixture used to expose control bugs, and Clock operated through the browser adapter. Open an image for the full view.*

| Component | Explore the code |
| --- | --- |
| Android controller and tests | [android/](android/) · [Build guide](docs/android-build.md) |
| OAuth pairing, device routing and connection state | [gateway/](gateway/) · [Gateway and plugin architecture](docs/gateway-and-plugin.md) |
| ChatGPT manifest, operating instructions and connection helper | [plugin/](plugin/) |
| Browser page that turns image clicks and drags into phone actions | [phone-viewer.ts](gateway/src/phone-viewer.ts) |
| Repeatable Android UI fixtures and measurement tools | [fixtures/](fixtures/) · [Local reproduction](docs/reproduction.md) |

## Routes explored

I tried several ways to make phone control fit naturally into ChatGPT. Some became working code; others ran into access, licensing or deployment requirements before implementation.

| Route | What I found |
| --- | --- |
| **Android Accessibility + native input** | A practical phone-resident foundation. It supported broad UI interaction, and the experiments exposed fixable problems in target identity, scrolling and text entry. |
| **Android Computer Control** | A native route for operating apps on a background virtual display, using their existing local context. Access is restricted to privileged eligible assistants and target apps; it was not available to this ordinary companion APK. |
| **Rescue-style remote support and Samsung Knox** | Useful precedents for viewing and controlling a phone. Enterprise/OEM privileges and distribution requirements do not automatically transfer to a consumer AI assistant. |
| **ChatGPT screen help, screen sharing and voice** | Worth separating from action capability. The installed screen-help service was inspected; the desired voice-plus-tools flow remained untested. |
| **ChatGPT's native computer-use interface** | Its action/observation contract informed the mapping experiment. No public Android provider-registration hook was found in the reviewed interfaces. |
| **Work's built-in cloud browser** | A small phone-control webpage let native Android ChatGPT operate the phone through its browser. The route worked, but did not produce the hoped-for speed gain. |
| **Mobile Next, Appium, Droidrun and ADB tools** | Compared for reuse and testing. Their runtime requirements and version-specific licensing mattered as much as their control vocabulary. |
| **React Native and OTA updates** | Considered to make companion UI iteration easier. Kotlin/Compose was retained; compatible UI updates and native control changes have different release requirements. |

[Alternatives and platform access](docs/alternatives.md) explains the choices and sources. [The build log](docs/research-log.md) follows the implementation changes, failed attempts and turning points.

## Why faster screenshots weren't enough

Separating screenshot capture from full accessibility-tree retrieval made a large local difference. One same-screen comparison fell from about **1.25 seconds to 0.21 seconds**, while returning a clean full-resolution image.

The next ChatGPT task still took **100 seconds**, with only **1.5 seconds** spent inside native handlers. The action-plus-image and cloud-browser trials took roughly two minutes each. That changed where I would look next: the phone could finish quickly, but the overall interaction still waited between requests.

![One same-screen capture pair improved from 1245.1 to 208 milliseconds; a separate 100-second Clock task spent 1.513 seconds in native handlers and 98.487 seconds outside them](docs/assets/capture-and-task.svg)

*The local capture improvement was useful, but it did not explain the task's overall pace. The remaining time includes work outside the phone; it is not a measurement of model inference alone.*

There was an earlier encouraging result: explicit grouping guidance completed a Calculator task in **28 seconds** using one action group. It showed that fewer requests could help a known sequence. The later general interaction trials did not establish a repeatable, fluid experience.

The [results and request timeline](docs/results.md) show what happened, including the browser's sign-in boundary, an earlier trial with operator interference, and a result-readout mismatch. The figures come from [recorded measurements](docs/assets/figure-data.json), with a [small generator](tools/render_figures.py) in the repository.

## Start reading or building

- [Documentation map](docs/README.md): findings, approaches, implementation and reproduction.
- [Architecture](docs/architecture.md): the native and browser paths, permissions, updates and runtime boundaries.
- [Test inventory](docs/testing.md) and [measurements](evidence/): what was exercised and how results were calculated.
- [Where Phone Use could go](docs/future-work.md): ideas for improving the experience and building on this work.

The gateway and evidence checks run without a phone:

```sh
python tools/check_evidence.py
cd gateway
npm ci
npm run typecheck
npm test
```

To run the controller, follow the [Android build guide](docs/android-build.md), then [local reproduction](docs/reproduction.md). Connecting your own ChatGPT account requires your own authenticated route and a host with the relevant plugin/browser capabilities. Consumer onboarding, physical-device coverage, voice and public distribution remain unfinished.

## Build on it

If you have a better way to connect the phone to the model, access to Android's background-control framework, or a fix that makes everyday interaction smoother, I'd like to hear from you. Open an issue or a pull request. Device reports, small working examples and approaches I haven't considered are all useful.

There is plenty here to reuse without adopting the whole stack. The general controls, native input fixes, clean capture, pairing flow and browser adapter can each be a starting point. [Where Phone Use could go](docs/future-work.md) describes the directions I'd try next. Paid hosting could be an option later; it isn't a requirement for contributing or continuing the build.

## License and attribution

New contributions use MIT, with the upstream Android project's notices retained. Native libraries and optional model/data inputs have their own terms; see [licensing](docs/licensing.md) and [NOTICE](NOTICE.md). This is an independent project, not an OpenAI, Google or upstream-project release.
