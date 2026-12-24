package com.gregmking.soonersaid

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/**
 * Formats what has been said so far while the user pauses, on the guess that they may be done. The answer is used only
 * if the final transcript has the very same words. Main thread only.
 */
class FormatAhead(
    private val scope: CoroutineScope,
    private val allowance: Allowance,
    /** The formatted text, or null when the request failed. */
    private val format: suspend (String) -> String?,
) {
    private var words: List<String> = emptyList()
    private var answer: Deferred<String?>? = null

    fun begin(text: String) {
        val now = Faithful.tokens(text)
        if (now.isEmpty() || now == words || !allowance.take(text)) return
        words = now
        answer?.cancel()
        answer = scope.async { format(text).also { if (it == null) allowance.pause() } }
    }

    /** The answer for [text], waiting for it if it's on its way. Null if the words differ or the request failed. */
    suspend fun result(text: String): String? = if (Faithful.tokens(text) == words) answer?.await() else null

    fun cancel() {
        answer?.cancel()
    }
}

/** Keeps guesses to about half of Groq's free limit (8,000 tokens a minute), so the request that counts gets through. */
class Allowance(private val now: () -> Long) {
    private val spent = ArrayDeque<Pair<Long, Int>>()
    private var pausedUntil = Long.MIN_VALUE

    fun take(text: String): Boolean {
        val time = now()
        while (spent.isNotEmpty() && time - spent.first().first >= MINUTE) spent.removeFirst()
        // The instructions, then the text once in and once out, at about four characters a token.
        val cost = 600 + text.length / 2
        if (time < pausedUntil || spent.sumOf { it.second } + cost > PER_MINUTE) return false
        spent.addLast(time to cost)
        return true
    }

    /** After a failure, most likely the limit itself. */
    fun pause() {
        pausedUntil = now() + MINUTE
    }

    private companion object {
        const val MINUTE = 60_000L
        const val PER_MINUTE = 4_000
    }
}
