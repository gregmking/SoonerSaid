package com.gregmking.soonersaid

import java.util.Locale
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class UsageTest {
    private val server = MockWebServer()
    private val settings = Settings(RuntimeEnvironment.getApplication())
    private var time = 1_800_000_000_000L
    private val check by lazy { CreditCheck(settings, server.url("/").toString().trimEnd('/')) { time } }

    @Before fun start() {
        Locale.setDefault(Locale.US)
        settings.elevenLabsKey = "one"
        settings.groqKey = "groq"
        server.start()
    }
    @After fun stop() = server.close()

    private fun reply(code: Int, body: String, vararg headers: Pair<String, String>) =
        server.enqueue(MockResponse.Builder().code(code).body(body).apply { headers.forEach { (name, value) -> addHeader(name, value) } }.build())

    private fun account(used: Int, tier: String = "free", limit: Int = 10_000, extra: String = "0") = """
        {"tier":"$tier","status":"active","character_count":$used,"character_limit":$limit,
         "max_credit_limit_extension":$extra,"next_character_count_reset_unix":1800864000}"""

    private fun refresh(maxAge: Long = 0) = runBlocking { check.refresh(maxAge) }
    private fun shown() = elevenLabsGauge(settings, time)

    @Test fun `credits are read, kept and asked for with the key`() {
        reply(200, account(2_600))
        refresh()
        val request = server.takeRequest()
        assertEquals("/v1/user/subscription", request.target)
        assertEquals("one", request.headers["xi-api-key"])
        assertEquals(Credits("free", "active", 2_600, 10_000, 1_800_864_000_000, 0, time), Settings(RuntimeEnvironment.getApplication()).credits)
        assertEquals("7,400", shown().amount)
        assertEquals(0.26f, shown().used!!, 0.001f)
        assertTrue(shown().about, shown().about.startsWith("Free plan: 2,600 of 10,000 used. Enough for about 3 h 10 min. Renews Jan"))
    }

    @Test fun `a young answer is not asked for again`() {
        reply(200, account(1))
        refresh()
        time += 20_000
        refresh(maxAge = 30_000)
        assertEquals(1, server.requestCount)
        time += 20_000
        reply(200, account(2))
        refresh(maxAge = 30_000)
        assertEquals(2L, settings.credits?.used)
    }

    @Test fun `a key for speech only falls back to the phone's count`() {
        settings.addSamples((61) * SAMPLE_RATE)
        for (body in listOf("missing_permissions", "insufficient_permissions")) {
            settings.noCredits = null
            reply(401, """{"detail":{"status":"$body"}}""")
            refresh()
            assertEquals(NoCredits.NotAllowed, settings.noCredits)
        }
        assertEquals("2 min", shown().amount)
        assertNull(shown().used)
        reply(403, "{}")
        refresh()
        assertEquals(NoCredits.NotAllowed, settings.noCredits)
    }

    @Test fun `trouble is told apart, and old numbers outlive a bad connection`() {
        reply(200, account(2_600))
        refresh()
        reply(503, "busy")
        refresh()
        assertEquals(NoCredits.Unreachable, settings.noCredits)
        assertEquals("7,400", shown().amount)
        time += 3_600_000
        assertTrue(shown().about, "As of " in shown().about)
        reply(200, "not json")
        refresh()
        assertEquals(NoCredits.Unreachable, settings.noCredits)
        time += 60_000
        reply(401, """{"detail":{"status":"invalid_api_key"}}""")
        refresh()
        assertEquals(NoCredits.Refused, settings.noCredits)
        assertEquals("Dictated this month", shown().name)
    }

    @Test fun `the service is left alone for as long as it asks`() {
        reply(429, "{}", "retry-after" to "300")
        refresh()
        time += 299_000
        refresh()
        assertEquals(1, server.requestCount)
        time += 1_000
        reply(200, account(5))
        refresh()
        assertEquals(5L, settings.credits?.used)
        assertNull(settings.noCredits)
    }

    @Test fun `another key starts afresh`() {
        reply(200, account(2_600))
        refresh()
        settings.setRequests("groq", Cleaner.MODELS[0], Requests(100, 82, 0, time))
        settings.elevenLabsKey = " one "
        settings.groqKey = "groq"
        assertEquals(2_600L, settings.credits?.used)
        settings.elevenLabsKey = "two"
        settings.groqKey = "other"
        assertNull(settings.credits)
        assertNull(settings.requests(Cleaner.MODELS[0]))
        settings.setRequests("groq", Cleaner.MODELS[0], Requests(100, 82, 0, time)) // a late answer to the old key
        assertNull(settings.requests(Cleaner.MODELS[0]))
    }

    @Test fun `a key that was put right counts at once`() {
        reply(401, """{"detail":{"status":"missing_permissions"}}""")
        refresh()
        reply(200, account(2_600))
        refresh(maxAge = 30_000)
        assertEquals("7,400", shown().amount)
    }

    @Test fun `credits that have been renewed since aren't shown`() {
        reply(200, account(10_000))
        refresh()
        assertTrue(shown().about, "used up. Prepaid credit" in shown().about)
        time = 1_800_864_000_000
        assertEquals("Dictated this month", shown().name)
        // Read since: the service just hasn't moved the date on yet.
        reply(200, account(10))
        refresh()
        assertEquals("9,990", shown().amount)
        assertFalse(shown().about, "Renews" in shown().about)
    }

    @Test fun `billing beyond the plan is told from the reply`() {
        fun bills(extra: String) = Credits.read(account(10_500, extra = extra), time).also { assertEquals(0, it.left) }.extraLeft
        assertFalse(bills("0"))
        assertFalse(bills("null"))
        assertTrue(bills("5000"))
        assertFalse(bills("500"))
        assertTrue(bills("\"unlimited\""))
    }

    @Test fun `hours are only guessed for plans whose price is known`() {
        fun minutes(tier: String, limit: Int, words: Boolean = false) = Credits.read(account(0, tier, limit), time).minutesLeft(words)
        assertEquals(270L, minutes("free", 10_000))
        assertEquals(220L, minutes("free", 10_000, words = true))
        assertEquals(27 * 60L, minutes("starter", 30_000))
        assertEquals(54 * 60L, minutes("starter", 60_000)) // with credits from last month
        assertEquals(1_359 * 60L, minutes("growing_business", 1_800_000))
        assertEquals(4_500 * 60L, minutes("scale_2024_08_10", 6_000_000))
        assertNull(minutes("creator", 100_000)) // an older plan of that name
        assertNull(minutes("enterprise", 9_000_000))
        assertEquals("25 min", length(25))
        assertEquals("3 h 20 min", length(209))
        assertEquals("2 h", length(125))
        assertEquals("27 hours", length(27 * 60L))
    }

    @Test fun `requests come back one by one`() {
        // The example in Groq's documentation.
        val requests = Requests.read(
            headersOf("x-ratelimit-limit-requests", "14400", "x-ratelimit-remaining-requests", "14370", "x-ratelimit-reset-requests", "2m59.56s"), time,
        )!!
        assertEquals(14_370L, requests.leftAt(time))
        assertEquals(14_385L, requests.leftAt(time + 90_000))
        assertEquals(14_400L, requests.leftAt(time + 180_000))
        assertEquals(14_370L, requests.leftAt(time - 5_000))
        assertNull(Requests.read(headersOf("retry-after", "2"), time))
        assertEquals(3_600_000L + 120, Requests.duration("1h120ms"))
        assertNull(Requests.duration("soon"))
    }

    @Test fun `groq says what is left, and when nothing is`() {
        val (first, second) = Cleaner.MODELS
        fun shown() = groqGauge(settings, time)!!
        assertEquals("–", shown().amount)
        settings.setRequests("groq", second, Requests(100, 97, 0, time))
        assertEquals("97", shown().amount)
        assertTrue(shown().about, "with the backup model." in shown().about)
        settings.setRequests("groq", first, Requests(100, 82, 0, time))
        settings.setRequests("groq", second, Requests(100, 99, 0, time))
        assertEquals("82", shown().amount)
        assertTrue(shown().about, "backup model has 99" in shown().about)
        settings.setRequests("groq", first, Requests(100, 0, 0, time, time + 60_000))
        assertTrue(shown().about, "steps in" in shown().about)
        settings.setRequests("groq", second, Requests(100, 0, 0, time, time + 60_000))
        assertTrue(shown().about, "without cleanup" in shown().about)
        time += 60_000
        assertFalse(shown().about, "without cleanup" in shown().about)
        settings.groqKey = ""
        assertNull(groqGauge(settings, time))
    }
}
