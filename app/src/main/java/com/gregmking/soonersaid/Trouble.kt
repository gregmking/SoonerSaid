package com.gregmking.soonersaid

import java.io.IOException
import java.io.InterruptedIOException

/** Why the last dictation didn't go as it should. The keyboard only shows that something is wrong: the main screen says what. */
enum class Trouble(@androidx.annotation.StringRes val about: Int) {
    Restricted(R.string.error_restricted),
    NoStart(R.string.error_no_start),
    Silence(R.string.error_silence),
    Key(R.string.error_key),
    Limit(R.string.error_limit),
    Offline(R.string.error_offline),
    Service(R.string.error_service),
    Private(R.string.error_private),
    NoRoom(R.string.error_no_room),
    GroqKey(R.string.error_groq_key);

    companion object {
        fun of(e: IOException?) = when ((e as? HttpError)?.code) {
            401, 403 -> Key
            402, 429 -> Limit
            null -> if (e is InterruptedIOException) Service else Offline
            else -> Service
        }
    }
}
