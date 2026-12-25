package com.gregmking.soonersaid

import java.io.File
import java.io.IOException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink

const val SAMPLE_RATE = 16_000
const val BYTES_PER_SECOND = SAMPLE_RATE * 2
const val MAX_AUDIO = BYTES_PER_SECOND * 600

/** The stream and both upload paths share bounded blocks, including during reconnect. */
class Recording(initial: ByteArray = byteArrayOf(), length: Int = initial.size) {
    private val blocks = ArrayList<ByteArray>()
    private var frozen = false
    @Volatile var size = 0
        private set
    val seconds get() = size / BYTES_PER_SECOND

    init { if (length > 0) add(initial.copyOfRange(0, length)) }

    @Synchronized fun freeze() { frozen = true }

    @Synchronized fun add(pcm: ByteArray) {
        if (frozen) return
        append(pcm)
    }

    @Synchronized fun pad(count: Int) { if (count > 0) append(ByteArray(count)) }

    private fun append(pcm: ByteArray) {
        var pos = 0
        while (pos < pcm.size && size < MAX_AUDIO) {
            val offset = size % BLOCK
            if (offset == 0) blocks.add(ByteArray(BLOCK))
            val n = minOf(BLOCK - offset, pcm.size - pos, MAX_AUDIO - size)
            pcm.copyInto(blocks.last(), offset, pos, pos + n)
            size += n
            pos += n
        }
    }

    @Synchronized fun slice(from: Int, to: Int = size): ByteArray {
        require(from in 0..to && to <= size)
        val bytes = ByteArray(to - from)
        var pos = from
        while (pos < to) {
            val offset = pos % BLOCK
            val n = minOf(to - pos, BLOCK - offset)
            blocks[pos / BLOCK].copyInto(bytes, pos - from, offset, offset + n)
            pos += n
        }
        return bytes
    }

    fun body(from: Int, wav: Boolean = false) = object : RequestBody() {
        val end = size
        override fun contentLength() = (end - from).toLong() + if (wav) 44 else 0
        override fun contentType() = (if (wav) "audio/wav" else "application/octet-stream").toMediaType()
        override fun writeTo(sink: BufferedSink) {
            if (wav) sink.write(wavHeader(end - from))
            for (i in from until end step BLOCK) sink.write(slice(i, minOf(i + BLOCK, end)))
        }
    }

    internal fun save(file: File, vault: Vault) {
        val aside = File(file.path + ".part")
        try {
            aside.outputStream().use { out ->
                val end = size
                val data = java.io.DataOutputStream(out)
                data.writeInt(end)
                for (i in 0 until end step BLOCK) {
                    val block = slice(i, minOf(i + BLOCK, end))
                    data.write(vault.encrypt(block, "${file.name}:$end:$i"))
                }
                out.fd.sync()
            }
            if (!aside.renameTo(file)) throw IOException("Recording could not be committed")
        } finally { aside.delete() }
    }

    companion object {
        private const val BLOCK = 64 * 1024
        internal fun read(file: File, vault: Vault): Recording? {
            if (file.length() !in 1..(MAX_AUDIO + 16_384).toLong()) return null
            val recording = Recording()
            val protected = file.extension == "take"
            java.io.DataInputStream(file.inputStream()).use { input ->
                val bytes = if (protected) input.readInt() else file.length().toInt()
                if (bytes !in 1..MAX_AUDIO) return null
                for (i in 0 until bytes step BLOCK) {
                    val block = ByteArray(minOf(BLOCK, bytes - i) + if (protected) 28 else 0)
                    input.readFully(block)
                    recording.add(if (protected) vault.decrypt(block, "${file.name}:$bytes:$i") else block)
                }
                if (input.read() != -1) return null
            }
            return recording
        }
    }
}

/** Decaying peak so one loud transient cannot silence the rest of a take. */
internal class VoiceLevels {
    private var peak = 0f
    private var quiet = 0
    private var loudest = 0f
    /** Of this stretch, how many tenths of a second may be a soft voice, and whether any is surely a voice. */
    private var soft = 0
    private var clear = false

    /** Whether this stretch sounds like someone spoke, next to the voice so far. One soft tenth is more likely a tap or a click. */
    val spoken get() = clear || soft >= 2

    /** A new stretch begins. */
    fun next() {
        soft = 0
        clear = false
    }

    fun observe(level: Float): Int {
        loudest = maxOf(loudest, level)
        if (level > 0f && level >= loudest * 0.09f) soft++
        if (level > 0f && level >= loudest * 0.25f) clear = true
        peak = maxOf(level, peak * 0.94f)
        quiet = if (level <= peak * 0.15f) quiet + 1 else 0
        return quiet
    }
}
