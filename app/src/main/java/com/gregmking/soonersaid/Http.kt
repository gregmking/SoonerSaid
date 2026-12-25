package com.gregmking.soonersaid

import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.Response

class HttpError(val code: Int, val headers: Headers, val body: String = "") : IOException("HTTP $code")

class Reply(val body: String, val headers: Headers)

/** The whole reply. Throws [HttpError] when the service refuses, and drops the request when the coroutine is cancelled. */
suspend fun Call.reply(): Reply = suspendCancellableCoroutine { waiting ->
    waiting.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (waiting.isActive) waiting.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            val result = runCatching {
                response.use {
                    if (it.body.source().request(1_048_577L)) throw IOException("Response too large")
                    val body = it.body.string()
                    if (!it.isSuccessful) throw HttpError(it.code, it.headers, body)
                    Reply(body, it.headers)
                }
            }
            if (waiting.isActive) result.fold({ waiting.resume(it) }, { waiting.resumeWithException(it) })
        }
    })
}
