package com.gregmking.soonersaid

import java.io.File

const val SAMPLE_RATE = 16_000
const val BYTES_PER_SECOND = SAMPLE_RATE * 2

/** Everything recorded in one take, 16 kHz mono in 16 bits. Whatever happens to a connection, this has it all. */
class Recording(private var bytes: ByteArray = ByteArray(30 * BYTES_PER_SECOND), size: Int = 0) {
    @get:Synchronized
    var size = size
        private set

    val seconds get() = (size + BYTES_PER_SECOND / 2) / BYTES_PER_SECOND

    @Synchronized
    fun add(pcm: ByteArray) {
        if (size + pcm.size > bytes.size) bytes = bytes.copyOf(maxOf(bytes.size * 2, size + pcm.size))
        pcm.copyInto(bytes, size)
        size += pcm.size
    }

    @Synchronized
    fun slice(from: Int, to: Int = size): ByteArray = bytes.copyOfRange(from, to)

    /** Written aside first, so a file that exists is a whole one. */
    fun save(file: File) {
        val aside = File(file.path + ".part")
        try {
            aside.writeBytes(slice(0))
            aside.renameTo(file)
        } finally {
            aside.delete() // Only still there if that failed.
        }
    }

    companion object {
        fun read(file: File): Recording? = file.takeIf(File::exists)?.readBytes()?.let { Recording(it, it.size) }
    }
}
