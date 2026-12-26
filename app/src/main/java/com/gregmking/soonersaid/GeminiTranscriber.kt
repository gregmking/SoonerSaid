package com.gregmking.soonersaid

import android.util.Base64
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal class GeminiError(val code: Int) : IOException("Gemini status $code")

/** One SMART turn. No text from an editor or another session is sent to Gemini. */
internal class GeminiTranscriber(
    private val key: String,
    private val endpoint: String = ENDPOINT,
    private val timing: (String) -> Unit = {},
) {
    private val ready = CompletableDeferred<Unit>()
    private val result = CompletableDeferred<String>()
    private val updates = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var socket: WebSocket? = null
    @Volatile private var closed = false
    private var writer: Job? = null
    @Volatile private var ending = false

    private fun fail(error: IOException) {
        ready.completeExceptionally(error)
        result.completeExceptionally(error)
        updates.close()
    }

    private val listener = object : WebSocketListener() {
        private var finalText: String? = null

        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (closed) return webSocket.cancel()
            val setup = JSONObject()
                .put("model", "models/gemini-transcribe-live-1")
                .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("TEXT")))
                .put("realtimeInputConfig", JSONObject().put("automaticActivityDetection", JSONObject().put("disabled", true)))
                .put("inputAudioTranscription", JSONObject().put("mode", "SMART"))
            if (!webSocket.send(JSONObject().put("setup", setup).toString())) fail(IOException())
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = onMessage(webSocket, bytes.utf8())

        override fun onMessage(webSocket: WebSocket, text: String) {
            try {
                val message = JSONObject(text)
                message.optJSONObject("error")?.let { return fail(GeminiError(it.optInt("code", 500))) }
                if (message.has("setupComplete")) ready.complete(Unit)
                val content = message.optJSONObject("serverContent") ?: return
                if (content.optBoolean("interrupted") || content.optString("turnCompleteReason") == "MAX_TOKENS") {
                    return fail(GeminiError(422))
                }
                // Each SMART final replaces the entire document. Interim text is never delivered.
                content.optJSONObject("inputTranscription")?.let {
                    finalText = if (it.isNull("text")) "" else it.getString("text")
                }
                if (ending && (content.optBoolean("turnComplete") || content.optBoolean("generationComplete"))) {
                    val final = finalText ?: return fail(GeminiError(502))
                    result.complete(final.trim())
                }
            } catch (_: JSONException) {
                fail(GeminiError(502))
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            fail(response?.let { GeminiError(it.code) } ?: IOException())
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            fail(when (code) {
                1008 -> GeminiError(403)
                1013 -> GeminiError(429)
                else -> IOException()
            })
        }
    }

    private suspend fun connect(): WebSocket {
        if (!validKey(key)) throw GeminiError(401)
        val request = Request.Builder().url(endpoint).header("x-goog-api-key", key).build()
        val ws = client.newWebSocket(request, listener)
        socket = ws
        if (closed) {
            ws.cancel()
            throw IOException()
        }
        withTimeoutOrNull(10_000) { ready.await() } ?: throw InterruptedIOException()
        timing("ready")
        return ws
    }

    /** Verify access to this model without sending microphone audio. */
    suspend fun verify() {
        try {
            connect()
        } finally {
            close()
        }
    }

    /** Signals only. Audio stays in Recording even when connection setup is slow. */
    fun added() { updates.trySend(Unit) }

    fun start(scope: CoroutineScope, recording: Recording) {
        writer = scope.launch(Dispatchers.IO) {
            try {
                val ws = connect()
                ws.input("activityStart")
                var offset = 0
                for (signal in updates) {
                    offset = ws.sendThrough(recording, offset, recording.size)
                }
                if (!result.isCompleted) {
                    ws.sendThrough(recording, offset, recording.size)
                    ending = true
                    ws.input("activityEnd")
                    timing("sent")
                }
            } catch (e: IOException) {
                fail(e)
            }
        }
    }

    private fun WebSocket.input(name: String, payload: JSONObject = JSONObject()) {
        val frame = JSONObject().put("realtimeInput", JSONObject().put(name, payload))
        if (queueSize() > 256 * 1024 || !send(frame.toString())) throw IOException()
    }

    private fun WebSocket.sendThrough(recording: Recording, start: Int, end: Int): Int {
        for (i in start until end step CHUNK) {
            val data = recording.slice(i, minOf(i + CHUNK, end))
            input("audio", JSONObject().put("mimeType", "audio/pcm;rate=16000")
                .put("data", Base64.encodeToString(data, Base64.NO_WRAP)))
        }
        return end
    }

    suspend fun finish(): String {
        updates.close()
        return try {
            awaitResult()
        } finally {
            close()
        }
    }

    /** A saved recording gets a fresh turn, paced like the microphone. */
    suspend fun replay(recording: Recording, pending: () -> Boolean = { true }): String = withContext(Dispatchers.IO) {
        try {
            val ws = connect()
            ws.input("activityStart")
            val started = System.nanoTime()
            for (offset in 0 until recording.size step CHUNK) {
                if (!pending()) return@withContext ""
                if (result.isCompleted) return@withContext result.await()
                ws.sendThrough(recording, offset, minOf(offset + CHUNK, recording.size))
                val elapsed = (System.nanoTime() - started) / 1_000_000
                delay(minOf(offset + CHUNK, recording.size) * 1000L / BYTES_PER_SECOND - elapsed)
            }
            ending = true
            ws.input("activityEnd")
            awaitResult()
        } finally {
            close()
        }
    }

    private suspend fun awaitResult() = withTimeoutOrNull(15_000) { result.await() } ?: throw InterruptedIOException()

    fun close() {
        if (closed) return
        closed = true
        writer?.cancel()
        updates.close()
        if (ready.isCompleted && (result.isCompleted || writer == null)) socket?.close(1000, null) else socket?.cancel()
    }

    companion object {
        const val ENDPOINT = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        private const val CHUNK = BYTES_PER_SECOND / 10
        private val client = OkHttpClient.Builder()
            .followRedirects(false)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }
}
