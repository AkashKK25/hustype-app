package app.hushtype.keyboard.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.method.ScrollingMovementMethod
import android.util.TypedValue
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import app.hushtype.keyboard.BuildConfig
import app.hushtype.keyboard.R
import app.hushtype.keyboard.model.ModelCatalog
import app.hushtype.keyboard.model.Models
import app.hushtype.keyboard.settings.Prefs
import app.hushtype.keyboard.util.CrashLog
import app.hushtype.keyboard.util.Format
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class SettingsFragment : PreferenceFragmentCompat() {

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.preferences, rootKey)

        findPreference<Preference>(Prefs.THEME)?.setOnPreferenceChangeListener { _, value ->
            applyNightMode(value as String)
            true
        }
        findPreference<Preference>("rerun_setup")?.setOnPreferenceClickListener {
            Prefs.get(requireContext()).onboardingDone = false
            startActivity(Intent(requireContext(), OnboardingActivity::class.java))
            true
        }
        findPreference<Preference>("diagnostics")?.setOnPreferenceClickListener {
            showDiagnostics()
            true
        }
        findPreference<Preference>("licenses")?.setOnPreferenceClickListener {
            showLicenses()
            true
        }
        findPreference<Preference>("about")?.summary =
            getString(R.string.about_summary, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
        if (!BuildConfig.DOWNLOADS_ENABLED) {
            // The offline build has no network permission, so these two settings have no effect.
            findPreference<Preference>(Prefs.WIFI_ONLY)?.isVisible = false
        }
    }

    private fun showLicenses() {
        val text = buildString {
            append(getString(R.string.licenses_intro)).append("\n\n")
            append(getString(R.string.licenses_libraries)).append("\n\n")
            append(getString(R.string.licenses_models_title)).append("\n")
            for (m in ModelCatalog.all) append("• ").append(m.name).append(" — ").append(m.license).append('\n')
            append("\n").append(getString(R.string.licenses_attribution))
        }
        showTextDialog(getString(R.string.licenses_title), text, copy = false)
    }

    private fun showDiagnostics() {
        val ctx = requireContext()
        val prefs = Prefs.get(ctx)
        val store = Models.store(ctx)
        val text = buildString {
            append("Hushtype ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ${if (BuildConfig.DOWNLOADS_ENABLED) "full" else "offline"}\n")
            append("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}\n")
            append("ABI: ${Build.SUPPORTED_ABIS.joinToString()}\n")
            append("RAM: ${Models.totalRamMb(ctx)} MB, free storage: ${Format.bytes(Models.freeBytes(ctx))}\n")
            append("Selected model: ${prefs.modelId}\n")
            append("Installed: ${ModelCatalog.all.filter { store.isInstalled(it) }.joinToString { it.id }.ifEmpty { "none" }}\n")
            prefs.crashedModelId?.let { append("Model that crashed while loading: $it\n") }
            append("\n")
            append(CrashLog.read(ctx).takeLast(6000).ifEmpty { getString(R.string.diag_empty) })
        }
        showTextDialog(getString(R.string.diag_title), text, copy = true)
    }

    private fun showTextDialog(title: String, text: String, copy: Boolean) {
        val ctx = requireContext()
        val view = TextView(ctx).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextIsSelectable(true)
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
            movementMethod = ScrollingMovementMethod()
            if (copy) typeface = android.graphics.Typeface.MONOSPACE
        }
        val scroll = android.widget.ScrollView(ctx).apply { addView(view) }
        val builder = MaterialAlertDialogBuilder(ctx).setTitle(title).setView(scroll).setPositiveButton(R.string.action_close, null)
        if (copy) {
            builder.setNeutralButton(R.string.action_copy) { _, _ ->
                (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("Hushtype diagnostics", text))
            }
            builder.setNegativeButton(R.string.action_clear_log) { _, _ -> CrashLog.clear(ctx) }
        }
        builder.show()
    }

    companion object {
        fun applyNightMode(theme: String) {
            AppCompatDelegate.setDefaultNightMode(
                when (theme) {
                    "light" -> AppCompatDelegate.MODE_NIGHT_NO
                    "dark" -> AppCompatDelegate.MODE_NIGHT_YES
                    else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                },
            )
        }
    }
}
