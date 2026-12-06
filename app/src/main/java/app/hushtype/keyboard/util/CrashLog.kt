package app.hushtype.keyboard.util

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A small text log kept on the device only. It records crashes and the reason the previous process
 * ended, so "the keyboard disappeared" can be explained from Settings -> Diagnostics.
 */
object CrashLog {
    private const val MAX_BYTES = 48 * 1024

    private fun file(context: Context) = File(context.filesDir, "diagnostics.txt")

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                note(app, "CRASH in thread '${thread.name}':\n${error.stackTraceToString().take(4000)}")
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, error)
        }
    }

    @Synchronized
    fun note(context: Context, message: String) {
        try {
            val f = file(context)
            if (f.length() > MAX_BYTES) {
                f.writeText(f.readText().takeLast(MAX_BYTES / 2))
            }
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            f.appendText("[$stamp] $message\n")
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun read(context: Context): String =
        try {
            file(context).takeIf { it.exists() }?.readText().orEmpty()
        } catch (_: Exception) {
            ""
        }

    @Synchronized
    fun clear(context: Context) {
        file(context).delete()
    }

    /** Writes why the previous process of this app ended (Android 11+). */
    fun recordLastExit(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val last = am.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull() ?: return
            val reason = when (last.reason) {
                android.app.ApplicationExitInfo.REASON_CRASH -> "crash"
                android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
                android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "killed: low memory"
                android.app.ApplicationExitInfo.REASON_SIGNALED -> "killed by signal"
                android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "killed: too many resources"
                android.app.ApplicationExitInfo.REASON_USER_REQUESTED -> "stopped by the user"
                android.app.ApplicationExitInfo.REASON_USER_STOPPED -> "force-stopped by the user"
                android.app.ApplicationExitInfo.REASON_EXIT_SELF -> "exited itself"
                else -> "reason ${last.reason}"
            }
            val abnormal = last.reason == android.app.ApplicationExitInfo.REASON_CRASH ||
                last.reason == android.app.ApplicationExitInfo.REASON_CRASH_NATIVE ||
                last.reason == android.app.ApplicationExitInfo.REASON_LOW_MEMORY ||
                last.reason == android.app.ApplicationExitInfo.REASON_SIGNALED ||
                last.reason == android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE
            if (abnormal) note(context, "Previous run ended: $reason (${last.description ?: "no details"})")
        } catch (_: Exception) {
        }
    }
}
