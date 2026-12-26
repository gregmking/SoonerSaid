<p align="center">
  <img src=".github/readme/icon.svg" width="112" alt="Sooner Said icon: a blue opening quote mark on pink">
</p>

<h1 align="center">Sooner Said</h1>

<p align="center">Dictation for the Android keyboard you already use.<br>It types what you said, in your own words.</p>

<p align="center">
  <img src=".github/readme/welcome.png" width="200" alt="The welcome screen">
  <img src=".github/readme/button.png" width="200" alt="Adding the button to the keyboard">
  <img src=".github/readme/home.png" width="200" alt="The main screen">
  <img src=".github/readme/home-dark.png" width="200" alt="The main screen in dark mode">
</p>

Sooner Said adds a quote mark button near the start of a compatible keyboard’s bottom row. Tap the opening mark, talk, and tap the
closing one. What you said appears in the text field, in your own words, properly written down. You can also start with a button on
the side of your phone, a home screen widget or a quick settings tile, with or without a keyboard.

- **Your own words.** Cleanup aims to preserve your wording and keep questions as questions. Check names and numbers before sending.
- **Clean text.** Filler, stumbles and repeats go, and when you correct yourself, only the correction stays. Punctuation,
  spelling and names are put right, and longer dictation gets paragraphs and lists.
- **It fits in.** Dictate into the middle of a sentence, a search box or an email, and the text suits the spot.
- **Your own keyboard.** There is no keyboard to switch to. The button comes and goes with the one you have.
- **Hold to talk.** Any extra button that your phone passes on can start dictation: hold it, talk, let go. On phones whose button
  can only open an app, let it open “Dictate”. Some phones have their own use for the button, which you can turn off in their settings.
- **Quick.** Speech is transcribed while you talk, so there is little left to do when you finish.
- **Your languages.** With several on your phone, you can switch between them, also in the middle of a sentence.
- **Your names and terms**, from a list you keep in the app.
- **Recovery.** Undo a confirmed insertion or copy recent results and original transcripts. Without a text field, what you said is copied to the clipboard. That can be turned off.

After setup, say "new line", "new paragraph" or "scratch that" when you need them.

## Install

1. Download the APK from [Releases](https://github.com/gregmking/SoonerSaid/releases/latest) and open it on your phone.
   It needs Android 17 (API 37) or newer and a compatible software keyboard.
2. Open Sooner Said and follow the setup. If Android blocks the keyboard button, the setup shows how to allow it.
3. Paste in your own API keys:
   - [ElevenLabs](https://elevenlabs.io/app/settings/api-keys), required, for speech to text
   - [Groq](https://console.groq.com/keys), recommended, for cleaning up what you said, and for speech to text when ElevenLabs
     has run out or is down

Both services have free plans with monthly or daily limits. Beyond those you pay them, not this app. The main screen shows
what is left: your ElevenLabs credits, if the key may read your user account, and your Groq requests.

Adjust horizontal placement under Ways to start, Keyboard button. A keyboard without an identifiable usable area may have no button. If it sits wrong on yours, please [open an issue](https://github.com/gregmking/SoonerSaid/issues).

## Privacy

There are no accounts, ads or analytics, and nothing is sent to the developer. While you dictate, your voice goes to
ElevenLabs, and what you said goes to Groq if you added a key. Groq gets the recording too when ElevenLabs can't transcribe it. The app uses Android's accessibility service to show
its button and type into the field you're using. It excludes editors marked as passwords. The details are in the
[privacy policy](PRIVACY.md).

## How it works

1. `DictationService`, an accessibility service, puts the button on the keyboard (`KeyboardBar`). A non-focusable Android 17 view host attaches drawing and touch to the IME window (`KeyboardSurface`). It starts and finishes, and never changes size. While you talk, a pen
   writes on a small pill at the left of the screen, larger as you get louder (`Pill`, `PenLine`). Undo, retry and copy show there too. The words themselves come when you finish.
2. Speech goes to ElevenLabs Scribe while you talk (`Transcriber`). When the service thinks you are done, the
   text is settled right away, so there is often nothing left to wait for when you tap. The `Recording` leads: if the
   connection drops, it is opened again and goes on from the last words the service had. If that fails too, the part
   that is missing is sent in one piece, or to Groq when ElevenLabs won't have it (`Backup`). A non-private recording that cannot be sent can be saved (`History`) and sent once there is a connection (`Outbox`), while the button is free for the next
   one.
3. With a Groq key, a language model turns the transcript into clean text (`Cleaner`). It gets the field type and, when permitted, nearby text (`Place`). The request goes out during pauses, so the answer is
   often ready when you finish (`FormatAhead`), as long as the plan has requests to spare (`Budget`).
4. `Fidelity` rejects suspect changes to numbers, meaning and protected words. `Sense` checks that the answer still has your words, and isn't a reply, a rewording or a summary. If it fails, the second
   model is asked. When a lot is missing, both have to agree that you took it back. If neither helps, or Groq can't be
   reached, the transcript is typed as it is.
5. `EditorSession` checks the destination and selection before a single commit. `Tidy` adds spaces for prose. Recording goes on when the keyboard closes. If the destination changes or there is none, the text is copied, and if a commit is unconfirmed, the pill offers to copy it (`Delivery`).

The keyboard button, an action button (`ActionKey`), the widget (`DictateWidget`), the tile (`DictateTile`) and the “Dictate” app (`DictateActivity`) all start and finish the same take in `DictationService`.

What is left of your plans comes from the services themselves (`Usage`). ElevenLabs is asked only
while the main screen is open; how many hours the credits last is an estimate, from the prices in `Credits.Plan`. Groq
can't be asked, but says what is left with every answer. ElevenLabs doesn't report prepaid credit, and Groq doesn't
report money spent, so the screen links to their own pages for that.

### Changing how text is cleaned up

The prompt controls style. Keep factual safeguards in Fidelity and update its tests when changing output conventions.

1. Add what was said, and what should be typed, to [`tools/cases.json`](tools/cases.json).
2. Edit the instructions in [`cleanup.txt`](app/src/main/assets/cleanup.txt). Prefer a general rule to a special case.
3. Run `GROQ_API_KEY=... tools/evaluate.py`, which tries the cases on the real model, and their answers on `Sense`. Name
   some cases to run only those: together they take about a day's worth of free requests.

[`tools/checks.json`](tools/checks.json) lists what `Sense` has to say about a number of answers.

`Setup` has the guided setup, `Home` the main screen and settings, `Ways` the ways to start, `UsagePanel` what is left of your plans, `Look` and
`ButtonLook` the colors and shared parts. The tests draw every screen and button state into `app/build/screens`.

## Build

You need JDK 17 or newer and the Android SDK.

    ./gradlew :app:testDebugUnitTest :app:assembleDebug

For a signed release, add a `keystore.properties` with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`, then
run `./gradlew :app:assembleRelease`.

See the [Android 17 design and audit coverage](tools/architecture.md). Before a release, go through [`tools/phone-checklist.md`](tools/phone-checklist.md) on a real phone.

## License

[MIT](LICENSE). The typeface, Schibsted Grotesk, is under the
[SIL Open Font License](app/src/main/assets/licenses/schibsted_grotesk.txt).
