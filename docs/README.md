# Inside the Phone Use build

I got ChatGPT on Android to work through other apps using the existing subscription. I also found restrictions on the background-control experience I wanted and long waits in the working integrations.

These docs follow the build: what I reused, what I changed, which routes worked, and where access or performance got in the way. The code is here to use and improve.

## Follow the build

| Read | What it explains |
| --- | --- |
| [Build log](research-log.md) | The full sequence: reuse decisions, control regressions, emulator problems, host setup, pairing, capture and the final mapping trials |
| [Alternatives considered](alternatives.md) | Phone-resident versus host-driven stacks, licensing, Kotlin/React Native, Android background control, enterprise APIs, voice and host integration surfaces |
| [Methods and results](results.md) | Task times, handler times, transport samples, nested-call accounting, successful cases and failed performance hypotheses |
| [Architecture](architecture.md) | How the controller, tunnel, gateway, ChatGPT tools and browser adapter fit together |

## The findings worth following

**Android has several different notions of control.** Accessibility provides a usable visible-screen route. Android Computer Control goes further toward background automation but has a restricted agent/target-app access model. Ordinary virtual displays and enterprise remote-control permissions are separate mechanisms. [Compare the platform routes](alternatives.md#background-app-control-and-platform-permissions).

**A screenshot and a semantic screen read do not have to be the same operation.** Decoupling them removed expensive observation work and improved image clarity. Faster observations still left most of a ChatGPT task outside the native handlers. [Read the capture investigation](results.md#why-clean-capture-was-added).

**Flexible input mattered as much as adding tools.** Stronger target identity fixed one bug and introduced an editing regression. Strict extracted-text validation then produced false failures. The later focused-input path made ordinary typing usable without requiring a node ID or exact text readback. [Follow the input changes](research-log.md#betas68-stop-making-text-verification-a-prerequisite-for-text-entry).

**The host's interaction contract matters.** A tap acknowledgement followed by a separately requested screenshot creates another round trip. Grouping helped one known sequence, but returning an image with every action did not by itself stop extra reads. Work's native browser also operated the phone, with similar gaps. [Compare the final mappings](results.md#direct-mapping-and-native-cloud-browser).

**Connection continuity and consumer readiness are different milestones.** Pairing survived an APK update, but the private destination still needed an operator update after tunnel rotation. The code includes managed-provisioning work; its live consumer path remained unfinished. [Inspect the gateway](gateway-and-plugin.md).

## Work with the implementation

| Task | Guide |
| --- | --- |
| Build the Android controller and understand native dependencies | [Android build](android-build.md) |
| Configure the gateway or bind the portable plugin | [Gateway and plugin](gateway-and-plugin.md) |
| Run the offline Android fixture or probe an MCP endpoint | [Reproduction](reproduction.md) |
| Understand coverage before running broader suites | [Test inventory](testing.md) |
| Inspect the recorded measurements | [Evidence index](../evidence/README.md) |
| Check dependency and redistribution terms | [Licensing](licensing.md) |

Have another approach or a useful improvement? Contributions and collaboration are welcome. [Where Phone Use could go](future-work.md) describes a few directions I'd like to explore when development resumes.
