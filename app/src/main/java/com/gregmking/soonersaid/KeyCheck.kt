package com.gregmking.soonersaid

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request

/** Asks a service whether it knows a key, and whether the key may do what it's for. */
class KeyCheck(
    val service: String, private val url: String, private val header: String, private val prefix: String = "",
    /** Where speech is sent to, when keys can be kept from that. */
    private val speechUrl: String? = null,
) {
    enum class Answer { Works, Refused, NoSpeech }

    /** Null when it can't be told, such as without a connection. */
    suspend fun ask(key: String): Answer? = try {
        val known = ask(Request.Builder().url(url), key)
        if (known == Answer.Works && speechUrl != null) {
            // Without a recording there is nothing to transcribe or to charge for: only whether the key may is answered.
            val nothing = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("model_id", "scribe_v3").build()
            if (ask(Request.Builder().url(speechUrl).post(nothing), key, limited = Answer.NoSpeech) == Answer.NoSpeech) Answer.NoSpeech else known
        } else known
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        Answer.Refused // It has characters no key has.
    }

    /** Goes on with [key] after its screen is gone, or a key that was just pasted would be lost without a word. */
    fun finish(key: String, save: (String) -> Unit) = unfinished.launch { if (ask(key) == Answer.Works) save(key) }

    private suspend fun ask(request: Request.Builder, key: String, limited: Answer = Answer.Works): Answer? = try {
        http.newCall(request.header(header, prefix + key).build()).reply()
        Answer.Works
    } catch (e: HttpError) {
        when {
            // A key can be limited to some of what the service does. That it may not ask about the account is fine.
            "missing_permissions" in e.body -> limited
            e.code == 401 -> Answer.Refused
            else -> null
        }
    }

    companion object {
        private val unfinished by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
        private val http by lazy { OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).build() }
        val elevenLabs = KeyCheck("ElevenLabs", "$ELEVENLABS/v1/user", "xi-api-key", speechUrl = "$ELEVENLABS/v1/speech-to-text")
        val groq = KeyCheck("Groq", "https://api.groq.com/openai/v1/models", "Authorization", "Bearer ")
    }
}
