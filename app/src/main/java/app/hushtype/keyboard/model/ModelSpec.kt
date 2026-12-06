package app.hushtype.keyboard.model

/** Model family, shown as a label in the UI. */
enum class Family(val label: String) {
    PARAKEET("NVIDIA Parakeet"),
    MOONSHINE("Moonshine"),
    WHISPER("OpenAI Whisper"),
    ZIPFORMER("Zipformer"),
    NEMOTRON("NVIDIA Nemotron"),
}

/**
 * OFFLINE   = the model transcribes a finished phrase. The keyboard cuts your speech into phrases
 *             with a voice-activity detector (VAD) and transcribes each phrase after a pause.
 * STREAMING = the model transcribes while you speak, so text can appear live.
 */
enum class Mode { OFFLINE, STREAMING }

/** Which sherpa-onnx configuration is used to load the model. */
enum class Arch {
    NEMO_CTC,
    NEMO_TRANSDUCER,
    MOONSHINE_V2,
    WHISPER,
    ONLINE_ZIPFORMER,
    ONLINE_ZIPFORMER2,
    ONLINE_TRANSDUCER_NEMOTRON,
}

/** A file that must exist, with its exact size, after the archive has been installed. */
class ModelFile(val role: String, val name: String, val bytes: Long)

/**
 * Everything the app needs to know about one downloadable model. Adding a model to the app is
 * adding one entry to [ModelCatalog].
 */
class ModelSpec(
    val id: String,
    val name: String,
    val family: Family,
    val mode: Mode,
    val arch: Arch,
    val summary: String,
    val languages: String,
    val license: String,
    /** Name of the archive on the release page without ".tar.bz2" = name of its top folder. */
    val archiveBase: String,
    val archiveBytes: Long,
    val sha256: String,
    val files: List<ModelFile>,
    /** Below this much device RAM the model cannot be installed (it would be killed by Android). */
    val minRamMb: Int,
    /** Below this much device RAM the model works but a warning is shown. */
    val recommendedRamMb: Int,
    val multilingual: Boolean = false,
    /** True when the model outputs lowercase text without punctuation (the two English Zipformers). */
    val plainOutput: Boolean = false,
) {
    val url: String get() = "$RELEASE_BASE/$archiveBase.tar.bz2"

    /** Bytes the model occupies on disk once installed. */
    val installedBytes: Long get() = files.sumOf { it.bytes }

    val fileNames: Set<String> get() = files.map { it.name }.toSet()

    fun fileName(role: String): String =
        files.firstOrNull { it.role == role }?.name
            ?: throw IllegalArgumentException("Model $id has no file with role '$role'")

    fun expectedSize(fileName: String): Long? = files.firstOrNull { it.name == fileName }?.bytes

    companion object {
        const val RELEASE_BASE =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models"
    }
}
