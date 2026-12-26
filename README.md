<p align="center">
  <img src=".github/readme/icon.svg" width="112" alt="Sooner Said icon: a blue opening quote mark on pink">
</p>

<h1 align="center">Sooner Said</h1>

<p align="center">Dictation for the Android keyboard you already use.<br>Speak, then tap to insert formatted text.</p>

<p align="center">
  <img src=".github/readme/welcome.png" width="200" alt="The welcome screen">
  <img src=".github/readme/button.png" width="200" alt="Adding the button to the keyboard">
  <img src=".github/readme/home.png" width="200" alt="The main screen">
  <img src=".github/readme/home-dark.png" width="200" alt="The main screen in dark mode">
</p>

Sooner Said puts a quote mark on a compatible Android keyboard. Tap to start, speak, and tap again to finish. You can also use a hardware button, a Quick Settings tile, or a home screen widget. Without a text field, the app can copy the result to your clipboard.

## Get started

1. Build the app for Android 17 (API 37) or later. Install the APK and open Sooner Said.
2. Allow microphone access and enable the accessibility service. The setup screen explains how to allow restricted settings if Android blocks the switch.
3. Create your own [Gemini API key](https://aistudio.google.com/apikey) and paste it into the secure field. Wait for verification. The app opens a transcription session without sending audio to check access.
4. Try a short message. Gemini detects languages automatically.

The app connects directly to Google. There is no Sooner Said account or server. The app is free and open source. Google sets [API prices and quotas](https://aistudio.google.com/docs/models/gemini-transcribe-live-1) for your project.

## What to expect

Gemini Transcribe Live 1 streams speech in SMART mode. It can remove hesitations, resolve corrections and format lists. It can also interpret spoken instructions as edits. Check important text, particularly names, numbers and dictated prompts. Each recording starts a new session with no document text. The pill fades away as soon as the app confirms insertion or copies the result. If you cancel a recording of at least two seconds, tap **Undo** to recover it.

Recording stops after 9 minutes 30 seconds, with a warning one minute before. An interrupted connection can leave an encrypted recording in **Recent dictations** for automatic or manual retry. Replay takes roughly the length of the recording. Recovery puts the result in Recent dictations. Private fields have no saved audio or history.

## Privacy and API access

Read [Privacy](PRIVACY.md) and [Google’s API terms](https://ai.google.dev/gemini-api/terms) before use. Free API content can be reviewed by people. Avoid sensitive dictation. Google places restrictions on use, age, regions and distribution. An open-source license does not grant API access.

This personal project uses a key supplied by the device owner. The credential is encrypted at rest but accessible to the running app. Never ship a shared key in an APK. See [Google’s key guidance](https://ai.google.dev/gemini-api/docs/api-key).

## Build

You need JDK 17 or newer and the Android SDK.

    ./gradlew :app:testDebugUnitTest :app:assembleDebug

For a signed release, add a `keystore.properties` with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`, then
run `./gradlew :app:assembleRelease`.

See the [transcription architecture](tools/architecture.md). Before a release, go through [`tools/phone-checklist.md`](tools/phone-checklist.md) on a real phone.

## License

[MIT](LICENSE). The typeface, Schibsted Grotesk, is under the
[SIL Open Font License](app/src/main/assets/licenses/schibsted_grotesk.txt).
