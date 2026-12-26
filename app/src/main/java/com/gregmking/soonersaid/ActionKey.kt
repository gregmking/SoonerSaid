package com.gregmking.soonersaid

import android.os.Build
import android.view.KeyEvent
import kotlinx.coroutines.flow.MutableStateFlow

/** One button on the phone. Buttons without a key code of their own are told apart by [scan] and [device]. */
data class KeyIdentity(val scan: Int, val code: Int, val device: String) {
    /** Whether dictation may take it over: never what types, or what the phone can't be used without. */
    fun usable(types: Boolean, external: Boolean) =
        !types && !external && (scan != 0 || code != KeyEvent.KEYCODE_UNKNOWN) && code !in TAKEN

    fun name(maker: String = Build.MANUFACTURER) = when {
        code == KeyEvent.KEYCODE_UNKNOWN && scan == 250 && maker.equals("nothing", ignoreCase = true) -> "Essential Key"
        code == KeyEvent.KEYCODE_CAMERA -> "Camera button"
        code == KeyEvent.KEYCODE_ASSIST || code == KeyEvent.KEYCODE_VOICE_ASSIST -> "Assistant button"
        else -> "Button ${if (scan != 0) scan else code}"
    }

    override fun toString() = "$scan $code $device"

    companion object {
        fun of(event: KeyEvent) = KeyIdentity(event.scanCode, event.keyCode, event.device?.name.orEmpty())

        fun parse(text: String?): KeyIdentity? {
            val parts = text?.split(' ', limit = 3)?.takeIf { it.size == 3 } ?: return null
            return KeyIdentity(parts[0].toIntOrNull() ?: return null, parts[1].toIntOrNull() ?: return null, parts[2])
        }

        private val TAKEN = setOf(
            KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_SLEEP, KeyEvent.KEYCODE_WAKEUP, KeyEvent.KEYCODE_SOFT_SLEEP, KeyEvent.KEYCODE_ENDCALL, KeyEvent.KEYCODE_CALL,
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_MUTE,
            KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_APP_SWITCH, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_ESCAPE,
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_MOVE_END,
            KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_STOP,
            // Half a press of a camera button, which its whole press follows.
            KeyEvent.KEYCODE_FOCUS,
            KeyEvent.KEYCODE_SYSTEM_NAVIGATION_UP, KeyEvent.KEYCODE_SYSTEM_NAVIGATION_DOWN, KeyEvent.KEYCODE_SYSTEM_NAVIGATION_LEFT, KeyEvent.KEYCODE_SYSTEM_NAVIGATION_RIGHT,
        ) + (KeyEvent.KEYCODE_SHIFT_LEFT..KeyEvent.KEYCODE_SHIFT_RIGHT) + (KeyEvent.KEYCODE_ALT_LEFT..KeyEvent.KEYCODE_ALT_RIGHT) +
            (KeyEvent.KEYCODE_CTRL_LEFT..KeyEvent.KEYCODE_FUNCTION)
    }
}

/** A button that was pressed while one was asked for. [held] is how long, or null while it hasn't come up. */
data class Heard(val key: KeyIdentity, val held: Long? = null) {
    /** Some buttons only report that they were used, not for how long. */
    val canHold get() = held != null && held >= 30
}

/** Between the page that asks for a button and the service that hears it. */
object KeyEar {
    val listening = MutableStateFlow(false)
    val heard = MutableStateFlow<Heard?>(null)
}
