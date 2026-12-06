package app.hushtype.keyboard.settings

import android.content.Context
import android.content.SharedPreferences
import app.hushtype.keyboard.model.ModelCatalog

/**
 * All user settings. They live in the default preferences file (`<package>_preferences`), which is
 * the file the settings screen edits, so a change made there is visible here at once.
 * The keys are the same strings as in res/xml/preferences.xml.
 */
/** The few settings the text committer needs; lets it be tested without Android. */
interface TextSettings {
    val autoCapitalize: Boolean
    val voiceCommands: Boolean
    val liveText: Boolean
}

class Prefs private constructor(context: Context) : TextSettings {

    val raw: SharedPreferences =
        context.getSharedPreferences("${context.packageName}_preferences", Context.MODE_PRIVATE)

    var modelId: String
        get() = raw.getString(MODEL_ID, null) ?: ModelCatalog.DEFAULT_MODEL_ID
        set(v) = raw.edit().putString(MODEL_ID, v).apply()

    val hasChosenModel: Boolean get() = raw.contains(MODEL_ID)

    /** system | light | dark | dynamic */
    val theme: String get() = raw.getString(THEME, "system") ?: "system"

    val hapticsEnabled: Boolean get() = raw.getBoolean(HAPTICS, false)

    /** light | medium | strong */
    val hapticStrength: String get() = raw.getString(HAPTIC_STRENGTH, "medium") ?: "medium"

    /** live = text appears while you speak (streaming models); phrase = text appears after each phrase. */
    override val liveText: Boolean get() = (raw.getString(TEXT_DISPLAY, "live") ?: "live") == "live"

    override val autoCapitalize: Boolean get() = raw.getBoolean(AUTO_CAPITALIZE, true)
    override val voiceCommands: Boolean get() = raw.getBoolean(VOICE_COMMANDS, true)

    val autoStop: Boolean get() = raw.getBoolean(AUTO_STOP, true)

    /** Seconds of silence before dictation stops by itself. */
    val autoStopSeconds: Int get() = int(AUTO_STOP_SECONDS, 10).coerceIn(3, 120)

    /** Pause (ms) that ends a phrase for offline models. */
    val pauseMs: Int get() = int(PAUSE_MS, 600).coerceIn(200, 2000)

    /** Minutes after which an unused model is unloaded from memory. 0 = unload right after dictation. */
    val idleUnloadMinutes: Int get() = int(IDLE_UNLOAD_MIN, 5).coerceIn(0, 120)

    /** Whisper language code, "auto" for automatic detection. */
    val language: String get() = raw.getString(LANGUAGE, "auto") ?: "auto"

    val wifiOnly: Boolean get() = raw.getBoolean(WIFI_ONLY, true)
    val verifyChecksums: Boolean get() = raw.getBoolean(VERIFY_CHECKSUMS, true)

    /** dictation | qwerty: the panel the keyboard opens with. */
    var startPanel: String
        get() = raw.getString(START_PANEL, "dictation") ?: "dictation"
        set(v) = raw.edit().putString(START_PANEL, v).apply()

    var onboardingDone: Boolean
        get() = raw.getBoolean(ONBOARDING_DONE, false)
        set(v) = raw.edit().putBoolean(ONBOARDING_DONE, v).apply()

    /** Set while a model is being loaded; if it is still set at the next start, loading killed the process. */
    var loadingModelId: String?
        get() = raw.getString(LOADING_MODEL, null)
        set(v) {
            val e = raw.edit()
            if (v == null) e.remove(LOADING_MODEL) else e.putString(LOADING_MODEL, v)
            e.commit() // synchronous on purpose: the process may die right after
        }

    /** A model that crashed the app while loading. It is not loaded again until the user retries. */
    var crashedModelId: String?
        get() = raw.getString(CRASHED_MODEL, null)
        set(v) {
            val e = raw.edit()
            if (v == null) e.remove(CRASHED_MODEL) else e.putString(CRASHED_MODEL, v)
            e.apply()
        }

    private fun int(key: String, default: Int): Int =
        raw.getString(key, null)?.toIntOrNull() ?: default

    companion object {
        const val MODEL_ID = "model_id"
        const val THEME = "theme"
        const val HAPTICS = "haptics"
        const val HAPTIC_STRENGTH = "haptic_strength"
        const val TEXT_DISPLAY = "text_display"
        const val AUTO_CAPITALIZE = "auto_capitalize"
        const val VOICE_COMMANDS = "voice_commands"
        const val AUTO_STOP = "auto_stop"
        const val AUTO_STOP_SECONDS = "auto_stop_seconds"
        const val PAUSE_MS = "pause_ms"
        const val IDLE_UNLOAD_MIN = "idle_unload_min"
        const val LANGUAGE = "language"
        const val WIFI_ONLY = "wifi_only"
        const val VERIFY_CHECKSUMS = "verify_checksums"
        const val START_PANEL = "start_panel"
        const val ONBOARDING_DONE = "onboarding_done"
        const val LOADING_MODEL = "loading_model"
        const val CRASHED_MODEL = "crashed_model"

        @Volatile private var instance: Prefs? = null

        fun get(context: Context): Prefs =
            instance ?: synchronized(this) {
                instance ?: Prefs(context.applicationContext).also { instance = it }
            }
    }
}
