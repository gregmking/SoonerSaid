package com.gregmking.soonersaid

import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import okhttp3.Headers.Companion.headersOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class OutboxTest {
    private val vault = Vault { javax.crypto.KeyGenerator.getInstance("AES").generateKey() }
    private val folder: File = Files.createTempDirectory("outbox").toFile()
    private val history = History(folder, vault)
    private val sound = Recording(ByteArray(9), 9)
    /** When each recording that was tried was made. */
    private val tried = mutableListOf<Long>()
    private var ready = true
    private var backup = false

    @After fun clean() {
        folder.deleteRecursively()
    }

    /** Returns once it has gone through, or given up. [answer] throws what the services say. */
    private suspend fun go(answer: (File) -> Unit = {}) = coroutineScope { outbox(this, answer).send() }

    private fun outbox(scope: CoroutineScope, answer: (File) -> Unit) = Outbox(scope, history, { ready }, { backup }) { file, _ ->
        tried += file.madeAt
        answer(file)
        history.drop(file)
    }

    private fun refusal(code: Int) = HttpError(code, headersOf())

    @Test fun `what is saved while another is being sent goes along`() = runTest {
        history.save(sound, 1)
        go { if (it.madeAt == 1L) history.save(sound, 2) }
        assertEquals(listOf(1L, 2L), tried)
        assertTrue(history.unsent.value.isEmpty())
        assertEquals(0L, currentTime)
    }

    @Test fun `without a connection it tries a few times`() = runTest {
        history.save(sound, 1)
        go { if (tried.size < 3) throw IOException("No connection") }
        assertEquals(listOf(1L, 1L, 1L), tried)
        assertEquals(360_000L, currentTime)
    }

    @Test fun `without credit it only tries again when there is a backup`() = runTest {
        history.save(sound, 1)
        go { throw refusal(402) }
        assertEquals(1, tried.size)
        backup = true
        go { throw refusal(402) }
        assertEquals(1 + 4, tried.size)
    }

    @Test fun `one that is turned down waits until the user asks`() = runTest {
        history.save(sound, 1)
        history.save(sound, 2)
        val sending = Job()
        val outbox = outbox(this + sending) { if (it.madeAt == 1L) throw refusal(422) }
        suspend fun done() = sending.children.forEach { it.join() }
        outbox.send()
        done()
        outbox.send()
        done()
        assertEquals(listOf(1L, 2L), tried)
        outbox.sendEverything()
        done()
        assertEquals(listOf(1L, 2L, 1L), tried)
        sending.cancel()
    }

    @Test fun `one that can't be read stops nothing`() = runTest {
        File(folder, "unsent/1.pcm").mkdirs() // Reading that fails.
        history.save(sound, 2)
        go()
        assertEquals(listOf(2L), tried)
    }

    @Test fun `nothing is sent while the user decides`() = runTest {
        history.save(sound, 1)
        ready = false
        go()
        assertTrue(tried.isEmpty())
    }
}
