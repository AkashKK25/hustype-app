package app.hushtype.keyboard.asr

import app.hushtype.keyboard.model.ModelSpec

/** A piece of recognized text. Partial results are replaced by the next one; final ones are not. */
data class Utterance(val text: String, val isFinal: Boolean)

/** One dictation run. Created by [SpeechEngine.newSession]; used only on the engine thread. */
interface SpeechSession : AutoCloseable {
    /** True while the person seems to be speaking. Used to stop dictation after a long silence. */
    val speechActive: Boolean

    /** Feeds 16 kHz mono audio (-1..1) and returns whatever text became available. */
    fun accept(samples: FloatArray): List<Utterance>

    /** Called once when recording ended: returns the text that was still pending. */
    fun finish(): List<Utterance>
}

/** A loaded model. Native memory is held until [close]. Used only on the engine thread. */
interface SpeechEngine : AutoCloseable {
    val spec: ModelSpec
    /** [onWorking] is called with true while a finished phrase is being transcribed. */
    fun newSession(onWorking: (Boolean) -> Unit): SpeechSession
}

/** Settings that require the model to be loaded again when they change. */
data class EngineSettings(
    val numThreads: Int,
    val language: String,
    val pauseMs: Int,
) {
    companion object {
        /** Big cores only: more threads than that slows decoding down on phones. */
        fun defaultThreads(): Int {
            val cores = Runtime.getRuntime().availableProcessors()
            return (cores / 2).coerceIn(2, 4)
        }
    }
}
