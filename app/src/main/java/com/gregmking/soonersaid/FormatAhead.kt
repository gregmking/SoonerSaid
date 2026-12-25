package com.gregmking.soonersaid

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/**
 * Cleans up what has been said so far while the user pauses, on the guess that they may be done. The answer is used only
 * if the final transcript has the exact same characters and still goes in the same place. Main thread only.
 */
class FormatAhead(
    private val scope: CoroutineScope,
    private val allowed: (String) -> Boolean,
    /** The cleaned-up text, or null when that failed. */
    private val clean: suspend (String, Place) -> String?,
) {
    private var source = ""
    private var attempts = 0
    private var place: Place? = null
    private var answer: Deferred<String?>? = null

    fun begin(text: String, at: Place) {
        if (text.isBlank() || text == source && at == place || attempts >= 3 || !allowed(text)) return
        attempts++
        source = text
        place = at
        answer?.cancel()
        answer = scope.async { clean(text, at) }
    }

    /** The answer for [text], waiting for it if it's on its way. Null if the words differ or it failed. */
    suspend fun result(text: String, at: Place): String? =
        if (text == source && at == place) answer?.await() else { cancel(); null }

    fun cancel() {
        answer?.cancel()
        answer = null
        source = ""
        place = null
    }
}
