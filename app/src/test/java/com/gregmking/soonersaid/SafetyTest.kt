package com.gregmking.soonersaid

import org.junit.Assert.*
import org.junit.Test

class SafetyTest {
    @Test fun `the same empty composer does not identify a session`() {
        val session = EditorSession()
        val empty = Around("", "")
        val start = session.revision
        assertFalse(session.unchanged(start, null, null))
        assertTrue(session.unchanged(start, empty, empty))
        session.invalidate()
        assertFalse(session.unchanged(start, empty, empty))
        val next = session.revision
        session.update(true, true)
        session.update(true, false)
        assertFalse(session.unchanged(next, empty, empty))
    }

    @Test fun `confirmation requires the expected edit`() {
        val session = EditorSession()
        val before = Around("Hi ", "!", "Joe", 3)
        assertTrue(session.confirms(before, "Sam", Around("Hi Sam", "!", offset = 6)))
        assertFalse(session.confirms(before, "Sam", Around("Hi Sam", "!", offset = 10)))
        assertFalse(session.confirms(before, "Sam", null))
        assertFalse(session.confirms(before, "Sam", Around("Hi ", "Joe!")))
    }

    @Test fun `frozen blocks ignore late audio`() {
        val bytes = ByteArray(180000) { it.toByte() }
        val recording = Recording(bytes)
        recording.freeze()
        recording.add(byteArrayOf(1, 2))
        assertArrayEquals(bytes.copyOfRange(65321, bytes.size), recording.slice(65321))
    }
}
