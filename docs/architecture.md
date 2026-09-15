# Architecture

Phone Use connects ChatGPT to the apps already on your Android phone. The companion supplies screen access and controls; ChatGPT supplies the reasoning through your existing subscription. The companion has no model-provider API integration. ChatGPT plan limits still apply, and running a public gateway can incur hosting costs.

## Native MCP path

```mermaid
flowchart LR
    C[Native Android ChatGPT Work] -->|Authenticated MCP requests| G[Configured gateway]
    G -->|Private authenticated forwarding| T[Outbound phone tunnel]
    T --> A[Android MCP controller]
    A -->|Accessibility, gestures, focused text input| U[Visible Android apps]
    U -->|Native image or optional semantic state| A
    A --> T --> G --> C
```

The direct route uses the companion's existing native HTTPS tunnel and OAuth approval. The gateway adds a stable address for ChatGPT and associates each grant with an approved phone. In the mobile Work tests, the phone kept its controller and outbound connection running while ChatGPT continued the task across foreground app changes.

Pairing survived an APK update. When the phone's Quick Tunnel address changed, the operator updated the gateway's destination mapping, and the existing ChatGPT connection and grant worked in a fresh native Work conversation. Automating that route update and consumer onboarding remains unfinished. The managed-provisioning code has local mock coverage and still needs a live deployment test.

Gateway authentication and the native bearer protect different hops. Pairing binds a ChatGPT grant to the approved phone, while the operator configures the destination used for forwarding. See [gateway details](gateway-and-plugin.md) for storage, enrollment and routing.

## Observation and action

The tools provide images, optional semantic nodes, taps, gestures, focused text entry, navigation and app discovery. ChatGPT combines them across apps without an app-specific workflow catalog. Calculator and Clock provided test coverage; the tools are available across the phone's accessible UI.

The upstream combined screen read returns a tree and optionally a screenshot. Tree-related work before capture became expensive during one active-host probe, so beta11 added clean full-resolution capture through Android's native screenshot facility. With optional Privacy Mode disabled, this path skips tree traversal. It still uses Android Accessibility and respects the same platform capture restrictions.

`run_actions` executes model-chosen native tool calls in order, stops on an error, and preserves child image results. It adds no implicit app-state waits and does not replay an uncertain write. It can return an action and screenshot in one invocation, though an immediate capture can precede the app's rendered response. That timing mattered in the final trials.

Typing uses a direct native commit to the focused input connection, following earlier problems with slow paced input and strict extracted-text validation. Target checks address a reproduced stale-reference error while leaving ChatGPT free to choose actions from fresh observations.

## Browser adapter experiment

```mermaid
flowchart LR
    C[Native Android ChatGPT Work] --> B[Work cloud browser]
    B -->|Page interactions| V[Private phone viewer]
    V -->|Action plus capture| A[Same Android controller]
    A --> U[Visible phone apps]
    U -->|Image| A --> V --> B
```

The viewer is a small opt-in route in the same gateway. It provides a phone image, pointer-to-phone coordinate mapping, generic package launch, text entry and Android navigation. A separate expiring password and cookie control access; the native bearer stays server-side. The page uses the existing model and controller, with no WebRTC stack, continuous video, separate agent service or per-app adaptation.

ChatGPT's native cloud browser completed a phone task through this page. The integration works through browser interactions rather than an Android registration in ChatGPT's native computer-use interface. It did not improve task speed in that trial. [Results](results.md#direct-mapping-and-native-cloud-browser) covers the sign-in/setup time and the extra refreshes after actions.

## Development equipment versus consumer runtime

The Android emulators ran on a development workstation, with ADB, scrcpy and initially VNC/noVNC for access or viewing. Those tools are development dependencies; the deployed ChatGPT-to-phone MCP route uses the phone's outbound connection. Viewer lag and latency in the model's control loop were investigated separately.

The Play-enabled emulator eventually used 8 GiB of guest RAM and six cores. Changes to the software renderer and direct Windows viewing addressed graphics instability and rendering overhead in the test setup. Their effect on model-task latency was not measured in a controlled hardware comparison. Physical-device performance still needs testing.

## Framework and update boundaries

Phone Use keeps Kotlin/Compose because the controller already uses native services and ChatGPT is the main user interface. React Native/Expo could update compatible JavaScript/UI assets, but permissions, capture and input would still need native Android code. The tests gave no measured reason to rewrite the companion, and an OTA shell has not been built.

Plugin instructions can be released independently. Native permissions, services, control fixes and the compiled tool metadata require an APK update. The tested custom connection also needed a metadata refresh when tools were added. Moving compatible metadata into the gateway is one possible extension; a universal update system remains to be built.

## Android access and remaining work

The companion operates the visible screen. Its background service does not provide a hidden display for controlling arbitrary apps independently. Privileged Android and enterprise routes are covered in [alternatives](alternatives.md), with dated sources. Voice/tool combinations still need testing. The synthetic fixture exercised protected windows and sensitive accessibility content with platform protections intact; see [test coverage](testing.md).
