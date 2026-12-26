package com.gregmking.soonersaid

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionKeyTest {
    private val side = KeyIdentity(250, KeyEvent.KEYCODE_UNKNOWN, "gpio-keys")

    @Test fun `a button is remembered as it was`() {
        for (key in listOf(side, KeyIdentity(0, 1082, ""), KeyIdentity(3, 4, "two words"))) assertEquals(key, KeyIdentity.parse(key.toString()))
        for (broken in listOf(null, "", "250", "a b c")) assertNull(KeyIdentity.parse(broken))
    }

    @Test fun `what the phone needs is never taken over`() {
        assertTrue(side.usable(types = false, external = false))
        assertTrue("a maker's own code", KeyIdentity(0, 1082, "").usable(types = false, external = false))
        assertFalse(side.usable(types = true, external = false))
        assertFalse(side.usable(types = false, external = true))
        assertFalse("nothing to know it by", KeyIdentity(0, KeyEvent.KEYCODE_UNKNOWN, "gpio-keys").usable(types = false, external = false))
        for (code in listOf(
            KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_APP_SWITCH, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT, KeyEvent.KEYCODE_META_LEFT,
        )) assertFalse("$code", KeyIdentity(9, code, "gpio-keys").usable(types = false, external = false))
    }

    @Test fun `a brand is only named on its own phones`() {
        assertEquals("Essential Key", side.name("Nothing"))
        assertEquals("Button 250", side.name("Google"))
    }

    @Test fun `holding takes a button that says when it is let go`() {
        assertTrue(Heard(side, 400).canHold)
        assertFalse(Heard(side).canHold)
        assertFalse("down and up at once", Heard(side, 2).canHold)
    }
}
