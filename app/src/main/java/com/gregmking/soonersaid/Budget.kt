package com.gregmking.soonersaid

import okhttp3.Headers

/**
 * What the service says is left of a model's limits. Groq's free plan allows 100 requests a day and 8,000 tokens a
 * minute for each model, so guesses made while someone is still talking use no more than half of what there is.
 */
class Budget(private val now: () -> Long) {
    private var at = 0L
    private var requests = Limit(1, 1)
    private var tokens = Limit(8_000, 8_000)
    private var closedUntil = Long.MIN_VALUE

    private class Limit(val left: Long, val of: Long)

    val open get() = now() >= closedUntil

    fun read(headers: Headers) {
        fun limit(name: String, old: Limit) = Limit(
            headers["x-ratelimit-remaining-$name"]?.toLongOrNull() ?: old.left, headers["x-ratelimit-limit-$name"]?.toLongOrNull() ?: old.of,
        )
        requests = limit("requests", requests)
        tokens = limit("tokens", tokens)
        at = now()
    }

    /** The limit was reached: the model rests for as long as the service asks, or a minute. Returns how many milliseconds. */
    fun close(headers: Headers): Long {
        val rest = ((headers["retry-after"]?.toDoubleOrNull() ?: 60.0) * 1000).toLong()
        closedUntil = now() + rest
        return rest
    }

    /** Counts a request for [text] before the service does. */
    fun reserve(text: String) {
        val now = now()
        tokens = Limit((minOf(tokens.of, tokens.left + (now - at) * tokens.of / 60_000) - 2_000 - text.length / 2).coerceAtLeast(0), tokens.of)
        requests = Limit((requests.left - 1).coerceAtLeast(0), requests.of)
        at = now
    }

    /** Whether a request that might turn out useless can be spared, and still leave room for the one that counts. */
    fun allowsGuess(text: String): Boolean {
        // Tokens come back evenly over a minute.
        val tokensLeft = minOf(tokens.of, tokens.left + (now() - at) * tokens.of / 60_000)
        // The instructions and some thinking, then the text once in and once out, at about four characters a token.
        val cost = 2_000 + text.length / 2
        return open && requests.left * 2 >= requests.of && tokensLeft >= 2 * cost
    }
}
