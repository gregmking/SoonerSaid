# Try it on a phone

What the automatic tests can't see. Go through it with the release build before publishing, and note the phone, Android
version and keyboard next to anything that is off.

## Phones and keyboards

- [ ] Pixel with Gboard
- [ ] Samsung with Samsung Keyboard
- [ ] A phone with SwiftKey, or another keyboard
- [ ] Three navigation buttons: use a clear area inside the parent or suppress the button
- [ ] Landscape, a floating or one-handed keyboard, and a tablet or foldable if there is one
- [ ] Android 17 or later: the button slides in and out as one with the keyboard, also when reopened at once, after turning
      the phone, after a dictation, after a password field, and when an app opens with the keyboard after another app was
      swiped away with it. It keeps its place in the keyboard while the app is swiped up, held, and in recent apps.

- [ ] The pill comes and goes without a flicker, stays in one place when the keyboard opens or closes, and is clear of the
      camera and the navigation bar in landscape
- [ ] The app beside, above and below the pill still takes taps, and the keyboard stays open
- [ ] Nothing of the pill is on the lock screen, also when the phone is locked in the middle of a take
- [ ] Close the keyboard mid-dictation. Capture goes on, and the text still goes in at the cursor. Switch apps instead, and it is copied.

On each: the button is beside the arrow that hides the keyboard, covers no key, keeps its size, and goes away with the keyboard.

## Typing

- [ ] WhatsApp, Gmail, Chrome's address bar, Google Docs, Slack: the text arrives once, in the right spot
- [ ] A minute of rambling talk, with stumbles and a sentence said twice: those go, every other word stays
- [ ] In the middle of a sentence, and over selected text
- [ ] **Undo** takes it back and restores what was selected
- [ ] After typing something else, **Undo** changes nothing, and the phone buzzes
- [ ] No button in a password field, and a private browser tab adds nothing to "Recent dictations"

## Recording

- [ ] Music pauses, and goes on afterwards
- [ ] The screen stays on for longer than its usual timeout, and goes off normally afterwards
- [ ] The phone buzzes after nine minutes, and the text arrives after ten
- [ ] A call in the middle: what was said before it is typed
- [ ] A Bluetooth headset is connected
- [ ] Cancel, then **Undo**

## Ways to start

- [ ] Widget on the home screen: tap, talk, tap. "Copied", and it pastes. It turns pink while recording, also when started with something else
- [ ] Quick settings tile over an app with a field: the shade closes, and the text goes in the field
- [ ] Action button, held with and without a keyboard: the first word is there, and letting go finishes. A short press does nothing
- [ ] Volume keys, and typing on a Bluetooth keyboard, are as quick as ever with a button chosen
- [ ] "Dictate" as an app, from the phone's own button setting
- [ ] After an update from 1.3.0: the service is still on, "What's new" shows once, and nothing was copied before that

## Without a connection

- [ ] Airplane mode: the pill says "Not sent" and offers to try again, the main screen says why, and the button works again after a few seconds
- [ ] Two recordings are waiting under "Recent dictations", also after a restart of the phone
- [ ] Back online: both become text, and the pill offers to copy
- [ ] From Wi-Fi to mobile data in the middle of a sentence

## Services

- [ ] With real keys, the main screen shows what is left at both services
- [ ] A key without Speech to Text permission is reported
- [ ] A used-up ElevenLabs account or a wrong key: the text still comes, and the main screen says what is wrong
- [ ] Two languages on the phone: switch in the middle of a sentence, and compare a few short phrases with one language

## Android 17 attachment acceptance

Install the debug build, enable its accessibility service and use a software keyboard. Run `./gradlew :app:connectedDebugAndroidTest`. The test opens two same-ID fields and a password field. It checks focus, requested surface visibility and input lifecycle. It cannot establish that the compositor actually showed the pixels.

The test ends by stopping the app, after which Android lists the service as crashed and shows no button although its switch is on. Install the build again with `adb install -r` or switch the service off and on. `adb shell am force-stop` switches the service off altogether.

- [ ] Tap both edges and center. Tap adjacent keys, Back, hide, gestures and switcher. Check touch follows the mark throughout rotation and resize.
- [ ] Verify TalkBack traversal, switch access, RTL, large font, disabled animation and dark keyboard on light OS.
- [ ] Film open/close and interrupted Back. Compare 20 cycles, median and p95 motion drift. Target under two display frames and zero stranded pixels or touch targets.
- [ ] Switch chats, move cursor, change selection, compose CJK text and switch apps during cleanup. Never replace a new selection or repeat an uncertain commit.
- [ ] Test Stop from notification, rapid cancel/restart, lock, mic privacy toggle, Bluetooth disconnect and service disable. Check audio never continues without an active control.
- [ ] Kill during save, delete during retry, exercise low storage and clear history. Check private editors never persist text or audio.
- [ ] Test mixed language, loud onset/quiet ending, exact prices, phone numbers and a ten-minute take. Measure tap to first sample and stop to final delivery separately.

### Local timing

Capture one configuration per run with `adb logcat -T 1 -v raw -s SoonerTiming:D > timing.txt` and stop with Ctrl+C. In PowerShell use `Get-Content timing.txt | python tools/timing.py`. Keep logs local. Debug events include elapsed milliseconds, state, surface geometry and outcome only. Compare at least 20 runs per keyboard, size, network and device. The start event precedes microphone startup. The drained event follows recorder shutdown and queue drain. Attachment records the request, so use frame recordings for visible timing. Separate retries from successful first attempts.

## Results

### 2026-12-25, Nothing A069P, Android 17, Gboard, debug build, no Groq key

Passed:

- Ten times open and closed, two of them interrupted: in 979 recorded frames the button was never missing while the keyboard showed, and stayed within 2 px of its place on it.
- No button in a password field. It returns in the next field, and fits a floating keyboard in landscape.
- Dictation in the app, Settings search and Chrome's address bar, with **Undo**. Listening after 56 to 136 ms, text confirmed 219 to 369 ms after the tap, with takes of 3 to 15 seconds on Wi-Fi.
- Over a selection, **Undo** after typing something else, cancel and **Undo**, and a keyboard closed in the middle of a take.
- Airplane mode: retry, the reason on the main screen, and the text once back online.

Found and fixed: words added after the last sentence, no space around a recovered dictation, no word in setup that the service isn't running.
Seen once and not explained: five seconds without a frame as the service started. The lookup of the keyboard has since moved off the main thread.
