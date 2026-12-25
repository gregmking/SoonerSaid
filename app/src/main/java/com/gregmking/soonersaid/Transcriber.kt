package com.gregmking.soonersaid

import android.util.Base64
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONException
import org.json.JSONObject

const val ELEVENLABS = "https://api.elevenlabs.io"

/** What a transcript is made with, whichever way it is made. */
class Speech(
    val http: OkHttpClient, val apiKey: String,
    /** Those that may be spoken. With several, the speaker may switch in the middle of a sentence. */
    val languages: List<String>,
    val terms: List<String>, val base: String = ELEVENLABS,
)

/** Text that won't change anymore, and how far into the recording it reaches, in bytes. */
data class Settled(val text: String = "", val upTo: Int = 0) {
    fun and(more: String, upTo: Int) = Settled(text + Tidy.fit(more.trim(), text, ""), upTo)
}

/**
 * Sends a [recording] to ElevenLabs while it is being made, so that little is left to do at the end.
 *
 * The recording leads: whenever there is a connection, what the service hasn't had yet is sent. A connection that drops
 * is opened again and goes on where the service left off, or, when the service has forgotten, after the last settled text.
 *
 * Text is settled as soon as the service thinks the speaker is done, so that when they are, the last words are there.
 */
class LiveTranscriber(
    private val speech: Speech,
    private val recording: Recording,
    private val scope: CoroutineScope,
    /** All text so far, as it changes. */
    private val onText: (String) -> Unit,
    /** The key is wrong, or has no credit left. There is no use in going on. */
    private val onRefused: (HttpError) -> Unit,
) : WebSocketListener() {
    private val http = speech.http.newBuilder().pingInterval(5, TimeUnit.SECONDS).build()
    private val result = CompletableDeferred<String>()

    // The connection.
    private var socket: WebSocket? = null
    private var live = false
    private var closed = false
    /** Whether to follow a speaker who switches languages. */
    private var several = speech.languages.size > 1
    private var attempts = 0
    private var resume: Pair<String, String>? = null
    private var lastSegment = -1
    /** Where in the recording the service's session began. */
    private var sessionStart = 0
    private var firstChunk = true
    /** What is in the field before the cursor. Until that is known, nothing is sent. */
    private var textBefore: String? = null

    // Progress, in bytes of the recording.
    private var sent = 0
    private var waiting = false
    /** The places where the text is to be settled that haven't been answered, and how many of them have been sent. */
    private val commits = ArrayDeque<Commit>()
    private var commitsSent = 0
    private var lastCommit = 0
    private var finishing = false

    /** Of a stretch where nothing was [spoken], what the service makes of it is a guess, such as "Yeah." */
    private class Commit(val upTo: Int, val spoken: Boolean)

    // What is being heard.
    private val levels = VoiceLevels()
    private var quietChunks = 0
    /** Whether there has been any sound, or any words, that aren't on their way to being settled. */
    private var sound = false
    private var words = false
    private var seemsDone = false

    /** Whether there is anything to settle. The first stretch always counts: there is no voice yet to compare it with. */
    private val spoken get() = words || if (lastCommit == 0) sound else levels.spoken

    @get:Synchronized
    var settled = Settled()
        private set

    /** The same, but past an end in which nothing was said. */
    @get:Synchronized
    val done get() = if (commits.isEmpty() && settled.upTo > 0 && settled.upTo == lastCommit && !spoken) settled.copy(upTo = recording.size) else settled

    /** The connection can be opened before this, and sound recorded: it is sent once this is called. */
    @Synchronized
    fun begin(textBefore: String) {
        this.textBefore = textBefore
        send()
    }

    @Synchronized
    fun open() {
        if (closed) return
        // OkHttp wants an http address here and upgrades it.
        val url = "${speech.base}/v1/speech-to-text/realtime".toHttpUrl().newBuilder()
            .addQueryParameter("model_id", "scribe_v3_live")
            .addQueryParameter("audio_format", "pcm_$SAMPLE_RATE")
            .addQueryParameter("commit_strategy", "manual")
            .addQueryParameter("no_verbatim", "true") // leaves out "um" and the like, in any language
            .addQueryParameter("enable_session_resume", "true")
            .addQueryParameter("keepalive_interval_ms", "1000") // in a pause too, it says whether the speaker seems done
            .apply {
                if (several) {
                    addQueryParameter("multilang_mode", "true")
                } else {
                    speech.languages.firstOrNull()?.let { addQueryParameter("language_code", it) }
                    speech.languages.drop(1).forEach { addQueryParameter("secondary_languages", it) }
                }
                speech.terms.forEach { addQueryParameter("keyterms", it) }
            }
            .build()
        val request = Request.Builder().url(url).header("xi-api-key", speech.apiKey)
        resume?.let { (id, token) ->
            request.header("xi-session-id", id).header("xi-resume-token", token).header("xi-resume-last-segment-index", "$lastSegment")
        }
        socket = http.newWebSocket(request.build(), this)
    }

    /** Call after each addition to the recording. */
    @Synchronized
    fun added(level: Float) {
        if (finishing || closed) return
        quietChunks = levels.observe(level)
        if (level > 0f) sound = true
        val seconds = (recording.size - lastCommit) / BYTES_PER_SECOND
        val pause = quietChunks >= PAUSE && sound
        if (seconds >= 30 || pause && (seconds >= 20 || seconds >= 2 && seemsDone)) commit()
        send()
    }

    /** Waits for the last words. Throws when the connection failed or took too long; [settled] then says how far it got. */
    suspend fun finish(): String {
        synchronized(this) {
            finishing = true
            if (spoken) {
                // The service hangs up on a commit after less than 0.3 s of sound.
                val missing = lastCommit + BYTES_PER_SECOND * 3 / 10 - recording.size
                if (missing > 0) recording.pad(missing)
                commit()
                send()
            }
            completeIfDone()
        }
        return withTimeout(4_000) { result.await() }
    }

    @Synchronized
    fun close() {
        closed = true
        live = false
        socket?.cancel()
    }

    private fun commit() {
        val spoken = spoken
        lastCommit = recording.size
        commits.addLast(Commit(lastCommit, spoken))
        levels.next()
        sound = false
        words = false
        seemsDone = false
    }

    /** Sends what the service hasn't had, a second at a time. */
    @Synchronized
    private fun send() {
        val textBefore = textBefore ?: return
        while (live && !waiting) {
            val commit = commits.getOrNull(commitsSent)?.upTo
            val end = minOf(sent + BYTES_PER_SECOND, commit ?: recording.size)
            if (end == sent && commit != sent) return
            val message = JSONObject()
                .put("message_type", "input_audio_chunk")
                .put("audio_base_64", Base64.encodeToString(recording.slice(sent, end), Base64.NO_WRAP))
                .put("commit", commit == end)
                .put("sample_rate", SAMPLE_RATE)
            val context = textBefore + settled.text
            if (firstChunk && context.isNotBlank()) message.put("previous_text", context.takeLast(50))
            firstChunk = false
            if (socket?.send(message.toString()) != true) {
                socket?.cancel()
                dropped(IOException("Audio queue unavailable"))
                return
            }
            if (commit == end) commitsSent++
            val length = end - sent
            sent = end
            // Catching up goes at eight times the speed of speech: the service can't take it all at once.
            if (length == BYTES_PER_SECOND) {
                waiting = true
                scope.launch {
                    delay(125)
                    synchronized(this@LiveTranscriber) {
                        waiting = false
                        send()
                    }
                }
            }
        }
    }

    @Synchronized
    override fun onMessage(webSocket: WebSocket, text: String) {
        if (webSocket !== socket) return
        val message = try {
            JSONObject(text)
        } catch (_: JSONException) {
            return
        }
        when (val type = message.optString("message_type")) {
            "session_started" -> {
                adopt(message)
                lastSegment = -1
                sessionStart = settled.upTo
                firstChunk = true
                goOnFrom(sessionStart)
            }
            "session_resumed" -> {
                adopt(message)
                message.optJSONObject("last_committed_transcript")?.let(::settle)
                val position = (message.optDouble("audio_position_seconds", 0.0) * SAMPLE_RATE).roundToInt() * 2
                val from = (sessionStart + position).coerceIn(settled.upTo, recording.size)
                // Receipt of audio alone does not prove a final transcript was delivered.
                if (commits.firstOrNull()?.let { it.upTo <= from } == true) {
                    refused(IOException("Unconfirmed commit after resume"))
                    return
                }
                firstChunk = position == 0
                goOnFrom(from)
            }
            "partial_transcript" -> {
                attempts = 0
                val partial = message.optString("text")
                if (partial.isNotBlank()) {
                    // While a commit is unanswered, this is still about what came before it.
                    if (commits.isEmpty()) {
                        words = true
                        seemsDone = quietChunks >= 2 && message.optDouble("turn_probability", 0.0) >= DONE
                    }
                    onText(settled.and(partial, 0).text)
                }
            }
            "committed_transcript" -> {
                attempts = 0
                settle(message)
                onText(settled.text)
            }
            "auth_error" -> refused(HttpError(401, headersOf()))
            "quota_exceeded" -> refused(HttpError(402, headersOf()))
            "unaccepted_terms", "invalid_request" -> if (several && type == "invalid_request") {
                // It may not take that mode along with the rest. One main language is the next best.
                several = false
                resume = null
                live = false
                webSocket.cancel()
                open()
            } else refused(IOException(type))
            // After any other error the service hangs up, and the connection is opened again.
        }
    }

    private fun adopt(message: JSONObject) {
        val token = message.optString("resume_token")
        resume = if (token.isEmpty()) null else message.optString("session_id") to token
    }

    private fun goOnFrom(position: Int) {
        sent = position
        commitsSent = 0
        live = true
        send()
        completeIfDone()
    }

    private fun settle(message: JSONObject) {
        val segment = message.optInt("segment_index", lastSegment + 1)
        if (segment <= lastSegment) return
        if (commits.isEmpty() || lastSegment >= 0 && segment != lastSegment + 1) {
            refused(IOException("Unmatched transcript segment"))
            return
        }
        lastSegment = segment
        val commit = commits.removeFirst()
        settled = settled.and(if (commit.spoken) message.optString("text") else "", commit.upTo)
        commitsSent = maxOf(0, commitsSent - 1)
        completeIfDone()
    }

    private fun completeIfDone() {
        if (finishing && commits.isEmpty()) result.complete(settled.text)
    }

    private fun refused(error: IOException) {
        if (closed || result.isCompleted) return
        result.completeExceptionally(error)
        live = false
        // Anything else may still go well in one piece at the end.
        if (!finishing && error is HttpError && error.code in listOf(401, 402, 403)) onRefused(error)
    }

    @Synchronized
    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        if (webSocket !== socket) return
        val code = response?.code
        if (code != null && code in 400..499 && code != 408 && code != 429) refused(HttpError(code, response.headers)) else dropped(t)
    }

    @Synchronized
    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        webSocket.close(1000, null)
        if (webSocket === socket) dropped(IOException("Closed: $code $reason"))
    }

    private fun dropped(cause: Throwable) {
        live = false
        socket = null
        if (closed || result.isCompleted) return
        if (++attempts > MAX_ATTEMPTS) {
            // The take goes on without it: the recording is sent in one piece at the end.
            result.completeExceptionally(IOException(cause.message, cause))
            return
        }
        scope.launch {
            delay((200L shl (attempts - 1)) + kotlin.random.Random.nextLong(100))
            open()
        }
    }

    private companion object {
        /** Tenths of a second. */
        const val PAUSE = 4
        const val MAX_ATTEMPTS = 6
        /** How sure the service has to be that the speaker is done. This is also what it goes by itself. */
        const val DONE = 0.9
    }
}

/** The second chance, for when the live connection failed: what it hadn't settled, in one request. */
suspend fun transcribeRest(speech: Speech, recording: Recording, settled: Settled): String {
    val length = recording.size - settled.upTo
    // The service takes nothing shorter than a tenth of a second.
    if (length < BYTES_PER_SECOND / 10) return settled.text
    val body = MultipartBody.Builder().setType(MultipartBody.FORM)
        .addFormDataPart("model_id", "scribe_v3")
        .addFormDataPart("file_format", "pcm_s16le_16")
        .addFormDataPart("tag_audio_events", "false")
        .addFormDataPart("no_verbatim", "true")
        .apply {
            speech.languages.firstOrNull()?.let { addFormDataPart("language_code", it) }
            speech.languages.drop(1).forEach { addFormDataPart("secondary_language_codes", it) }
            speech.terms.forEach { addFormDataPart("keyterms", it) }
        }
        .addFormDataPart("file", "take.pcm", recording.body(settled.upTo))
        .build()
    val request = Request.Builder().url("${speech.base}/v1/speech-to-text").header("xi-api-key", speech.apiKey).post(body).build()
    // Enough for a slow connection, about 100 kB a second.
    val http = speech.http.newBuilder().callTimeout(15_000L + length / 100, TimeUnit.MILLISECONDS).build()
    val reply = try {
        http.newCall(request).reply()
    } catch (e: IOException) {
        if (e is HttpError && e.code < 500) throw e
        delay(1_000)
        http.newCall(request).reply()
    }
    return try {
        settled.and(JSONObject(reply.body).getString("text"), recording.size).text
    } catch (e: JSONException) {
        throw IOException(e)
    }
}
