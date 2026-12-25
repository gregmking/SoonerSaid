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

    @Test fun `unsafe model output cannot win by consensus`() {
        for ((said, answer) in listOf(
            "do not send it" to "Do send it.", "pay 15 dollars" to "Pay 50 dollars.",
            "Alice called Bob" to "Bob called Alice.", "yes" to "", "maybe tomorrow" to "Tomorrow.",
            "send -5" to "Send 5", "pay 1.50" to "Pay 150", "give 5 mg" to "Give 5 kg",
        )) assertFalse(said, Fidelity.preserves(said, answer))
        assertTrue(Fidelity.preserves("one hundred dollars", "$100"))
        assertTrue(Fidelity.preserves("um uh", ""))
    }

    @Test fun `formatting a spoken price cannot change the amount`() {
        assertFalse(Fidelity.preserves("one hundred dollars", "$500"))
        assertFalse(Fidelity.preserves("pay twenty five dollars", "Pay $52."))
        assertTrue(Fidelity.preserves("one hundred and twenty five dollars", "$125"))
    }

    @Test fun `frozen blocks ignore late audio`() {
        val bytes = ByteArray(180000) { it.toByte() }
        val recording = Recording(bytes)
        recording.freeze()
        recording.add(byteArrayOf(1, 2))
        assertArrayEquals(bytes.copyOfRange(65321, bytes.size), recording.slice(65321))
        val buffer = okio.Buffer()
        recording.body(123).writeTo(buffer)
        assertArrayEquals(bytes.copyOfRange(123, bytes.size), buffer.readByteArray())
    }
}
