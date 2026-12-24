package com.gregmking.soonersaid

import java.io.IOException
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONException
import org.json.JSONObject

/** A transcript, and whether the backup made it. */
class Transcript(val text: String, val byBackup: Boolean = false)

/**
 * What [settled] doesn't have yet, from ElevenLabs, or from Groq when ElevenLabs won't or can't. Without a connection
 * there is no use in asking the second. [refusal] is what ElevenLabs has already said about this recording.
 */
suspend fun transcribe(speech: Speech, backup: GroqSpeech?, recording: Recording, settled: Settled, refusal: HttpError? = null): Transcript = try {
    if (refusal != null && backup != null) throw refusal
    Transcript(transcribeRest(speech, recording, settled))
} catch (e: IOException) {
    if (backup == null || e !is HttpError && e !is InterruptedIOException) throw e
    try {
        Transcript(backup.transcribe(speech, recording, settled), byBackup = true)
    } catch (_: IOException) {
        throw e // What is wrong with the first is what the user has to know.
    }
}

/** Whisper on Groq, with the key that is there for cleaning up. */
class GroqSpeech(private val apiKey: String, private val base: String = "https://api.groq.com/openai/v1") {
    suspend fun transcribe(speech: Speech, recording: Recording, settled: Settled): String {
        val pcm = recording.slice(settled.upTo)
        if (pcm.size < BYTES_PER_SECOND / 10) return settled.text
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model", "whisper-large-v3-turbo")
            .addFormDataPart("response_format", "verbose_json")
            .addFormDataPart("temperature", "0")
            .apply {
                speech.languages.singleOrNull()?.let { addFormDataPart("language", it) }
                // It takes 224 tokens of these.
                val terms = speech.terms.joinToString(", ").take(500)
                if (terms.isNotEmpty()) addFormDataPart("prompt", terms)
            }
            .addFormDataPart("file", "take.wav", wav(pcm).toRequestBody("audio/wav".toMediaType()))
            .build()
        val request = Request.Builder().url("$base/audio/transcriptions").header("Authorization", "Bearer $apiKey").post(body).build()
        val http = speech.http.newBuilder().callTimeout(15_000L + pcm.size / 100, TimeUnit.MILLISECONDS).build()
        val reply = http.newCall(request).reply()
        return try {
            settled.and(heard(JSONObject(reply.body)), recording.size).text
        } catch (e: JSONException) {
            throw IOException(e)
        }
    }

    /** Whisper makes up a few words when no one speaks, but says that it doubts them. The limits are its makers' own. */
    private fun heard(reply: JSONObject): String {
        val segments = reply.optJSONArray("segments") ?: return reply.getString("text")
        return (0 until segments.length()).map(segments::getJSONObject)
            .filterNot { it.optDouble("no_speech_prob", 0.0) > 0.6 && it.optDouble("avg_logprob", 0.0) < -1 }
            .joinToString("") { it.getString("text") }
    }
}

/** Sound as it is recorded, with the header that makes it a file others can read. */
fun wav(pcm: ByteArray): ByteArray = ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN)
    .put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVEfmt ".toByteArray()).putInt(16)
    .putShort(1).putShort(1).putInt(SAMPLE_RATE).putInt(BYTES_PER_SECOND).putShort(2).putShort(16)
    .put("data".toByteArray()).putInt(pcm.size).put(pcm).array()
