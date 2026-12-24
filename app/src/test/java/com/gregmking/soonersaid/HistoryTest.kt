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
@Config(sdk = [36])
class HistoryTest {
    private val folder: File = Files.createTempDirectory("history").toFile()
    private val sound = Recording(ByteArray(9) { it.toByte() }, 9)

    @After fun clean() {
        folder.deleteRecursively()
    }

    @Test fun `the last ten dictations are still there after a restart`() {
        val history = History(folder)
        for (i in 1L..12L) history.add(Said(i, "Text $i", "heard $i".takeIf { i % 2 == 0L }))
        val again = History(folder).said.value
        assertEquals(history.said.value, again)
        assertEquals((12L downTo 3L).toList(), again.map(Said::at))
        assertEquals("heard 12" to null, again[0].heard to again[1].heard)
        history.clear()
        assertTrue(History(folder).said.value.isEmpty())
    }

    @Test fun `several recordings wait, oldest first, until they are dropped`() {
        val history = History(folder)
        val second = history.save(sound, 2_000)!!
        val first = history.save(sound, 1_000)!!
        val same = history.save(sound, 1_000)!!
        assertEquals(listOf(first, same, second), History(folder).unsent.value)
        assertArrayEquals(sound.slice(0), Recording.read(first)!!.slice(0))
        history.drop(first)
        assertFalse(first.exists())
        assertEquals(listOf(same, second), history.unsent.value)
    }

    @Test fun `nothing is left behind of what was cleared or couldn't be saved`() {
        val history = History(folder)
        history.add(Said(1, "Text"))
        history.clear()
        assertFalse(File(folder, "recent.json").exists())
        val file = history.save(sound, 1_000)!!
        val half = File(file.path + ".part").apply { writeText("half") }
        assertEquals(listOf(file), History(folder).unsent.value)
        assertFalse(half.exists())
        // A folder with something in it can't be replaced by a file.
        val taken = File(folder, "taken").apply { mkdirs() }
        File(taken, "something").writeText("")
        sound.save(taken)
        assertFalse(File(taken.path + ".part").exists())
    }

    @Test fun `a recording from an earlier version is taken along`() {
        sound.save(File(folder, "unsent.pcm"))
        assertEquals(1, History(folder).unsent.value.size)
        assertFalse(File(folder, "unsent.pcm").exists())
        assertEquals(1, History(folder).unsent.value.size)
    }

    @Test fun `a damaged list is no reason to stop`() {
        File(folder, "recent.json").writeText("[{")
        assertTrue(History(folder).said.value.isEmpty())
    }
}
