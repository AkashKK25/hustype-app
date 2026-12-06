package app.hushtype.keyboard.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import app.hushtype.keyboard.R
import app.hushtype.keyboard.model.ModelCatalog
import app.hushtype.keyboard.model.Models
import app.hushtype.keyboard.settings.Prefs
import com.google.android.material.button.MaterialButton
import com.google.android.material.snackbar.Snackbar

/** Overview: what is set up, what is missing, and a field to try the keyboard in. */
class HomeFragment : Fragment(R.layout.fragment_home) {

    private class StatusRow(val view: View) {
        val icon: ImageView = view.findViewById(R.id.status_icon)
        val title: TextView = view.findViewById(R.id.status_title)
        val subtitle: TextView = view.findViewById(R.id.status_subtitle)
        val action: MaterialButton = view.findViewById(R.id.status_action)
    }

    private lateinit var prefs: Prefs
    private lateinit var keyboardRow: StatusRow
    private lateinit var activeRow: StatusRow
    private lateinit var micRow: StatusRow
    private lateinit var modelRow: StatusRow
    private lateinit var crashCard: View
    private lateinit var crashText: TextView

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refresh()
        if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            view?.let {
                Snackbar.make(it, R.string.mic_blocked, Snackbar.LENGTH_LONG)
                    .setAction(R.string.action_open_settings) {
                        startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", requireContext().packageName, null)),
                        )
                    }
                    .show()
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        prefs = Prefs.get(requireContext())
        val list = view.findViewById<LinearLayout>(R.id.status_list)
        fun add(): StatusRow {
            val row = StatusRow(LayoutInflater.from(requireContext()).inflate(R.layout.item_status, list, false))
            list.addView(row.view)
            return row
        }
        keyboardRow = add()
        activeRow = add()
        micRow = add()
        modelRow = add()
        crashCard = view.findViewById(R.id.crash_card)
        crashText = view.findViewById(R.id.crash_text)
        view.findViewById<MaterialButton>(R.id.crash_action).setOnClickListener {
            prefs.crashedModelId = null
            (activity as? MainActivity)?.selectTab(MainActivity.TAB_MODELS)
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val ctx = context ?: return
        val enabled = Setup.isKeyboardEnabled(ctx)
        val active = Setup.isKeyboardActive(ctx)
        val mic = Setup.hasMic(ctx)
        val spec = ModelCatalog.get(prefs.modelId)
        val installed = Models.store(ctx).isInstalled(spec)

        bind(keyboardRow, enabled, R.string.status_keyboard_title,
            getString(if (enabled) R.string.status_keyboard_on else R.string.status_keyboard_off),
            if (enabled) null else R.string.action_enable) {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        bind(activeRow, active, R.string.status_active_title,
            getString(if (active) R.string.status_active_on else R.string.status_active_off),
            if (active) null else R.string.action_choose_keyboard) {
            Setup.showKeyboardPicker(ctx)
        }
        bind(micRow, mic, R.string.status_mic_title,
            getString(if (mic) R.string.status_mic_on else R.string.status_mic_off),
            if (mic) null else R.string.action_allow) {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
        bind(modelRow, installed, R.string.status_model_title,
            if (installed) spec.name else getString(R.string.status_model_none),
            if (installed) R.string.action_change else R.string.action_get_model) {
            (activity as? MainActivity)?.selectTab(MainActivity.TAB_MODELS)
        }

        val crashed = prefs.crashedModelId?.let { ModelCatalog.find(it) }
        crashCard.visibility = if (crashed != null) View.VISIBLE else View.GONE
        if (crashed != null) crashText.text = getString(R.string.crash_card_text, crashed.name)
    }

    private fun bind(row: StatusRow, done: Boolean, title: Int, subtitle: String, action: Int?, onClick: () -> Unit) {
        row.icon.setImageResource(if (done) R.drawable.ic_check_circle else R.drawable.ic_circle_outline)
        row.icon.setColorFilter(
            com.google.android.material.color.MaterialColors.getColor(
                row.view,
                if (done) androidx.appcompat.R.attr.colorPrimary else com.google.android.material.R.attr.colorOutline,
            ),
        )
        row.title.setText(title)
        row.subtitle.text = subtitle
        if (action == null) {
            row.action.visibility = View.GONE
        } else {
            row.action.visibility = View.VISIBLE
            row.action.setText(action)
            row.action.setOnClickListener { onClick() }
        }
    }
}
