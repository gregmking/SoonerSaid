package com.gregmking.soonersaid

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/**
 * Cleans up what has been said so far while the user pauses, on the guess that they may be done. The answer is used only
 * if the final transcript has the very same words and still goes in the same place. Main thread only.
 */
class FormatAhead(
    private val scope: CoroutineScope,
    private val allowed: (String) -> Boolean,
    /** The cleaned-up text, or null when that failed. */
    private val clean: suspend (String, Place) -> String?,
) {
    private var words: List<String> = emptyList()
    private var place: Place? = null
    private var answer: Deferred<String?>? = null

    fun begin(text: String, at: Place) {
        val now = Sense.words(text)
        if (now.isEmpty() || now == words && at == place || !allowed(text)) return
        words = now
        place = at
        answer?.cancel()
        answer = scope.async { clean(text, at) }
    }

    /** The answer for [text], waiting for it if it's on its way. Null if the words differ or it failed. */
    suspend fun result(text: String, at: Place): String? =
        if (Sense.words(text) == words && at == place) answer?.await() else null

    fun cancel() {
        answer?.cancel()
    }
}
