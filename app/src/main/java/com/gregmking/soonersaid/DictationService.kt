package com.gregmking.soonersaid

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.SystemClock
import android.text.InputType
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient

/** Puts the button on whichever keyboard is open, and types the finished text through its own input connection. */
class DictationService : AccessibilityService() {
    private enum class State { Idle, Starting, Listening, Finishing, Failed }

    /** The field a take was started in, and the text around its cursor (null where the app doesn't tell). */
    private class Target(val generation: Int, val packageName: String?, val fieldId: Int, val around: Pair<String, String>?, val place: Place)

    private inner class Take(val target: Deferred<Target>, val recording: Recording = Recording()) {
        private val terms = settings.dictionary
        val speech get() = Speech(http, settings.elevenLabsKey, settings.language, terms)
        var loudest = 0f
        /** The microphone gave out before the user was done. */
        var cutShort = false
        /** Why the service won't have this take. */
        var refusal: HttpError? = null

        /** Null without a key: then the transcript is typed as it comes. */
        private val ahead = settings.groqKey.takeIf(String::isNotEmpty)?.let { FormatAhead(scope, cleaner::allowsGuess, ::clean) }
        private var heard = ""
        private var quietChunks = 0
        private var pause: Job? = null

        val live = LiveTranscriber(
            speech, recording, scope,
            onText = { text -> whileListening { heard(text) } },
            onRefused = { error ->
                scope.launch {
                    refusal = error
                    if (take === this@Take && state == State.Listening) stopRefused()
                }
            },
        )
        val recorder = Recorder(
            onChunk = { pcm, level ->
                recording.add(pcm)
                live.added(level)
                whileListening {
                    loudest = maxOf(loudest, level)
                    quietChunks = if (level < loudest * 0.15f) quietChunks + 1 else 0
                    bar.level(level)
                    if (recording.seconds >= MAX_SECONDS) finish()
                }
            },
            onLost = {
                whileListening {
                    cutShort = true
                    finish()
                }
            },
        )

        private fun whileListening(then: () -> Unit) {
            scope.launch { if (take === this@Take && state == State.Listening) then() }
        }

        private fun heard(partial: String) {
            if (ahead == null || partial == heard) return
            heard = partial
            pause?.cancel()
            pause = scope.launch {
                // Half a second without a new word or a sound.
                delay(300)
                while (quietChunks < 5) delay(50)
                formatAhead()
            }
        }

        /** Also called on the tap that ends the take: often every word has been heard by then. */
        fun formatAhead() {
            pause?.cancel()
            if (ahead != null) scope.launch { ahead.begin(heard, target.await().place) }
        }

        /** Whether nothing has been said for a moment. */
        val quiet get() = quietChunks >= 3

        /** [text] as it should be typed at [place], or as it is when it can't be cleaned up. */
        suspend fun cleanedUp(text: String, place: Place): String {
            if (ahead == null || text.isBlank()) return text
            val ready = ahead.result(text, place)
            Log.i(TAG, if (ready != null) "Cleaned up ahead" else "Cleaning up now")
            return ready ?: clean(text, place) ?: text
        }

        private suspend fun clean(text: String, place: Place) = cleaner.clean(settings.groqKey, text, terms, place)

        fun close() {
            pause?.cancel()
            ahead?.cancel()
            target.cancel()
            live.close()
            recorder.stop()
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()
    private val cleaner by lazy { Cleaner(http, Cleaner.prompt(this), onRequests = settings::setRequests) }
    /** A recording that couldn't be sent, until it can or is dismissed. */
    private val unsent by lazy { File(noBackupFilesDir, "unsent.pcm") }
    private lateinit var settings: Settings
    private lateinit var bar: KeyboardBar

    private var state = State.Idle
    private var take: Take? = null
    private var work: Job? = null
    private var recheck: Job? = null
    private var generation = 0
    private var field: EditorInfo? = null

    override fun onServiceConnected() {
        settings = Settings(this)
        bar = KeyboardBar(this, settings).apply {
            onMain = ::pressed
            onCancel = ::dismiss
            idle()
        }
        Recording.read(unsent)?.let { recording ->
            // Android stopped the app before this could be sent. The field it was for is long gone, so it will be copied.
            take = Take(CompletableDeferred(Target(-1, null, 0, null, Place())), recording)
            state = State.Failed
            bar.failed("Unsent dictation")
        }
        updateBar()
    }

    override fun onCreateInputMethod(): InputMethod = object : InputMethod(this) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
            if (!restarting) generation++
            field = attribute
            if (::bar.isInitialized) updateBar()
        }

        override fun onFinishInput() {
            super.onFinishInput()
            field = null
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        updateBar()
        // The keyboard may still be sliding: look again once it has settled.
        recheck?.cancel()
        recheck = scope.launch {
            delay(200)
            updateBar()
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        if (::bar.isInitialized) {
            cancelTake()
            bar.hide()
        }
        scope.cancel()
        return super.onUnbind(intent)
    }

    private fun updateBar() {
        val bounds = Rect()
        windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.getBoundsInScreen(bounds)
        when {
            // A keyboard that closes in the middle of a take leaves the bar where it was.
            bounds.isEmpty -> if (state == State.Idle) bar.hide()
            state == State.Idle && isPassword(field?.inputType ?: 0) -> bar.hide()
            else -> bar.show(bounds)
        }
    }

    private fun pressed() {
        when (state) {
            State.Idle -> start()
            State.Listening -> finish()
            State.Failed -> retry()
            State.Starting, State.Finishing -> Unit
        }
    }

    private fun start() {
        if (settings.elevenLabsKey.isEmpty() || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        work?.cancel()
        state = State.Starting
        bar.starting()
        val pressed = SystemClock.elapsedRealtime()
        val started = generation
        val info = field
        // The other app can take seconds to say what is around the cursor. Everything else goes on meanwhile.
        val around = scope.async { around() }
        val target = scope.async {
            val known = withTimeoutOrNull(400) { around.await() }
            Target(started, info?.packageName, info?.fieldId ?: 0, known, Place.of(info, known))
        }
        val new = Take(target)
        take = new
        new.live.open()
        scope.launch { new.live.begin(target.await().around?.first.orEmpty()) }
        if (settings.groqKey.isNotEmpty()) cleaner.warmUp(settings.groqKey)
        MicService.start(this) { ok ->
            if (take !== new) return@start
            if (!ok || !new.recorder.start()) {
                end()
                problem("Can't use the microphone")
                return@start
            }
            state = State.Listening
            // Only now is anything being recorded.
            bar.listening()
            bar.haptic()
            Log.i(TAG, "Listening after ${SystemClock.elapsedRealtime() - pressed} ms")
            if (new.refusal != null) stopRefused()
        }
    }

    /** Says what is wrong at once, rather than after everything has been said. */
    private fun stopRefused() {
        val current = take ?: return
        if (current.recording.seconds >= 2) return finish() // Worth keeping until it is put right.
        val message = explain(current.refusal)
        end()
        problem(message)
    }

    private fun finish() {
        val current = take ?: return
        state = State.Finishing
        bar.working()
        val stopped = SystemClock.elapsedRealtime()
        current.formatAhead()
        work = scope.launch {
            if (current.quiet) current.recorder.stop() else withContext(Dispatchers.IO) { current.recorder.finish() }
            settings.addSeconds(current.recording.seconds)
            MicService.stop(this@DictationService)
            if (current.loudest == 0f) {
                end()
                problem("The microphone is blocked")
                return@launch
            }
            val text = try {
                current.live.finish()
            } catch (e: TimeoutCancellationException) {
                Log.w(TAG, "Live transcription timed out")
                null
            } catch (e: IOException) {
                Log.w(TAG, "Live transcription failed: ${e.message}")
                null
            }
            current.live.close()
            val transcribed = SystemClock.elapsedRealtime()
            // Nothing at all, though there was sound: worth a second opinion.
            if (!text.isNullOrBlank()) deliver(current, text) else transcribeAgain(current)
            checkCredits()
            // Times only, never what was said.
            Log.i(TAG, "Take of ${current.recording.seconds} s: transcript after ${transcribed - stopped} ms, done after ${SystemClock.elapsedRealtime() - stopped} ms")
        }
    }

    /** So that the app shows a recent number, even when it's opened without a connection. */
    private fun checkCredits() {
        scope.launch {
            delay(3_000) // The service counts a take once it's over.
            CreditCheck(settings).refresh(maxAge = 60_000)
        }
    }

    private fun retry() {
        val current = take ?: return
        state = State.Finishing
        bar.working("Trying again…")
        work = scope.launch { transcribeAgain(current) }
    }

    private suspend fun transcribeAgain(current: Take) {
        try {
            val settled = current.live.settled.takeIf { it.text.isNotBlank() } ?: Settled()
            deliver(current, transcribeRest(current.speech, current.recording, settled))
        } catch (e: IOException) {
            Log.w(TAG, "Transcription failed: ${e.message}")
            // The recording is kept until it goes through or is dismissed, even if Android stops the app meanwhile.
            state = State.Failed
            withContext(Dispatchers.IO) { runCatching { current.recording.save(unsent) } }
            bar.failed(explain(e))
        }
    }

    private fun explain(e: IOException?) = when ((e as? HttpError)?.code) {
        401, 403 -> "Check your ElevenLabs key"
        402, 429 -> "ElevenLabs limit reached"
        null -> "No connection"
        else -> "Couldn't transcribe"
    }

    private suspend fun deliver(current: Take, transcript: String) {
        val target = current.target.await()
        // The cursor may have moved since the take began. If the field is gone, the text is copied, fit for where it was.
        val around = around()
        val place = if (isSameField(target, around)) Place.of(field, around) else target.place
        val text = current.cleanedUp(transcript, place)
        val message = (if (text.isEmpty()) null else insert(target, text)) ?: "The microphone stopped early".takeIf { current.cutShort }
        unsent.delete()
        end()
        when {
            text.isEmpty() -> problem("Didn't hear anything")
            message == null -> bar.haptic()
            else -> note(message)
        }
    }

    /** Types [text] at the cursor, or copies it if the field is gone. Returns what to tell the user, if anything. */
    private suspend fun insert(target: Target, text: String): String? {
        val before = around()
        val connection = inputMethod?.currentInputConnection
        if (!isSameField(target, before) || connection == null) return copy(text)
        connection.commitText(Tidy.fit(text, before?.first.orEmpty(), before?.second.orEmpty()), 1, null)
        // Some fields, such as certain address bars, quietly ignore it.
        if (before != null) {
            repeat(4) {
                delay(75)
                if (around() != before) return null
            }
            return copy(text)
        }
        return null
    }

    /** Apps restart input at odd times, so a new session is fine if it's the same field with the same text. */
    private fun isSameField(target: Target, around: Pair<String, String>?): Boolean {
        val info = field ?: return false
        return !isPassword(info.inputType) && (generation == target.generation ||
            (info.packageName == target.packageName && info.fieldId == target.fieldId && around == target.around))
    }

    private fun copy(text: String): String {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Dictation", text))
        return "Copied, ready to paste"
    }

    /** The text just before and after the cursor. This waits on the other app, so it stays off the main thread. */
    private suspend fun around(): Pair<String, String>? {
        if (isPassword(field?.inputType ?: 0)) return null
        val connection = inputMethod?.currentInputConnection ?: return null
        return withContext(Dispatchers.IO) {
            val near = connection.getSurroundingText(300, 100, 0) ?: return@withContext null
            val text = near.text.toString()
            val start = minOf(near.selectionStart, near.selectionEnd)
            val end = maxOf(near.selectionStart, near.selectionEnd)
            if (start < 0 || end > text.length) null else text.substring(0, start) to text.substring(end)
        }
    }

    private fun dismiss() {
        unsent.delete()
        cancelTake()
    }

    private fun cancelTake() {
        work?.cancel()
        end()
    }

    private fun end() {
        MicService.stop(this)
        take?.close()
        take = null
        state = State.Idle
        bar.idle()
        updateBar()
    }

    private fun note(message: String) {
        bar.note(message)
        clearSoon()
    }

    /** There is no recording to send again, so trying again means a new take. */
    private fun problem(message: String) {
        bar.failed(message)
        clearSoon()
    }

    private fun clearSoon() {
        work = scope.launch {
            delay(2500)
            if (state == State.Idle) bar.idle()
        }
    }

    private fun isPassword(type: Int): Boolean {
        val variation = type and InputType.TYPE_MASK_VARIATION
        return when (type and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    private companion object {
        const val TAG = "SoonerSaid"
        const val MAX_SECONDS = 600
    }
}
