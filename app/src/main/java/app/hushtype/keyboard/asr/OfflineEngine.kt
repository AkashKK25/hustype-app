package app.hushtype.keyboard.asr

import android.content.Context
import app.hushtype.keyboard.audio.AudioRecorder
import app.hushtype.keyboard.model.Arch
import app.hushtype.keyboard.model.ModelSpec
import app.hushtype.keyboard.model.ModelStore
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig

/**
 * Parakeet, Moonshine and Whisper models: they transcribe a finished phrase. A voice-activity
 * detector (Silero VAD) cuts the microphone stream into phrases at pauses, and each phrase is
 * transcribed as soon as it is complete. That makes long dictation possible with models that
 * were trained on short recordings.
 */
class OfflineEngine(
    private val context: Context,
    override val spec: ModelSpec,
    store: ModelStore,
    private val settings: EngineSettings,
) : SpeechEngine {

    private val recognizer: OfflineRecognizer

    init {
        fun p(role: String) = store.path(spec, role)
        val tokens = p("tokens")
        val model = when (spec.arch) {
            Arch.NEMO_CTC -> OfflineModelConfig(
                nemo = OfflineNemoEncDecCtcModelConfig(model = p("model")),
                tokens = tokens,
                numThreads = settings.numThreads,
                provider = "cpu",
            )
            Arch.NEMO_TRANSDUCER -> OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(
                    encoder = p("encoder"),
                    decoder = p("decoder"),
                    joiner = p("joiner"),
                ),
                tokens = tokens,
                modelType = "nemo_transducer",
                numThreads = settings.numThreads,
                provider = "cpu",
            )
            Arch.MOONSHINE_V2 -> OfflineModelConfig(
                moonshine = OfflineMoonshineModelConfig(
                    encoder = p("encoder"),
                    mergedDecoder = p("decoder"),
                ),
                tokens = tokens,
                numThreads = settings.numThreads,
                provider = "cpu",
            )
            Arch.WHISPER -> OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(
                    encoder = p("encoder"),
                    decoder = p("decoder"),
                    language = if (settings.language == "auto") "" else settings.language,
                    task = "transcribe",
                ),
                tokens = tokens,
                numThreads = settings.numThreads,
                provider = "cpu",
            )
            else -> throw IllegalArgumentException("${spec.id} is not an offline model")
        }
        recognizer = OfflineRecognizer(
            assetManager = null,
            config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = AudioRecorder.SAMPLE_RATE, featureDim = 80),
                modelConfig = model,
                decodingMethod = "greedy_search",
            ),
        )
    }

    override fun newSession(onWorking: (Boolean) -> Unit): SpeechSession = Session(onWorking)

    override fun close() {
        recognizer.release()
    }

    private inner class Session(private val onWorking: (Boolean) -> Unit) : SpeechSession {
        private val vad = Vad(
            assetManager = context.assets,
            config = VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = VAD_MODEL_ASSET,
                    threshold = 0.5f,
                    minSilenceDuration = settings.pauseMs / 1000f,
                    minSpeechDuration = 0.25f,
                    windowSize = 512,
                    maxSpeechDuration = MAX_PHRASE_SECONDS,
                ),
                sampleRate = AudioRecorder.SAMPLE_RATE,
                numThreads = 1,
                provider = "cpu",
            ),
        )

        override var speechActive: Boolean = false
            private set

        override fun accept(samples: FloatArray): List<Utterance> {
            vad.acceptWaveform(samples)
            speechActive = vad.isSpeechDetected()
            return drain()
        }

        override fun finish(): List<Utterance> {
            vad.flush()
            return drain()
        }

        private fun drain(): List<Utterance> {
            var out: MutableList<Utterance>? = null
            while (!vad.empty()) {
                val segment = vad.front()
                vad.pop()
                onWorking(true)
                val text = try {
                    transcribe(segment.samples)
                } finally {
                    onWorking(false)
                }
                if (text.isNotEmpty()) {
                    if (out == null) out = ArrayList()
                    out.add(Utterance(text, isFinal = true))
                }
            }
            return out ?: emptyList()
        }

        private fun transcribe(samples: FloatArray): String {
            if (samples.isEmpty()) return ""
            val stream = recognizer.createStream()
            try {
                stream.acceptWaveform(samples, AudioRecorder.SAMPLE_RATE)
                recognizer.decode(stream)
                return recognizer.getResult(stream).text.trim()
            } finally {
                stream.release()
            }
        }

        override fun close() {
            vad.release()
        }
    }

    companion object {
        const val VAD_MODEL_ASSET = "silero_vad.onnx"

        /** Longest phrase handed to a model; Whisper cannot take more than 30 s. */
        const val MAX_PHRASE_SECONDS = 20f
    }
}
