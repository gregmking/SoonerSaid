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

Sooner Said adds a quote mark button to the bottom left of your keyboard. Tap the opening mark, talk, and tap the
closing one. What you said appears in the text field, in your own words, properly written down.

- **Your own words.** Nothing is reworded, shortened or summed up. Ask a question and it types the question: speech is never
  answered or obeyed.
- **Clean text.** Filler, stumbles and repeats go, and when you correct yourself, only the correction stays. Punctuation,
  spelling and names are put right, and longer dictation gets paragraphs and lists.
- **It fits in.** Dictate into the middle of a sentence, a search box or an email, and the text suits the spot.
- **Your own keyboard.** There is no keyboard to switch to. The button comes and goes with the one you have.
- **Quick.** Speech is transcribed while you talk, so there is little left to do when you finish.
- **Your languages.** With several on your phone, you can switch between them, also in the middle of a sentence.
- **Your names and terms**, from a list you keep in the app.
- **Nothing is lost.** Undo what was typed, or get your exact words back. The last ten dictations can be copied again, and a
  recording made without a connection is sent when there is one.

There is nothing to configure. Say "new line", "new paragraph" or "scratch that" when you need them.

## Install

1. Download the APK from [Releases](https://github.com/gregmking/SoonerSaid/releases/latest) and open it on your phone.
   It needs Android 13 or newer.
2. Open Sooner Said and follow the setup. If Android blocks the keyboard button, the setup shows how to allow it.
3. Paste in your own API keys:
   - [ElevenLabs](https://elevenlabs.io/app/settings/api-keys), required, for speech to text
   - [Groq](https://console.groq.com/keys), recommended, for cleaning up what you said, and for speech to text when ElevenLabs
     has run out or is down

Both services have free plans with monthly or daily limits. Beyond those you pay them, not this app. The main screen shows
what is left: your ElevenLabs credits, if the key may read your user account, and your Groq requests.

It has been used so far on one phone, a Nothing Phone with Gboard. If the button sits wrong on yours, hold and drag it,
and please [open an issue](https://github.com/gregmking/SoonerSaid/issues).

## Privacy

There are no accounts, ads or analytics, and nothing is sent to the developer. While you dictate, your voice goes to
ElevenLabs, and what you said goes to Groq if you added a key. Groq gets the recording too when ElevenLabs can't transcribe it. The app uses Android's accessibility service to show
its button and type into the field you're using. It never reads password fields. The details are in the
[privacy policy](PRIVACY.md).

## How it works

1. `DictationService`, an accessibility service, puts the button on the keyboard (`KeyboardBar`). From Android 15,
   what you see of it is part of the keyboard's own window, so that they move as one (`KeyboardPicture`). While you talk, a pen
   writes between the quote marks, larger as you get louder (`PenLine`). The words themselves come when you finish.
2. Speech goes to ElevenLabs Scribe while you talk (`Transcriber`). When the service thinks you are done, the
   text is settled right away, so there is often nothing left to wait for when you tap. The `Recording` leads: if the
   connection drops, it is opened again and goes on from the last words the service had. If that fails too, the part
   that is missing is sent in one piece, or to Groq when ElevenLabs won't have it (`Backup`). A recording that can't be
   sent at all is saved (`History`) and sent once there is a connection (`Outbox`), while the button is free for the next
   one.
3. With a Groq key, a language model turns the transcript into clean text (`Cleaner`). It is told where the text goes: what
   is around the cursor, and what kind of field it is (`Place`). The request goes out during pauses, so the answer is
   often ready when you finish (`FormatAhead`), as long as the plan has requests to spare (`Budget`).
4. `Sense` checks that the answer still has your words, and isn't a reply, a rewording or a summary. If it fails, the second
   model is asked. When a lot is missing, both have to agree that you took it back. If neither helps, or Groq can't be
   reached, the transcript is typed as it is.
5. `Tidy` puts a space on either side where one is needed.

What is left of your plans comes from the services themselves (`Usage`). ElevenLabs is asked only
while the main screen is open; how many hours the credits last is an estimate, from the prices in `Credits.Plan`. Groq
can't be asked, but says what is left with every answer. ElevenLabs doesn't report prepaid credit, and Groq doesn't
report money spent, so the screen links to their own pages for that.

### Changing how text is cleaned up

The aim is what was said, word for word, without what the speaker didn't mean to say, and properly written down. A model
does that; the code decides nothing about words. So there are no lists of filler words, special
phrases or grammar rules in the Kotlin code, and there shouldn't be. To change how something comes out:

1. Add what was said, and what should be typed, to [`tools/cases.json`](tools/cases.json).
2. Edit the instructions in [`cleanup.txt`](app/src/main/assets/cleanup.txt), or the examples the model is shown, in
   [`examples.json`](app/src/main/assets/examples.json). Prefer a general rule to a special case.
3. Run `GROQ_API_KEY=... tools/evaluate.py`, which tries the cases on the real model, and their answers on `Sense`. Name
   some cases to run only those: together they take about a day's worth of free requests.

[`tools/checks.json`](tools/checks.json) lists what `Sense` has to say about a number of answers.

`Setup` has the guided setup, `Home` the main screen and settings, `UsagePanel` what is left of your plans, `Look` and
`ButtonLook` the colors and shared parts. The tests draw every screen and button state into `app/build/screens`.

## Build

You need JDK 17 or newer and the Android SDK.

    ./gradlew :app:testDebugUnitTest :app:assembleDebug

For a signed release, add a `keystore.properties` with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`, then
run `./gradlew :app:assembleRelease`.

Before a release, go through [`tools/phone-checklist.md`](tools/phone-checklist.md) on a real phone.

## License

[MIT](LICENSE). The typeface, Schibsted Grotesk, is under the
[SIL Open Font License](app/src/main/assets/licenses/schibsted_grotesk.txt).
