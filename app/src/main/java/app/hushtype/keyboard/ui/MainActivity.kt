package app.hushtype.keyboard.ui

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import app.hushtype.keyboard.R
import app.hushtype.keyboard.settings.Prefs
import com.google.android.material.bottomnavigation.BottomNavigationView

/** The app: Home, Models and Settings tabs. */
class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var nav: BottomNavigationView
    private lateinit var title: TextView

    private val micPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* the home screen re-checks on resume */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        prefs = Prefs.get(this)

        val opensFromKeyboard = intent.hasExtra(EXTRA_TAB) || intent.hasExtra(EXTRA_REQUEST_MIC)
        if (!prefs.onboardingDone && !opensFromKeyboard) {
            startActivity(Intent(this, OnboardingActivity::class.java))
            finish()
            return
        }

        setContentView(R.layout.activity_main)
        title = findViewById(R.id.title)
        nav = findViewById(R.id.nav)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.updatePadding(left = bars.left, top = bars.top, right = bars.right)
            insets // the bottom navigation pads itself for the navigation bar
        }
        nav.setOnItemSelectedListener { item ->
            show(item.itemId)
            true
        }
        if (savedInstanceState == null) nav.selectedItemId = tabId(intent.getStringExtra(EXTRA_TAB))
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent) {
        intent.getStringExtra(EXTRA_TAB)?.let { nav.selectedItemId = tabId(it) }
        if (intent.getBooleanExtra(EXTRA_REQUEST_MIC, false)) micPermission.launch(Manifest.permission.RECORD_AUDIO)
        intent.removeExtra(EXTRA_TAB)
        intent.removeExtra(EXTRA_REQUEST_MIC)
    }

    fun selectTab(tab: String) {
        nav.selectedItemId = tabId(tab)
    }

    private fun tabId(tab: String?): Int = when (tab) {
        TAB_MODELS -> R.id.nav_models
        TAB_SETTINGS -> R.id.nav_settings
        else -> R.id.nav_home
    }

    private fun show(itemId: Int) {
        val (fragment, label) = when (itemId) {
            R.id.nav_models -> ModelsFragment() as Fragment to R.string.nav_models
            R.id.nav_settings -> SettingsFragment() as Fragment to R.string.nav_settings
            else -> HomeFragment() as Fragment to R.string.nav_home
        }
        title.setText(label)
        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .replace(R.id.container, fragment)
            .commit()
    }

    companion object {
        const val EXTRA_TAB = "tab"
        const val EXTRA_REQUEST_MIC = "request_mic"
        const val TAB_HOME = "home"
        const val TAB_MODELS = "models"
        const val TAB_SETTINGS = "settings"
    }
}
