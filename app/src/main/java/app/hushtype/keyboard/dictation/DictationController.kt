package app.hushtype.keyboard.dictation

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import app.hushtype.keyboard.R
import app.hushtype.keyboard.asr.EngineHost
import app.hushtype.keyboard.asr.EngineSettings
import app.hushtype.keyboard.asr.Utterance
import app.hushtype.keyboard.audio.AudioRecorder
import app.hushtype.keyboard.model.ModelCatalog
import app.hushtype.keyboard.settings.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/** Why dictation could not start or had to stop. The keyboard offers a fitting action for each. */
enum class Problem { NONE, NO_PERMISSION, NO_MODEL, MODEL_CRASHED, LOAD_FAILED, MIC_BUSY, MIC_MUTED, MIC_ERROR, OTHER }

/**
 * Runs one dictation at a time: microphone -> engine thread -> text callbacks.
 *
 * Everything public is called on the main thread, and every listener callback arrives on the main
 * thread, in order.
 */
class DictationController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val listener: Listener,
) {
    interface Listener {
        fun onState(state: DictationState)
        fun onLevel(level: Float)
        /** Live text of the phrase being spoken; "" clears it. */
        fun onPartial(text: String)
        /** A finished phrase. */
        fun onFinal(text: String)
        /** True while a finished phrase is being transcribed (offline models). */
        fun onWorking(working: Boolean)
    }

    private val main = Handler(Looper.getMainLooper())
    private val prefs = Prefs.get(context)
    private val host = EngineHost.get(context)

    var state: DictationState = DictationState.Idle
        private set
    var problem: Problem = Problem.NONE
        private set

    private var job: Job? = null
    private var recorder: AudioRecorder? = null
    private var channel: Channel<FloatArray>? = null
    private var cancelled = AtomicBoolean(false)

    val isActive: Boolean get() = DictationStateMachine.isActive(state)

    fun start() {
        if (isActive) return
        problem = Problem.NONE
        val spec = ModelCatalog.get(prefs.modelId)

        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return fail(Problem.NO_PERMISSION, context.getString(R.string.err_no_permission))
        }
        if (prefs.crashedModelId == spec.id) {
            return fail(Problem.MODEL_CRASHED, context.getString(R.string.err_model_crashed, spec.name))
        }
        if (!host.store.isInstalled(spec)) {
            return fail(Problem.NO_MODEL, context.getString(R.string.err_no_model))
        }

        // A new run gets its own flag and channel, so a run that is still shutting down cannot
        // be confused with this one.
        val runCancelled = AtomicBoolean(false)
        cancelled = runCancelled
        val audio = Channel<FloatArray>(Channel.UNLIMITED)
        channel = audio
        val settings = EngineSettings(
            numThreads = EngineSettings.defaultThreads(),
            language = prefs.language,
            pauseMs = prefs.pauseMs,
        )
        val autoStopSamples =
            if (prefs.autoStop) prefs.autoStopSeconds.toLong() * AudioRecorder.SAMPLE_RATE else Long.MAX_VALUE
        val previous = job

        reduce(DictationEvent.LoadRequested(spec.name))

        // The microphone opens right away, so the first words are kept while a big model is loading.
        val rec = AudioRecorder(
            onChunk = { audio.trySend(it) },
            onLevel = { level -> main.post { if (!runCancelled.get()) listener.onLevel(level) } },
            onEnded = { failure ->
                audio.close()
                if (failure != null) main.post { onRecorderFailed(runCancelled, failure) }
            },
        )
        recorder = rec
        try {
            rec.start()
        } catch (t: Throwable) {
            return fail(Problem.MIC_ERROR, context.getString(R.string.err_mic_error))
        }

        job = scope.launch {
            previous?.join()
            val engine = try {
                host.acquire(spec, settings)
            } catch (t: Throwable) {
                if (!runCancelled.get()) {
                    fail(Problem.LOAD_FAILED, context.getString(R.string.err_load_failed, t.message ?: t.javaClass.simpleName))
                }
                rec.stop()
                audio.cancel()
                return@launch
            }
            prefs.crashedModelId = null
            if (runCancelled.get()) return@launch
            reduce(DictationEvent.Ready)

            withContext(host.dispatcher) {
                val session = host.openSession(engine) { working ->
                    main.post { if (!runCancelled.get()) listener.onWorking(working) }
                }
                try {
                    var idleSamples = 0L
                    var totalSamples = 0L
                    var stopPosted = false
                    for (chunk in audio) {
                        if (runCancelled.get()) break
                        deliver(runCancelled, session.accept(chunk))
                        totalSamples += chunk.size
                        idleSamples = if (session.speechActive) 0L else idleSamples + chunk.size
                        if (!stopPosted && (idleSamples >= autoStopSamples || totalSamples >= MAX_SESSION_SAMPLES)) {
                            stopPosted = true
                            main.post { if (!runCancelled.get()) stop() }
                        }
                    }
                    if (!runCancelled.get()) deliver(runCancelled, session.finish())
                } catch (t: Throwable) {
                    if (!runCancelled.get()) {
                        main.post { fail(Problem.OTHER, context.getString(R.string.err_decode_failed)) }
                    }
                } finally {
                    session.close()
                }
            }
            main.post {
                if (!runCancelled.get()) {
                    reduce(DictationEvent.Finished)
                    recorder = null
                    host.scheduleUnload()
                }
            }
        }
    }

    /** Stops listening, then delivers the text that is still being processed. */
    fun stop() {
        if (state is DictationState.Loading || state is DictationState.Listening) {
            reduce(DictationEvent.StopRequested)
            recorder?.stop()
        }
    }

    /** Stops at once and throws away whatever has not been delivered. */
    fun cancel() {
        if (!isActive) return
        cancelled.set(true)
        recorder?.stop()
        channel?.cancel()
        recorder = null
        listener.onPartial("")
        listener.onWorking(false)
        reduce(DictationEvent.Cancelled)
        host.scheduleUnload()
    }

    /** Clears an error shown to the user. */
    fun dismissError() {
        if (state is DictationState.Error) {
            problem = Problem.NONE
            reduce(DictationEvent.Dismissed)
        }
    }

    private fun onRecorderFailed(runCancelled: AtomicBoolean, failure: AudioRecorder.Failure) {
        if (runCancelled.get()) return
        val (p, msg) = when (failure) {
            AudioRecorder.Failure.MIC_UNAVAILABLE -> Problem.MIC_BUSY to context.getString(R.string.err_mic_busy)
            AudioRecorder.Failure.MIC_MUTED -> Problem.MIC_MUTED to context.getString(R.string.err_mic_muted)
            AudioRecorder.Failure.MIC_ERROR -> Problem.MIC_ERROR to context.getString(R.string.err_mic_error)
        }
        fail(p, msg)
    }

    private fun fail(p: Problem, message: String) {
        cancelled.set(true)
        recorder?.stop()
        recorder = null
        channel?.cancel()
        listener.onPartial("")
        listener.onWorking(false)
        problem = p
        reduce(DictationEvent.Failed(message))
        host.scheduleUnload()
    }

    private fun deliver(runCancelled: AtomicBoolean, results: List<Utterance>) {
        for (u in results) {
            main.post {
                if (runCancelled.get()) return@post
                // A final phrase replaces the live text itself; no separate "clear" step, so the
                // field does not flicker.
                if (u.isFinal && u.text.isNotEmpty()) listener.onFinal(u.text) else listener.onPartial(u.text)
            }
        }
    }

    private fun reduce(event: DictationEvent) {
        val next = DictationStateMachine.reduce(state, event)
        if (next != state) {
            state = next
            listener.onState(next)
        }
    }

    companion object {
        /** Dictation stops by itself after this long, so the microphone is never left on forever. */
        private const val MAX_SESSION_SAMPLES = 15L * 60 * AudioRecorder.SAMPLE_RATE
    }
}
