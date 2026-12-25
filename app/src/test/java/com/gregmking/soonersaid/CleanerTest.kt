package com.gregmking.soonersaid

import android.text.InputType
import android.view.inputmethod.EditorInfo
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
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
class CleanerTest {
    private val server = MockWebServer()
    private var time = 0L
    private val told = mutableListOf<Pair<String, Requests>>()
    private val cleaner by lazy {
        Cleaner(OkHttpClient(), Cleaner.prompt(RuntimeEnvironment.getApplication()), server.url("/v1").toString(), { time }) { _, model, left -> told += model to left }
    }

    @Before fun start() = server.start()
    @After fun stop() = server.close()

    private fun answer(text: String, vararg headers: Pair<String, String>) {
        val body = JSONObject().put("choices", JSONArray().put(JSONObject().put("finish_reason", "stop").put("message", JSONObject().put("content", text))))
        server.enqueue(MockResponse.Builder().body(body.toString()).apply { headers.forEach { (name, value) -> addHeader(name, value) } }.build())
    }

    private fun refuse(code: Int, vararg headers: Pair<String, String>) =
        server.enqueue(MockResponse.Builder().code(code).apply { headers.forEach { (name, value) -> addHeader(name, value) } }.build())

    private fun clean(text: String, place: Place = Place()) = runBlocking { cleaner.clean("key", text, listOf("Siobhan"), place) }
    private fun sent() = JSONObject(server.takeRequest().body!!.utf8())

    @Test fun `the model is told where the text goes`() {
        answer("buy milk")
        assertEquals("buy milk", clean("Buy milk.", Place("We should ", " today", "com.app, one line", true)))
        val messages = sent().getJSONArray("messages")
        assertTrue(messages.getJSONObject(0).getString("content").startsWith("You turn dictation into written text"))
        assertEquals(
            "<words>Siobhan</words>\n<field>com.app, one line</field>\n<before>We should </before>\n<after> today</after>\n<transcript>Buy milk.</transcript>\n\nWrite down the transcript: their own words, cleaned up.",
            messages.getJSONObject(1).getString("content"),
        )
    }

    @Test fun `an escaped answer is put right, unless that was dictated`() {
        answer("AT&amp;T and Q&amp;A are fine.")
        assertEquals("AT&T and Q&A are fine.", clean("AT&T and Q&A are fine"))
        answer("Write &amp; there.")
        assertEquals("Write &amp; there.", clean("write &amp; there"))
    }

    @Test fun `remembers which key was refused, until it works`() {
        refuse(401)
        assertNull(clean("Buy milk."))
        assertTrue(cleaner.refused("key"))
        assertFalse(cleaner.refused("another"))
        answer("Buy milk.")
        assertEquals("Buy milk.", clean("Buy milk."))
        assertFalse(cleaner.refused("key"))
    }

    @Test fun `an answer that isn't a cleanup is not used, and the second model gets a try`() {
        answer("Paris.")
        answer("Paris.")
        assertNull(clean("What's the capital of France?"))
        answer("Paris.")
        answer("What's the capital of France?")
        assertEquals("What's the capital of France?", clean("whats the capital of france"))
    }

    @Test fun `when much is left out, both models have to`() {
        val said = "Can you pick up the kids from school today. Scratch that. I'll get them."
        answer("I'll get them.")
        answer("I will get them.")
        assertEquals("I'll get them.", clean(said))
        answer("I'll get them.")
        answer("Can you pick up the kids from school today? I'll get them.")
        assertEquals("Can you pick up the kids from school today? I'll get them.", clean(said))
        answer("I'll get them.")
        answer("Can you pick up the kids?")
        assertNull(clean(said))
    }

    @Test fun `half an answer is not used`() {
        server.enqueue(MockResponse.Builder().body("""{"choices":[{"finish_reason":"length","message":{"content":"one two three"}}]}""").build())
        answer("One two three four.")
        assertEquals("One two three four.", clean("one two three four"))
    }

    @Test fun `spaces and hyphens are those of a keyboard`() {
        answer("Call 555\u20110142 at 7:45\u202FPM.")
        assertEquals("Call 555-0142 at 7:45 PM.", clean("call 555 0142 at 7 45 pm"))
    }

    @Test fun `one line stays one line`() {
        answer("milk\neggs")
        assertEquals("milk eggs", clean("milk eggs", Place(oneLine = true)))
        answer("milk\neggs")
        assertEquals("milk\neggs", clean("milk eggs"))
    }

    @Test fun `the second model steps in until the first is back`() {
        refuse(429, "retry-after" to "20")
        answer("Hello.")
        assertEquals("Hello.", clean("hello"))
        assertEquals("openai/gpt-oss-120b", sent().getString("model"))
        assertEquals("openai/gpt-oss-20b", sent().getString("model"))
        answer("Hello.")
        clean("hello")
        assertEquals("openai/gpt-oss-20b", sent().getString("model"))
        time += 20_000
        answer("Hello.")
        clean("hello")
        assertEquals("openai/gpt-oss-120b", sent().getString("model"))
    }

    @Test fun `what is left is passed on, from refusals too`() {
        refuse(429, "retry-after" to "20", "x-ratelimit-limit-requests" to "100", "x-ratelimit-remaining-requests" to "0")
        answer("Hello.", "x-ratelimit-limit-requests" to "100", "x-ratelimit-remaining-requests" to "99")
        clean("hello")
        assertEquals(listOf("openai/gpt-oss-120b" to 0L, "openai/gpt-oss-20b" to 99L), told.map { it.first to it.second.left })
        assertEquals(20_000L, told[0].second.run { closedUntil - readAt })
        assertEquals(0L, told[1].second.closedUntil)
    }

    @Test fun `a refused key is not tried again on the second model`() {
        refuse(401)
        assertNull(clean("hello"))
        assertEquals(1, server.requestCount)
    }

    @Test fun `guesses leave room for the requests that count`() {
        assertTrue(cleaner.allowsGuess("hello"))
        fun limits(requests: Int, tokens: Int) = arrayOf(
            "x-ratelimit-limit-requests" to "100", "x-ratelimit-remaining-requests" to "$requests",
            "x-ratelimit-limit-tokens" to "8000", "x-ratelimit-remaining-tokens" to "$tokens",
        )
        answer("Hello.", *limits(60, 1000)); clean("hello")
        assertFalse(cleaner.allowsGuess("hello"))
        time += 30_000 // half of the minute's tokens are back
        assertTrue(cleaner.allowsGuess("hello"))
        answer("Hello.", *limits(49, 8000)); clean("hello")
        assertFalse(cleaner.allowsGuess("hello"))
    }

    @Test fun `a guess doesn't use up the second model either`() {
        fun left(requests: Int) = arrayOf("x-ratelimit-limit-requests" to "100", "x-ratelimit-remaining-requests" to "$requests")
        val said = "Can you pick up the kids from school today. Scratch that. I'll get them."
        fun guess() = runBlocking { cleaner.clean("key", said, emptyList(), Place(), guess = true) }
        answer("I'll get them.", *left(90)); answer("I'll get them.", *left(40))
        assertEquals("I'll get them.", guess())
        answer("I'll get them.", *left(89))
        assertNull(guess())
        assertEquals(3, server.requestCount)
        answer("I'll get them.", *left(88)); answer("I'll get them.", *left(39))
        assertEquals("I'll get them.", clean(said))
    }

    @Test fun `fields are described in words`() {
        fun field(type: Int, action: Int = 0, hint: String? = null) = EditorInfo().apply {
            packageName = "com.app"; inputType = type; imeOptions = action; hintText = hint
        }
        val text = InputType.TYPE_CLASS_TEXT
        assertEquals("com.app, search, one line, labelled \"Search mail\"", Place.describe(field(text, EditorInfo.IME_ACTION_SEARCH, "Search mail")))
        assertEquals("com.app, email address, one line", Place.describe(field(text or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)))
        assertEquals("com.app, several lines", Place.describe(field(text or InputType.TYPE_TEXT_FLAG_MULTI_LINE)))
        assertFalse(Place.of(field(InputType.TYPE_NULL), null).oneLine)
    }
}
