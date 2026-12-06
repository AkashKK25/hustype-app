package app.hushtype.keyboard.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import app.hushtype.keyboard.R
import app.hushtype.keyboard.settings.Prefs
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator

/** First start: welcome, microphone, model, enable the keyboard, switch to it and try it. */
class OnboardingActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var steps: List<View>
    private lateinit var progress: LinearProgressIndicator
    private lateinit var back: MaterialButton
    private lateinit var next: MaterialButton
    private lateinit var micStatus: TextView
    private lateinit var enableStatus: TextView
    private lateinit var activeStatus: TextView
    private var index = 0

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        updateStatuses()
        if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        prefs = Prefs.get(this)
        setContentView(R.layout.activity_onboarding)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.updatePadding(left = bars.left, top = bars.top, right = bars.right, bottom = maxOf(bars.bottom, ime.bottom))
            WindowInsetsCompat.CONSUMED
        }

        steps = listOf(R.id.step_welcome, R.id.step_mic, R.id.step_model, R.id.step_enable, R.id.step_select).map { findViewById<View>(it) }
        progress = findViewById(R.id.progress)
        back = findViewById(R.id.btn_back)
        next = findViewById(R.id.btn_next)
        micStatus = findViewById(R.id.mic_status)
        enableStatus = findViewById(R.id.enable_status)
        activeStatus = findViewById(R.id.active_status)

        findViewById<MaterialButton>(R.id.btn_mic).setOnClickListener { micPermission.launch(Manifest.permission.RECORD_AUDIO) }
        findViewById<MaterialButton>(R.id.btn_enable).setOnClickListener { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        findViewById<MaterialButton>(R.id.btn_select).setOnClickListener { Setup.showKeyboardPicker(this) }
        findViewById<MaterialButton>(R.id.btn_skip).setOnClickListener { finishSetup() }
        back.setOnClickListener { go(index - 1) }
        next.setOnClickListener { if (index == steps.lastIndex) finishSetup() else go(index + 1) }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (index > 0) go(index - 1) else finish()
            }
        })

        go(savedInstanceState?.getInt(STATE_INDEX) ?: 0)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_INDEX, index)
    }

    override fun onResume() {
        super.onResume()
        updateStatuses()
    }

    private fun go(target: Int) {
        index = target.coerceIn(0, steps.lastIndex)
        steps.forEachIndexed { i, v -> v.visibility = if (i == index) View.VISIBLE else View.GONE }
        progress.setProgressCompat((index + 1) * 100 / steps.size, true)
        back.visibility = if (index == 0) View.INVISIBLE else View.VISIBLE
        next.setText(if (index == steps.lastIndex) R.string.action_done else R.string.action_next)
        if (index == MODEL_STEP && supportFragmentManager.findFragmentById(R.id.model_container) == null) {
            supportFragmentManager.beginTransaction().replace(R.id.model_container, ModelsFragment()).commit()
        }
        updateStatuses()
    }

    private fun updateStatuses() {
        if (!::micStatus.isInitialized) return
        micStatus.setText(if (Setup.hasMic(this)) R.string.status_mic_on else R.string.status_mic_off)
        enableStatus.setText(if (Setup.isKeyboardEnabled(this)) R.string.status_keyboard_on else R.string.status_keyboard_off)
        activeStatus.setText(if (Setup.isKeyboardActive(this)) R.string.status_active_on else R.string.status_active_off)
    }

    private fun finishSetup() {
        prefs.onboardingDone = true
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private companion object {
        const val STATE_INDEX = "step"
        const val MODEL_STEP = 2
    }
}
