package app.hushtype.keyboard

import android.app.Application
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import app.hushtype.keyboard.settings.Prefs
import app.hushtype.keyboard.util.CrashLog

class HushtypeApp : Application() {

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        CrashLog.recordLastExit(this)

        // If the last start died while a model was being loaded, remember which one: loading it again
        // would only kill the keyboard again (usually: the phone does not have enough memory for it).
        val prefs = Prefs.get(this)
        prefs.loadingModelId?.let { id ->
            prefs.crashedModelId = id
            prefs.loadingModelId = null
            CrashLog.note(this, "The app was killed while loading model '$id'. It will not be loaded again until you retry.")
        }

        NotificationManagerCompat.from(this).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_DOWNLOADS, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(getString(R.string.channel_downloads))
                .setDescription(getString(R.string.channel_downloads_desc))
                .build(),
        )
    }

    companion object {
        const val CHANNEL_DOWNLOADS = "downloads"
    }
}
