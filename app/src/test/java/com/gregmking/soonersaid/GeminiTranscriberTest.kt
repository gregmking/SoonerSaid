package com.gregmking.soonersaid

import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.encodeUtf8
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class GeminiTranscriberTest {
    private val server = MockWebServer()
    private val frames = LinkedBlockingQueue<JSONObject>()
    private lateinit var peer: WebSocket
    private lateinit var live: GeminiTranscriber

    @Before fun setup() {
        server.start()
        live = GeminiTranscriber("test-key", server.url("/").toString())
    }

    private fun accept() {
        server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { peer = webSocket }
            override fun onMessage(webSocket: WebSocket, text: String) { frames.add(JSONObject(text)) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
        }).build())
    }

    @After fun stop() {
        live.close()
        server.close()
    }

    private fun frame() = checkNotNull(frames.poll(4, TimeUnit.SECONDS))
    private fun input() = frame().getJSONObject("realtimeInput")
    private fun acknowledge() {
        val setup = frame().getJSONObject("setup")
        assertEquals("models/gemini-transcribe-live-1", setup.getString("model"))
        assertTrue(setup.getJSONObject("realtimeInputConfig").getJSONObject("automaticActivityDetection").getBoolean("disabled"))
        assertEquals("TEXT", setup.getJSONObject("generationConfig").getJSONArray("responseModalities").getString(0))
        val config = setup.getJSONObject("inputAudioTranscription")
        assertEquals("SMART", config.getString("mode"))
        assertFalse(config.has("sourceText"))
        assertEquals(setOf("mode"), config.keys().asSequence().toSet())
        assertNull(frames.poll(100, TimeUnit.MILLISECONDS))
        peer.send("""{"setupComplete":{}}""".encodeUtf8())
    }

    @Test fun earlyStopPreservesEverySampleAndReplacesFinals() = runBlocking {
        accept()
        val bytes = ByteArray(6412) { it.toByte() }
        val recording = Recording()
        live.start(this, recording)
        recording.add(bytes)
        live.added()
        val result = async(kotlinx.coroutines.Dispatchers.IO) { live.finish() }
        acknowledge()
        val request = server.takeRequest()
        assertEquals("test-key", request.headers["x-goog-api-key"])
        assertTrue(input().has("activityStart"))
        val audio = ByteArrayOutputStream()
        repeat(3) {
            val chunk = input().getJSONObject("audio")
            assertEquals("audio/pcm;rate=16000", chunk.getString("mimeType"))
            audio.write(Base64.decode(chunk.getString("data"), Base64.NO_WRAP))
        }
        assertArrayEquals(bytes, audio.toByteArray())
        assertTrue(input().has("activityEnd"))
        peer.send("""{"serverContent":{"interimInputTranscription":{"text":"Interim"}}}""")
        peer.send("""{"serverContent":{"inputTranscription":{"text":"Meet Tuesday"}}}""")
        peer.send("""{"serverContent":{"inputTranscription":{"text":"Meet Wednesday."},"turnComplete":true}}""")
        assertEquals("Meet Wednesday.", result.await())
    }

    @Test fun verificationSendsNoAudio() = runBlocking {
        accept()
        val verified = async(kotlinx.coroutines.Dispatchers.IO) { live.verify() }
        acknowledge()
        verified.await()
        assertTrue(frames.isEmpty())
    }

    @Test fun replayRespectsEmptySmartFinal() = runBlocking {
        accept()
        val result = async(kotlinx.coroutines.Dispatchers.IO) { live.replay(Recording(ByteArray(80))) }
        acknowledge()
        assertTrue(input().has("activityStart"))
        assertTrue(input().has("audio"))
        assertTrue(input().has("activityEnd"))
        peer.send("""{"serverContent":{"inputTranscription":{"text":"Draft"}}}""")
        peer.send("""{"serverContent":{"inputTranscription":{},"generationComplete":true}}""")
        assertEquals("", result.await())
    }

    @Test fun rejectedHandshakeReportsAccessFailure() {
        server.enqueue(MockResponse.Builder().code(403).build())
        val error = assertThrows(GeminiError::class.java) { runBlocking { live.verify() } }
        assertEquals(Trouble.Key, Trouble.of(error))
    }

    @Test fun malformedFrameFailsWithoutDeliveringPartialText() = runBlocking {
        accept()
        live.start(this, Recording(ByteArray(20)))
        live.added()
        acknowledge()
        assertTrue(input().has("activityStart"))
        peer.send("""{"serverContent":{"interimInputTranscription":{"text":"Draft"}}}""")
        peer.send("{")
        try {
            live.finish()
            fail("Expected protocol error")
        } catch (e: IOException) {
            assertEquals(Trouble.Service, Trouble.of(e))
        }
    }

    @Test fun audioStreamsBeforeReleaseAndDrainsTheTail() = runBlocking {
        accept()
        val recording = Recording()
        live.start(this, recording)
        acknowledge()
        assertTrue(input().has("activityStart"))
        recording.add(ByteArray(3200) { 7 })
        live.added()
        assertTrue(input().has("audio"))
        recording.add(byteArrayOf(1, 2))
        val answer = async(kotlinx.coroutines.Dispatchers.IO) { live.finish() }
        assertEquals("AQI=", input().getJSONObject("audio").getString("data"))
        assertTrue(input().has("activityEnd"))
        peer.send("""{"serverContent":{"inputTranscription":{"text":"Done."}}}""")
        peer.send("""{"serverContent":{"generationComplete":true}}""")
        assertEquals("Done.", answer.await())
    }

    @Test fun cancellationBeforeSetupSendsNoAudio() = runBlocking {
        accept()
        live.start(this, Recording(ByteArray(3200)))
        live.added()
        assertTrue(frame().has("setup"))
        live.close()
        assertNull(frames.poll(200, TimeUnit.MILLISECONDS))
    }

    @Test fun aDeletedReplayStopsBeforeTheNextChunk() = runBlocking {
        accept()
        var sent = 0
        val answer = async(kotlinx.coroutines.Dispatchers.IO) {
            live.replay(Recording(ByteArray(9600))) { sent++ == 0 }
        }
        acknowledge()
        assertTrue(input().has("activityStart"))
        assertTrue(input().has("audio"))
        assertEquals("", answer.await())
        assertTrue(frames.isEmpty())
    }
}
