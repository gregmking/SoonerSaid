package com.gregmking.soonersaid

import android.util.Base64
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Against a stand-in for the service that keeps to its documented protocol. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class LiveTranscriberTest {
    private val vault = Vault { javax.crypto.KeyGenerator.getInstance("AES").generateKey() }
    private val server = MockWebServer()
    private val scope = CoroutineScope(Dispatchers.Default)
    private val connections = CopyOnWriteArrayList<Connection>()
    private val texts = CopyOnWriteArrayList<String>()
    private val refusals = CopyOnWriteArrayList<Int>()
    private val recording = Recording()
    private val live by lazy { LiveTranscriber(speech(*languages), recording, scope, { texts += it }, { refusals += it.code }).apply { begin("Dear Ana, ") } }

    /** One connection as the service sees it. [greeting] is what it says first. */
    private inner class Connection(val request: RecordedRequest, val greeting: List<JSONObject>) : WebSocketListener() {
        lateinit var socket: WebSocket
        val audio = ByteArrayOutputStream()
        val commits = CopyOnWriteArrayList<Int>()
        val previousText = CopyOnWriteArrayList<String>()
        var answer: ((Int) -> JSONObject?) = { null }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            socket = webSocket
            greeting.forEach { webSocket.send(it.toString()) }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val message = JSONObject(text)
            audio.write(Base64.decode(message.getString("audio_base_64"), Base64.NO_WRAP))
            message.optString("previous_text").takeIf(String::isNotEmpty)?.let(previousText::add)
            if (message.getBoolean("commit")) {
                commits += audio.size()
                answers(commits.size)?.let { webSocket.send(it.toString()) }
            }
        }
    }

    private var greetings: (Int) -> List<JSONObject> = { listOf(started("s$it")) }
    private var answers: (Int) -> JSONObject? = { null }

    private fun started(id: String) = JSONObject().put("message_type", "session_started").put("session_id", id).put("resume_token", "token-$id")
    private fun committed(segment: Int, text: String) =
        JSONObject().put("message_type", "committed_transcript").put("segment_index", segment).put("text", text)

    private var languages = arrayOf("en")
    private fun speech(vararg languages: String = arrayOf("en")) = Speech(OkHttpClient(), "key", languages.toList(), listOf("Siobhan"), server.url("").toString().trimEnd('/'))

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val connection = Connection(request, greetings(connections.size))
                connections += connection
                return MockResponse.Builder().webSocketUpgrade(connection).build()
            }
        }
        server.start()
    }

    @After fun stop() {
        live.close()
        server.close()
    }

    private fun until(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!condition()) {
            assertTrue("Waited too long until $what", System.currentTimeMillis() < end)
            Thread.sleep(5)
        }
    }

    /** Tenths of a second of sound. Each byte differs from its neighbors, so a gap or a repeat would show. */
    private fun speak(tenths: Int, level: Float = 0.1f) = repeat(tenths) {
        recording.add(ByteArray(BYTES_PER_SECOND / 10) { ((recording.size + it) * 31 / 7).toByte() })
        live.added(level)
    }

    @Test fun `sends everything, whenever the connection comes`() = runBlocking {
        answers = { committed(0, "Hello there.") }
        speak(3)
        live.open()
        speak(12)
        assertEquals("Hello there.", live.finish())
        val connection = connections.single()
        assertArrayEquals(recording.slice(0), connection.audio.toByteArray())
        assertEquals(listOf("Dear Ana, "), connection.previousText.toList())
        val url = connection.request.url
        assertEquals("true", url.queryParameter("no_verbatim"))
        assertEquals("Siobhan", url.queryParameter("keyterms"))
        assertNull(connection.request.headers["xi-session-id"])
    }

    @Test fun `goes on where the service left off after a drop`() = runBlocking {
        greetings = { n ->
            listOf(
                if (n == 0) started("a") else JSONObject().put("message_type", "session_resumed").put("session_id", "a")
                    .put("resume_token", "next").put("audio_position_seconds", 0.5),
            )
        }
        live.open()
        speak(10)
        until("the audio is there") { connections.isNotEmpty() && connections[0].audio.size() == recording.size }
        connections[0].socket.close(1001, null)
        speak(5)
        until("it is back") { connections.size == 2 && connections[1].audio.size() > 0 }
        answers = { committed(0, "All of it.") }
        assertEquals("All of it.", live.finish())
        assertEquals("a", connections[1].request.headers["xi-session-id"])
        assertEquals("token-a", connections[1].request.headers["xi-resume-token"])
        assertEquals("-1", connections[1].request.headers["xi-resume-last-segment-index"])
        assertArrayEquals(recording.slice(BYTES_PER_SECOND / 2), connections[1].audio.toByteArray())
        assertTrue(connections[1].previousText.isEmpty())
    }

    @Test(timeout = 60_000) fun `starts over after the last settled text when the service has forgotten`() = runBlocking {
        answers = { n -> committed(n - 1, if (connections.size == 1) "The first part." else "And the rest.") }
        live.open()
        speak(210)
        speak(4, level = 0f)
        until("the first part is settled") { live.settled.upTo > 0 }
        assertEquals(Settled("The first part.", 214 * BYTES_PER_SECOND / 10), live.settled)
        connections[0].socket.close(1001, null)
        speak(5)
        until("it is back") { connections.size == 2 }
        assertEquals("The first part. And the rest.", live.finish())
        assertArrayEquals(recording.slice(live.settled.upTo - BYTES_PER_SECOND / 2), connections[1].audio.toByteArray())
        assertEquals(listOf("Dear Ana, The first part.".takeLast(50)), connections[1].previousText.toList())
    }

    @Test(timeout = 60_000) fun `settles text in a pause, not between two words`() {
        live.open()
        speak(205)
        speak(3, level = 0f)
        speak(5)
        until("the audio is there") { connections.isNotEmpty() && connections[0].audio.size() == recording.size }
        assertEquals(0, connections[0].commits.size)
        speak(4, level = 0f)
        until("it is settled") { connections[0].commits.size == 1 }
        assertEquals(recording.size, connections[0].commits.single())
    }

    private fun partial(text: String, done: Double) =
        JSONObject().put("message_type", "partial_transcript").put("text", text).put("turn_probability", done)

    @Test fun `when the speaker seems done, the text is settled without waiting for the tap`() = runBlocking {
        answers = { n -> committed(n - 1, if (n == 1) "See you then." else "Bye.") }
        live.open()
        speak(20)
        until("it is connected") { connections.isNotEmpty() && connections[0].audio.size() == recording.size }
        speak(3, level = 0f)
        connections[0].socket.send(partial("See you", 0.3).toString())
        until("it is shown") { texts.lastOrNull() == "See you" }
        speak(3, level = 0f)
        assertEquals(0, connections[0].commits.size)
        connections[0].socket.send(partial("See you then", 0.95).toString())
        until("it is shown") { texts.last() == "See you then" }
        speak(1, level = 0f)
        until("it is settled") { live.settled.text == "See you then." }
        // Silence since: nothing is left to ask for.
        speak(5, level = 0f)
        assertEquals("See you then.", live.finish())
        assertEquals(1, connections[0].commits.size)
    }

    @Test fun `what is said after that is still waited for`() = runBlocking {
        answers = { n -> committed(n - 1, if (n == 1) "See you then." else "Bye.") }
        live.open()
        speak(20)
        speak(3, level = 0f)
        until("it is connected") { connections.isNotEmpty() && connections[0].audio.size() == recording.size }
        connections[0].socket.send(partial("See you then", 0.95).toString())
        until("it is shown") { texts.isNotEmpty() }
        speak(1, level = 0f)
        until("it is settled") { live.settled.text == "See you then." }
        speak(4)
        assertEquals("See you then. Bye.", live.finish())
    }

    @Test fun `silence needs no answer`() = runBlocking {
        speak(5, level = 0f)
        assertEquals("", live.finish())
    }

    @Test fun `a very short take is long enough to be settled`() = runBlocking {
        answers = { committed(0, "Yes.") }
        live.open()
        speak(1)
        assertEquals("Yes.", live.finish())
        assertEquals(BYTES_PER_SECOND * 3 / 10, connections[0].commits.single())
    }

    @Test fun `says so when the service refuses`() {
        greetings = { listOf(JSONObject().put("message_type", "quota_exceeded").put("error", "No credit left")) }
        live.open()
        speak(2)
        until("it is refused") { refusals.toList() == listOf(402) }
        assertTrue(runCatching { runBlocking { live.finish() } }.isFailure)
        assertEquals(1, connections.size)
    }

    @Test fun `an error in between loses nothing`() = runBlocking {
        greetings = { n -> if (n == 0) listOf(started("a")) else listOf(
            JSONObject().put("message_type", "session_resumed").put("session_id", "a").put("resume_token", "b").put("audio_position_seconds", 0),
        ) }
        live.open()
        speak(5)
        until("the audio is there") { connections.isNotEmpty() && connections[0].audio.size() == recording.size }
        connections[0].socket.send("""{"message_type":"commit_throttled"}""")
        connections[0].socket.close(1011, null)
        until("it is back") { connections.size == 2 }
        answers = { committed(0, "Still here.") }
        assertEquals("Still here.", live.finish())
        assertArrayEquals(recording.slice(0), connections[1].audio.toByteArray())
    }

    @Test fun `a soft last word is waited for`() = runBlocking {
        answers = { n -> committed(n - 1, if (n == 1) "See you then." else "Bye.") }
        live.open()
        speak(20)
        speak(3, level = 0f)
        until("it is connected") { connections.isNotEmpty() && connections[0].audio.size() == recording.size }
        connections[0].socket.send(partial("See you then", 0.95).toString())
        until("it is shown") { texts.isNotEmpty() }
        speak(1, level = 0f)
        until("it is settled") { live.settled.text == "See you then." }
        speak(3, level = 0.01f)
        assertEquals("See you then. Bye.", live.finish())
    }

    /** "See you then." is settled in a pause. What the service would make of anything after that is "Yeah." */
    private fun settleFirst() {
        answers = { n -> committed(n - 1, if (n == 1) "See you then." else "Yeah.") }
        live.open()
        speak(20)
        speak(3, level = 0.002f)
        until("it is connected") { connections.isNotEmpty() && connections[0].audio.size() == recording.size }
        connections[0].socket.send(partial("See you then", 0.95).toString())
        until("it is shown") { texts.isNotEmpty() }
        speak(1, level = 0.002f)
        until("it is settled") { live.settled.text == "See you then." }
    }

    @Test fun `a faint noise after the last word is not made into one`() = runBlocking {
        settleFirst()
        for (level in listOf(0.004f, 0.0025f, 0.0035f, 0.0055f, 0.0085f, 0.0065f, 0.008f)) speak(1, level) // as measured on a phone
        speak(1, level = 0.02f) // the tap
        assertEquals("See you then.", live.finish())
        assertEquals(1, connections[0].commits.size)
        // Nor when the recording is sent again.
        assertEquals(Settled("See you then.", recording.size), live.done)
    }

    @Test fun `a short last word right before the tap is kept`() = runBlocking {
        settleFirst()
        speak(3, level = 0.002f)
        speak(1, level = 0.05f)
        assertEquals("See you then. Yeah.", live.finish())
    }

    @Test fun `a last word the service heard is kept, however soft`() = runBlocking {
        settleFirst()
        speak(5, level = 0.003f)
        connections[0].socket.send(partial("Yeah", 0.5).toString())
        until("it is shown") { texts.last() == "See you then. Yeah" }
        assertTrue(live.done.upTo < recording.size)
        assertEquals("See you then. Yeah.", live.finish())
    }

    @Test(timeout = 60_000) fun `nothing is made of a long silence`() = runBlocking {
        settleFirst()
        speak(300, level = 0.002f)
        until("it is settled") { live.settled.upTo == recording.size }
        assertEquals("See you then.", live.finish())
    }

    @Test fun `text so far is shown with what is settled`() {
        live.open()
        speak(20)
        speak(3, 0f)
        until("it is connected") { connections.isNotEmpty() && connections[0].audio.size() == recording.size }
        connections[0].socket.send(partial("One", 0.95).toString())
        until("partial") { texts.lastOrNull() == "One" }
        speak(1, 0f)
        until("commit requested") { connections[0].commits.isNotEmpty() }
        connections[0].socket.send(committed(0, "One.").toString())
        connections[0].socket.send(committed(0, "One.").toString()) // again, after a resume
        connections[0].socket.send(JSONObject().put("message_type", "partial_transcript").put("text", "Two").toString())
        until("it is shown") { texts.lastOrNull() == "One. Two" }
    }

    @Test fun `the rest is sent in one piece, and once more if that fails`() = runBlocking {
        var requests = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                assertTrue(request.body!!.size in BYTES_PER_SECOND.toLong()..BYTES_PER_SECOND + 2_000L)
                return if (requests++ == 0) MockResponse.Builder().code(503).build() else MockResponse.Builder().body("""{"text":"The rest."}""").build()
            }
        }
        recording.add(ByteArray(3 * BYTES_PER_SECOND))
        val text = withTimeout(10_000) { transcribeRest(speech(), recording, Settled("The start.", 2 * BYTES_PER_SECOND)) }
        assertEquals("The start. The rest.", text)
        assertEquals(2, requests)
        // Nothing is left to send.
        assertEquals("All.", transcribeRest(speech(), recording, Settled("All.", recording.size)))
    }

    @Test fun `with several languages it follows a switch, or takes the first when that isn't allowed`() = runBlocking {
        languages = arrayOf("en", "es")
        greetings = { n -> listOf(if (n == 0) JSONObject().put("message_type", "invalid_request") else started("b")) }
        answers = { committed(0, "Hola there.") }
        live.open()
        speak(5)
        assertEquals("Hola there.", live.finish())
        val (first, second) = connections.map { it.request.url }
        assertEquals("true" to null, first.queryParameter("multilang_mode") to first.queryParameter("language_code"))
        assertEquals(listOf(null, "en", "es"), listOf("multilang_mode", "language_code", "secondary_languages").map(second::queryParameter))
    }

    /** Answers a request to either service by its path. */
    private fun serve(answer: (String) -> MockResponse) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = answer(request.url.encodedPath)
        }
    }

    @Test fun `Groq steps in when ElevenLabs won't`() = runBlocking {
        val asked = CopyOnWriteArrayList<String>()
        val segments = """{"segments":[{"text":" The rest."},{"text":" Thank you.","no_speech_prob":0.9,"avg_logprob":-1.4}]}"""
        serve { path ->
            asked += path
            if (path.startsWith("/groq")) MockResponse.Builder().body(segments).build() else MockResponse.Builder().code(402).build()
        }
        recording.add(ByteArray(3 * BYTES_PER_SECOND))
        val settled = Settled("The start.", BYTES_PER_SECOND)
        val groq = GroqSpeech("key", server.url("/groq").toString())
        val result = transcribe(speech(), groq, recording, settled)
        assertEquals("The start. The rest." to 402, result.text to (result.problem as HttpError).code)
        assertEquals(listOf("/v1/speech-to-text", "/groq/audio/transcriptions"), asked.toList())
        // When ElevenLabs has already said no, it isn't asked again.
        transcribe(speech(), groq, recording, settled, HttpError(402, okhttp3.Headers.headersOf()))
        assertEquals(3, asked.size)
    }

    @Test fun `Groq works out a language it doesn't know by that code`() = runBlocking {
        val asked = CopyOnWriteArrayList<Boolean>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val named = "name=\"language\"" in request.body!!.utf8()
                asked += named
                return if (named) MockResponse.Builder().code(400).build() else MockResponse.Builder().body("""{"text":"Hei."}""").build()
            }
        }
        recording.add(ByteArray(BYTES_PER_SECOND))
        val speech = Speech(OkHttpClient(), "key", listOf("nb"), emptyList())
        assertEquals("Hei.", GroqSpeech("key", server.url("/groq").toString()).transcribe(speech, recording, Settled()))
        assertEquals(listOf(true, false), asked.toList())
    }

    @Test fun `when neither can, the first one's reason is given`() = runBlocking {
        serve { path -> MockResponse.Builder().code(if (path.startsWith("/groq")) 429 else 401).build() }
        recording.add(ByteArray(BYTES_PER_SECOND))
        for (groq in listOf(GroqSpeech("key", server.url("/groq").toString()), null)) {
            val error = runCatching { transcribe(speech(), groq, recording, Settled()) }.exceptionOrNull()
            assertEquals(401, (error as HttpError).code)
        }
    }

    @Test fun `a wav file says what it holds`() {
        val file = okio.Buffer().also { Recording(ByteArray(BYTES_PER_SECOND) { 1 }).body(0, wav = true).writeTo(it) }.readByteArray()
        assertEquals(44 + BYTES_PER_SECOND, file.size)
        assertEquals("RIFF", String(file, 0, 4))
        assertEquals("data", String(file, 36, 4))
        assertEquals(SAMPLE_RATE, java.nio.ByteBuffer.wrap(file).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(24))
    }

    @Test fun `a recording survives in a file`() {
        val file = java.io.File.createTempFile("take", ".take").apply { delete() }
        assertNull(Recording.read(file, vault))
        repeat(400) { recording.add(ByteArray(3200) { byte -> byte.toByte() }) }
        recording.save(file, vault)
        assertArrayEquals(recording.slice(0), Recording.read(file, vault)!!.slice(0))
        file.delete()
    }

    @Test fun `unsolicited transcript cannot advance the recovery offset`() = runBlocking {
        live.open()
        speak(4)
        until("audio sent") { connections.isNotEmpty() && connections[0].audio.size() == recording.size }
        connections[0].socket.send(committed(0, "Unexpected").toString())
        until("reply") { texts.isNotEmpty() }
        assertEquals(Settled(), live.settled)
        assertTrue(runCatching { live.finish() }.exceptionOrNull() is java.io.IOException)
    }
}
