package com.gregmking.soonersaid

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FormatAheadTest {
    private val here = Place("I said ")
    private val asked = mutableListOf<String>()

    @Test fun `used only for the same words in the same place`() = runTest {
        val ahead = FormatAhead(this, { true }) { text, _ -> asked += text; "[$text]" }
        ahead.begin("one two", here)
        runCurrent()
        assertEquals("[one two]", ahead.result("one two", here))
        assertNull(ahead.result("One, two.", here))
        assertNull(ahead.result("one two three", here))
        assertNull(ahead.result("one two", Place("Elsewhere ")))
        ahead.begin("one two", here) // identical request
        ahead.begin("one two three", here)
        runCurrent()
        assertEquals(listOf("one two", "one two three"), asked)
        assertEquals("[one two three]", ahead.result("one two three", here))
    }

    @Test fun `waits for an answer on its way`() = runTest {
        val reply = CompletableDeferred<String?>()
        val ahead = FormatAhead(this, { true }) { _, _ -> reply.await() }
        ahead.begin("one two", here)
        val result = async { ahead.result("one two", here) }
        runCurrent()
        assertFalse(result.isCompleted)
        reply.complete("done")
        assertEquals("done", result.await())
    }

    @Test fun `asks nothing when there is no room for guesses`() = runTest {
        val ahead = FormatAhead(this, { false }) { text, _ -> asked += text; text }
        ahead.begin("one two", here)
        runCurrent()
        assertEquals(emptyList<String>(), asked)
        assertNull(ahead.result("one two", here))
    }
}
