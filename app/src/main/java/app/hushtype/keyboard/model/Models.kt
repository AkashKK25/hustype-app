package app.hushtype.keyboard.model

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs
import java.io.File

/** App-wide access to the model folder and to device facts the model screens need. */
object Models {
    @Volatile private var store: ModelStore? = null

    fun store(context: Context): ModelStore =
        store ?: synchronized(this) {
            store ?: ModelStore(File(context.applicationContext.filesDir, "models")).also { store = it }
        }

    /** Free bytes on the volume that holds the models. */
    fun freeBytes(context: Context): Long =
        try {
            StatFs(context.applicationContext.filesDir.absolutePath).availableBytes
        } catch (_: Exception) {
            Long.MAX_VALUE
        }

    /** Total RAM of the device in MB (as reported by Android, a bit below the marketing number). */
    fun totalRamMb(context: Context): Int {
        val info = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        return (info.totalMem / (1024 * 1024)).toInt()
    }

    /** How well a model fits this device. */
    enum class Fit { OK, TIGHT, TOO_BIG }

    fun fit(spec: ModelSpec, ramMb: Int): Fit = when {
        ramMb < spec.minRamMb -> Fit.TOO_BIG
        ramMb < spec.recommendedRamMb -> Fit.TIGHT
        else -> Fit.OK
    }
}
