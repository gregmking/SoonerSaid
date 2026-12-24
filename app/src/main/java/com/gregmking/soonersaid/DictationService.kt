package com.gregmking.soonersaid

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.os.SystemClock
import android.text.InputType
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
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
    private class Target(
        val generation: Int, val packageName: String?, val fieldId: Int, val around: Around?, val place: Place,
        /** The app asks keyboards not to remember what is typed there, as in a private browser tab. */
        val secret: Boolean = false,
    )

    /** What was put in the field, and what it took the place of. */
    private class Typed(val text: String, val replaced: String, val canUndo: Boolean)

    private inner class Take(val target: Deferred<Target>, val recording: Recording = Recording()) {
        private val terms = settings.dictionary
        val speech get() = Speech(http, settings.elevenLabsKey, settings.languages, terms)
        var loudest = 0f
        /** The microphone gave out before the user was done. */
        var cutShort = false
        /** It went on for as long as it may. */
        var full = false
        private var warned = false
        /** Its text is being typed: too late to cancel. */
        var typing = false
        /** Where the recording is kept, once it couldn't be sent. */
        var saved: File? = null
        private var counted = false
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
                    // With a backup, there is no reason to stop.
                    if (backup() == null && take === this@Take && state == State.Listening) stopRefused()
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
                    if (recording.seconds >= MAX_SECONDS) {
                        full = true
                        finish()
                    } else if (!warned && recording.seconds >= MAX_SECONDS - 60) {
                        warned = true
                        warn()
                    }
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

        val cleans get() = ahead != null

        /** [text] as it should be typed at [place], or null when it can't be cleaned up. */
        suspend fun cleanedUp(text: String, place: Place): String? {
            if (ahead == null || text.isBlank()) return null
            val ready = ahead.result(text, place)
            Log.i(TAG, if (ready != null) "Cleaned up ahead" else "Cleaning up now")
            return ready ?: clean(text, place)
        }

        /** Adds to the minutes of this month, once. */
        fun count() {
            if (!counted) settings.addSeconds(recording.seconds)
            counted = true
        }

        /** Stops recording and sending, but what there is can still be used. */
        fun rest() {
            pause?.cancel()
            live.close()
            recorder.stop()
        }

        private suspend fun clean(text: String, place: Place) = cleaner.clean(settings.groqKey, text, terms, place)

        fun close() {
            rest()
            ahead?.cancel()
            target.cancel()
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()
    private val cleaner by lazy { Cleaner(http, Cleaner.prompt(this), onRequests = settings::setRequests) }
    private val history by lazy { History.of(this) }
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    /** Music and the like pause for as long as this is held. */
    private val hush = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE).setOnAudioFocusChangeListener {}.build()
    private lateinit var settings: Settings
    private lateinit var bar: KeyboardBar

    private var state = State.Idle
    private var take: Take? = null
    private var work: Job? = null
    private var recheck: Job? = null
    /** Puts the bar away once there has been time to read it. */
    private var hold: Job? = null
    private var sending: Job? = null
    /** One recording is on its way: it isn't sent twice. */
    private var uploading = false
    /** A saved recording that has become text, which the user hasn't been told yet. */
    private var news: String? = null
    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            scope.launch { sendSaved() }
        }
    }
    private var generation = 0
    private var field: EditorInfo? = null

    override fun onServiceConnected() {
        settings = Settings(this)
        bar = KeyboardBar(this, settings).apply {
            onMain = ::pressed
            onCancel = ::dismiss
            idle()
        }
        running = this
        // Also called right away when there is a connection, which sends what an earlier run couldn't.
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(network)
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
            tellNews()
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        if (::bar.isInitialized) {
            work?.cancel()
            end()
            bar.hide()
            getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network)
        }
        running = null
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
        hold?.cancel()
        state = State.Starting
        bar.starting()
        val pressed = SystemClock.elapsedRealtime()
        val started = generation
        val info = field
        // The other app can take seconds to say what is around the cursor. Everything else goes on meanwhile.
        val around = scope.async { around() }
        val target = scope.async {
            val known = withTimeoutOrNull(400) { around.await() }
            Target(
                started, info?.packageName, info?.fieldId ?: 0, known, Place.of(info, known),
                secret = info != null && info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0,
            )
        }
        val new = Take(target)
        take = new
        new.live.open()
        scope.launch { new.live.begin(target.await().around?.before.orEmpty()) }
        if (settings.groqKey.isNotEmpty()) cleaner.warmUp(settings.groqKey)
        audio.requestAudioFocus(hush)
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
            if (new.refusal != null && backup() == null) stopRefused()
        }
    }

    /** There is a minute left. */
    private fun warn() {
        val current = take
        bar.haptic()
        bar.remark("1 minute left")
        hold?.cancel()
        hold = scope.launch {
            delay(4_000)
            if (take === current && state == State.Listening) bar.remark(null)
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
            current.count()
            stopListening()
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
            // Times only, never what was said.
            Log.i(TAG, "Take of ${current.recording.seconds} s: transcript after ${transcribed - stopped} ms, done after ${SystemClock.elapsedRealtime() - stopped} ms")
        }
    }

    private fun backup() = settings.groqKey.takeIf(String::isNotEmpty)?.let { GroqSpeech(it) }

    private fun retry() {
        val current = take ?: return
        hold?.cancel()
        state = State.Finishing
        bar.working("Trying again…")
        work = scope.launch { transcribeAgain(current) }
    }

    private suspend fun transcribeAgain(current: Take) {
        try {
            val settled = current.live.settled.takeIf { it.text.isNotBlank() } ?: Settled()
            val transcript = transcribe(current.speech, backup(), current.recording, settled, current.refusal.also { current.refusal = null })
            deliver(current, transcript.text, transcript.byBackup)
        } catch (e: IOException) {
            Log.w(TAG, "Transcription failed: ${e.message}")
            // It is kept until it goes through or is deleted, even if Android stops the app meanwhile.
            state = State.Failed
            val saved = current.saved ?: withContext(Dispatchers.IO) { history.save(current.recording) }
            current.saved = saved
            bar.failed(if (saved != null) "Saved. ${explain(e)}" else explain(e))
            // Without room to save it, it stays until the user decides.
            if (saved != null) after(TIME_TO_CHOOSE) { release() }
        }
    }

    /** The button is free again. What was saved is sent when it can be. */
    private fun release() {
        end()
        sendSaved()
    }

    private fun explain(e: IOException?) = when ((e as? HttpError)?.code) {
        401, 403 -> "Check your ElevenLabs key"
        402, 429 -> "ElevenLabs limit reached"
        null -> "No connection"
        else -> "Couldn't transcribe"
    }

    private suspend fun deliver(current: Take, transcript: String, byBackup: Boolean = false) {
        val target = current.target.await()
        // The cursor may have moved since the take began. If the field is gone, the text is copied, fit for where it was.
        val around = around()
        val place = if (isSameField(target, around)) Place.of(field, around) else target.place
        val cleaned = current.cleanedUp(transcript, place)
        val text = cleaned ?: transcript
        val heard = transcript.takeIf { it != text }
        if (!target.secret && transcript.isNotBlank()) history.add(Said(System.currentTimeMillis(), text.ifEmpty { transcript }, heard.takeIf { text.isNotEmpty() }))
        current.typing = true
        val typed = if (text.isEmpty()) null else insert(target, text)
        current.saved?.let(history::drop)
        end()
        when {
            text.isEmpty() && heard != null -> offer("Nothing left to type", "Exact words" to { typeInstead(target, null, heard) })
            text.isEmpty() -> problem("Didn't hear anything")
            typed == null -> note("Copied, ready to paste")
            current.cutShort -> note("The microphone stopped early")
            current.full -> note("Stopped after ${MAX_SECONDS / 60} minutes")
            else -> {
                bar.haptic()
                val exact = heard?.let { "Exact words" to { typeInstead(target, typed, it) } }
                val undo = "Undo" to { typeInstead(target, typed, null) }
                if (typed.canUndo) offer(
                    when {
                        byBackup -> "Groq stepped in"
                        cleaned == null && current.cleans -> "Not cleaned up"
                        else -> null
                    },
                    *listOfNotNull(undo, exact).toTypedArray(),
                )
            }
        }
        // There is a connection, so whatever else is waiting can go too.
        sendSaved()
    }

    /** Types [text] at the cursor. Copies it and returns null if the field is gone. */
    private suspend fun insert(target: Target, text: String): Typed? {
        val before = around()
        val connection = inputMethod?.currentInputConnection
        if (!isSameField(target, before) || connection == null) return copied(text)
        val fitted = Tidy.fit(text, before?.before.orEmpty(), before?.after.orEmpty())
        connection.commitText(fitted, 1, null)
        // Some fields, such as certain address bars, quietly ignore it.
        if (before != null) {
            repeat(4) {
                delay(75)
                if (around() != before) return Typed(fitted, before.selected, canUndo = true)
            }
            return copied(text)
        }
        return Typed(fitted, "", canUndo = false)
    }

    private fun copied(text: String): Typed? {
        copy(text)
        return null
    }

    /** Takes back what was [typed], if it is still right before the cursor, and types [exact] or what was there before. */
    private fun typeInstead(target: Target, typed: Typed?, exact: String?) {
        hold?.cancel()
        bar.idle()
        work = scope.launch {
            val connection = inputMethod?.currentInputConnection
            val info = field
            val sameField = connection != null && info != null && info.packageName == target.packageName && info.fieldId == target.fieldId
            if (typed != null) {
                val near = if (sameField) around(typed.text.length) else null
                if (connection == null || near == null || near.selected.isNotEmpty() || near.before != typed.text) {
                    return@launch if (exact != null) {
                        copy(exact)
                        note("Exact words copied")
                    } else problem("The text has changed")
                }
                connection.deleteSurroundingText(typed.text.length, 0)
                if (exact == null) {
                    if (typed.replaced.isNotEmpty()) connection.commitText(typed.replaced, 1, null)
                    return@launch
                }
                // The other app takes a moment, and what is before the cursor decides about a space.
                delay(75)
            }
            val around = around()
            if (!sameField || connection == null) {
                copy(exact.orEmpty())
                note("Exact words copied")
            } else connection.commitText(Tidy.fit(exact.orEmpty(), around?.before.orEmpty(), around?.after.orEmpty()), 1, null)
        }
    }

    /** Sends the saved recordings, now and a few times later when that fails. Their text goes in the list of recent dictations. */
    private fun sendSaved() {
        if (uploading || history.unsent.value.isEmpty() || settings.elevenLabsKey.isEmpty()) return
        sending?.cancel()
        sending = scope.launch {
            for (wait in listOf(0L, 60_000L, 300_000L, 1_800_000L)) {
                delay(wait)
                // The one on the bar is the user's to try again or let go.
                if (state != State.Failed && state != State.Finishing && sendAllSaved()) return@launch
            }
        }
    }

    /** Whether there is no use in trying again soon. */
    private suspend fun sendAllSaved(): Boolean {
        uploading = true
        try {
            for (file in history.unsent.value) {
                val recording = withContext(Dispatchers.IO) { Recording.read(file) } ?: continue
                val terms = settings.dictionary
                val heard = try {
                    transcribe(Speech(http, settings.elevenLabsKey, settings.languages, terms), backup(), recording, Settled()).text
                } catch (e: IOException) {
                    Log.w(TAG, "A saved recording can't be sent yet: ${e.message}")
                    if (e is HttpError && e.code in listOf(401, 402, 403)) return true
                    // Something about this one: the others may be fine.
                    if (e is HttpError && e.code < 500 && e.code != 429) continue
                    return false
                }
                val cleaned = if (heard.isBlank() || settings.groqKey.isEmpty()) null else cleaner.clean(settings.groqKey, heard, terms, Place())
                val text = cleaned?.ifEmpty { null } ?: heard
                // Deleted in the app meanwhile, or sent from the bar.
                if (file !in history.unsent.value) continue
                if (text.isNotBlank()) {
                    history.add(Said(file.madeAt, text, heard.takeIf { it != text }))
                    news = text
                }
                history.drop(file)
                tellNews()
            }
            return true
        } finally {
            uploading = false
        }
    }

    /** Once there is a keyboard to say it on, and nothing else to say. */
    private fun tellNews() {
        val text = news ?: return
        if (state != State.Idle || !bar.visible || hold?.isActive == true) return
        news = null
        offer("Your saved dictation is ready", "Copy" to {
            copy(text)
            note("Copied, ready to paste")
        })
    }

    /** Apps restart input at odd times, so a new session is fine if it's the same field with the same text. */
    private fun isSameField(target: Target, around: Around?): Boolean {
        val info = field ?: return false
        return !isPassword(info.inputType) && (generation == target.generation ||
            (info.packageName == target.packageName && info.fieldId == target.fieldId && around == target.around))
    }

    /** The text just before and after the cursor. This waits on the other app, so it stays off the main thread. */
    private suspend fun around(before: Int = 300): Around? {
        if (isPassword(field?.inputType ?: 0)) return null
        val connection = inputMethod?.currentInputConnection ?: return null
        return withContext(Dispatchers.IO) {
            val near = connection.getSurroundingText(before, 100, 0) ?: return@withContext null
            val text = near.text.toString()
            val start = minOf(near.selectionStart, near.selectionEnd)
            val end = maxOf(near.selectionStart, near.selectionEnd)
            if (start < 0 || end > text.length) null else Around(text.substring(0, start), text.substring(end), text.substring(start, end))
        }
    }

    /** The cross on the bar. */
    private fun dismiss() {
        val current = take
        when {
            current?.typing == true -> Unit
            state == State.Failed || current?.saved != null -> {
                work?.cancel()
                // Without room to save it, this is where it goes.
                release()
            }
            // Long enough to regret.
            current != null && current.recording.seconds >= 2 -> {
                work?.cancel()
                current.rest()
                take = null
                end()
                hold?.cancel()
                bar.offer("Cancelled", "Undo" to { goOnWith(current) })
                after(TIME_TO_CHOOSE) {
                    current.close()
                    bar.idle()
                }
            }
            else -> {
                work?.cancel()
                end()
            }
        }
    }

    /** A take that was cancelled is used after all. */
    private fun goOnWith(current: Take) {
        hold?.cancel()
        take = current
        state = State.Finishing
        bar.working()
        current.count()
        work = scope.launch { transcribeAgain(current) }
    }

    private fun stopListening() {
        MicService.stop(this)
        audio.abandonAudioFocusRequest(hush)
    }

    private fun end() {
        stopListening()
        hold?.cancel()
        take?.close()
        take = null
        state = State.Idle
        bar.idle()
        updateBar()
    }

    private fun offer(message: String?, vararg choices: Pair<String, () -> Unit>) {
        bar.offer(message, *choices)
        after(TIME_TO_CHOOSE, bar::idle)
    }

    private fun note(message: String) {
        bar.note(message)
        after(TIME_TO_READ, bar::idle)
    }

    /** There is no recording to send again, so trying again means a new take. */
    private fun problem(message: String) {
        bar.failed(message)
        after(TIME_TO_READ, bar::idle)
    }

    /** Android knows who needs more time than this. */
    private fun after(milliseconds: Int, then: () -> Unit) {
        val time = getSystemService(AccessibilityManager::class.java)
            .getRecommendedTimeoutMillis(milliseconds, AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS)
        hold?.cancel()
        hold = scope.launch {
            delay(time.toLong())
            hold = null
            then()
            tellNews()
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

    companion object {
        private const val TAG = "SoonerSaid"
        private const val MAX_SECONDS = 600
        private const val TIME_TO_READ = 2_500
        private const val TIME_TO_CHOOSE = 6_000

        /** Main thread only. */
        private var running: DictationService? = null

        /** Sends the saved recordings now, if the button is on. */
        fun sendNow() {
            running?.sendSaved()
        }
    }
}
