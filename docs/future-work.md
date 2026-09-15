# Where Phone Use could go

Phone Use can control Android apps from ChatGPT. The part I still want to improve is the experience: a simple task should feel like help, not a long wait between taps.

I'm pausing my own development for now. That leaves plenty of room to pick it up again, improve a component, or try a different approach. Issues and pull requests are welcome. You don't need to solve the whole product to contribute something useful.

## Connect more directly to the host

The largest opportunity appears to be between a completed phone action and the host's next request. Fast native capture didn't remove that wait. A more direct way to return the updated screen, or a supported Android provider for the native computer-use loop, would be worth trying.

One small next step is already apparent: make an action's returned image reliably show its visible result, then see whether the host uses that image instead of requesting another. I haven't run that experiment. It could help without adding a new execution engine or streaming service.

If you know of a supported integration I missed, bring it. The [host comparison](alternatives.md) records the interfaces I found and the [results](results.md) show what the two working mappings did.

## Explore background control

Android Computer Control describes much of the experience I wanted: the assistant works in installed apps with their existing local context while the person keeps using the phone. Its OEM, permission and allowlist requirements put it beyond this ordinary companion APK.

An approved integration, an OEM collaboration, or a broader third-party access path would open a different direction for Phone Use. The current visible-screen controller is still useful on its own. [Platform access](alternatives.md#background-app-control-and-platform-permissions) explains the distinction and links to the requirements.

## Make everyday use smoother

The controller already has general screenshots, semantic targets, gestures and focused text input. A useful improvement might be as small as fixing an app that exposes unusual editable fields, or making a returned screenshot easier for the model to use. Keep that flexibility: people shouldn't need a bespoke script for every app.

Physical-device reports would add something the emulator work couldn't. Network changes, battery management, app switching and pairing recovery also need attention before this becomes an easy companion to live with. A report with the device, Android version, expected action and observed behavior is a good place to start. Keep personal content and credentials out of shared examples.

## Show the improvement in use

Try a few everyday tasks on comparable starting screens and record whether they finished correctly and how long they took. Keep the model settings consistent when comparing routes. For latency work, separate the phone's time from the time between requests; the current logs don't explain every part of the host's delay.

A short working example gives others something to try and build on. The earlier guided 28-second Calculator run is encouraging, but it didn't carry over to the general trials.

Voice, an easier companion UI, automatic routing and optional paid hosting all remain possible. I'd put the responsive control experience first, then choose the packaging that helps people use it.
