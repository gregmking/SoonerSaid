# Android 17 dictation design and release criteria

This branch starts from main at `86ba55c`. The earlier review described `026f7a0`. In between, main acquired spring motion, a window-attached picture, a separate hit window, a history and retry queue, and two-model cleanup. The following decisions apply to the new implementation.

## Platform decisions

[Android 17 view host parameters](https://developer.android.com/reference/android/view/SurfaceControlViewHost.LayoutParams) let us explicitly deny key focus. [Window attachment](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService#attachAccessibilityOverlayToWindow(int,%20android.view.SurfaceControl)) puts a surface in the IME window’s coordinate system. [AttachedSurfaceControl](https://developer.android.com/reference/android/view/AttachedSurfaceControl#setTouchableRegion(android.graphics.Region)) narrows input to the animated control. The old picture, screen-space input window and delayed fade are gone. Only Android 17+ is supported. A keyboard still [owns its input view](https://developer.android.com/develop/ui/views/touch-and-input/creating-input-method). No public API reserves a vendor key or promises every editor supports programmatic input.

The navigation view ID is an implementation detail. Treat its absence, a floating keyboard with a different bottom row, multiple IMEs and clipped surfaces as compatibility risks. A successful attachment request does not prove that the user saw or could tap the controls. Check these with the [device procedure](phone-checklist.md), including accessibility traversal. Never add a second invisible hit window to solve a failed attachment.

[AccessibilityInputConnection](https://developer.android.com/reference/android/accessibilityservice/InputMethod.AccessibilityInputConnection) exposes no transaction or positive commit receipt. Reject automatic redirection after a changed session, unresolved read, active composition or changed selection. Never insert anywhere but the noted field. An undispatched take is copied when its field is gone, unless it is private, the field can't be identified or the user turned that off. An unconfirmed one only offers it. [Mark clips sensitive](https://developer.android.com/develop/ui/views/touch-and-input/copy-paste#sensitive-content). An editor reusing all observable state can still be indistinguishable.

[Microphone foreground service rules](https://developer.android.com/develop/background-work/services/fgs/service-types#microphone) and [background restrictions](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start) apply even when microphone permission is granted. Verify startup from a cold activity and on each OEM. The notification belongs to capture only. A failed start must be surfaced. System privacy indicators remain under Android’s control.

## Product references

- [Pixel Rambler](https://support.google.com/pixelphone/answer/17468539?hl=en-AU) demonstrates direct keyboard entry and speech cleanup. Keep the unambiguous dictation gesture. Voice-driven rewrites fall outside the one-default brief.
- [Nothing Essential Voice](https://nothing.community/d/59603-essential-voice-updates-are-rolling-out) describes recovery by copying after interruption. Recording goes on without a keyboard, because the pill shows that the microphone is on. Screen off and a lock end it.
- A phone's own button reaches `onKeyEvent` after the system has handled it, so consuming it can't stop the phone's own action. Keys are only requested while a button is chosen or being learned, and are compared by scan code, key code and device. The microphone starts as the button goes down. A press shorter than 300 ms is thrown away.
- [Wispr Flow](https://docs.wisprflow.ai/articles/4048537120) documents the difficulty of mixed-language recognition. Evaluate code switching separately and preserve language changes during cleanup. These are public product behaviors, not evidence about their internal Android implementation.

## Audit coverage

| Review items | Implementation and evidence still needed |
| --- | --- |
| 1–5 | EditorSession, identity and composition checks, local selection snapshot, per-app exclusions, context and private-mode controls. Test real chat reuse and delayed editors. |
| 6–7 | Command IDs, bounded startup, foreground Stop, sample cap and end-of-stream drain. Check hardware mute, routes and calls. |
| 8–13 | KeyboardSurface, display window context, region selection, measured row, normalized position slider and live animated touch area. Free dragging removed to prevent accidental recording. Verify real IME geometry and assistive technology. |
| 14–18 | Fidelity, ordered Sense comparison, exact speculative keys, scoped budget, XML escaping, original recovery, field constraints and shared reference examples. Heuristics cannot guarantee semantic equivalence. |
| 19–22 | [Scribe manual commits and resume](https://elevenlabs.io/docs/api-reference/speech-to-text/v-1-speech-to-text-realtime), queue acceptance checks, timeout and suffix recovery, block uploads and per-take jobs. Test actual provider timing. |
| 23–26 | [Keystore-backed storage](https://developer.android.com/reference/android/security/keystore/KeyGenParameterSpec), private encrypted history, [secure fields](https://developer.android.com/develop/ui/compose/text/user-input), credentials verified before activation, settings and connection status. Simulate storage pressure and device upgrade. |
| 27 | Prominent disclosure and privacy notes. Before Play distribution, complete the [accessibility declaration and consent review](https://support.google.com/googleplay/android-developer/answer/10964491?hl=en). No accessibility-tool designation or approval is assumed. |
| 28–29 | Offline fixtures, JVM tests, rendered screens, lint and APK builds in CI. Run instrumentation, audio acceptance and visual measurements separately. |

## Evaluation

Run `python tools/evaluate.py --check` without credentials and `./gradlew :app:testDebugUnitTest`. The Python script checks the prompt fixture format and overlap heuristic. Kotlin tests exercise the actual guard. Live evaluations use the supplied Groq account and may cost money. Keep keys in environment variables. Run the same subset with each configured model using `--model` and compare quality, median latency and failures. Respect the [actual response headers](https://console.groq.com/docs/rate-limits) rather than assuming a fixed plan.

Use consented audio with independent verbatim and desired-output references. Include noise, repetition, corrections, soft endings, units, names, code switching and intentional formatting. Compare recognition with and without filler removal, then each cleanup model and ASR alone. Count changed facts, omissions, inappropriate answers and command errors before comparing latency or choosing a model. Blind the model names for preference scoring. No live evaluation runs in CI.

For paired paid comparisons supply a local manifest and use `python tools/compare_audio.py --send manifest.json`. Read its help first. Each file generates two batch ASR calls and four cleanup calls. It scores raw provider candidates. Use the device and Kotlin fixtures for actual guarded delivery.

After rendering screens, run `java tools/VerifyScreens.java`. Inspect any visual change before replacing baselines. The check flags changes above 1% of pixels after allowing small color differences. It cannot measure motion on the physical display.
