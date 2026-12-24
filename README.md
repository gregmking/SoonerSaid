# Verbatim (working name)

A dictation button on the keyboard you already use, for Android 13 and later. It types what you say, word for word,
with punctuation, capitals and layout put right. It never follows your words as an instruction.

## How it works

1. `DictationService`, an accessibility service, puts the button at the bottom left of any keyboard (`KeyboardBar`).
2. Speech goes to ElevenLabs Scribe v3 Live while you talk (`Transcriber`). If the connection drops, the whole
   recording is sent again.
3. `Tidy` leaves out "um" and "uh", and fits the text to what is around the cursor.
4. With a Groq key (the request goes out during pauses, so the answer is often ready: `FormatAhead`), transcripts of 20 words or more, and shorter ones that sound like a list, also get paragraphs
   and lists in multi-line fields (`Cleaner`).
   `Faithful` compares the result with the transcript and throws it away if any word was added, dropped or changed.
   Only words that sound the same, joined words and your own dictionary may differ. In a list, a counting word
   may become the item's number ("one bread" is "1. Bread") and the "and" before the last item may go.

## Look

The mark is a pair of quote marks: the opening one starts a take, the closing one ends it. `ButtonLook` has the colors
of the three button styles, `Look` those of the app and its shared parts, and its `AppFont` the typeface (Schibsted Grotesk, under the SIL Open Font License). `Setup` has
the guided setup, `Home` the main screen and settings. The tests draw every screen and bar into `app/build/screens`.
The mockups are at https://claude.ai/artifact/KWwXKvFWsgz6RcGMLUVf9u (private).

## Build

    JAVA_HOME="C:/Program Files/Android/Android Studio/jbr" ./gradlew :app:testDebugUnitTest :app:assembleDebug
