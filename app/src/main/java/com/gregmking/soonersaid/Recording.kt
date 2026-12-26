package com.gregmking.soonersaid

import java.io.File
import java.io.IOException
const val SAMPLE_RATE = 16_000
const val BYTES_PER_SECOND = SAMPLE_RATE * 2
const val MAX_SECONDS = 570
const val MAX_AUDIO = BYTES_PER_SECOND * MAX_SECONDS

/** Audio shared by the microphone, live stream and encrypted retry queue. */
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
            java.io.DataInputStream(file.inputStream()).use { input ->
                val bytes = input.readInt()
                if (bytes !in 1..MAX_AUDIO) return null
                for (i in 0 until bytes step BLOCK) {
                    val block = ByteArray(minOf(BLOCK, bytes - i) + 28)
                    input.readFully(block)
                    recording.add(vault.decrypt(block, "${file.name}:$bytes:$i"))
                }
                if (input.read() != -1) return null
            }
            return recording
        }
    }
}
