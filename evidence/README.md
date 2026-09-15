# Measurements and app results

This directory holds the measurements and app results from building Phone Use on September 14–15, 2026: tool timings, observation costs, test totals and the resulting screens.

| File | What it supports |
| --- | --- |
| [Task traces](traces/) | Tool names, relative start/end times, nested call accounting and result values for five selected host trials |
| [Capture pair](capture-pair.json) | The one same-screen combined-versus-clean observation comparison |
| [Transport samples](transport.json) | Developer-origin native/tunnel samples and the separate authenticated viewer image fetch |
| [Historical test totals](historical-tests.json) | Build-scoped JVM counts, including failures/skips; counts include flavor repetitions |
| [Correctness outcomes](correctness.json) | Changed-target fix, uncertain-write recovery, deliberate Stop/reboot, platform capture boundaries and retained pairing |
| [Provenance](provenance.json) | Source-record and image hashes |

The traces support arithmetic checks and comparison of call patterns. Reproducing a host run requires a new experiment with its model, prompt and environment recorded. [Methods and results](../docs/results.md) explains those boundaries.

## Images

These images show the final Calculator and Clock states and the offline note fixture. The traces and research log provide the corresponding task context.

<img src="images/calculator-144.png" alt="Calculator displays 144 after the native Work Settings and Calculator task" width="230">
<img src="images/clock-27-62.png" alt="Clock stopwatch displays 27.62 seconds with a play button, indicating it is paused after the cloud-browser trial" width="230">
<img src="images/synthetic-note.jpg" alt="Offline fixture shows the saved synthetic note: Emulator verified 7 plus 3 equals 10, with compact control annotations" width="230">

The third image shows the annotation-heavy observation format used before clean capture. It illustrates that format; the timed capture pair used a different screen.

Run `python tools/check_evidence.py` from the repository root to verify interval arithmetic, historical test accounting and unchanged image hashes. This check validates the curated record, not a live phone or model.
