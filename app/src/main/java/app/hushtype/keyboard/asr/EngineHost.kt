package app.hushtype.keyboard.asr

import android.content.Context
import android.os.Handler
import android.os.Looper
import app.hushtype.keyboard.model.Mode
import app.hushtype.keyboard.model.ModelSpec
import app.hushtype.keyboard.model.ModelStore
import app.hushtype.keyboard.model.Models
import app.hushtype.keyboard.settings.Prefs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/**
 * Owns the loaded model. Every native call in the app runs on this one thread: the native
 * recognizer is not thread safe, and loading or releasing it while another thread decodes is how
 * speech apps crash. The thread has a large stack because the ONNX runtime is stack hungry.
 */
class EngineHost private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = Prefs.get(appContext)
    private val main = Handler(Looper.getMainLooper())

    val store: ModelStore = Models.store(appContext)

    /** The single thread every native call runs on. */
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(null, r, "hushtype-engine", 4L * 1024 * 1024)
    }
    val dispatcher: CoroutineDispatcher = executor.asCoroutineDispatcher()

    // Touched only on the engine thread (except [activeSessions], which is read there too).
    private var engine: SpeechEngine? = null
    private var engineKey: String? = null
    private var activeSessions = 0
    private var releasePending = false

    private val unloadRunnable = Runnable { release() }

    /** Returns the loaded engine for [spec], loading it first if needed. Throws if loading fails. */
    suspend fun acquire(spec: ModelSpec, settings: EngineSettings): SpeechEngine {
        main.removeCallbacks(unloadRunnable)
        return withContext(dispatcher) {
            val key = "${spec.id}|${settings.numThreads}|${settings.language}|${settings.pauseMs}"
            engine?.let { if (engineKey == key) return@withContext it }
            check(activeSessions == 0) { "A dictation is still running" }
            closeEngine()
            // If the process dies inside the native loader, this marker is how we find out next time.
            prefs.loadingModelId = spec.id
            try {
                val e = if (spec.mode == Mode.STREAMING) {
                    StreamingEngine(spec, store, settings)
                } else {
                    OfflineEngine(appContext, spec, store, settings)
                }
                engine = e
                engineKey = key
                e
            } finally {
                prefs.loadingModelId = null
            }
        }
    }

    /** Opens a session on the loaded engine. Must run on the engine thread. */
    fun openSession(engine: SpeechEngine, onWorking: (Boolean) -> Unit): SpeechSession {
        val session = engine.newSession(onWorking)
        activeSessions++
        return object : SpeechSession by session {
            private var closed = false
            override fun close() {
                if (closed) return
                closed = true
                try {
                    session.close()
                } finally {
                    activeSessions--
                    if (releasePending && activeSessions == 0) {
                        releasePending = false
                        closeEngine()
                    }
                }
            }
        }
    }

    /** Unloads the model after dictation, following the "unload when idle" setting. */
    fun scheduleUnload() {
        main.removeCallbacks(unloadRunnable)
        val minutes = prefs.idleUnloadMinutes
        if (minutes <= 0) release() else main.postDelayed(unloadRunnable, minutes * 60_000L)
    }

    /** Frees the model's memory as soon as no dictation is running. Safe to call from any thread. */
    fun release() {
        main.removeCallbacks(unloadRunnable)
        executor.execute {
            if (activeSessions > 0) releasePending = true else closeEngine()
        }
    }

    private fun closeEngine() {
        try {
            engine?.close()
        } catch (_: Throwable) {
            // Nothing sensible to do: the memory is gone either way.
        }
        engine = null
        engineKey = null
    }

    companion object {
        @Volatile private var instance: EngineHost? = null

        fun get(context: Context): EngineHost =
            instance ?: synchronized(this) {
                instance ?: EngineHost(context).also { instance = it }
            }
    }
}
