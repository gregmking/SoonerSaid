package com.gregmking.soonersaid

import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Sends the recordings that are still waiting in [history], one at a time. Main thread only. */
class Outbox(
    private val scope: CoroutineScope,
    private val history: History,
    /** Not while the user is still deciding about a recording: that one is among those waiting. */
    private val ready: () -> Boolean,
    /** Whether someone else can step in when ElevenLabs refuses the key or has no credit left. */
    private val hasBackup: () -> Boolean,
    /** In milliseconds, before each try. */
    private val waits: List<Long> = listOf(0, 60_000, 300_000, 1_800_000),
    /** Makes text of a recording and puts it where the user finds it. Throws when that isn't possible now. */
    private val deliver: suspend (File, Recording) -> Unit,
) {
    private var tries: Job? = null
    private var busy = false
    /** Trying these again by itself would only cost data. */
    private val setAside = mutableSetOf<File>()

    /** Now, and a few times later when that fails. What is added meanwhile goes along. */
    fun send() {
        if (busy) return
        if (history.unsent.value.isNotEmpty()) history.expire()
        if (history.unsent.value.isEmpty()) return
        tries?.cancel()
        tries = scope.launch {
            for (wait in waits) {
                delay(wait)
                if (sendAll()) return@launch
            }
        }
    }

    /** The user asks for it, so nothing is left out. */
    fun sendEverything() {
        setAside.clear()
        send()
    }

    /** Whether there is no use in trying again soon. */
    private suspend fun sendAll(): Boolean {
        busy = true
        try {
            while (ready()) {
                val file = history.unsent.value.find { it !in setAside } ?: return true
                try {
                    read(file)?.let { deliver(file, it) }
                    // Also when it can't be read, or not be deleted: once is enough.
                    setAside += file
                } catch (e: HttpError) {
                    when {
                        e.code in listOf(401, 402, 403) -> return !hasBackup()
                        e.code == 429 || e.code >= 500 -> return false
                        // Something about this one: the others may be fine.
                        else -> setAside += file
                    }
                } catch (_: IOException) {
                    return false
                }
            }
            return false
        } finally {
            busy = false
        }
    }

    /** Null when it's damaged, or was deleted a moment ago. */
    private suspend fun read(file: File) = withContext(Dispatchers.IO) {
        try {
            history.load(file)
        } catch (_: IOException) {
            null
        }
    }
}
