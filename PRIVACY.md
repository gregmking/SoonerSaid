# Sooner Said privacy

Sooner Said has no account system, backend, ads, analytics or crash reporting. It connects directly to Google using the Gemini API key you enter.

## What Google receives

The app verifies your key with a Gemini Live session without microphone audio. When you dictate, the app streams microphone audio. Google detects the language and returns formatted text. A new session starts for each recording. The app does not send the text around the cursor, your selection, the active app name or your dictation history.

Cancel stops the stream. It cannot withdraw data already transmitted. Retrying a recording sends its audio again using the current key. Your Google project may incur charges.

Check the [Gemini API terms](https://ai.google.dev/gemini-api/terms) for data use, retention and regional exceptions. Google may use unpaid API submissions to improve its products and human reviewers may see them. Avoid sensitive dictation. Google describes separate data protections and limited logging for paid services.

## What stays on your phone

- The API key, ten most recent completed dictations and saved recordings use Android Keystore-backed encryption. The running app can access your key. Settings and the last error category are in private app storage. Android backup is disabled.
- Audio stays in memory while recording and briefly after cancellation for Undo. If transcription fails, the app can save encrypted audio and retry automatically. Pending recordings expire after seven days on the next startup or retry check. Delete them in **Recent dictations**. Clear the history separately.
- Password fields block new recordings. A private editor that asks keyboards not to remember content still uses Google for dictation. The app excludes that dictation from saved history and pending files.
- The accessibility service checks the focused field, keyboard and nearby text locally to position the button, avoid unsafe fields, insert text and verify delivery. It can recognize a hardware button you select. It does not log keystrokes.
- When no editor is available, the app may copy the result to the system clipboard. You can disable automatic copying in **Ways to start**. Other apps with clipboard access may see copied text.
- Diagnostic logs include timings, state changes and error categories. The app does not log microphone audio, Gemini messages, text field contents or API keys.
