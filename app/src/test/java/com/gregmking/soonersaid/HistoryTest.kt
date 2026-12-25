package com.gregmking.soonersaid

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class HistoryTest {
    private val vault = Vault { javax.crypto.KeyGenerator.getInstance("AES").generateKey() }
    private val folder: File = Files.createTempDirectory("history").toFile()
    private val sound = Recording(ByteArray(9) { it.toByte() }, 9)

    @After fun clean() {
        folder.deleteRecursively()
    }

    @Test fun `the last ten dictations are still there after a restart`() {
        val history = History(folder, vault)
        for (i in 1L..12L) history.add(Said(i, "Text $i"))
        val again = History(folder, vault).said.value
        assertEquals(history.said.value, again)
        assertEquals((12L downTo 3L).toList(), again.map(Said::at))
        history.clear()
        assertTrue(History(folder, vault).said.value.isEmpty())
    }

    @Test fun `several recordings wait, oldest first, until they are dropped`() {
        val history = History(folder, vault)
        val second = history.save(sound, 2_000)!!
        val first = history.save(sound, 1_000)!!
        val same = history.save(sound, 1_000)!!
        assertEquals(listOf(first, same, second), History(folder, vault).unsent.value)
        assertArrayEquals(sound.slice(0), Recording.read(first, vault)!!.slice(0))
        history.drop(first)
        assertFalse(first.exists())
        assertEquals(listOf(same, second), history.unsent.value)
    }

    @Test fun `nothing is left behind of what was cleared or couldn't be saved`() {
        val history = History(folder, vault)
        history.add(Said(1, "Text"))
        history.clear()
        assertFalse(File(folder, "recent.json").exists())
        val file = history.save(sound, 1_000)!!
        val half = File(file.path + ".part").apply { writeText("half") }
        assertEquals(listOf(file), History(folder, vault).unsent.value)
        assertFalse(half.exists())
        // A folder with something in it can't be replaced by a file.
        val taken = File(folder, "taken").apply { mkdirs() }
        File(taken, "something").writeText("")
        org.junit.Assert.assertThrows(java.io.IOException::class.java) { sound.save(taken, vault) }
        assertFalse(File(taken.path + ".part").exists())
    }

    @Test fun `a recording is dropped after a week, without a restart`() {
        val history = History(folder, vault)
        val day = 24 * 3_600_000L
        val old = history.save(sound, 10 * day)!!
        old.setLastModified(10 * day)
        val new = history.save(sound, 15 * day)!!
        new.setLastModified(15 * day)
        history.expire(now = 18 * day)
        assertEquals(listOf(new), history.unsent.value)
        assertFalse(old.exists())
    }

    @Test fun `a recording from an earlier version is taken along`() {
        File(folder, "unsent.pcm").writeBytes(sound.slice(0))
        assertEquals(1, History(folder, vault).unsent.value.size)
        assertFalse(File(folder, "unsent.pcm").exists())
        assertEquals(1, History(folder, vault).unsent.value.size)
    }

    @Test fun `a damaged list is no reason to stop`() {
        File(folder, "recent.json").writeText("[{")
        assertTrue(History(folder, vault).said.value.isEmpty())
    }

    @Test fun `authenticated pending audio rejects corruption and deletion wins over completion`() {
        val history = History(folder, vault)
        val file = history.save(sound)!!
        val bytes = file.readBytes()
        bytes[bytes.lastIndex] = (bytes.last() + 1).toByte()
        file.writeBytes(bytes)
        org.junit.Assert.assertThrows(java.io.IOException::class.java) { history.load(file) }
        history.drop(file)
        assertFalse(history.complete(file, "Recovered", "Original"))
        assertTrue(history.said.value.isEmpty())
    }
}
