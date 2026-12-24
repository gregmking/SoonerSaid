package com.gregmking.soonersaid

import android.util.Base64
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONException
import org.json.JSONObject

/** One take, sent to ElevenLabs while it is being spoken so that little is left to do at the end. */
class LiveTranscriber(
    private val http: OkHttpClient,
    private val apiKey: String,
    private val language: String,
    private val terms: List<String>,
    private val textBefore: String,
    private val onPartial: (String) -> Unit,
) : WebSocketListener() {
    private var socket: WebSocket? = null
    private var first = true
    private var bytesSinceCommit = 0
    private var commitsSent = 0
    private var commitsAnswered = 0
    private var finishing = false
    private val committed = StringBuilder()
    private val result = CompletableDeferred<String>()

    fun open() {
        // OkHttp wants an http address here and upgrades it.
        val url = "https://api.elevenlabs.io/v1/speech-to-text/realtime".toHttpUrl().newBuilder()
            .addQueryParameter("model_id", "scribe_v3_live")
            .addQueryParameter("audio_format", "pcm_$SAMPLE_RATE")
            .addQueryParameter("commit_strategy", "manual")
            .apply {
                if (language.isNotEmpty()) addQueryParameter("language_code", language)
                terms.forEach { addQueryParameter("keyterms", it) }
            }
            .build()
        val request = Request.Builder().url(url).header("xi-api-key", apiKey).build()
        // Audio sent before the connection is up waits in OkHttp's queue.
        synchronized(this) { socket = http.newWebSocket(request, this) }
    }

    /** Called from the recorder's thread. */
    @Synchronized
    fun send(pcm: ByteArray, level: Float) {
        bytesSinceCommit += pcm.size
        // The service settles text by itself at about 36 s. Doing it earlier, in a pause, avoids a cut inside a word
        // and keeps count of what is still to come.
        val seconds = bytesSinceCommit / BYTES_PER_SECOND
        sendChunk(pcm, commit = seconds >= 30 || (seconds >= 20 && level < QUIET))
    }

    /** Waits for the last words. Throws when the live connection failed or took too long. */
    suspend fun finish(): String {
        synchronized(this) {
            finishing = true
            sendChunk(ByteArray(0), commit = true)
        }
        return withTimeout(5_000) { result.await() }
    }

    fun close() {
        synchronized(this) { socket }?.cancel()
    }

    private fun sendChunk(pcm: ByteArray, commit: Boolean) {
        val message = JSONObject()
            .put("message_type", "input_audio_chunk")
            .put("audio_base_64", Base64.encodeToString(pcm, Base64.NO_WRAP))
            .put("commit", commit)
            .put("sample_rate", SAMPLE_RATE)
        if (first && textBefore.isNotBlank()) message.put("previous_text", textBefore.takeLast(50))
        first = false
        if (commit) {
            commitsSent++
            bytesSinceCommit = 0
        }
        socket?.send(message.toString())
    }

    override fun onMessage(webSocket: WebSocket, text: String) {
        val message = try {
            JSONObject(text)
        } catch (_: JSONException) {
            return
        }
        when (val type = message.optString("message_type")) {
            "partial_transcript" -> {
                val partial = message.optString("text")
                if (partial.isNotBlank()) onPartial(synchronized(this) { join(committed.toString(), partial) })
            }
            "committed_transcript" -> answered(message.optString("text"))
            // Nothing was said since the last commit.
            "insufficient_audio_activity", "commit_throttled" -> answered("")
            else -> if (message.has("error")) {
                result.completeExceptionally(IOException("$type: ${message.optString("error")}"))
            }
        }
    }

    private fun answered(text: String) = synchronized(this) {
        commitsAnswered++
        val all = join(committed.toString(), text)
        committed.setLength(0)
        committed.append(all)
        if (finishing && commitsAnswered >= commitsSent) result.complete(all)
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        result.completeExceptionally(IOException(response?.let { "HTTP ${it.code}" } ?: t.message, t))
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        result.completeExceptionally(IOException("Closed: $code $reason"))
        webSocket.close(1000, null)
    }

    private fun join(a: String, b: String) = listOf(a.trim(), b.trim()).filter(String::isNotEmpty).joinToString(" ")

    companion object {
        const val QUIET = 0.01f
    }
}

/** The second chance: the whole recording in one request, for when the live connection dropped. */
suspend fun transcribeRecording(
    http: OkHttpClient, apiKey: String, language: String, terms: List<String>, pcm: ByteArray,
): String = withContext(Dispatchers.IO) {
    val body = MultipartBody.Builder().setType(MultipartBody.FORM)
        .addFormDataPart("model_id", "scribe_v3")
        .addFormDataPart("file_format", "pcm_s16le_16")
        .addFormDataPart("tag_audio_events", "false")
        .apply {
            if (language.isNotEmpty()) addFormDataPart("language_code", language)
            terms.forEach { addFormDataPart("keyterms", it) }
        }
        .addFormDataPart("file", "take.pcm", pcm.toRequestBody("application/octet-stream".toMediaType()))
        .build()
    val request = Request.Builder().url("https://api.elevenlabs.io/v1/speech-to-text")
        .header("xi-api-key", apiKey).post(body).build()
    http.newCall(request).execute().use { response ->
        val text = response.body.string()
        if (!response.isSuccessful) throw HttpError(response.code)
        try {
            JSONObject(text).getString("text").trim()
        } catch (e: JSONException) {
            throw IOException(e)
        }
    }
}

class HttpError(val code: Int) : IOException("HTTP $code")
