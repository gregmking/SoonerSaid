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
    @Volatile private var stopped = false
    @Volatile private var worker: Thread? = null
    @Volatile private var input: AudioRecord? = null

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (stopped) return false
        val record = try {
            val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (minimum <= 0) return false
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, BYTES_PER_SECOND))
        } catch (_: RuntimeException) { return false }
        input = record
        try {
            if (stopped) return false
            record.startRecording()
            if (stopped || record.recordingState != AudioRecord.RECORDSTATE_RECORDING) return false
            worker = thread(name = "dictation-audio") { read(record) }
            return true
        } catch (_: RuntimeException) {
            return false
        } finally {
            if (worker == null) release(record)
        }
    }

    private fun read(record: AudioRecord) {
        val buffer = ByteArray(BYTES_PER_SECOND / 10)
        var total = 0
        var silent = 0
        try {
            while (!stopped && total < MAX_AUDIO) {
                var used = 0
                while (used < buffer.size && !stopped) {
                    val n = record.read(buffer, used, buffer.size - used)
                    if (n <= 0) break
                    used += n
                }
                if (used < 2) break
                val pcm = buffer.copyOf(used and -2)
                total += pcm.size
                val volume = level(pcm)
                onChunk(pcm, volume)
                silent = if (volume == 0f) silent + 1 else 0
                if (silent >= LOST_CHUNKS && record.activeRecordingConfiguration?.isClientSilenced == true) break
            }
        } catch (_: RuntimeException) {
            // A disconnected input device can invalidate the recorder.
        } finally {
            release(record)
            if (!stopped) onLost()
        }
    }

    private fun release(record: AudioRecord) {
        input = null
        try { record.stop() } catch (_: IllegalStateException) { /* Already disconnected. */ }
        record.release()
    }

    fun stop() { stopped = true }

    /** Drain the in-flight read before freezing the recording. Force a blocked HAL to return. */
    fun finish() {
        stop()
        val thread = worker ?: return
        thread.join(350)
        if (thread.isAlive) {
            try { input?.stop() } catch (_: IllegalStateException) { /* Released during the join. */ }
            thread.join(350)
        }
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
