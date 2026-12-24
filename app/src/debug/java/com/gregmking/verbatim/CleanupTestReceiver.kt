package com.gregmking.verbatim

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import kotlin.concurrent.thread
import okhttp3.OkHttpClient

/**
 * Debug builds only: runs sample phrases through the cleanup model with the key saved in the app, and logs the answers.
 * adb shell am broadcast -n com.gregmking.verbatim.debug/com.gregmking.verbatim.CleanupTestReceiver --es text BASE64
 * where BASE64 is the phrases, one per line.
 */
class CleanupTestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val phrases = String(Base64.decode(intent.getStringExtra("text") ?: return, Base64.DEFAULT)).lines().filter(String::isNotBlank)
        val cleaner = Cleaner(http, Settings(context).groqKey)
        val model = intent.getStringExtra("model") ?: Cleaner.MODEL
        val pending = goAsync()
        thread {
            for (phrase in phrases) {
                val started = SystemClock.elapsedRealtime()
                val result = runCatching { cleaner.ask(phrase, emptyList(), model) }
                val took = SystemClock.elapsedRealtime() - started
                val verdict = result.getOrNull()?.let { if (Faithful.saysTheSame(phrase, it)) "kept" else "REFUSED" } ?: "FAILED"
                Log.i("VerbatimTest", "$verdict in $took ms\n${result.getOrElse { it.toString() }}")
            }
            Log.i("VerbatimTest", "END")
            pending.finish()
        }
    }

    private companion object {
        val http = OkHttpClient()
    }
}
