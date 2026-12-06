package app.hushtype.keyboard.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * Records 16 kHz mono audio on its own thread and hands it out in ~100 ms chunks.
 *
 * The AudioRecord is created, read and released on that one thread, so a stop request can never
 * race with a read. All callbacks are called on the recording thread.
 */
class AudioRecorder(
    private val onChunk: (FloatArray) -> Unit,
    private val onLevel: (Float) -> Unit,
    private val onEnded: (Failure?) -> Unit,
) {
    enum class Failure { MIC_UNAVAILABLE, MIC_ERROR, MIC_MUTED }

    private val stopRequested = AtomicBoolean(false)
    private var thread: Thread? = null

    @Synchronized
    fun start() {
        check(thread == null) { "already started" }
        thread = Thread(::run, "hushtype-recorder").also { it.start() }
    }

    /** Asks the recording thread to finish. Returns at once; [onEnded] is called when it is done. */
    fun stop() {
        stopRequested.set(true)
    }

    @SuppressLint("MissingPermission") // The caller checks RECORD_AUDIO before starting.
    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        var record: AudioRecord? = null
        var failure: Failure? = null
        try {
            val minBytes = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (minBytes <= 0) {
                failure = Failure.MIC_UNAVAILABLE
                return
            }
            val bufferBytes = maxOf(minBytes * 4, SAMPLE_RATE * 2) // at least one second
            record = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes,
            )
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                failure = Failure.MIC_UNAVAILABLE
                return
            }
            try {
                record.startRecording()
            } catch (_: IllegalStateException) {
                failure = Failure.MIC_UNAVAILABLE
                return
            }
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                // Another app (a call, for example) holds the microphone.
                failure = Failure.MIC_UNAVAILABLE
                return
            }

            val shorts = ShortArray(CHUNK_SAMPLES)
            var silentChunks = 0
            while (!stopRequested.get()) {
                val n = record.read(shorts, 0, shorts.size)
                if (n < 0) {
                    failure = Failure.MIC_ERROR
                    break
                }
                if (n == 0) continue
                val floats = FloatArray(n)
                var sumSquares = 0.0
                var peak = 0
                for (i in 0 until n) {
                    val s = shorts[i].toInt()
                    floats[i] = s / 32768f
                    sumSquares += floats[i] * floats[i]
                    val a = if (s < 0) -s else s
                    if (a > peak) peak = a
                }
                // A muted microphone (privacy switch) delivers exact zeros.
                if (peak == 0) {
                    silentChunks++
                    if (silentChunks == MUTED_AFTER_CHUNKS) {
                        failure = Failure.MIC_MUTED
                        break
                    }
                } else {
                    silentChunks = 0
                }
                onLevel(level(sqrt(sumSquares / n).toFloat()))
                onChunk(floats)
            }
        } catch (_: Throwable) {
            failure = Failure.MIC_ERROR
        } finally {
            try {
                record?.stop()
            } catch (_: Exception) {
            }
            try {
                record?.release()
            } catch (_: Exception) {
            }
            onEnded(failure)
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val CHUNK_SAMPLES = 1_600 // 100 ms
        private const val MUTED_AFTER_CHUNKS = 30 // 3 s of exact digital silence

        /** Maps RMS to 0..1 on a dB scale so that quiet speech still moves the meter. */
        fun level(rms: Float): Float {
            if (rms <= 0f) return 0f
            val db = 20f * Math.log10(rms.toDouble()).toFloat()
            return ((db + 55f) / 45f).coerceIn(0f, 1f)
        }
    }
}
