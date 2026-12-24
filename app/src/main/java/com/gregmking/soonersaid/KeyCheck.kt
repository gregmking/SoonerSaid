package com.gregmking.soonersaid

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

/** Asks a service whether it knows a key. */
class KeyCheck(val service: String, private val url: String, private val header: String, private val prefix: String = "") {
    /** Null when it can't be told, such as without a connection. */
    suspend fun works(key: String): Boolean? = try {
        val request = Request.Builder().url(url).header(header, prefix + key).build()
        http.newCall(request).reply()
        true
    } catch (e: HttpError) {
        when {
            // A key can be limited to speech to text. It's a good one, though it may not ask about the account.
            "missing_permissions" in e.body -> true
            e.code == 401 -> false
            else -> null
        }
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        false // It has characters no key has.
    }

    companion object {
        private val http by lazy { OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).build() }
        val elevenLabs = KeyCheck("ElevenLabs", "$ELEVENLABS/v1/user", "xi-api-key")
        val groq = KeyCheck("Groq", "https://api.groq.com/openai/v1/models", "Authorization", "Bearer ")
    }
}
