package com.gregmking.soonersaid

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FormatAheadTest {
    private var time = 0L
    private val asked = mutableListOf<String>()

    @Test fun `used only for the same words`() = runTest {
        val ahead = FormatAhead(this, Allowance { time }) { asked += it; "[$it]" }
        ahead.begin("one two")
        runCurrent()
        assertEquals("[one two]", ahead.result("One, two."))
        assertNull(ahead.result("one two three"))
        ahead.begin("One two.") // the same words: no second request
        ahead.begin("one two three")
        runCurrent()
        assertEquals(listOf("one two", "one two three"), asked)
        assertNull(ahead.result("one two"))
        assertEquals("[one two three]", ahead.result("one two three"))
    }

    @Test fun `waits for an answer on its way`() = runTest {
        val reply = CompletableDeferred<String?>()
        val ahead = FormatAhead(this, Allowance { time }) { reply.await() }
        ahead.begin("one two")
        val result = async { ahead.result("one two") }
        runCurrent()
        assertFalse(result.isCompleted)
        reply.complete("done")
        assertEquals("done", result.await())
    }

    @Test fun `stops guessing for a minute after a failure`() = runTest {
        val ahead = FormatAhead(this, Allowance { time }) { asked += it; null }
        ahead.begin("one")
        runCurrent()
        assertNull(ahead.result("one"))
        ahead.begin("one two")
        runCurrent()
        assertEquals(1, asked.size)
        time += 60_000
        ahead.begin("one two")
        runCurrent()
        assertEquals(2, asked.size)
    }

    @Test fun `guesses are limited by the minute`() {
        val allowance = Allowance { time }
        repeat(6) { assertTrue(allowance.take("short")) }
        assertFalse(allowance.take("short"))
        time += 60_000
        assertTrue(allowance.take("short"))
        assertFalse(allowance.take("x".repeat(7000)))
    }
}
