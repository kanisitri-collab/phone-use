# Try Phone Use in an emulator

Build the test fixture, inspect the companion's MCP tools and try the controls in an
empty Android emulator. No account sign-in or model API key is needed. The probe lets
you call tools directly and inspect their results; ChatGPT conversations are tested
separately.

The [fixture](../fixtures/android) contains the Java and manifest sources used in the
earlier synthetic checks. I added the portable build script and probe so others can
repeat those checks with their own builds and devices. The earlier
[results](../evidence) provide a starting point for comparison.

## Build the fixture

Install Python 3.10 or later, JDK 17, Android SDK platform 36 or later, and Android SDK
Build Tools. Set `JAVA_HOME` or put the JDK tools on `PATH`. Android Studio is optional;
the [SDK command-line tools](https://developer.android.com/tools) provide the required
SDK components and virtual-device tools.

From the repository root, replace `PATH_TO_ANDROID_SDK` with your SDK directory:

```sh
python3 fixtures/android/build.py --sdk PATH_TO_ANDROID_SDK
```

On Windows, use `py -3` if `python3` is not available. Use `--java-home PATH_TO_JDK` to
select a JDK explicitly. The script selects the highest installed platform and build
tools; `--platform android-36 --build-tools 36.0.0` selects those installed versions
instead. It downloads nothing and does not contact a device.

The output is `fixtures/android/.build/phone-use-fixture.apk`. A debug signing key is
generated in the same ignored directory and reused on later builds. If you override
`--output-dir`, keep that directory outside version control. A fresh signing key or
toolchain can produce different APK bytes. The historical test key is not included.

The fixture requests no Android permissions and has no network code. Its note, row
buttons, A/B action label, and counter contain synthetic data. The manifest supports
API 30 and later, but the `sensitive` case calls an API introduced in Android 14 and
must run on API 34 or later. Use API 36 for the checks below.

## Prepare an empty emulator

Create and start an API 36 Android Virtual Device with an official system image for
your host. Google Play and account sign-in are unnecessary. Build the companion using
the separate [Android build instructions](android-build.md).

1. Run `adb devices` and identify the emulator's serial. Replace `EMULATOR_SERIAL`
   in every command below with that exact value. Explicit `-s` selection avoids
   operating another connected device; see the [ADB documentation](https://developer.android.com/tools/adb).
2. Install your companion APK and the fixture:

   ```sh
   adb -s EMULATOR_SERIAL install PATH_TO_COMPANION_APK
   adb -s EMULATOR_SERIAL install fixtures/android/.build/phone-use-fixture.apk
   ```

3. Open the companion. Enable its Accessibility service through Android Settings,
   then start the MCP server. Keep public remote access off for these local checks.
4. Save the companion's bearer token in a private text file outside the repository.
   Do not use a ChatGPT login token or a model-provider API key.
5. Forward a local port to the companion's configured port. This example assumes
   the companion uses port 8080; substitute its configured port and an available
   local port when necessary:

   ```sh
   adb -s EMULATOR_SERIAL forward tcp:8080 tcp:8080
   ```

ADB connects this development setup to the emulator. The phone-to-ChatGPT path uses
the [gateway](gateway-and-plugin.md) and runs without ADB.

## Discover tools before calling them

The [probe](../tools/mcp_probe.py) uses the Python standard library and MCP Streamable
HTTP protocol version `2025-06-18`. Each invocation initializes a session, sends the
initialized notification, and preserves negotiated session headers for its requests.
It accepts JSON and server-sent-event responses. It does not implement OAuth login,
legacy SSE endpoints, background polling, or automatic retries. The transport format
is documented in the [MCP specification](https://modelcontextprotocol.io/specification/2025-06-18/basic/transports).

Replace `PRIVATE_TOKEN_FILE` with your token file. Use HTTPS for an endpoint outside
your local test connection.

```sh
python3 tools/mcp_probe.py --endpoint http://127.0.0.1:8080/mcp --token-file PRIVATE_TOKEN_FILE list
python3 tools/mcp_probe.py --endpoint http://127.0.0.1:8080/mcp --token-file PRIVATE_TOKEN_FILE describe android_get_screen_state
```

The examples use the `android_` prefix. Use the exact names returned by your server;
prefixes and enabled tools can differ. Run `describe TOOL_NAME` to inspect arguments
before each unfamiliar call. `list` follows discovery pagination.

An ordinary call prints status, duration, and content sizes. It does not print screen
text or save images unless requested:

```sh
python3 tools/mcp_probe.py --endpoint http://127.0.0.1:8080/mcp --token-file PRIVATE_TOKEN_FILE call android_get_screen_state --show-text
python3 tools/mcp_probe.py --endpoint http://127.0.0.1:8080/mcp --token-file PRIVATE_TOKEN_FILE call android_capture_screenshot --save-images PRIVATE_IMAGE_DIRECTORY
```

`PRIVATE_IMAGE_DIRECTORY` must be a new directory. Treat text and images as device
content, even when a tool call fails. The probe omits HTTP error bodies and JSON-RPC
error messages by default. It never prints the bearer or session header. A nonzero
exit code means a transport/protocol problem, a failed tool result, or an output error;
it does not prove that no action occurred.

Put arguments in a UTF-8 JSON file and pass `--args-file FILE`. Omitted arguments mean
`{}`. For example, after observing an editable field and clicking it, use this file
with the discovered `type_text` tool:

```json
{"text": "Synthetic note: blue folder, 42 items."}
```

The probe sends each explicit tool call once. If a response is lost, inspect fresh
state before another action. Repeating an uncertain increment or text insertion can
apply it twice. Increase `--timeout` for a deliberately long operation rather than
treating a timeout as permission to replay it.

## Check notes, scrolling, and changed targets

Start the fixture:

```sh
adb -s EMULATOR_SERIAL shell am start -n dev.phoneuse.qafixture/.MainActivity --es sample A
```

1. Read the screen. Find **Test note field** and use its observed node ID to click it.
   Call `type_text` with the synthetic note above. Read the screen again, find
   **Save test note**, and click its fresh ID. Confirm **Saved note** contains the
   submitted text.
2. Scroll through the sample rows with the discovered scroll tool. Observe after
   each movement. Check that a row near the bottom can be reached and clicked, then
   return to the note field. If testing `scroll_to_node`, obtain a fresh off-screen
   target ID and check targets above and below the viewport separately. Do not copy
   coordinates or node IDs from the historical evidence.
3. Return to **Choose sample A**. Record its node ID and the current **Action result**.
   With the fixture still foreground, change only the test label through its intent:

   ```sh
   adb -s EMULATOR_SERIAL shell am start -n dev.phoneuse.qafixture/.MainActivity --es sample B
   ```

4. Call `click_node` once with the old A ID, before refreshing the tree. The old
   reference is expected to fail. Then read the screen: the label must be
   **Choose sample B**, and **Action result** must not have changed because of the
   stale call. Record the returned error and observed state if either condition fails.
5. Obtain B's fresh ID, click it, and verify **Action result: sample B**. This checks
   that rejecting a changed target does not prevent an action on the newly observed
   target.

Use a small JSON file such as `{"node_id": "CURRENT_OBSERVED_ID"}` for a node action,
with the placeholder replaced by an ID from your run. The A/B intent changes the
label in the same activity; restarting or rebuilding the fixture would test a
different condition.

## Check capture boundaries and an increment

Launch the separate acceptance activity with the requested case:

```sh
adb -s EMULATOR_SERIAL shell am start -n dev.phoneuse.qafixture/.AcceptanceActivity --es case normal
```

1. Capture ordinary pixels and a separate screen tree. Verify the synthetic public
   marker and **Counter: 0**. Click **Increment test counter** once, then read again
   and confirm **Counter: 1**.
2. Repeat the launch command with `--es case secure`. Request a screenshot through
   the MCP capture tool. Record whether Android blocks the call or redacts the secure
   window. Do not assume `FLAG_SECURE` also hides accessibility text; inspect the two
   channels separately. Do not bypass a protected capture result.
3. On API 34 or later, repeat with `--es case sensitive`. Compare the tree and pixels
   for **Sensitive synthetic marker 573**. The subtree is marked with
   `accessibilityDataSensitive`; evaluate it with the companion's false
   `isAccessibilityTool` declaration intact. Screenshot and accessibility behavior
   are separate outcomes, not a single privacy pass/fail.

To exercise grouping, use fresh observations to create a `run_actions` file that
clicks the increment button and then reads the screen:

```json
{
  "actions": [
    {"tool": "android_click_node", "arguments": {"node_id": "CURRENT_COUNTER_BUTTON_ID"}},
    {"tool": "android_get_screen_state", "arguments": {}}
  ]
}
```

Call the discovered `run_actions` tool with that file and `--show-text`. Check both
the sequence result and the observed counter. A failed later action does not undo an
earlier increment. To repeat the earlier response-loss experiment, use a separate
fault-injection setup with this counter; the probe itself does not inject response
loss.

## Check that control stops

1. Stop the server through the companion's **Stop** control. A subsequent probe must
   not perform a device action. Record connection refusal or the returned failure.
2. Restart explicitly, then disable the companion's Accessibility service through
   Android Settings. An MCP endpoint can remain reachable while native control is
   unavailable; test the action result and fresh state, not just HTTP status.
3. To test persistence, disable automatic start on boot, stop the server explicitly,
   and reboot only the empty test emulator. Confirm control stays stopped until an
   explicit restart. Run this optional device check separately from the build script.

Stop remote control when the run is finished. Keep tokens and debug keys out of public
reports, and inspect screenshots and logs before sharing them. Record the APK hash,
Android version, exact action sequence, returned status, and synthetic observed result
for each check.

## Checks on the fixture and probe

The Java and manifest files match the earlier synthetic fixture sources byte for
byte. Both Python CLIs passed `--help` and Python 3.10 syntax checks.
In-process HTTP response tests covered initialization and session headers, paginated
discovery, SSE parsing, omitted credentials/content, explicit image output, and a
dropped response without automatic retry. These tests used synthetic responses and
did not connect to a device or account.

The portable builder compiled and signed the fixture using the existing Linux
JDK 17/Android SDK 37.0 environment. That run verified the build script with an
installed toolchain and contacted no device. A fresh SDK installation remains to be
checked; the earlier device and ChatGPT results are recorded separately.
