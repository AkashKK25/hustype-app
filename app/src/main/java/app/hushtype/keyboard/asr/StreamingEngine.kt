package app.hushtype.keyboard.asr

import app.hushtype.keyboard.audio.AudioRecorder
import app.hushtype.keyboard.model.Arch
import app.hushtype.keyboard.model.ModelSpec
import app.hushtype.keyboard.model.ModelStore
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig

/**
 * Streaming Zipformer and Nemotron models: they transcribe while you speak. The recognizer's own
 * endpoint detector ends a phrase after a pause, which is also what makes long dictation work.
 */
class StreamingEngine(
    override val spec: ModelSpec,
    store: ModelStore,
    private val settings: EngineSettings,
) : SpeechEngine {

    private val recognizer: OnlineRecognizer

    init {
        fun p(role: String) = store.path(spec, role)
        val modelType = when (spec.arch) {
            Arch.ONLINE_ZIPFORMER -> "zipformer"
            Arch.ONLINE_ZIPFORMER2 -> "zipformer2"
            Arch.ONLINE_TRANSDUCER_NEMOTRON -> ""
            else -> throw IllegalArgumentException("${spec.id} is not a streaming model")
        }
        val pause = settings.pauseMs / 1000f
        recognizer = OnlineRecognizer(
            assetManager = null,
            config = OnlineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = AudioRecorder.SAMPLE_RATE, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = p("encoder"),
                        decoder = p("decoder"),
                        joiner = p("joiner"),
                    ),
                    tokens = p("tokens"),
                    numThreads = settings.numThreads,
                    provider = "cpu",
                    modelType = modelType,
                ),
                endpointConfig = EndpointConfig(
                    // Rule 1: a long silence, even before anything was said, resets the decoder.
                    rule1 = EndpointRule(mustContainNonSilence = false, minTrailingSilence = 2.4f, minUtteranceLength = 0f),
                    // Rule 2: the normal end of a phrase: your pause setting after some speech.
                    rule2 = EndpointRule(mustContainNonSilence = true, minTrailingSilence = pause, minUtteranceLength = 0f),
                    // Rule 3: a very long phrase is cut so that text never grows without limit.
                    rule3 = EndpointRule(mustContainNonSilence = false, minTrailingSilence = 0f, minUtteranceLength = MAX_PHRASE_SECONDS),
                ),
                enableEndpoint = true,
                decodingMethod = "greedy_search",
            ),
        )
    }

    override fun newSession(onWorking: (Boolean) -> Unit): SpeechSession = Session()

    override fun close() {
        recognizer.release()
    }

    private inner class Session : SpeechSession {
        private val stream: OnlineStream = recognizer.createStream("")
        private var lastText = ""

        override var speechActive: Boolean = false
            private set

        override fun accept(samples: FloatArray): List<Utterance> {
            stream.acceptWaveform(samples, AudioRecorder.SAMPLE_RATE)
            return decodeAvailable(finishing = false)
        }

        override fun finish(): List<Utterance> {
            // Half a second of silence flushes the last words out of the model.
            stream.acceptWaveform(FloatArray(AudioRecorder.SAMPLE_RATE / 2), AudioRecorder.SAMPLE_RATE)
            stream.inputFinished()
            return decodeAvailable(finishing = true)
        }

        private fun decodeAvailable(finishing: Boolean): List<Utterance> {
            while (recognizer.isReady(stream)) recognizer.decode(stream)
            val text = recognizer.getResult(stream).text.trim()
            val out = ArrayList<Utterance>(2)
            val endpoint = finishing || recognizer.isEndpoint(stream)
            speechActive = text != lastText
            if (endpoint) {
                if (text.isNotEmpty()) out.add(Utterance(text, isFinal = true))
                else if (lastText.isNotEmpty()) out.add(Utterance("", isFinal = false)) // clear a stale partial
                lastText = ""
                if (!finishing) recognizer.reset(stream)
            } else if (text != lastText) {
                lastText = text
                out.add(Utterance(text, isFinal = false))
            }
            return out
        }

        override fun close() {
            stream.release()
        }
    }

    companion object {
        const val MAX_PHRASE_SECONDS = 20f
    }
}
