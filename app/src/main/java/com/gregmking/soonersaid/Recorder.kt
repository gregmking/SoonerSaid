package com.gregmking.soonersaid

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.concurrent.thread
import kotlin.math.sqrt

/** Reads the microphone in tenths of a second. Both callbacks come on the recorder's own thread. */
class Recorder(
    private val onChunk: (pcm: ByteArray, level: Float) -> Unit,
    /** The microphone stopped, or went silent because a call or another app has it. */
    private val onLost: () -> Unit,
) {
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
            var silent = 0
            // One chunk more after stop, so the end of the last word isn't cut off.
            var last = false
            while (!last) {
                last = !running
                val read = record.read(chunk, 0, chunk.size)
                if (read <= 0) {
                    if (running) onLost()
                    break
                }
                val pcm = chunk.copyOf(read)
                val level = level(pcm)
                onChunk(pcm, level)
                silent = if (level == 0f) silent + 1 else 0
                if (silent >= LOST_CHUNKS && running && record.activeRecordingConfiguration?.isClientSilenced == true) {
                    silent = 0
                    onLost()
                }
            }
            runCatching { record.stop() }
            record.release()
        }
        return true
    }

    /** Lets go of the microphone without waiting for it. */
    fun stop() {
        running = false
    }

    /** Returns once the last chunk has been delivered, so for when something may still be being said. Takes up to two tenths of a second. */
    fun finish() {
        stop()
        worker?.join(1000)
    }

    private fun level(pcm: ByteArray): Float {
        var sum = 0.0
        for (i in 0 until pcm.size - 1 step 2) {
            val sample = (pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)
            sum += sample.toDouble() * sample
        }
        return (sqrt(sum / (pcm.size / 2)) / Short.MAX_VALUE).toFloat()
    }

    private companion object {
        const val LOST_CHUNKS = 20
    }
}
