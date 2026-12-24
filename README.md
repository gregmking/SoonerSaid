<p align="center">
  <img src=".github/readme/icon.svg" width="112" alt="Sooner Said icon: a blue opening quote mark on pink">
</p>

<h1 align="center">Sooner Said</h1>

<p align="center">Dictation for the Android keyboard you already use.<br>It types exactly what you said.</p>

<p align="center">
  <img src=".github/readme/welcome.png" width="200" alt="The welcome screen">
  <img src=".github/readme/button.png" width="200" alt="Adding the button to the keyboard">
  <img src=".github/readme/home.png" width="200" alt="The main screen">
  <img src=".github/readme/home-dark.png" width="200" alt="The main screen in dark mode">
</p>

Sooner Said adds a quote mark button to the bottom left of your keyboard. Tap the opening mark, talk, and tap the
closing one. Your words appear in the text field, punctuated and capitalized.

- **Your words, not a rewrite.** Say "make this shorter" and it types "make this shorter". Speech is never treated as an
  instruction, summarized or reworded.
- **Your own keyboard.** There is no keyboard to switch to. The button comes and goes with the one you have.
- **Quick.** Speech is transcribed while you talk, so there is little left to do when you finish.
- **Paragraphs and lists**, if you want them, for longer dictation.
- **Your names and terms**, from a list you keep in the app.

"Um" and "uh" are left out unless you choose to keep them.

## Install

1. Download the APK from [Releases](https://github.com/gregmking/SoonerSaid/releases/latest) and open it on your phone.
   It needs Android 13 or newer.
2. Open Sooner Said and follow the setup. If Android blocks the keyboard button, the setup shows how to allow it.
3. Paste in your own API keys:
   - [ElevenLabs](https://elevenlabs.io/app/settings/api-keys), required, for speech to text
   - [Groq](https://console.groq.com/keys), optional, for paragraphs and lists

Both services have free plans with monthly or daily limits. Beyond those you pay them, not this app.

It has been used so far on one phone, a Nothing Phone with Gboard. If the button sits wrong on yours, hold and drag it,
and please [open an issue](https://github.com/gregmking/SoonerSaid/issues).

## Privacy

There are no accounts, ads or analytics, and nothing is sent to the developer. While you dictate, your voice goes to
ElevenLabs, and longer transcripts go to Groq if you added a key. The app uses Android's accessibility service to show
its button and type into the field you're using. It never reads password fields. The details are in the
[privacy policy](PRIVACY.md).

## How it works

1. `DictationService`, an accessibility service, puts the button on the keyboard (`KeyboardBar`).
2. Speech goes to ElevenLabs Scribe while you talk (`Transcriber`). If the connection drops, the whole recording is sent
   again.
3. `Tidy` leaves out hesitations and fits the text to what is around the cursor.
4. With a Groq key, transcripts of 20 words or more, and shorter ones that sound like a list, get paragraphs and lists
   (`Cleaner`). The request goes out during pauses, so the answer is often ready when you finish (`FormatAhead`).
5. `Faithful` compares that result with the transcript and throws it away if any word was added, dropped or changed.
   Only words that sound the same, joined words and your own terms may differ. In a list, a counting word may become the
   item's number ("one bread" is "1. Bread") and the "and" before the last item may go.

`Setup` has the guided setup, `Home` the main screen and settings, `Look` and `ButtonLook` the colors and shared parts.
The tests draw every screen and button state into `app/build/screens`.

## Build

You need JDK 17 or newer and the Android SDK.

    ./gradlew :app:testDebugUnitTest :app:assembleDebug

For a signed release, add a `keystore.properties` with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`, then
run `./gradlew :app:assembleRelease`.

## License

[MIT](LICENSE). The typeface, Schibsted Grotesk, is under the
[SIL Open Font License](app/src/main/assets/licenses/schibsted_grotesk.txt).
