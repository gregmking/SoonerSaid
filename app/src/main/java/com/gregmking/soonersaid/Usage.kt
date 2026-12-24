package com.gregmking.soonersaid

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject

/** What ElevenLabs says about the account a key belongs to. Times are in milliseconds since 1970. */
data class Credits(
    val tier: String,
    val status: String,
    val used: Long,
    val limit: Long,
    /** When the plan's credits are renewed, if the service says. */
    val renewsAt: Long?,
    /** How many credits beyond the plan's may be used and billed. Prepaid credit is something else, and isn't in the reply. */
    val extra: Long,
    val readAt: Long,
) {
    val left get() = (limit - used).coerceAtLeast(0)

    val extraLeft get() = extra - (used - limit).coerceAtLeast(0) > 0

    /** Numbers from before the credits were renewed say nothing about the new ones. */
    fun holds(now: Long) = renewsAt == null || now < renewsAt || readAt >= renewsAt

    val plan get() = Plan.entries.find { it.tier == tier }

    /** Null for the plans whose price per hour isn't known: better no estimate than a wrong one. */
    fun minutesLeft(withWords: Boolean): Long? {
        // An older plan of the same name has fewer credits, and other prices.
        val plan = plan?.takeIf { limit >= it.credits } ?: return null
        val minutes = left * plan.liveMinutes / plan.credits
        return if (withWords) minutes * LIVE_PRICE / (LIVE_PRICE + WORDS_PRICE) else minutes
    }

    /** From elevenlabs.io/pricing and /pricing/api in December 2026: what a month holds, in credits or in live transcription. */
    // The names of the two largest don't match their titles: these are what elevenlabs.io/pricing links to.
    enum class Plan(val tier: String, val title: String, val credits: Long, val liveMinutes: Long) {
        Free("free", "Free", 10_000, 270),
        Starter("starter", "Starter", 30_000, 27 * 60),
        Creator("creator", "Creator", 121_000, 100 * 60),
        Pro("pro", "Pro", 600_000, 450 * 60),
        Scale("growing_business", "Scale", 1_800_000, 1_359 * 60),
        Business("scale_2024_08_10", "Business", 6_000_000, 4_500 * 60),
    }

    fun toJson(): String = JSONObject().put("tier", tier).put("status", status).put("used", used).put("limit", limit)
        .putOpt("renewsAt", renewsAt).put("extra", extra).put("readAt", readAt).toString()

    companion object {
        /** Cents an hour, live, and what is added for a list of names and terms. */
        private const val LIVE_PRICE = 22
        private const val WORDS_PRICE = 5

        fun fromJson(text: String): Credits? = try {
            JSONObject(text).run {
                Credits(
                    getString("tier"), getString("status"), getLong("used"), getLong("limit"),
                    if (has("renewsAt")) getLong("renewsAt") else null, getLong("extra"), getLong("readAt"),
                )
            }
        } catch (_: JSONException) {
            null
        }

        /** Reads the service's reply, in which credits still go by their old name, characters. */
        fun read(body: String, now: Long): Credits = JSONObject(body).run {
            Credits(
                tier = optString("tier"),
                status = optString("status"),
                used = getLong("character_count"),
                limit = getLong("character_limit"),
                renewsAt = optLong("next_character_count_reset_unix").takeIf { it > 0 }?.times(1000),
                // A number of credits, 0 for none, or "unlimited".
                extra = opt("max_credit_limit_extension").let { if (it == "unlimited") Long.MAX_VALUE else (it as? Number)?.toLong() ?: 0 },
                readAt = now,
            )
        }
    }
}

/** Why there are no new numbers. */
enum class NoCredits { NotAllowed, Refused, Unreachable }

/** Asks ElevenLabs how much of the plan is used. */
class CreditCheck(
    private val settings: Settings,
    private val base: String = ELEVENLABS,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Asks, unless the last answer is younger than [maxAge], and keeps the answer in the settings. */
    suspend fun refresh(maxAge: Long) = oneAtATime.withLock {
        val key = settings.elevenLabsKey
        val time = now()
        // The clock may have been set back since.
        if (key.isEmpty() || time < settings.creditsWaitUntil && settings.creditsWaitUntil - time <= MAX_WAIT) return@withLock
        val age = settings.credits?.let { time - it.readAt }
        if (settings.noCredits == null && age != null && age in 0 until maxAge) return@withLock
        var wait = 0L
        val result = try {
            val request = Request.Builder().url("$base/v1/user/subscription").header("xi-api-key", key).build()
            Result.success(Credits.read(http.newCall(request).reply().body, time))
        } catch (e: HttpError) {
            // A key that was refused may have been put right by the time someone comes back to the screen.
            val usual = if (e.code == 429 || e.code >= 500) 60L else 0L
            wait = (e.headers["retry-after"]?.toLongOrNull() ?: usual).coerceIn(0, MAX_WAIT / 1000) * 1000
            Result.failure(e)
        } catch (e: IOException) {
            Result.failure(e)
        } catch (e: JSONException) {
            wait = 60_000
            Result.failure(e)
        } catch (e: IllegalArgumentException) {
            Result.failure(e) // The key has characters no key has.
        }
        // The key may have been changed meanwhile: this answer is about another account.
        if (settings.elevenLabsKey != key) return@withLock
        settings.creditsWaitUntil = time + wait
        result.fold({ settings.credits = it; settings.noCredits = null }, { settings.noCredits = why(it) })
    }

    private fun why(e: Throwable) = when {
        e is IllegalArgumentException -> NoCredits.Refused
        e !is HttpError -> NoCredits.Unreachable
        // A key can be limited to speech to text, or to some addresses. It may still be good for dictating.
        e.code == 403 || e.code == 401 && "_permissions" in e.body -> NoCredits.NotAllowed
        e.code == 401 -> NoCredits.Refused
        else -> NoCredits.Unreachable
    }

    companion object {
        private const val MAX_WAIT = 3_600_000L
        /** When the screen is opened again while a question is still out, the second waits, and then finds the answer. */
        private val oneAtATime = Mutex()
        private val http by lazy { OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build() }
    }
}

/**
 * What Groq said is left of a model's requests for a day. It says so only with an answer, or when it refuses one: there is
 * no way to ask. The requests don't come back all at once, but one by one, spread over a day.
 */
data class Requests(
    val limit: Long,
    val left: Long,
    /** Milliseconds from [readAt] until all are back. */
    val fullIn: Long,
    val readAt: Long,
    /** Until when the model answers nothing, for whichever limit was reached. */
    val closedUntil: Long = 0,
) {
    fun leftAt(now: Long): Long {
        val passed = (now - readAt).coerceAtLeast(0)
        val used = limit - left
        val back = if (fullIn > 0 && used > 0) used * passed.coerceAtMost(fullIn) / fullIn else 0
        return (left + back).coerceIn(0, limit)
    }

    fun toJson(): String = JSONObject().put("limit", limit).put("left", left).put("fullIn", fullIn).put("readAt", readAt)
        .put("closedUntil", closedUntil).toString()

    companion object {
        fun fromJson(text: String): Requests? = try {
            JSONObject(text).run { Requests(getLong("limit"), getLong("left"), getLong("fullIn"), getLong("readAt"), getLong("closedUntil")) }
        } catch (_: JSONException) {
            null
        }

        /** Null when the reply doesn't say. */
        fun read(headers: Headers, now: Long, closedUntil: Long = 0): Requests? {
            val limit = headers["x-ratelimit-limit-requests"]?.toLongOrNull()?.takeIf { it > 0 } ?: return null
            val left = headers["x-ratelimit-remaining-requests"]?.toLongOrNull() ?: return null
            return Requests(limit, left, headers["x-ratelimit-reset-requests"]?.let(::duration) ?: 0, now, closedUntil)
        }

        /** Milliseconds in a time like "1h2m59.56s" or "120ms", or null if it isn't one. */
        fun duration(text: String): Long? {
            if (!Regex("""(\d+(\.\d+)?(ms|[dhms]))+""").matches(text)) return null
            return Regex("""(\d+(?:\.\d+)?)(ms|[dhms])""").findAll(text).sumOf { part ->
                val (number, unit) = part.destructured
                val size = when (unit) { "ms" -> 1; "s" -> 1_000; "m" -> 60_000; "h" -> 3_600_000; else -> 86_400_000 }
                (number.toDouble() * size).toLong()
            }
        }
    }
}
