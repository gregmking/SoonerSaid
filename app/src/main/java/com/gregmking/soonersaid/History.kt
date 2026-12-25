package com.gregmking.soonersaid

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** One dictation: the [text] as it was typed. */
data class Said(val at: Long, val text: String, val original: String? = null)

/** The last dictations, and recordings that are still to be sent. Both stay on this phone and out of its backups. */
class History internal constructor(private val folder: File, private val vault: Vault) {
    private val legacy = File(folder, "recent.json")
    private val saidFile = File(folder, "recent.enc")
    private val aside = File(folder, "recent.json.part")
    private val recordings = File(folder, "unsent")

    private val _said = MutableStateFlow(read())
    /** Newest first. */
    val said: StateFlow<List<Said>> = _said.asStateFlow()

    private val _unsent = MutableStateFlow(list())
    /** Oldest first, each named after when it was made. */
    val unsent: StateFlow<List<File>> = _unsent.asStateFlow()

    init {
        if (legacy.exists() && !saidFile.exists() && _said.value.isNotEmpty()) write(_said.value)
        // Android stopped the app while it wrote these.
        aside.delete()
        recordings.listFiles { file -> file.extension == "part" }?.forEach(File::delete)
        expire()
        // A crash between the transcript rename and retiring the audio must not send it twice.
        _unsent.value.filter { file -> _said.value.any { it.at == file.madeAt } }.forEach(::drop)
        // Up to version 1.1.0 there was room for one.
        val old = File(folder, "unsent.pcm")
        if (old.exists() && recordings.isReady() && old.renameTo(File(recordings, "${old.lastModified()}.pcm"))) _unsent.value = list()
    }

    /** Recordings are kept for a week. The button's service can run for longer than that. */
    @Synchronized
    fun expire(now: Long = System.currentTimeMillis()) {
        list().filter { it.lastModified() < now - java.util.concurrent.TimeUnit.DAYS.toMillis(7) }.forEach(File::delete)
        _unsent.value = list()
    }

    @Synchronized
    fun add(new: Said) = write((listOf(new) + _said.value.filterNot { it.at == new.at }).take(MOST))

    @Synchronized
    fun complete(file: File, text: String, original: String): Boolean {
        if (file !in _unsent.value) return false
        if (text.isNotBlank() && !add(Said(file.madeAt, text, original.takeIf { it != text }))) {
            throw IOException("Unable to persist recovered transcript")
        }
        drop(file)
        return true
    }

    @Synchronized
    fun clear() {
        _said.value = emptyList()
        // Deleted rather than written anew, which takes room.
        legacy.delete()
        saidFile.delete()
        aside.delete()
    }

    /** Null when there is no room for it. */
    @Synchronized
    fun save(recording: Recording, at: Long = System.currentTimeMillis()): File? {
        if (!recordings.isReady()) return null
        var name = at
        while (_unsent.value.any { it.madeAt == name } || _said.value.any { it.at == name }) name++
        val file = File(recordings, "$name.take")
        return try {
            recording.save(file, vault)
            _unsent.value = list()
            file.takeIf(File::exists)
        } catch (_: IOException) {
            null
        }
    }

    suspend fun savePending(recording: Recording): File? {
        var pending: File? = null
        try {
            withContext(Dispatchers.IO) { pending = save(recording) }
            return pending
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            withContext(NonCancellable + Dispatchers.IO) { pending?.let(::drop) }
            throw cancel
        }
    }

    @Synchronized
    fun drop(recording: File) {
        recording.delete()
        _unsent.value = list()
    }

    fun load(file: File): Recording? {
        if (file !in unsent.value) return null
        return Recording.read(file, vault)
    }

    private fun File.isReady() = isDirectory || mkdirs()

    private fun list() = recordings.listFiles { file -> file.extension in setOf("pcm", "take") }.orEmpty().sortedBy(File::madeAt)

    private fun read(): List<Said> = try {
        val all = JSONArray(if (saidFile.exists()) vault.decrypt(saidFile.readBytes(), "history").decodeToString() else legacy.readText())
        List(all.length()) { i -> all.getJSONObject(i).run { Said(getLong("at"), getString("text"), optString("original").takeIf(String::isNotEmpty)) } }
    } catch (_: IOException) {
        emptyList()
    } catch (_: JSONException) {
        emptyList()
    }

    private fun write(all: List<Said>): Boolean {
        _said.value = all
        val json = JSONArray(all.map { JSONObject().put("at", it.at).put("text", it.text).put("original", it.original) })
        try {
            aside.writeBytes(vault.encrypt(json.toString().toByteArray(), "history"))
            if (!aside.renameTo(saidFile)) return false
            legacy.delete()
            return true
        } catch (_: IOException) {
            return false
        } finally {
            aside.delete()
        }
    }

    companion object {
        const val MOST = 10
        @Volatile private var shared: History? = null

        /** The keyboard button and the app's screens look at the same one. */
        fun of(context: Context): History = shared ?: synchronized(this) {
            shared ?: History(context.applicationContext.noBackupFilesDir, Vault.of(context)).also { shared = it }
        }
    }
}

val File.madeAt get() = nameWithoutExtension.toLongOrNull() ?: 0L
