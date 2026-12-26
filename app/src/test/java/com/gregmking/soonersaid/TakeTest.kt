package com.gregmking.soonersaid

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Intent
import android.os.Looper
import android.text.InputType
import android.view.inputmethod.EditorInfo
import java.io.IOException
import java.time.Duration
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** What starts and ends a take, in the real service. No sound is recorded and nothing goes over the network. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class TakeTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val service = Robolectric.buildService(DictationService::class.java).get()
    private lateinit var input: InputMethod

    private val state get() = ReflectionHelpers.getField<Any>(service, "state").toString()
    private val take get() = ReflectionHelpers.getField<Any?>(service, "take")
    private val bar get() = ReflectionHelpers.getField<KeyboardBar>(service, "bar")
    private val pill get() = ReflectionHelpers.getField<Pill>(service, "pill")
    private val epoch get() = ReflectionHelpers.getField<EditorSession>(service, "editor").epoch

    @Before fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowAudioRecord.setSourceProvider {
            object : ShadowAudioRecord.AudioRecordSource {
                override fun readInByteArray(audio: ByteArray, offset: Int, size: Int, blocking: Boolean): Int {
                    Thread.sleep(20) // The real one takes its time too.
                    audio.fill(40, offset, offset + size)
                    return size
                }
            }
        }
        val settings = Settings(service).apply { elevenLabsKey = "test-key-for-dictation"; told = true }
        ReflectionHelpers.setField(service, "settings", settings)
        ReflectionHelpers.setField(service, "http", OkHttpClient.Builder().addInterceptor { throw IOException("offline") }.build())
        ReflectionHelpers.callInstanceMethod<Unit>(service, "createBar", ClassParameter.from(android.content.Context::class.java, service))
        input = service.onCreateInputMethod()
        ReflectionHelpers.setField(AccessibilityService::class.java, service, "mInputMethod", input)
    }

    @After fun tearDown() {
        ReflectionHelpers.callInstanceMethod<Unit>(service, "end")
        // As when the service is switched off. Otherwise what it was still doing ends the next test's recording.
        ReflectionHelpers.getField<kotlinx.coroutines.CoroutineScope>(service, "scope").cancel()
        ShadowAudioRecord.clearSource()
    }

    /** The cursor goes to a field, with the keyboard open and the button on it. */
    private fun type(kind: Int = InputType.TYPE_CLASS_TEXT, app: String = "com.example.chat") {
        input.onStartInput(EditorInfo().apply { packageName = app; inputType = kind }, false)
        // It answers nothing, like an app that is slow to say what is around the cursor.
        val connection = Class.forName("com.android.internal.inputmethod.RemoteAccessibilityInputConnection")
        val unsafe = ReflectionHelpers.getStaticField<sun.misc.Unsafe>(sun.misc.Unsafe::class.java, "theUnsafe")
        ReflectionHelpers.setField(InputMethod::class.java, input, "mStartedInputConnection", unsafe.allocateInstance(connection))
        ReflectionHelpers.setField(bar, "visible", true)
    }

    private fun press() = bar.onMain()

    private fun dismiss() = pill.onCancel()

    /** Android starts the service that shows the microphone is on. */
    private fun microphone() {
        val intent = shadowOf(app).nextStartedService
        Robolectric.buildService(MicService::class.java, intent).create().get().onStartCommand(intent, 0, 1)
        // In real time: the microphone really starts on another thread, and has four seconds before the app gives up.
        until(step = 5) { state == "Listening" }
        assertEquals("Listening", state)
    }

    private fun await(expected: String) {
        until { state == expected }
        assertEquals(expected, state)
    }

    private fun until(step: Long = 50, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!done() && System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(step))
            Thread.sleep(5)
        }
    }

    private val clipboard get() = app.getSystemService(android.content.ClipboardManager::class.java)

    /** What the pill tells someone who can't see it. */
    private val said get() = pill.view.getChildAt(pill.view.childCount - 2).contentDescription

    /** "yes" comes back from the services. */
    private fun deliver(current: Any) {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main.immediate).launch {
            kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn<Unit> { done ->
                val deliver = DictationService::class.java.declaredMethods.single { it.name == "deliver" }.apply { isAccessible = true }
                deliver.invoke(service, current, "yes", null, done)
            }
        }
        until { state == "Idle" }
    }

    private fun listen() {
        type()
        press()
        microphone()
        until { ReflectionHelpers.getField<Float>(take, "loudest") > 0 } // Silence is a problem of its own.
    }

    @Test fun `a tap starts and the next one finishes`() {
        type()
        press()
        assertEquals("Starting", state)
        press()
        assertEquals("a tap while it starts does nothing", "Starting", state)
        microphone()
        press()
        assertEquals("Finishing", state)
        press()
        assertEquals("a tap while it finishes does nothing", "Finishing", state)
    }

    @Test fun `what couldn't be sent is tried again by a tap`() {
        listen()
        press()
        await("Failed")
        press()
        assertEquals("Finishing", state)
    }

    /** The keyboard goes, with the cursor still in the field. */
    private fun closeKeyboard() = ReflectionHelpers.callInstanceMethod<Unit>(service, "leave")

    @Test fun `goes on when the keyboard closes or the field goes away`() {
        listen()
        val before = epoch
        closeKeyboard()
        assertEquals("Listening", state)
        assertEquals("the field is still the same", before, epoch)
        input.onFinishInput()
        assertEquals("Listening", state)
        assertNotEquals("text that was meant for it can't go in by itself", before, epoch)
        type()
        press()
        assertEquals("the button still finishes it", "Finishing", state)
    }

    @Test fun `is copied when the field it was meant for is gone`() {
        listen()
        type()
        val current = checkNotNull(take)
        deliver(current)
        assertEquals("yes", clipboard.primaryClip?.getItemAt(0)?.text)
        assertEquals(service.getString(R.string.copied), said)
    }

    @Test fun `waits for a tap when copying by itself is off`() {
        Settings(service).autoCopy = false
        listen()
        type()
        deliver(checkNotNull(take))
        assertNull(clipboard.primaryClip)
        assertEquals(service.getString(R.string.copy), said)
    }

    @Test fun `is neither typed nor copied in a password field or an excluded app`() {
        Settings(service).excludedApps = "com.example.bank"
        for ((kind, app, words) in listOf(
            Triple(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, "com.example.chat", R.string.not_in_passwords),
            Triple(InputType.TYPE_CLASS_TEXT, "com.example.bank", R.string.not_in_app),
        )) {
            listen()
            type(kind, app)
            deliver(checkNotNull(take))
            assertNull(clipboard.primaryClip)
            assertEquals(service.getString(words), said)
        }
    }

    @Test fun `is kept for later on a locked phone`() {
        listen()
        type()
        shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setIsDeviceLocked(true)
        deliver(checkNotNull(take))
        assertNull(clipboard.primaryClip)
        assertEquals("yes", ReflectionHelpers.getField<String?>(service, "news"))
    }

    @Test fun `without a field, nothing starts in a password field or an excluded app`() {
        ReflectionHelpers.callInstanceMethod<Unit>(service, "toggle")
        until { state == "Starting" }
        assertEquals("where nobody can tell, it does", "Starting", state)
        ReflectionHelpers.callInstanceMethod<Unit>(service, "end")
        type(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        ReflectionHelpers.callInstanceMethod<Unit>(service, "toggle")
        until { said == service.getString(R.string.not_in_passwords) }
        assertEquals("Idle", state)
        assertEquals(service.getString(R.string.not_in_passwords), said)
    }

    private val side = KeyIdentity(250, android.view.KeyEvent.KEYCODE_UNKNOWN, "")

    /** The button on the side of the phone. True when nobody else gets to see it. */
    private fun key(down: Boolean, held: Long = 0, scan: Int = 250, repeat: Int = 0, flags: Int = 0): Boolean {
        val event = android.view.KeyEvent(
            1_000, 1_000 + held, if (down) android.view.KeyEvent.ACTION_DOWN else android.view.KeyEvent.ACTION_UP,
            android.view.KeyEvent.KEYCODE_UNKNOWN, repeat, 0, 0, scan, flags,
        )
        return ReflectionHelpers.callInstanceMethod(service, "onKeyEvent", ClassParameter.from(android.view.KeyEvent::class.java, event))
    }

    private fun learned(hold: Boolean = true) {
        Settings(service).apply { actionKey = side; actionCanHold = true; actionHold = hold }
        ReflectionHelpers.setField(service, "actionKey", side)
    }

    private fun hold() {
        learned()
        type()
        assertEquals(true, key(down = true))
        microphone()
        until { ReflectionHelpers.getField<Float>(take, "loudest") > 0 }
    }

    @Test fun `holding the button talks, and letting go finishes`() {
        hold()
        assertEquals("while it is held there is nothing else to press", null, pill.sideShown)
        key(down = true, held = 500, repeat = 1)
        assertEquals("Listening", state)
        assertEquals(true, key(down = false, held = 2_000))
        assertEquals("Finishing", state)
    }

    @Test fun `a short press leaves nothing behind`() {
        hold()
        key(down = false, held = 120)
        assertEquals("Idle", state)
        assertNull(take)
        learned()
        key(down = true)
        assertEquals("Starting", state)
        key(down = false, held = 80)
        assertEquals("before the microphone was on", "Idle", state)
    }

    @Test fun `letting go only ends the take that press started`() {
        hold()
        pill.onFinish()
        assertEquals("Finishing", state)
        key(down = false, held = 2_000)
        assertEquals("not finished twice", "Finishing", state)
        until { state == "Failed" }
        ReflectionHelpers.callInstanceMethod<Unit>(service, "end")
        listen()
        key(down = true)
        key(down = false, held = 900)
        assertEquals("the keyboard's take goes on", "Listening", state)
    }

    @Test fun `a release that got lost ends with the next press`() {
        hold()
        key(down = true)
        assertEquals("Finishing", state)
    }

    @Test fun `a press that Android takes back can be undone`() {
        hold()
        key(down = false, held = 900, flags = android.view.KeyEvent.FLAG_CANCELED)
        assertEquals("Idle", state)
    }

    @Test fun `without holding, one press starts and the next finishes`() {
        learned(hold = false)
        type()
        key(down = true)
        microphone()
        key(down = false, held = 90)
        assertEquals("Listening", state)
        key(down = true)
        assertEquals("Finishing", state)
    }

    @Test fun `other buttons, and a locked phone, are left alone`() {
        learned()
        assertEquals(false, key(down = true, scan = 115))
        assertEquals(false, key(down = false, scan = 115))
        shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setIsDeviceLocked(true)
        assertEquals(false, key(down = true))
        assertEquals(false, key(down = false))
        assertEquals("Idle", state)
    }

    @Test fun `the widget says what a tap on it does`() {
        fun shown() = DictateWidget.views(app).apply(app, android.widget.FrameLayout(app)).findViewById<android.view.View>(R.id.button).contentDescription
        assertEquals(service.getString(R.string.dictate), shown())
        listen()
        assertEquals(service.getString(R.string.stop), shown())
        dismiss()
        assertEquals(service.getString(R.string.dictate), shown())
    }

    @Test fun `nothing is copied unannounced`() {
        Settings(service).told = false
        listen()
        type()
        deliver(checkNotNull(take))
        assertNull(clipboard.primaryClip)
        assertEquals(service.getString(R.string.copy), said)
    }

    @Test fun `the screen going off finishes`() {
        listen()
        ReflectionHelpers.getField<BroadcastReceiver>(service, "screenOff").onReceive(service, Intent(Intent.ACTION_SCREEN_OFF))
        assertEquals("Finishing", state)
    }

    @Test fun `an interruption by Android finishes`() {
        listen()
        service.onInterrupt()
        assertEquals("Finishing", state)
    }

    @Test fun `the cross gives up a short take`() {
        listen()
        dismiss()
        assertEquals("Idle", state)
        assertNull(take)
    }

    @Test fun `nothing starts in a password field, an excluded app or on a locked phone`() {
        type(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        press()
        assertEquals("Idle", state)

        Settings(service).excludedApps = "com.example.bank"
        type(app = "com.example.bank")
        press()
        assertEquals("Idle", state)

        type()
        shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setIsDeviceLocked(true)
        press()
        assertEquals("Idle", state)
    }

    @Test fun `nothing starts while the button isn't on a keyboard`() {
        type()
        ReflectionHelpers.setField(bar, "visible", false)
        press()
        assertEquals("Idle", state)
    }

    @Test fun `a take needs no field`() {
        ReflectionHelpers.callInstanceMethod<Unit>(service, "toggle")
        until { state == "Starting" }
        assertEquals("Starting", state)
        microphone()
        ReflectionHelpers.callInstanceMethod<Unit>(service, "toggle")
        assertEquals("Finishing", state)
    }

    @Test fun `what was said without a field can be copied`() {
        ReflectionHelpers.callInstanceMethod<Unit>(service, "toggle")
        until { state == "Starting" }
        microphone()
        deliver(checkNotNull(take))
        assertNull("only when asked", clipboard.primaryClip)
        val copy = ArrayList<android.view.View>()
        pill.view.findViewsWithText(copy, service.getString(R.string.copy), android.view.View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
        copy.single().performClick()
        assertEquals("yes", clipboard.primaryClip?.getItemAt(0)?.text)
        assertEquals("yes", History.of(service).said.value.first().text)
    }

    @Test fun `what the cursor is in`() {
        fun spot(kind: Int, options: Int = 0, app: String? = "com.example.chat") =
            Spot.of(EditorInfo().apply { packageName = app; inputType = kind; imeOptions = options }) { it == "com.example.bank" }
        val text = InputType.TYPE_CLASS_TEXT
        assertEquals(Spot.None, Spot.of(null) { false })
        assertEquals(Spot.Field, spot(text))
        assertEquals(Spot.Private, spot(text, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING))
        assertEquals(Spot.Private, spot(InputType.TYPE_NULL))
        for (variation in listOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        )) assertEquals(Spot.Password, spot(text or variation))
        assertEquals(Spot.Password, spot(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD))
        assertEquals("a password stays one in a private tab", Spot.Password,
            spot(text or InputType.TYPE_TEXT_VARIATION_PASSWORD, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING))
        assertEquals(Spot.Excluded, spot(text, app = "com.example.bank"))
        assertEquals(Spot.Excluded, spot(text, app = null))
    }
}
