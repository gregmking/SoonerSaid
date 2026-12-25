package com.gregmking.soonersaid

import java.io.IOException
import java.io.InterruptedIOException

/** Why the last dictation didn't go as it should. The keyboard only shows that something is wrong: the main screen says what. */
enum class Trouble(val about: String) {
    NoStart("The microphone didn’t start the last time. Another app may have been using it."),
    Silence("The microphone picked up nothing the last time. It may be turned off for all apps, or in use by another one."),
    Key("ElevenLabs didn’t accept your key the last time. Check it under Language and accounts."),
    Limit("ElevenLabs had no more room for you the last time. Your plan’s limit may be reached."),
    Offline("There was no connection the last time. What you said is under Recent dictations, and is sent when there is one."),
    Service("ElevenLabs had a problem the last time."),
    NoRoom("The last dictation couldn’t be sent, and there was no room on this phone to keep it."),
    GroqKey("Groq didn’t accept your key the last time, so your words weren’t cleaned up. Check it under Language and accounts.");

    companion object {
        fun of(e: IOException?) = when ((e as? HttpError)?.code) {
            401, 403 -> Key
            402, 429 -> Limit
            null -> if (e is InterruptedIOException) Service else Offline
            else -> Service
        }
    }
}
