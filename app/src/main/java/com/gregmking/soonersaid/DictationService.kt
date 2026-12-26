package com.gregmking.soonersaid

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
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
import android.view.Display
import android.view.WindowManager
import android.os.SystemClock
import android.text.InputType
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import androidx.annotation.WorkerThread
import androidx.core.util.size
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Puts the button on whichever keyboard is open, and types the finished text through its own input connection. */
class DictationService : AccessibilityService() {
    private enum class State { Idle, Starting, Listening, Finishing, Failed }

    /** Where the cursor was when a take was started or stopped, and the text around it (null where the app doesn't tell). */
    private class Target(val spot: Spot, val epoch: Long, val revision: Long, val around: Around? = null, val place: Place = Place()) {
        /** The app asks keyboards not to remember what is typed there, as in a private browser tab. */
        val secret get() = spot == Spot.Private
    }

    /** One press of the action button that is held to talk. */
    private class Press(val key: KeyIdentity) {
        var over = false
    }

    private inner class Take(
        val start: Deferred<Target>,
        key: String,
        /** The press of the action button that lasts as long as the take does. */
        val press: Press? = null,
        val recording: Recording = Recording(),
    ) {
        val jobs = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
        val live = GeminiTranscriber(key, endpoint, ::timing)
        @Volatile var loudest = 0f
        private var warned = false
        /** Its text is being typed: too late to cancel. */
        var typing = false
        var dispatched = false
        /** Where the recording is kept, once it couldn't be sent. */
        var saved: File? = null
        /** Null until recording stops. */
        var stop: Deferred<Target>? = null

        /** The field the text is for: without one to start in, the one the cursor is in at the end. */
        suspend fun target() = start.await().let { if (it.spot == Spot.None) stop?.await() ?: it else it }
        suspend fun secret() = start.await().secret || stop?.await()?.secret == true

        suspend fun drain() {
            withContext(Dispatchers.IO) { recorder.finish() }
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
                recording.add(pcm)
                live.added()
                whileListening {
                    pill.level(level)
                    if (recording.seconds >= MAX_SECONDS) {
                        finish()
                    } else if (!warned && recording.seconds >= MAX_SECONDS - 60) {
                        warned = true
                        buzz() // There is a minute left.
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

        /** Stops recording and sending, but what there is can still be used. */
        fun rest() {
            live.close()
            recorder.stop()
        }

        fun close() {
            rest()
            jobs.cancel()
            start.cancel()
            stop?.cancel()
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val endpoint = GeminiTranscriber.ENDPOINT
    private val history by lazy { History.of(this) }
    private val outbox by lazy {
        Outbox(
            scope, history, ready = { state != State.Failed && state != State.Finishing && settings.hasKey },
            deliver = ::deliverSaved,
        )
    }
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    /** Music and the like pause for as long as this is held. */
    private val hush = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE).setOnAudioFocusChangeListener {}.build()
    private lateinit var settings: Settings
    private lateinit var bar: KeyboardBar
    private lateinit var pill: Pill
    private var pillDisplay = Display.DEFAULT_DISPLAY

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
            if (::bar.isInitialized) showState()
            recordingState.value = value == State.Starting || value == State.Listening
        }
    /** The button that starts dictation, while it is down. */
    private var press: Press? = null
    private var actionKey: KeyIdentity? = null
    private var take: Take? = null
    private var work: Job? = null
    private var recheck: Job? = null
    /** Puts the pill away once there has been time to see it. */
    private var hold: Job? = null
    private var canceled: Take? = null
    /** Text the user hasn't been told about yet: from a saved recording, or finished while the phone was locked. */
    private var news: String? = null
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
        scope.launch { settings.changes.collect { schedule(); filterKeys() } }
        scope.launch { KeyEar.listening.collect { filterKeys() } }
        running = this
        connectionState.value = true
        // Also right away: they may still show a take that ended with the app.
        scope.launch { recordingState.collect { showElsewhere() } }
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
            editor.invalidate()
            field = null
            if (::bar.isInitialized) unavailable()
        }
    }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            unavailable()
            stopTake()
            pill.refresh()
        }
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
        if (::pill.isInitialized) pill.refresh()
        schedule()
    }

    override fun onInterrupt() {
        if (!::bar.isInitialized) return
        unavailable()
        stopTake()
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
        recordingState.value = false
        showElsewhere()
        Choreographer.getInstance().removeFrameCallback(frame)
        unregisterReceiver(screenOff)
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network)
        scope.cancel()
        stopListening()
        take?.close()
        bar.release()
        pill.release()
    }

    private fun showElsewhere() {
        DictateWidget.show(this)
        DictateTile.show(this)
    }

    /** Android only passes keys on while there is one to wait for. */
    private fun filterKeys() {
        actionKey = settings.actionKey
        val info = serviceInfo ?: return
        val flag = AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        val flags = if (actionKey != null || KeyEar.listening.value) info.flags or flag else info.flags and flag.inv()
        if (flags != info.flags) serviceInfo = info.apply { this.flags = flags }
    }

    /** Every key on the phone comes by here. Only the chosen one is looked at any further, and none is written down. */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        val key = KeyIdentity.of(event)
        val down = event.action == KeyEvent.ACTION_DOWN
        if (KeyEar.listening.value) {
            if (!key.usable(event.isPrintingKey, event.device?.isExternal != false)) return false
            if (!down) KeyEar.heard.value = Heard(key, event.eventTime - event.downTime)
            else if (event.repeatCount == 0) KeyEar.heard.value = Heard(key)
            return true
        }
        val current = press
        if (!down) {
            if (current?.key != key) return false
            press = null
            letGo(current, event.eventTime - event.downTime, event.isCanceled)
            return true
        }
        if (key != actionKey) return false
        if (event.repeatCount > 0) return current != null
        if (!awake()) return false
        // It never came up, as far as anyone told: this press is the end of that one.
        if (current != null) letGo(current, HOLD, canceled = false)
        val new = Press(key)
        press = new
        if (!settings.actionHold) toggle()
        else if (current == null || state == State.Idle) when (state) {
            State.Idle -> begin(new)
            // What couldn't be sent is saved, or else trying again is all there is.
            State.Failed -> if (take?.saved != null) { release(); begin(new) } else retry()
            State.Starting, State.Listening, State.Finishing -> Unit
        }
        return true
    }

    /** Only ends the take that this press started, unless something else already did. */
    private fun letGo(press: Press, held: Long, canceled: Boolean) {
        press.over = true
        if (take?.press !== press) return
        when (state) {
            State.Starting -> end()
            State.Listening -> if (canceled) dismiss() else if (held < HOLD) end() else finish()
            else -> Unit
        }
    }

    private fun eligible() = Spot.of(field).takesText && awake()

    /** Nothing is recorded on a locked phone or with the screen off. */
    private fun awake() = !getSystemService(KeyguardManager::class.java).isDeviceLocked &&
        getSystemService(android.os.PowerManager::class.java).isInteractive

    private fun unavailable() {
        measured?.cancel()
        leave()
    }

    /** No keyboard to be on, or none where the button belongs. */
    private fun leave() {
        lastFound = null
        if (bar.visible) timing("hide")
        bar.hide()
    }

    /** Whatever the take was started with. What was said so far is used. */
    private fun stopTake() {
        when (state) {
            State.Starting -> { work?.cancel(); end() }
            State.Listening -> finish()
            else -> Unit
        }
    }

    private fun createBar(context: Context) {
        bar = KeyboardBar(this, settings, context).apply { onMain = ::pressed }
        if (!::pill.isInitialized) createPill(this)
        showState()
    }

    /** Whatever else it was showing is gone: this is for a new screen. */
    private fun createPill(context: Context) {
        pill = Pill(this, settings, context, ::awake).apply {
            onFinish = { if (state == State.Listening) finish() }
            onCancel = ::dismiss
        }
        when (state) {
            State.Idle -> Unit
            State.Starting -> pill.starting()
            State.Listening -> { pill.starting(); pill.listening(take?.press?.over == false) }
            State.Finishing -> pill.working()
            State.Failed -> pill.failed(::retry, ::dismiss)
        }
    }

    private fun showState() {
        bar.mode = when (state) {
            State.Idle -> KeyboardBar.Mode.Ready
            State.Starting -> KeyboardBar.Mode.Starting
            State.Listening -> KeyboardBar.Mode.Listening
            State.Finishing -> KeyboardBar.Mode.Working
            State.Failed -> KeyboardBar.Mode.Failed
        }
    }

    /** From the pill, or from the keyboard's button while there is no pill. */
    private fun buzz(kind: Int = HapticFeedbackConstants.CONFIRM) {
        if (!pill.haptic(kind)) bar.haptic(kind)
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
        // The pill, which shows that the microphone is on, isn't there on a locked phone.
        if (!awake()) stopTake()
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
        if (lastFound?.first != found.window.id) bar.hide()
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
            tellNews()
        } catch (e: RuntimeException) {
            Log.w(TAG, "Attachment failed: ${e.javaClass.simpleName}")
            bar.release()
            displayId = -1
            leave()
        }
    }

    /** Whether there is now a bar for the display with this [id]. */
    private fun moveTo(id: Int): Boolean {
        val display = getSystemService(DisplayManager::class.java).getDisplay(id) ?: return false
        val context = try {
            createDisplayContext(display).createWindowContext(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null)
        } catch (_: RuntimeException) {
            return false
        }
        bar.release()
        createBar(context)
        if (pillDisplay != id) {
            pill.release()
            createPill(if (id == Display.DEFAULT_DISPLAY) this else context)
            pillDisplay = id
        }
        displayId = id
        lastFound = null
        return true
    }

    private fun pressed() {
        if (!bar.visible || !eligible()) return unavailable()
        if (inputMethod?.currentInputConnection == null) return
        toggle()
    }

    /** One tap, wherever it comes from. */
    private fun toggle() {
        when (state) {
            State.Idle -> begin()
            State.Listening -> finish()
            State.Failed -> retry()
            State.Starting, State.Finishing -> Unit
        }
    }

    private fun begin(press: Press? = null) {
        if (!awake()) return
        if (Spot.of(field).takesText) return start(press)
        scope.launch {
            val spot = here()
            if (state != State.Idle || press?.over == true) return@launch
            if (spot.refused) refuse() else start(press)
        }
    }

    /** What the cursor is in. Without a field, that takes a look at the app in front. */
    private suspend fun here(): Spot {
        // An app that is just coming back, from under the shade for one, takes a moment to have the focus.
        repeat(8) {
            val spot = glance()
            if (spot != Spot.Unknown) return spot
            delay(60)
        }
        return glance()
    }

    private suspend fun glance(): Spot {
        val info = field?.takeIf { inputMethod?.currentInputConnection != null }
        if (info != null) return Spot.of(info)
        val look = scope.async(reads) {
            try {
                front()
            } catch (_: RuntimeException) {
                Spot.Unknown
            }
        }
        return try {
            withTimeoutOrNull(500) { look.await() } ?: Spot.Unknown
        } finally {
            look.cancel()
        }
    }

    @WorkerThread
    private fun front(): Spot {
        val root = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }?.root
        return when {
            root == null -> Spot.Unknown
            root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.isPassword == true -> Spot.Password
            else -> Spot.None
        }
    }

    /** Where the cursor is at this moment. The other app can take seconds to say what is around it: everything else goes on. */
    private fun note(): Deferred<Target> {
        val info = field?.takeIf { inputMethod?.currentInputConnection != null }
        val epoch = editor.epoch
        val revision = editor.revision
        return scope.async {
            if (info == null) return@async Target(here(), epoch, revision)
            val spot = Spot.of(info)
            val known = if (info.inputType == InputType.TYPE_NULL) null else around()
            Target(spot, epoch, revision, known, Place.of(info))
        }
    }

    /** The caller has made sure that recording is allowed here. */
    private fun start(press: Press? = null) {
        val key = settings.geminiKey
        if (key.isEmpty() || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        canceled?.close()
        canceled = null
        work?.cancel()
        hold?.cancel()
        state = State.Starting
        pill.starting() // Before the microphone: Android wants to see that the app is in use.
        val pressed = SystemClock.elapsedRealtime()
        val new = Take(note(), key, press)
        take = new
        new.live.start(new.jobs, new.recording)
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
                pill.listening(held = press != null)
                Log.i(TAG, "Listening after ${SystemClock.elapsedRealtime() - pressed} ms")
                // A press too short to talk isn't worth a buzz.
                if (press != null) delay(HOLD - (SystemClock.elapsedRealtime() - pressed))
                if (state == State.Listening) buzz()
            }
        }
    }

    private fun finish() {
        val current = take ?: return
        current.recorder.stop()
        current.stop = note() // Before anything else: a tap from here on doesn't change where the text goes.
        state = State.Finishing
        pill.working()
        work = scope.launch {
            current.drain()
            timing("drained")
            stopListening()
            if (current.loudest == 0f) {
                end()
                problem(Trouble.Silence)
                return@launch
            }
            transcribe(current, live = true)
        }
    }

    private fun retry() {
        val current = take ?: return
        hold?.cancel()
        state = State.Finishing
        pill.working()
        work = scope.launch { transcribe(current) }
    }

    private suspend fun transcribe(current: Take, live: Boolean = false) {
        val text = try {
            if (live) current.live.finish() else replay(current.recording)
        } catch (e: IOException) {
            Log.w(TAG, "Transcription failed: ${e.javaClass.simpleName}")
            // It is kept until it goes through or is deleted, even if Android stops the app meanwhile.
            val saved = current.saved ?: if (current.secret()) null else history.savePending(current.recording)
            state = State.Failed
            current.saved = saved
            settings.trouble = when {
                saved != null -> Trouble.of(e)
                current.secret() -> Trouble.Private
                else -> Trouble.NoRoom
            }
            pill.failed(::retry, ::dismiss)
            // Without room to save it, it stays until the user decides.
            if (saved != null) after(TIME_TO_CHOOSE) { release() }
            else if (current.secret()) after(30_000) { end() }
            return
        }
        deliver(current, text)
    }

    /** The button is free again. What was saved is sent when it can be. */
    private fun release() {
        end()
        outbox.send()
    }

    private suspend fun deliver(current: Take, transcript: String) {
        timing("transcript")
        val start = current.start.await()
        val stop = current.stop?.await() ?: start
        val target = current.target()
        val place = target.place
        val secret = current.secret()
        val text = place.constrain(transcript)
        settings.trouble = null
        if (!secret && transcript.isNotBlank()) withContext(Dispatchers.IO) {
            val saved = current.saved
            if (saved == null) history.add(Said(System.currentTimeMillis(), text))
            else try {
                history.complete(saved, text)
            } catch (_: IOException) {
                Log.w(TAG, "No room for the list of recent dictations") // Which is no reason not to type it.
            }
        }
        current.typing = true
        val now = if (text.isEmpty()) Spot.None else here()
        fun outcome(unchanged: Boolean) = decide(start.spot, stop.spot, now, unchanged, settings.autoCopy)
        var outcome = outcome(editor.epoch == target.epoch && editor.revision == target.revision && !editor.composing)
        val inserted = text.isNotEmpty() && outcome == Outcome.Insert && insert(target, text)
        // The field turned out to have changed after all.
        if (outcome == Outcome.Insert && !inserted) outcome = outcome(false)
        timing(when {
            inserted -> "confirmed"
            current.dispatched -> "unconfirmed"
            else -> "withheld"
        })
        if (transcript.isBlank()) current.saved?.let { withContext(Dispatchers.IO) { history.drop(it) } }
        end()
        when {
            // Nothing was heard, or only words like "um".
            text.isEmpty() -> Unit
            inserted -> buzz()
            // It may well be there. Copied by itself, it would look as if it weren't.
            current.dispatched -> offerCopy(text)
            outcome == Outcome.Refuse -> refuse()
            // Nobody would see it happen.
            !awake() -> if (!secret) news = text
            outcome == Outcome.Copy -> copyNow(text)
            else -> offerCopy(text)
        }
        // There is a connection, so whatever else is waiting can go too.
        outbox.send()
    }

    /** Types [text] at the cursor. Returns true only after confirming the edit. */
    private suspend fun insert(target: Target, text: String): Boolean {
        val before = around() ?: return false
        val connection = inputMethod?.currentInputConnection ?: return false
        if (!eligible() || editor.epoch != target.epoch || !editor.unchanged(target.revision, target.around, before)) return false
        val fitted = if (Place.literal(checkNotNull(field).inputType)) text else Tidy.fit(text, before.before, before.after)
        take?.dispatched = true
        timing("commit")
        connection.commitText(fitted, 1, null)
        repeat(3) {
            delay(65)
            if (editor.epoch != target.epoch) return false
            val now = around(300 + fitted.length)
            if (editor.epoch == target.epoch && editor.confirms(before, fitted, now)) return true
        }
        return false
    }

    /** What was said in a saved recording goes in the list of recent dictations. */
    private suspend fun replay(recording: Recording, file: File? = null) =
        GeminiTranscriber(settings.geminiKey, endpoint).replay(recording) {
            file == null || file in history.unsent.value
        }

    private suspend fun deliverSaved(file: File, recording: Recording) {
        val text = replay(recording, file)
        val saved = withContext(Dispatchers.IO) { history.complete(file, text) }
        if (saved && text.isNotBlank()) news = text
        tellNews()
    }

    /** Once there is a keyboard to show it on, and nothing else to show. */
    private fun tellNews() {
        val text = news ?: return
        if (state != State.Idle || !bar.visible || hold?.isActive == true) return
        news = null
        offerCopy(text)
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

    /** The cross beside the pill, and a tap on one that has nothing more to give. */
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
                canceled = current
                take = null
                end()
                val forget = {
                    canceled = null
                    current.close()
                    putAway()
                }
                pill.canceled(undo = { goOnWith(current) }, dismiss = forget)
                after(TIME_TO_CHOOSE) {
                    canceled = null
                    current.close()
                    pill.idle()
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
        if (current.stop == null) current.stop = note()
        state = State.Finishing
        pill.working()
        work = scope.launch {
            current.drain()
            timing("drained")
            transcribe(current)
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
        pill.idle()
        updateBar()
    }

    private fun putAway() {
        hold?.cancel()
        pill.idle()
    }

    private fun offerCopy(text: String) {
        pill.offerCopy(copy = { copyNow(text) }, dismiss = ::putAway)
        after(TIME_TO_PASTE, pill::idle)
    }

    private fun copyNow(text: String) {
        if (!copy(text)) {
            buzz(HapticFeedbackConstants.REJECT)
            return offerCopy(text)
        }
        buzz()
        putAway()
    }

    /** Nothing is recorded, inserted or copied here. */
    private fun refuse() {
        buzz(HapticFeedbackConstants.REJECT)
        pill.problem(R.string.not_in_passwords, ::putAway)
        after(TIME_TO_SEE, pill::idle)
    }

    /** There is no recording to send again, so trying again means a new take. */
    private fun problem(trouble: Trouble) {
        settings.trouble = trouble
        pill.problem(when (trouble) {
            Trouble.Silence -> R.string.no_sound
            Trouble.NoStart, Trouble.Restricted -> R.string.no_microphone
            else -> R.string.not_sent
        }, ::putAway)
        after(TIME_TO_SEE, pill::idle)
    }

    /** Android knows who needs more time than this. */
    private fun after(milliseconds: Int, then: () -> Unit) {
        val time = getSystemService(AccessibilityManager::class.java)
            .getRecommendedTimeoutMillis(milliseconds, AccessibilityManager.FLAG_CONTENT_ICONS or AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS)
        hold?.cancel()
        hold = scope.launch {
            delay(time.toLong())
            hold = null
            then()
            delay(400) // The one is gone before the other comes.
            tellNews()
        }
    }

    companion object {
        private const val TAG = "SoonerSaid"
        /** Where Android puts the arrow that hides the keyboard. */
        private const val ARROW_ROW = "android:id/input_method_navigation_bar_view"
        /** Shorter than this, a button that is held to talk was only touched. */
        private const val HOLD = 300L
        private const val TIME_TO_SEE = 2_500
        private const val TIME_TO_CHOOSE = 6_000
        private const val TIME_TO_PASTE = 30_000

        /** Main thread only. */
        private val connectionState = kotlinx.coroutines.flow.MutableStateFlow(false)
        val connected: kotlinx.coroutines.flow.StateFlow<Boolean> = connectionState
        /** Whether the microphone is on, or about to be. */
        private val recordingState = kotlinx.coroutines.flow.MutableStateFlow(false)
        val recording: kotlinx.coroutines.flow.StateFlow<Boolean> = recordingState

        /** A tap from elsewhere, perhaps on the [shade], which goes first. False when the service isn't there. */
        fun toggle(shade: Boolean = false): Boolean {
            val service = running ?: return false
            if (shade) service.performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            service.toggle()
            return true
        }

        internal val showing get() = running?.bar?.visible == true
        private var running: DictationService? = null

        /** Sends the saved recordings now, if the button is on. */
        fun sendNow() {
            running?.outbox?.sendEverything()
        }
    }
}
