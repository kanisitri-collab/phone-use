# Methods and results

Phone Use works across Android apps, but the interaction loop is slower than the experience I want to build. Faster native capture and more flexible input helped individual operations. The measurements below show those gains, the remaining delays and the questions worth testing next.

These runs took place on September 14–15, 2026 as the implementation evolved. Prompts, host modes, model selection, builds, task state and observation methods changed between runs, and several earlier records include operator observations. The results document that development sequence; they are not a randomized benchmark of interchangeable configurations.

## Three different measurements

**Native handler duration** came from the companion's execution-history metadata: tool name, completion timestamp and duration. It includes work inside the recorded handler, such as Android calls, capture and encoding. It does not measure the entire authenticated request round trip or the model's reasoning time.

**Transport duration** came from a developer-origin HTTP request. Some samples used a local native connection; others used the phone's public tunnel, bypassing the gateway OAuth/storage path. The final viewer sample used its separate authenticated cookie route. None is a cloud-browser or full ChatGPT round-trip benchmark.

**Task duration** was the time displayed by ChatGPT. It is rounded and host-defined. The browser task's final 120-second label appeared after a sign-in continuation; it excludes substantial first-use domain access and credential entry. It is not the total time from the original prompt to inspection.

Subtracting native handler time from a displayed task duration leaves an **unattributed residual**. It can include inference, discovery, tool dispatch, approval/review, network, gateway work, browser orchestration, application transitions and final response generation. Those layers were not timed independently, so the residual cannot be assigned to Astra's reasoning alone.

## Timing extraction

The companion log index used 24-byte records. The relevant fields encoded completion time, data offset, duration, tool-name length and record kind. Start time was reconstructed as completion minus duration. Only names and relative timings are published; argument bodies, device/session identifiers and original authenticated logs are excluded.

`run_actions` logs an outer handler and its nested child handlers. Adding both would double-count the same elapsed time. Native totals use the union of intervals. Top-level calls exclude children enclosed by a group, with a 2 ms tolerance because independent timestamp/duration rounding can shift a reconstructed child start by 1 ms. Gaps run from one top-level handler's end to the next one's start.

The [traces](../evidence/traces/) and [arithmetic checker](../tools/check_evidence.py) make those calculations inspectable. They preserve relative tool timings; time outside the phone cannot be reconstructed from these native records alone. [Provenance](../evidence/provenance.json) links the measurements to their source records.

## Earlier task trials

These runs established functionality, exposed overhead and guided the next changes. The final column records differences that matter when comparing their times.

| Stage and host | Task and observed result | UI time | Qualification |
| --- | --- | ---: | --- |
| Beta3, development model using MCP | Read Settings and save the value in an offline note fixture | No comparable mobile-host timing | A 22-call demonstration recovered from a scroll-to-element failure; it did not establish native Android ChatGPT invocation |
| Beta8, Work in mobile Chrome, Sol Light | Calculator 18 × 7 = 126 | 58 s | Observation counts include operator reads |
| Beta8, native Android Work follow-up, Sol Light | Read Android version 16, then Calculator 16 × 9 = 144 | 134 s | A two-part follow-up in an existing conversation; about 1.93 s of recorded handlers included observations |
| Beta8, native Astra Light/Standard | Calculator 18 × 7 = 126 | 67 s | Exploratory baseline; later grouping changed the prompt and call structure |
| Beta9, native Astra Light/Standard | Calculator 18 × 7 = 126, no grouping used | 65 s | Installing a grouping tool did not cause the host to use it automatically |
| Beta9, explicit grouping guidance | Same calculation, one group with eight children | 28 s | One guided follow-up; 1.833 s native union. This demonstrates possible benefit from reducing requests, not an automatic general speedup |
| Beta10 candidate, native Work through gateway | Calculator 23 × 6 = 138 | 73 s | Contaminated by a concurrent 16.484-second operator screen read and ambiguous later observation attribution; no clean host-only native total |
| Final beta10, fresh native Work after update | Start and pause Clock, read 13.69 s | 79 s | Six top-level calls, 10.515 s native union; no competing operator MCP calls |

The 79-second task included 6.837 s in five screen reads and 1.987 s in an explicit wait. It showed that a fresh conversation could use the retained connection after an update. Its pace still fell short of the intended experience.

The [guided Calculator trace](../evidence/traces/beta9-guided-calculator.json) and [beta10 Clock trace](../evidence/traces/beta10-clock.json) include nested timings. Earlier task values come from the retained host/QA records; the corresponding authenticated chat screenshots are not included.

## Why clean capture was added

A host-orchestration probe encountered two screen reads lasting 17.149 s and 18.836 s. A third read spent about 20.866 s before its screenshot branch, versus about 0.664 s in the capture/encoding branch. A late operator read overlapped the third completion, so that third sample was qualified; the first two had no competing operator MCP call.

The combined screen operation cleared/refreshed and traversed accessibility windows before image capture. Existing optional privacy processing was disabled in the test configuration. The evidence implicated pre-capture tree-related work in that state; it did not identify the exact Binder call, CPU section or Android scheduling behavior responsible for all of it. Settled-screen reads were much faster, around 0.398–0.445 s.

Beta11 added a clean image operation that avoids tree traversal when that optional mode is disabled. A same-screen pair measured:

| Observation | Combined tree + image | Clean image |
| --- | ---: | ---: |
| Local request duration | 1,245.1 ms | 208.0 ms |
| Image dimensions | 315 × 700 | 1080 × 2400 |
| Returned text characters | 67,753 | 564 |
| Encoded image bytes | 64,847 | 149,359 |

The combined read took 5.986× as long as clean capture in this pair. Clean capture returned a larger, unannotated image and far less text. This is one comparison of different payloads, without a sample distribution; it does not establish a 6× application or agent speedup. [Capture measurements](../evidence/capture-pair.json)

The subsequent clean-capture Clock task completed correctly at 14.90 s. Its four clean captures took 80, 157, 386 and 60 ms inside their handlers. The whole task still displayed 100 s, with ten top-level requests and 1.513 s native union. The earlier 79-second task used six requests, so the slower task duration is not evidence that faster capture itself caused a regression. [Clean-capture task trace](../evidence/traces/beta11-clean-clock.json)

![Ten requests in the clean-capture Clock task, with brief native handler activity separated by longer gaps](assets/request-timeline.svg)

The clean-capture task spent 1.513 seconds inside native handlers. The gaps between requests remained substantial; this timeline does not separate model, host, approval, gateway or network time.

## Direct mapping and native cloud browser

The final experiments tested two small changes without another APK or a new service: use existing `run_actions` to return one action plus clean capture, then use a small private viewer through Work's built-in cloud browser. The controller underneath was the same.

| Recorded quantity | Clean capture task | Direct action + image | Cloud-browser viewer |
| --- | ---: | ---: | ---: |
| ChatGPT displayed time | 100 s | 129 s | 120 s after continuation |
| Top-level phone requests | 10 | 9 | 9 |
| Native handler interval union | 1.513 s | 6.241 s | 3.901 s |
| Median gap between phone requests | 8.958 s | 12.075 s | 12.100 s |
| Observed paused stopwatch | 14.90 s | 25.47 s | 27.62 s |
| Reported result matched settled display | Yes | No: reported 25.45 s | Yes |

The direct trial followed the grouping instruction, but still used semantic-read-plus-capture groups and two standalone semantic reads. Seven groups plus two standalone reads did not reduce the request count enough to deliver the hoped-for interaction loop. A captured image may precede the action's settled rendering; that is one plausible explanation for the 0.02-second final-value difference, not a proven diagnosis. [Direct trace](../evidence/traces/beta11-direct-mapping.json)

The browser trial established that native Android Work could use its cloud browser to operate the phone image. After the operator approved this domain for the test chat and completed the secure credential form, the host issued four action-and-image groups: app launch, Stopwatch selection, start and pause. It also requested five separate images, including a refresh after every action. From the first to the last native request, the phone-control phase lasted 114.106 s. [Browser trace](../evidence/traces/beta11-cloud-browser.json)

The browser's 120-second label and the direct trial's 129-second label cover different setup boundaries. Both showed roughly 12-second steady gaps and repeated observations, with the model, effort and speed settings unchanged. Neither route made the interaction feel as responsive as intended in these trials.

## Transport checks

Settled developer-origin observation samples ranged from 0.406–0.767 s on the local native route and 0.546–0.945 s through the public phone tunnel. The latter bypassed gateway OAuth/Durable Objects. Source inspection found no deliberate default sleep/retry or response buffering in the gateway's normal forwarding path, but full authenticated MCP gateway latency was not independently measured.

After the browser task finished, one developer-origin authenticated viewer image request returned 72,635 bytes in 542.7 ms. That request used the viewer cookie route rather than MCP OAuth. The image endpoint responded quickly in this sample; the result does not measure network latency throughout the task or assign the remaining delay to the host. [Transport samples](../evidence/transport.json)

## What the results changed

Decoupled capture and flexible input improved the controller. Generic grouping helped a known sequence in the 28-second trial. The next challenge is making that responsiveness repeatable as ChatGPT moves through unfamiliar phone apps.

One proposed test is to return an observation that reliably shows an action's visible result and see whether that removes redundant reads. It was not run before this development pause. Live unattended routing, broader physical-device coverage, voice and distribution also need work. Contributions and other approaches are welcome; [Where Phone Use could go](future-work.md) sets out the possibilities and the evidence that would help evaluate them.
