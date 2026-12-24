package com.gregmking.soonersaid

import android.content.Context
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** One dictation: the [text] as it was typed, and what was [heard] where that is something else. */
data class Said(val at: Long, val text: String, val heard: String? = null)

/** The last dictations, and recordings that are still to be sent. Both stay on this phone and out of its backups. */
class History(private val folder: File) {
    private val saidFile = File(folder, "recent.json")
    private val aside = File(folder, "recent.json.part")
    private val recordings = File(folder, "unsent")

    private val _said = MutableStateFlow(read())
    /** Newest first. */
    val said: StateFlow<List<Said>> = _said.asStateFlow()

    private val _unsent = MutableStateFlow(list())
    /** Oldest first, each named after when it was made. */
    val unsent: StateFlow<List<File>> = _unsent.asStateFlow()

    init {
        // Android stopped the app while it wrote these.
        recordings.listFiles { file -> file.extension == "part" }?.forEach(File::delete)
        // Up to version 1.1.0 there was room for one.
        val old = File(folder, "unsent.pcm")
        if (old.exists() && recordings.isReady() && old.renameTo(File(recordings, "${old.lastModified()}.pcm"))) _unsent.value = list()
    }

    @Synchronized
    fun add(new: Said) = write((listOf(new) + _said.value).take(MOST))

    @Synchronized
    fun clear() {
        _said.value = emptyList()
        // Deleted rather than written anew, which takes room.
        saidFile.delete()
        aside.delete()
    }

    /** Null when there is no room for it. */
    @Synchronized
    fun save(recording: Recording, at: Long = System.currentTimeMillis()): File? {
        if (!recordings.isReady()) return null
        var name = at
        while (File(recordings, "$name.pcm").exists()) name++
        val file = File(recordings, "$name.pcm")
        return try {
            recording.save(file)
            _unsent.value = list()
            file.takeIf(File::exists)
        } catch (_: IOException) {
            null
        }
    }

    @Synchronized
    fun drop(recording: File) {
        recording.delete()
        _unsent.value = list()
    }

    private fun File.isReady() = isDirectory || mkdirs()

    private fun list() = recordings.listFiles { file -> file.extension == "pcm" }.orEmpty().sortedBy(File::madeAt)

    private fun read(): List<Said> = try {
        val all = JSONArray(saidFile.readText())
        List(all.length()) { i -> all.getJSONObject(i).run { Said(getLong("at"), getString("text"), if (has("heard")) getString("heard") else null) } }
    } catch (_: IOException) {
        emptyList()
    } catch (_: JSONException) {
        emptyList()
    }

    private fun write(all: List<Said>) {
        _said.value = all
        val json = JSONArray(all.map { JSONObject().put("at", it.at).put("text", it.text).putOpt("heard", it.heard) })
        try {
            aside.writeText(json.toString())
            aside.renameTo(saidFile)
        } catch (_: IOException) {
            // Without room on the phone, they are there until the app stops.
        }
    }

    companion object {
        const val MOST = 10
        @Volatile private var shared: History? = null

        /** The keyboard button and the app's screens look at the same one. */
        fun of(context: Context): History = shared ?: synchronized(this) {
            shared ?: History(context.applicationContext.noBackupFilesDir).also { shared = it }
        }
    }
}

val File.madeAt get() = nameWithoutExtension.toLongOrNull() ?: 0L
