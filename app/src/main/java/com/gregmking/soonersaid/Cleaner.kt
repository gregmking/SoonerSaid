package com.gregmking.soonersaid

import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Turns a transcript into clean text, with a model on Groq. How it does that is written in assets/cleanup.txt, not here:
 * tools/evaluate.py tries that file on real cases. [Sense] has the last word on what comes back. When it has doubts, the
 * second model is asked too: two that leave out the same did so because the speaker took it back.
 */
class Cleaner(
    private val http: OkHttpClient,
    private val prompt: String,
    private val base: String = "https://api.groq.com/openai/v1",
    now: () -> Long = SystemClock::elapsedRealtime,
    /** Told the key, the model and what is left of its requests, whenever the service says so. */
    private val onRequests: (String, String, Requests) -> Unit = { _, _, _ -> },
) {
    /** Best first. Each has limits of its own, so the second steps in when the first has run out. */
    private val models = MODELS.map { it to Budget(now) }

    @Volatile private var refusedKey: String? = null

    /** Whether the service didn't accept [apiKey] the last time. */
    fun refused(apiKey: String) = refusedKey == apiKey

    /** Opens the connection while the user is still talking, so the first request doesn't wait for it. */
    fun warmUp(apiKey: String) {
        val request = Request.Builder().url("$base/models").header("Authorization", "Bearer $apiKey").build()
        http.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = Unit
            override fun onResponse(call: Call, response: Response) = response.close()
        })
    }

    fun allowsGuess(text: String) = models.first().second.allowsGuess(text)

    /** The text as it should be typed, or null when no model gave a usable answer. For a [guess], [allowsGuess] is asked first. */
    suspend fun clean(apiKey: String, transcript: String, terms: List<String>, place: Place, guess: Boolean = false): String? {
        val started = SystemClock.elapsedRealtime()
        var doubtful: String? = null
        for ((model, budget) in models) {
            if (!budget.open || guess && !budget.allowsGuess(transcript)) continue
            val answer = try {
                ask(apiKey, model, budget, transcript, terms, place)
            } catch (e: HttpError) {
                Log.w(TAG, "Cleanup refused by $model: ${e.message}")
                if (e.code == 401 || e.code == 403) {
                    refusedKey = apiKey
                    return null
                }
                val rest = budget.close(e.headers)
                val time = System.currentTimeMillis()
                if (e.code == 429) Requests.read(e.headers, time, closedUntil = time + rest)?.let { onRequests(apiKey, model, it) }
                continue
            } catch (e: Unusable) {
                Log.w(TAG, "No use in the answer of $model: ${e.message}")
                continue
            } catch (e: InterruptedIOException) {
                Log.w(TAG, "$model took too long")
                continue
            } catch (e: IOException) {
                Log.w(TAG, "Cleanup skipped: ${e.message}")
                return null
            } catch (_: JSONException) {
                Log.w(TAG, "Unreadable reply from $model")
                continue
            }
            val verdict = Sense.check(transcript, answer, terms)
            // Then the first answer it is: that is the better model's.
            val agreed = doubtful?.takeIf { verdict == Sense.Verdict.Doubtful && Sense.agree(it, answer) }
            if (verdict != Sense.Verdict.Fine && agreed == null) {
                Log.i(TAG, "The answer of $model is $verdict")
                if (verdict == Sense.Verdict.Doubtful && doubtful == null) doubtful = answer
                continue
            }
            Log.i(TAG, "Cleanup took ${SystemClock.elapsedRealtime() - started} ms")
            val text = agreed ?: answer
            return if (place.oneLine) text.replace(Regex("\\s*\\n\\s*"), " ").trim() else text
        }
        return null
    }

    private suspend fun ask(apiKey: String, model: String, budget: Budget, transcript: String, terms: List<String>, place: Place): String {
        val body = JSONObject()
            .put("model", model)
            .put("reasoning_effort", if (model == MODELS.first()) "medium" else "low") // the second gets lost in thought
            // Room for the text and the thinking. By default a long dictation would be cut off.
            .put("max_completion_tokens", 2_048 + transcript.length)
            .put("include_reasoning", false)
            .put("temperature", 0)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", prompt))
                    .put(JSONObject().put("role", "user").put("content", message(transcript, terms, place))),
            )
        val request = Request.Builder().url("$base/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val limit = 3_000L + 2 * transcript.length
        val reply = http.newBuilder().callTimeout(limit, TimeUnit.MILLISECONDS).build().newCall(request).reply()
        refusedKey = null
        budget.read(reply.headers)
        Requests.read(reply.headers, System.currentTimeMillis())?.let { onRequests(apiKey, model, it) }
        val choice = JSONObject(reply.body).getJSONArray("choices").getJSONObject(0)
        // Half an answer would lose the rest of what was said.
        if (choice.optString("finish_reason") == "length") throw Unusable("it was cut off")
        return plain(choice.getJSONObject("message").getString("content")).trim(' ')
    }

    private class Unusable(message: String) : IOException(message)

    companion object {
        private const val TAG = "SoonerSaid"
        val MODELS = listOf("openai/gpt-oss-120b", "openai/gpt-oss-20b")

        fun prompt(context: Context) = context.assets.open("cleanup.txt").bufferedReader().use { it.readText().trim() }

        /** These models like typesetters' spaces and hyphens, which look right but can't be searched for or dialed. */
        private fun plain(text: String) = text.replace('\u202F', ' ').replace('\u00A0', ' ').replace('\u2011', '-')

        /** What the model is asked, after the instructions. The reminder keeps it from answering. tools/evaluate.py sends the same. */
        fun message(transcript: String, terms: List<String>, place: Place) = listOf(
            "words" to terms.joinToString(", "), "field" to place.field, "before" to place.before, "after" to place.after,
            "transcript" to transcript,
        ).filter { it.second.isNotBlank() }.joinToString("\n", postfix = "\n\nWrite down the transcript: their own words, cleaned up.") { (tag, text) -> "<$tag>$text</$tag>" }
    }
}
