package com.gregmking.soonersaid

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.concurrent.thread
import kotlin.math.sqrt

const val SAMPLE_RATE = 16_000
const val BYTES_PER_SECOND = SAMPLE_RATE * 2

/** Reads the microphone in tenths of a second: 16 kHz mono, 16-bit little-endian. */
class Recorder(private val onChunk: (pcm: ByteArray, level: Float) -> Unit) {
    @Volatile private var running = false
    private var worker: Thread? = null

    /** False when the microphone can't be opened. The caller has checked RECORD_AUDIO. */
    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, BYTES_PER_SECOND),
            )
        } catch (_: RuntimeException) {
            return false
        }
        try {
            record.startRecording()
        } catch (_: IllegalStateException) {
            // Checked just below.
        }
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            record.release()
            return false
        }
        running = true
        worker = thread(name = "recorder") {
            val chunk = ByteArray(BYTES_PER_SECOND / 10)
            // One chunk more after stop, so the end of the last word isn't cut off.
            var last = false
            while (!last) {
                last = !running
                val read = record.read(chunk, 0, chunk.size)
                if (read <= 0) break
                val pcm = chunk.copyOf(read)
                onChunk(pcm, level(pcm))
            }
            record.stop()
            record.release()
        }
        return true
    }

    /** Returns once the last chunk has been delivered; takes up to two tenths of a second. */
    fun stop() {
        running = false
        worker?.join(1000)
        worker = null
    }

    private fun level(pcm: ByteArray): Float {
        var sum = 0.0
        for (i in 0 until pcm.size - 1 step 2) {
            val sample = (pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)
            sum += sample.toDouble() * sample
        }
        return (sqrt(sum / (pcm.size / 2)) / Short.MAX_VALUE).toFloat()
    }
}
