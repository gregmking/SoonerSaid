# Android dictation

Sooner Said runs on Android 17 or later. The user supplies a Google AI Studio key on their own device. There is no account service or developer-operated backend. See [privacy](../PRIVACY.md) for the data sent and stored.

## Recording and delivery

1. The keyboard mark, optional hardware key, widget and Quick Settings tile all reach DictationService. It checks eligibility and snapshots the active editor. MicService keeps the microphone foreground notification visible.
2. Each take owns a Recorder, Recording, GeminiTranscriber and coroutine lifetime. AudioRecord produces 100 ms chunks of mono 16 kHz signed 16-bit little-endian PCM. Capture begins independently of the network. The recorder writes bounded blocks and signals a single writer. Notifications can coalesce because the writer keeps its own byte offset.
3. GeminiTranscriber opens a fresh TLS WebSocket for each take. It sends the user credential in the upgrade header. Setup selects `models/gemini-transcribe-live-1`, TEXT, SMART, manual activity detection and automatic language detection. It never supplies source text. Credential verification stops at setup acknowledgement.
4. After `setupComplete`, the writer sends `activityStart` and ordered PCM frames. On release, the recorder drains, the buffer freezes, and the writer sends the final bytes before `activityEnd`. Each finalized `inputTranscription` replaces the current result. Interim text is ignored. An empty final clears the result. A missing final, timeout or interrupted turn is a failure.
5. SMART can interpret commands as edits. The editor only receives the finished text for this take. Delivery checks focus, editor revision, composition, selection and nearby text locally. A single-line field flattens line breaks. Tidy handles surrounding whitespace. The app avoids repeating unconfirmed inserts. Confirmed insertions and successful copies dismiss the pill immediately. Cancelled recordings of at least two seconds briefly offer Undo.
6. Eligible failures are encrypted in History. Outbox retries pending recordings serially, with bounded delays on network and transient service failures. Replay sends PCM at recording speed into a new independent SMART session. A background result goes to history and may be offered for copying. It never types into a newly focused field.

## Constraints

The app limits recordings to 570 seconds to allow time within the ten-minute connection limit. SMART has an 8,192-token output limit. Long results can be truncated, and recognition and formatting are fallible. There is no separate word-for-word record. Review long or sensitive results.

## Verification

Run the Gradle tasks in [CI](../.github/workflows/check.yml). GeminiTranscriberTest uses a local WebSocket server and synthetic audio. No API key is needed to build or test. See the [device checklist](phone-checklist.md) for Android keyboard behavior and real-service checks.

## Google references

- [Live transcription protocol](https://aistudio.google.com/docs/live-api/live-transcribe)
- [Model limits and pricing](https://aistudio.google.com/docs/models/gemini-transcribe-live-1)
- [Gemini API terms](https://ai.google.dev/gemini-api/terms)
- [Credential handling](https://ai.google.dev/gemini-api/docs/api-key)
