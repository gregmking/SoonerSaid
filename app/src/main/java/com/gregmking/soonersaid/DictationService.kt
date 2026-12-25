package com.gregmking.soonersaid

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.Region
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.view.Choreographer
import android.view.WindowManager
import android.os.SystemClock
import android.text.InputType
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import androidx.annotation.WorkerThread
import androidx.core.util.size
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
        val epoch: Long, val revision: Long, val around: Around?, val place: Place,
        /** The app asks keyboards not to remember what is typed there, as in a private browser tab. */
        val secret: Boolean = false,
    )

    /** What was put in the field, and what it took the place of. */
    private class Typed(val text: String, val replaced: String, val revision: Long)

    private inner class Take(val target: Deferred<Target>, val recording: Recording = Recording()) {
        val jobs = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
        private val terms = settings.dictionary
        val groq = settings.groqKey
        val backup = groq.takeIf(String::isNotEmpty)?.let(::GroqSpeech)
        private val levels = VoiceLevels()
        val speech = Speech(http, settings.elevenLabsKey, settings.languages, terms)
        @Volatile var loudest = 0f
        private var warned = false
        /** Its text is being typed: too late to cancel. */
        var typing = false
        var dispatched = false
        /** Where the recording is kept, once it couldn't be sent. */
        var saved: File? = null
        private var counted = false
        /** Why the service won't have this take. */
        var refusal: HttpError? = null

        /** Null without a key: then the transcript is typed as it comes. */
        private val ahead = groq.takeIf(String::isNotEmpty)?.let { FormatAhead(jobs, cleaner::allowsGuess) { text, place -> clean(text, place, guess = true) } }
        private var heard = ""
        private var quietChunks = 0
        private var pause: Job? = null

        val live = LiveTranscriber(
            speech, recording, CoroutineScope(jobs.coroutineContext + Dispatchers.Default),
            onText = { text -> whileListening { heard(text) } },
            onRefused = { error ->
                jobs.launch {
                    refusal = error
                    // With a backup, there is no reason to stop.
                    if (backup == null && take === this@Take && state == State.Listening) stopRefused()
                }
            },
        )
        // Serialize encoding and transmission away from the AudioRecord worker.
        private val chunks = kotlinx.coroutines.channels.Channel<Pair<ByteArray, Float>>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        private val sending = jobs.launch(Dispatchers.Default) {
            for ((pcm, level) in chunks) {
                recording.add(pcm)
                live.added(level)
            }
        }

        suspend fun drain() {
            withContext(Dispatchers.IO) { recorder.finish() }
            chunks.close()
            sending.join()
            recording.freeze()
        }

        private var firstSample = true
        val recorder = Recorder(
            onChunk = { pcm, level ->
                if (firstSample) {
                    firstSample = false
                    timing("first")
                }
                loudest = maxOf(loudest, level)
                if (chunks.trySend(pcm to level).isFailure) return@Recorder
                whileListening {
                    quietChunks = levels.observe(level)
                    bar.level(level)
                    if (recording.seconds >= MAX_SECONDS) {
                        finish()
                    } else if (!warned && recording.seconds >= MAX_SECONDS - 60) {
                        warned = true
                        bar.haptic() // There is a minute left.
                    }
                }
            },
            onLost = {
                // The microphone gave out. What there is can be used.
                whileListening { finish() }
            },
        )

        private fun whileListening(then: () -> Unit) {
            jobs.launch { if (take === this@Take && state == State.Listening) then() }
        }

        private fun heard(partial: String) {
            if (ahead == null || partial == heard) return
            heard = partial
            pause?.cancel()
            pause = jobs.launch {
                // Half a second without a new word or a sound.
                delay(300)
                while (quietChunks < 5) delay(50)
                formatAhead()
            }
        }

        /** Also called on the tap that ends the take: often every word has been heard by then. */
        fun formatAhead() {
            pause?.cancel()
            if (ahead != null) jobs.launch { ahead.begin(heard, target.await().place) }
        }

        /** [text] as it should be typed at [place], or null when it can't be cleaned up. */
        suspend fun cleanedUp(text: String, place: Place): String? {
            if (ahead == null || text.isBlank()) return null
            val ready = ahead.result(text, place)
            Log.i(TAG, if (ready != null) "Cleaned up ahead" else "Cleaning up now")
            return ready ?: clean(text, place)
        }

        /** Adds to the minutes of this month, once. */
        fun count() {
            if (!counted) settings.addSamples(recording.size / 2)
            counted = true
        }

        /** Stops recording and sending, but what there is can still be used. */
        fun rest() {
            pause?.cancel()
            ahead?.cancel()
            live.close()
            recorder.stop()
            chunks.close()
        }

        private suspend fun clean(text: String, place: Place, guess: Boolean = false) = cleaner.clean(groq, text, terms, place, guess)

        fun close() {
            rest()
            jobs.cancel()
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
    private val outbox by lazy {
        Outbox(
            scope, history, ready = { state != State.Failed && state != State.Finishing && settings.elevenLabsKey.isNotEmpty() },
            hasBackup = { backup() != null }, deliver = ::deliverSaved,
        )
    }
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    /** Music and the like pause for as long as this is held. */
    private val hush = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE).setOnAudioFocusChangeListener {}.build()
    private lateinit var settings: Settings
    private lateinit var bar: KeyboardBar

    // Debug builds only. No package names, editor content, identifiers, or audio.
    private fun timing(event: String) {
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            Log.d("SoonerTiming", "${SystemClock.elapsedRealtime()} $event")
        }
    }

    private var state = State.Idle
        set(value) {
            field = value
            timing("state $value")
        }
    private var take: Take? = null
    private var work: Job? = null
    private var recheck: Job? = null
    /** Puts the bar away once there has been time to see it. */
    private var hold: Job? = null
    private var canceled: Take? = null
    /** A saved recording that has become text, which the user hasn't been told yet. */
    private var news: String? = null
    private var recovery: String? = null
    private var recoveryTimer: Job? = null
    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            scope.launch { outbox.send() }
        }
    }
    /** The keyboard's window, and where the keyboard is on the screen. Null while it is closed. */
    private var lastFound: Pair<Int, Rect>? = null
    private val editor = EditorSession()
    private var field: EditorInfo? = null

    override fun onServiceConnected() {
        settings = Settings(this)
        createBar(this)
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), RECEIVER_NOT_EXPORTED)
        scope.launch { settings.changes.collect { schedule() } }
        running = this
        connectionState.value = true
        // Also called right away when there is a connection, which sends what an earlier run couldn't.
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(network)
        updateBar()
    }

    override fun onCreateInputMethod(): InputMethod = object : InputMethod(this) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
            editor.invalidate()
            field = attribute
            if (::bar.isInitialized) updateBar()
        }

        override fun onUpdateSelection(oldStart: Int, oldEnd: Int, start: Int, end: Int, composingStart: Int, composingEnd: Int) {
            super.onUpdateSelection(oldStart, oldEnd, start, end, composingStart, composingEnd)
            editor.update(oldStart != start || oldEnd != end, composingStart >= 0 && composingEnd > composingStart)
        }

        override fun onFinishInput() {
            super.onFinishInput()
            field = null
            if (::bar.isInitialized) unavailable()
        }
    }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = unavailable()
    }

    private var measured: Job? = null
    /** The keyboard has to be looked up, or something changed while it was. */
    private var again = false
    private var againSettled = false
    private var displayId = -1
    private var pending = false
    private val frame = Choreographer.FrameCallback {
        pending = false
        if (running === this) updateBar()
    }

    private fun schedule() {
        if (pending || running !== this) return
        pending = true
        Choreographer.getInstance().postFrameCallback(frame)
        recheck?.cancel()
        recheck = scope.launch {
            delay(160)
            updateBar(settled = true)
            tellNews()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.packageName != packageName || event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) schedule()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        displayId = -1
        schedule()
    }

    override fun onInterrupt() {
        if (::bar.isInitialized) unavailable()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    private fun disconnect() {
        if (running !== this) return
        running = null
        connectionState.value = false
        Choreographer.getInstance().removeFrameCallback(frame)
        unregisterReceiver(screenOff)
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network)
        scope.cancel()
        stopListening()
        take?.close()
        bar.release()
    }

    private fun eligible(): Boolean {
        val info = field ?: return false
        return !info.packageName.isNullOrEmpty() && !settings.excludes(info.packageName) &&
            !isPassword(info.inputType) && !getSystemService(KeyguardManager::class.java).isDeviceLocked &&
            getSystemService(android.os.PowerManager::class.java).isInteractive
    }

    private fun unavailable() {
        measured?.cancel()
        leave()
    }

    /** No keyboard to be on, or none where the button belongs. */
    private fun leave() {
        editor.invalidate()
        lastFound = null
        if (bar.visible) timing("hide")
        bar.hide()
        when (state) {
            State.Starting -> { work?.cancel(); end() }
            State.Listening -> finish()
            else -> Unit
        }
    }

    private fun createBar(context: Context) {
        bar = KeyboardBar(this, settings, context).apply {
            onMain = ::pressed
            onCancel = ::dismiss
            when (state) {
                State.Idle -> idle()
                State.Starting -> starting()
                State.Listening -> { starting(); listening() }
                State.Finishing -> working()
                State.Failed -> failed()
            }
        }
    }

    /** The open keyboard as Android describes it. The [row] is where the arrow that hides it is, if that was asked for. */
    private class Found(val window: AccessibilityWindowInfo, val keys: Rect) {
        val identity = window.id to keys
        var frame: Rect? = null
        val inWindow = Rect()
        var row: Rect? = null
    }

    /**
     * Null when no keyboard is open. Never on the main thread: right after the service is switched on, Android can take five
     * seconds to answer. Unless [settled], it asks no more than it has to about the keyboard that is [known].
     */
    @WorkerThread
    private fun look(known: Pair<Int, Rect>?, settled: Boolean): Found? {
        val displays = windowsOnAllDisplays
        val keyboard = (0 until displays.size).asSequence().flatMap { displays.valueAt(it).asSequence() }
            .filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }.singleOrNull() ?: return null
        val found = Found(keyboard, keyboardIn(Region().also(keyboard::getRegionInScreen)))
        if (found.keys.isEmpty) return null
        if (found.identity == known && !settled) return found
        val root = keyboard.root ?: return found
        root.getBoundsInWindow(found.inWindow)
        found.row = root.findAccessibilityNodeInfosByViewId(ARROW_ROW).firstOrNull { it.isVisibleToUser }
            ?.let { Rect().also(it::getBoundsInWindow) }
        found.frame = Rect().also(root::getBoundsInScreen)
        return found
    }

    private fun updateBar(settled: Boolean = false) {
        if (running !== this) return
        if (!eligible()) return unavailable()
        // A question that Android is still answering can't be taken back. What changed meanwhile is asked after it.
        again = true
        againSettled = againSettled || settled
        if (measured?.isActive == true) return
        measured = scope.launch {
            while (again) {
                val thorough = againSettled
                again = false
                againSettled = false
                val known = lastFound.takeIf { bar.visible }
                val found = withContext(Dispatchers.IO) {
                    try {
                        look(known, thorough)
                    } catch (_: RuntimeException) {
                        null
                    }
                }
                if (eligible()) place(found, thorough) else leave()
            }
        }
    }

    private fun place(found: Found?, settled: Boolean) {
        if (found == null) return leave()
        if (displayId != found.window.displayId && !moveTo(found.window.displayId)) return leave()
        val density = bar.strip.resources.displayMetrics.density
        if (found.keys.width() < density * 180) return leave()
        if (lastFound == found.identity && !settled && bar.visible) return
        if (lastFound?.first != found.window.id) {
            if (lastFound != null) editor.invalidate()
            bar.hide()
        }
        lastFound = found.identity
        val area = found.frame?.let {
            slot(found.keys, it, found.inWindow, found.row, density, floating = found.keys.width() < found.inWindow.width() * 0.9f)
        }
        if (area == null) {
            if (settled) leave() else if (recheck?.isActive != true) schedule()
            return
        }
        try {
            val attaching = !bar.visible
            bar.show(found.window.id, area)
            timing(if (attaching) "attach $area" else "layout $area")
            if (recovery != null) bar.recover { resolveRecovery(insert = false) } else tellNews()
        } catch (e: RuntimeException) {
            Log.w(TAG, "Attachment failed: ${e.javaClass.simpleName}")
            bar.release()
            displayId = -1
            leave()
        }
    }

    /** Whether there is now a bar for the display with this [id]. */
    private fun moveTo(id: Int): Boolean {
        if (displayId >= 0) editor.invalidate()
        val display = getSystemService(DisplayManager::class.java).getDisplay(id) ?: return false
        val context = try {
            createDisplayContext(display).createWindowContext(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null)
        } catch (_: RuntimeException) {
            return false
        }
        bar.release()
        createBar(context)
        displayId = id
        lastFound = null
        return true
    }

    private fun pressed() {
        if (!bar.visible || !eligible()) return unavailable()
        if (recovery != null) return resolveRecovery(insert = true)
        when (state) {
            State.Idle -> start()
            State.Listening -> finish()
            State.Failed -> retry()
            State.Starting, State.Finishing -> Unit
        }
    }

    private fun start() {
        if (inputMethod?.currentInputConnection == null) return
        if (settings.elevenLabsKey.isEmpty() || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        canceled?.close()
        canceled = null
        work?.cancel()
        hold?.cancel()
        state = State.Starting
        bar.starting()
        val pressed = SystemClock.elapsedRealtime()
        val started = editor.epoch
        val revision = editor.revision
        val info = checkNotNull(field)
        val secret = info.inputType == InputType.TYPE_NULL || info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0
        // The other app can take seconds to say what is around the cursor. Everything else goes on meanwhile.
        val target = scope.async {
            val known = if (info.inputType == InputType.TYPE_NULL) null else around()
            val place = if (secret || !settings.shareContext) Place(oneLine = Place.of(info, null).oneLine) else Place.of(info, known)
            Target(started, revision, known, place, secret)
        }
        val new = Take(target)
        take = new
        new.live.open()
        new.jobs.launch { new.live.begin(target.await().place.before) }
        new.jobs.launch {
            delay(4_000)
            if (take === new && state == State.Starting) {
                end()
                problem(Trouble.NoStart)
            }
        }
        MicService.start(this, finish = {
            if (take === new) when (state) {
                State.Listening -> finish()
                State.Starting -> end()
                else -> Unit
            }
        }) { failure ->
            if (take !== new || state != State.Starting) return@start
            new.jobs.launch {
                if (failure == null) audio.requestAudioFocus(hush)
                if (failure != null || !withContext(Dispatchers.IO) { new.recorder.start() }) {
                    end()
                    problem(failure ?: Trouble.NoStart)
                    return@launch
                }
                state = State.Listening
                bar.listening()
                bar.haptic()
                Log.i(TAG, "Listening after ${SystemClock.elapsedRealtime() - pressed} ms")
                if (new.refusal != null && new.backup == null) stopRefused()
            }
        }
    }

    private fun stopRefused() {
        val current = take ?: return
        if (current.recording.seconds >= 2) return finish() // Worth keeping until it is put right.
        end()
        problem(Trouble.of(current.refusal))
    }

    private fun finish() {
        val current = take ?: return
        current.recorder.stop()
        state = State.Finishing
        bar.working()
        val stopped = SystemClock.elapsedRealtime()
        current.formatAhead()
        work = scope.launch {
            current.drain()
            timing("drained")
            current.count()
            stopListening()
            if (current.loudest == 0f) {
                end()
                problem(Trouble.Silence)
                return@launch
            }
            val text = try {
                current.live.finish()
            } catch (e: TimeoutCancellationException) {
                Log.w(TAG, "Live transcription timed out")
                null
            } catch (e: IOException) {
                Log.w(TAG, "Live transcription failed: ${e.javaClass.simpleName}")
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
        bar.working()
        work = scope.launch { transcribeAgain(current) }
    }

    private suspend fun transcribeAgain(current: Take) {
        val refusal = current.refusal
        current.refusal = null
        try {
            val settled = current.live.done.takeIf { it.text.isNotBlank() } ?: Settled()
            val transcript = withTimeoutOrNull(15_000L + current.recording.size / 500) {
                transcribe(current.speech, current.backup, current.recording, settled, refusal)
            } ?: throw java.io.InterruptedIOException()
            // The backup made up for it, but it is good to know.
            deliver(current, transcript.text, transcript.problem?.let(Trouble::of))
        } catch (e: IOException) {
            Log.w(TAG, "Transcription failed: ${e.javaClass.simpleName}")
            // It is kept until it goes through or is deleted, even if Android stops the app meanwhile.
            val saved = current.saved ?: if (current.target.await().secret) null else history.savePending(current.recording)
            state = State.Failed
            current.saved = saved
            settings.trouble = when {
                saved != null -> Trouble.of(e)
                current.target.await().secret -> Trouble.Private
                else -> Trouble.NoRoom
            }
            bar.failed()
            // Without room to save it, it stays until the user decides.
            if (saved != null) after(TIME_TO_CHOOSE) { release() }
            else if (current.target.await().secret) after(30_000) { end() }
        }
    }

    /** The button is free again. What was saved is sent when it can be. */
    private fun release() {
        end()
        outbox.send()
    }

    private suspend fun deliver(current: Take, transcript: String, trouble: Trouble? = null) {
        timing("transcript")
        val target = current.target.await()
        val cleaned = withTimeoutOrNull(6_000L + 2 * transcript.length) { current.cleanedUp(transcript, target.place) }
        timing("formatted")
        val text = target.place.constrain(if (transcript.isBlank()) "" else cleaned ?: transcript)
        settings.trouble = trouble ?: Trouble.GroqKey.takeIf { cleaned == null && transcript.isNotBlank() && cleaner.refused(settings.groqKey) }
        if (!target.secret && transcript.isNotBlank()) withContext(Dispatchers.IO) {
            val saved = current.saved
            if (saved == null) history.add(Said(System.currentTimeMillis(), text.ifBlank { transcript }, transcript.takeIf { it != text }))
            else try {
                history.complete(saved, text.ifBlank { transcript }, transcript)
            } catch (_: IOException) {
                Log.w(TAG, "No room for the list of recent dictations") // Which is no reason not to type it.
            }
        }
        current.typing = true
        val typed = if (text.isEmpty()) null else insert(target, text)
        timing(when {
            typed != null -> "confirmed"
            current.dispatched -> "unconfirmed"
            else -> "withheld"
        })
        if (transcript.isBlank()) current.saved?.let { withContext(Dispatchers.IO) { history.drop(it) } }
        end()
        when {
            // Nothing was heard, or only words like "um".
            text.isEmpty() -> Unit
            typed == null && !current.dispatched && !target.secret -> recover(text)
            typed == null && !target.secret -> {
                news = text
                tellNews()
            }
            typed == null && editor.epoch == target.epoch -> offer(KeyboardBar.Choice.Copy) { copy(text) }
            typed == null -> Unit
            else -> {
                bar.haptic()
                offer(KeyboardBar.Choice.Undo) { undo(target, typed) }
            }
        }
        // There is a connection, so whatever else is waiting can go too.
        outbox.send()
    }

    /** Types [text] at the cursor. Returns null when delivery cannot be confirmed. */
    private suspend fun insert(target: Target, text: String): Typed? {
        val before = around() ?: return null
        val connection = inputMethod?.currentInputConnection ?: return null
        if (!eligible() || !bar.visible || editor.epoch != target.epoch || !editor.unchanged(target.revision, target.around, before)) return null
        val fitted = if (Place.literal(checkNotNull(field).inputType)) text else Tidy.fit(text, before.before, before.after)
        take?.dispatched = true
        timing("commit")
        connection.commitText(fitted, 1, null)
        repeat(3) {
            delay(65)
            if (editor.epoch != target.epoch) return null
            val now = around(300 + fitted.length)
            if (editor.epoch == target.epoch && editor.confirms(before, fitted, now)) return Typed(fitted, before.selected, editor.revision)
        }
        return null
    }

    /** Only a take that has never been dispatched may be explicitly redirected. */
    private fun recover(text: String) {
        recovery = text
        bar.recover { resolveRecovery(insert = false) }
        recoveryTimer?.cancel()
        recoveryTimer = scope.launch {
            delay(30_000)
            clearRecovery()
        }
    }

    private fun clearRecovery() {
        recoveryTimer?.cancel()
        recovery = null
        bar.idle()
    }

    private fun resolveRecovery(insert: Boolean) {
        val text = recovery ?: return
        val info = field ?: return
        if (!eligible() || !bar.visible) return
        if (!insert) {
            clearRecovery()
            return copy(text)
        }
        val epoch = editor.epoch
        scope.launch {
            val near = around()
            if (recovery != text) return@launch // It was tapped twice.
            val connection = inputMethod?.currentInputConnection
            if (connection == null || editor.composing || editor.epoch != epoch) return@launch bar.haptic(HapticFeedbackConstants.REJECT)
            clearRecovery()
            val held = Place.of(info, near).constrain(text)
            connection.commitText(if (near == null || Place.literal(info.inputType)) held else Tidy.fit(held, near.before, near.after), 1, null)
        }
    }

    private fun undo(target: Target, typed: Typed) {
        work = scope.launch {
            val old = typed.text
            val around = around(300 + old.length)
            val connection = inputMethod?.currentInputConnection
            val sameField = eligible() && editor.epoch == target.epoch && typed.revision == editor.revision && !editor.composing
            val untouched = around != null && target.around?.let { editor.confirms(it, old, around) } == true
            if (connection == null || !sameField || !untouched) return@launch bar.haptic(HapticFeedbackConstants.REJECT)
            // No waiting from here on: a new take cancels this, and mustn't do so with the old text gone and the new not there.
            if (old.isNotEmpty()) connection.deleteSurroundingText(old.length, 0)
            if (typed.replaced.isNotEmpty()) connection.commitText(typed.replaced, 1, null)
        }
    }

    /** What was said in a saved recording goes in the list of recent dictations. */
    private suspend fun deliverSaved(file: File, recording: Recording) {
        val terms = settings.dictionary
        val heard = try {
            transcribe(Speech(http, settings.elevenLabsKey, settings.languages, terms), backup(), recording, Settled()).text
        } catch (e: IOException) {
            Log.w(TAG, "A saved recording can't be sent yet: ${e.javaClass.simpleName}")
            throw e
        }
        val cleaned = if (heard.isBlank() || settings.groqKey.isEmpty()) null else cleaner.clean(settings.groqKey, heard, terms, Place())
        val text = cleaned?.ifEmpty { null } ?: heard
        val saved = withContext(Dispatchers.IO) { history.complete(file, text, heard) }
        if (saved && text.isNotBlank()) news = text
        tellNews()
    }

    /** Once there is a keyboard to show it on, and nothing else to show. */
    private fun tellNews() {
        val text = news ?: return
        if (recovery != null || state != State.Idle || !bar.visible || hold?.isActive == true) return
        news = null
        offer(KeyboardBar.Choice.Copy) { copy(text) }
    }

    private val reads = Dispatchers.IO.limitedParallelism(2)

    private suspend fun around(before: Int = 300): Around? {
        if (!eligible() || field?.inputType == InputType.TYPE_NULL) return null
        val epoch = editor.epoch
        val connection = inputMethod?.currentInputConnection ?: return null
        val read = scope.async(reads) {
            val near = runCatching { connection.getSurroundingText(before, 100, 0) }.getOrNull() ?: return@async null
            val text = near.text.toString()
            val start = minOf(near.selectionStart, near.selectionEnd)
            val end = maxOf(near.selectionStart, near.selectionEnd)
            if (start < 0 || end > text.length) null else Around(text.substring(0, start), text.substring(end), text.substring(start, end), if (near.offset < 0) -1 else near.offset + start)
        }
        return try {
            withTimeoutOrNull(300) { read.await() }?.takeIf { editor.epoch == epoch && eligible() }
        } finally {
            read.cancel()
        }
    }

    /** The cross on the bar. */
    private fun dismiss() {
        if (recovery != null) return clearRecovery()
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
                canceled = current
                take = null
                end()
                hold?.cancel()
                bar.offer(KeyboardBar.Choice.Undo) { goOnWith(current) }
                after(TIME_TO_CHOOSE) {
                    canceled = null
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
        canceled = null
        take = current
        state = State.Finishing
        bar.working()
        work = scope.launch {
            current.drain()
            timing("drained")
            current.count()
            transcribeAgain(current)
        }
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

    private fun offer(choice: KeyboardBar.Choice, then: () -> Unit) {
        bar.offer(choice) {
            hold?.cancel()
            bar.idle()
            then()
        }
        after(TIME_TO_CHOOSE, bar::idle)
    }

    /** There is no recording to send again, so trying again means a new take. */
    private fun problem(trouble: Trouble) {
        settings.trouble = trouble
        bar.failed()
        after(TIME_TO_SEE, bar::idle)
    }

    /** Android knows who needs more time than this. */
    private fun after(milliseconds: Int, then: () -> Unit) {
        val time = getSystemService(AccessibilityManager::class.java)
            .getRecommendedTimeoutMillis(milliseconds, AccessibilityManager.FLAG_CONTENT_ICONS or AccessibilityManager.FLAG_CONTENT_CONTROLS)
        hold?.cancel()
        hold = scope.launch {
            delay(time.toLong())
            hold = null
            then()
            delay(400) // The one is gone before the other comes.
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
        /** Where Android puts the arrow that hides the keyboard. */
        private const val ARROW_ROW = "android:id/input_method_navigation_bar_view"
        private const val TIME_TO_SEE = 2_500
        private const val TIME_TO_CHOOSE = 6_000

        /** Main thread only. */
        private val connectionState = kotlinx.coroutines.flow.MutableStateFlow(false)
        val connected: kotlinx.coroutines.flow.StateFlow<Boolean> = connectionState
        internal val showing get() = running?.bar?.visible == true
        private var running: DictationService? = null

        /** Sends the saved recordings now, if the button is on. */
        fun sendNow() {
            running?.outbox?.sendEverything()
        }
    }
}
