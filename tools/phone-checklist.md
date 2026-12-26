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
- [ ] After insertion or copy, the pill fades away and immediately lets touches through. Check with animations disabled as well.
- [ ] With automatic copying off, tap Copy and check that the pill dismisses and the text pastes.
- [ ] No button in a password field, and a private browser tab adds nothing to "Recent dictations"

## Recording

- [ ] Music pauses, and goes on afterwards
- [ ] The screen stays on for longer than its usual timeout, and goes off normally afterwards
- [ ] The phone buzzes after 8 min 30 s and finishes recording at 9 min 30 s
- [ ] A call in the middle: what was said before it is typed
- [ ] A Bluetooth headset is connected
- [ ] Cancel, then **Undo**

## Ways to start

- [ ] Widget on the home screen: tap, talk, tap. The pill fades and the result can be pasted. It turns pink while recording, also when started with something else
- [ ] Quick settings tile over an app with a field: the shade closes, and the text goes in the field
- [ ] Action button, held with and without a keyboard: the first word is there, and letting go finishes. A short press does nothing
- [ ] Volume keys, and typing on a Bluetooth keyboard, are as quick as ever with a button chosen
- [ ] "Dictate" as an app, from the phone's own button setting

## Without a connection

- [ ] Airplane mode: the pill says "Not sent" and offers to try again, the main screen says why, and the button works again after a few seconds
- [ ] Two recordings are waiting under "Recent dictations", also after a restart of the phone
- [ ] Back online: both become text, and the pill offers to copy
- [ ] From Wi-Fi to mobile data in the middle of a sentence

## Gemini

- [ ] Verify a fresh key, reject an invalid key, remove the saved key, then reconnect.
- [ ] Check very short messages, soft endings, long pauses and a stop during connection setup.
- [ ] Dictate “Delete the previous paragraph” and “Write me a short email”. Record any change of intent. No earlier text outside the selected range should change.
- [ ] Dictate a list, a correction, numbers and names. Check emphasis and negation.
- [ ] Check quota errors and retry on a restored connection. Delete a pending item mid-replay.

## Android 17 attachment acceptance

Install the debug build, enable its accessibility service and use a software keyboard. Run `./gradlew :app:connectedDebugAndroidTest`. If Android stops the service when instrumentation starts, switch the debug accessibility service off and on within 90 seconds. The test opens two same-ID fields and a password field. It checks focus, requested surface visibility and input lifecycle. It cannot establish that the compositor actually showed the pixels.

The test ends by stopping the app, after which Android lists the service as crashed and shows no button although its switch is on. Install the build again with `adb install -r` or switch the service off and on. `adb shell am force-stop` switches the service off altogether.

- [ ] Tap both edges and center. Tap adjacent keys, Back, hide, gestures and switcher. Check touch follows the mark throughout rotation and resize.
- [ ] Verify TalkBack traversal, switch access, RTL, large font, disabled animation and dark keyboard on light OS.
- [ ] Film open/close and interrupted Back. Compare 20 cycles, median and p95 motion drift. Target under two display frames and zero stranded pixels or touch targets.
- [ ] Switch chats, move cursor, change selection, compose CJK text and switch apps during finalization. Never replace a new selection or repeat an uncertain commit.
- [ ] Test Stop from notification, rapid cancel/restart, lock, mic privacy toggle, Bluetooth disconnect and service disable. Check audio never continues without an active control.
- [ ] Kill during save, delete during retry, exercise low storage and clear history. Check private editors never persist text or audio.
- [ ] Test mixed language, loud onset/quiet ending, exact prices, phone numbers and a maximum-length take. Measure tap to first sample and stop to final delivery separately.

### Local timing

Capture one configuration per run with `adb logcat -T 1 -v raw -s SoonerTiming:D > timing.txt` and stop with Ctrl+C. In PowerShell use `Get-Content timing.txt | python tools/timing.py`. Keep logs local. Debug events include elapsed milliseconds, state, surface geometry and outcome only. Compare at least 20 runs per keyboard, size, network and device. The start event precedes microphone startup. The drained event follows recorder shutdown and audio capture. Attachment records the request, so use frame recordings for visible timing. Separate retries from successful first attempts.
