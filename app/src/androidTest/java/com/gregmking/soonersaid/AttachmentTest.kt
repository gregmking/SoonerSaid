package com.gregmking.soonersaid

import android.os.SystemClock
import android.view.WindowInsets
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Enable the debug accessibility service first. Never opens the mic or calls a provider. */
@RunWith(AndroidJUnit4::class)
class AttachmentTest {
    @Test fun focusAndKeyboardLifetime() {
        // Starting instrumentation can kill the bound service. Allow it to reconnect before opening the editor.
        val deadline = SystemClock.elapsedRealtime() + 90_000
        while (!DictationService.connected.value && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(100)
        assertTrue("Enable the debug service in Accessibility settings", DictationService.connected.value)
        ActivityScenario.launch(EditorActivity::class.java).use { screen ->
            fun await(description: String, predicate: (EditorActivity) -> Boolean) {
                val until = SystemClock.elapsedRealtime() + 5_000
                do {
                    var satisfied = false
                    screen.onActivity { satisfied = predicate(it) }
                    if (satisfied) return
                    SystemClock.sleep(30)
                } while (SystemClock.elapsedRealtime() < until)
                throw AssertionError(description)
            }
            await("Enable the debug service and unlock the phone") { DictationService.connected.value && it.hasWindowFocus() }
            repeat(3) {
                screen.onActivity {
                    it.first.requestFocus()
                    it.window.insetsController?.show(WindowInsets.Type.ime())
                }
                await("The keyboard and bar must appear together") {
                    it.first.hasFocus() && it.first.rootWindowInsets.isVisible(WindowInsets.Type.ime()) && DictationService.showing
                }
                screen.onActivity { it.second.requestFocus() }
                await("The second editor must retain focus") { it.second.hasFocus() && DictationService.showing }
                screen.onActivity { it.password.requestFocus() }
                await("Password field must suppress the bar") { !DictationService.showing && it.password.hasFocus() }
                screen.onActivity { it.first.requestFocus() }
                await("Bar did not return") { DictationService.showing }
                screen.onActivity { it.window.insetsController?.hide(WindowInsets.Type.ime()) }
                await("Bar remained after keyboard close") { !DictationService.showing && !it.first.rootWindowInsets.isVisible(WindowInsets.Type.ime()) }
            }
            screen.onActivity { assertTrue(it.first.text.isEmpty() && it.second.text.isEmpty()) }
        }
    }
}
