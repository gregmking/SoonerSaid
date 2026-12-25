# Try it on a phone

What the automatic tests can't see. Go through it with the release build before publishing, and note the phone, Android
version and keyboard next to anything that is off.

## Phones and keyboards

- [ ] Pixel with Gboard
- [ ] Samsung with Samsung Keyboard
- [ ] A phone with SwiftKey, or another keyboard
- [ ] Three navigation buttons: the button sits just above the keyboard and covers no key
- [ ] Landscape, a floating or one-handed keyboard, and a tablet or foldable if there is one
- [ ] Android 15 or later: the button slides in and out as one with the keyboard, also when reopened at once, after turning
      the phone, after a dictation, after a password field, and when an app opens with the keyboard after another app was
      swiped away with it. It keeps its place in the keyboard while the app is swiped up, held, and in recent apps. On older versions it comes and goes just after it

- [ ] The bar grows out of the button and shrinks back into it without a flicker, also when the keyboard is reopened right
      after, and with the button dragged to the right
- [ ] The keyboard's own keys beside the bar still work while it is open
- [ ] Close the keyboard in the middle of a dictation, then finish: the copy icon shows, and leaves

On each: the button is in a good place, can be held and dragged, opens the bar, and goes away with the keyboard.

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

## Without a connection

- [ ] Airplane mode: the retry button shows, the main screen says why, and the button works again after a few seconds
- [ ] Two recordings are waiting under "Recent dictations", also after a restart of the phone
- [ ] Back online: both become text, and the copy button shows
- [ ] From Wi-Fi to mobile data in the middle of a sentence

## Services

- [ ] With real keys, the main screen shows what is left at both services
- [ ] A key without Speech to Text permission is reported
- [ ] A used-up ElevenLabs account or a wrong key: the text still comes, and the main screen says what is wrong
- [ ] Two languages on the phone: switch in the middle of a sentence, and compare a few short phrases with one language
