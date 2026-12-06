package app.hushtype.keyboard.model

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.hushtype.keyboard.BuildConfig
import app.hushtype.keyboard.HushtypeApp
import app.hushtype.keyboard.R
import app.hushtype.keyboard.settings.Prefs
import app.hushtype.keyboard.ui.MainActivity
import app.hushtype.keyboard.util.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileInputStream
import java.io.IOException
import java.security.DigestInputStream
import java.security.MessageDigest

/**
 * Downloads (or imports) one model and installs it. Runs as a foreground work request, so it keeps
 * going when the app is closed, shows a notification with a Cancel button, resumes an interrupted
 * download and never activates a model that failed a check.
 */
class ModelInstallWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private val store = Models.store(applicationContext)
    private val prefs = Prefs.get(applicationContext)
    private var lastReport = 0L
    private var lastFraction = 0f

    override suspend fun doWork(): Result {
        val spec = ModelCatalog.find(inputData.getString(KEY_MODEL))
            ?: return fail("Unknown model")
        val importUri = inputData.getString(KEY_IMPORT_URI)

        try {
            setForeground(foregroundInfo(spec, 0f, indeterminate = true))
        } catch (_: Exception) {
            // Android may refuse a foreground service started from the background; the work still runs.
        }

        return try {
            withContext(Dispatchers.IO) {
                // One install runs at a time, so leftovers of older interrupted ones can go now.
                store.cleanupStale()
                if (importUri != null) importArchive(spec, Uri.parse(importUri)) else downloadAndInstall(spec)
            }
            // A consequence of the person's own action, not a hidden choice: if the selected model is
            // not installed, the one just installed is used instead of leaving dictation without a model.
            if (!store.isInstalled(ModelCatalog.get(prefs.modelId))) prefs.modelId = spec.id
            notifyFinished(spec, success = true)
            Result.success()
        } catch (e: InstallCancelledException) {
            Result.failure(workDataOf(KEY_ERROR to applicationContext.getString(R.string.install_cancelled)))
        } catch (e: DownloadException) {
            if (e.retryable && runAttemptCount < MAX_ATTEMPTS) {
                Result.retry()
            } else {
                notifyFinished(spec, success = false, message = e.message)
                fail(e.message ?: "Download failed")
            }
        } catch (e: ModelInstallException) {
            notifyFinished(spec, success = false, message = e.message)
            fail(e.message ?: "Install failed")
        } catch (e: IOException) {
            // Disk full, storage removed, connection reset...
            if (runAttemptCount < MAX_ATTEMPTS && e !is java.io.FileNotFoundException) {
                Result.retry()
            } else {
                notifyFinished(spec, success = false, message = e.message)
                fail(e.message ?: e.javaClass.simpleName)
            }
        } catch (e: OutOfMemoryError) {
            fail("Out of memory")
        }
    }

    // ------------------------------------------------------------------------------ download

    private fun downloadAndInstall(spec: ModelSpec) {
        if (!BuildConfig.DOWNLOADS_ENABLED) {
            throw ModelInstallException(applicationContext.getString(R.string.err_no_internet_build))
        }
        val partial = store.partialArchive(spec)
        checkDisk(DiskSpace.requiredForDownload(spec, if (partial.exists()) partial.length() else 0L))

        HttpDownloader().download(
            url = spec.url,
            dest = partial,
            expectedBytes = spec.archiveBytes,
            isCancelled = { isStopped },
        ) { bytes -> report(PHASE_DOWNLOAD, bytes.toFloat() / spec.archiveBytes * 0.80f, bytes, spec.archiveBytes, spec) }

        if (prefs.verifyChecksums) {
            report(PHASE_VERIFY, 0.80f, 0, 0, spec, force = true)
            val actual = Hashing.sha256(partial) { isStopped }
            if (!actual.equals(spec.sha256, ignoreCase = true)) {
                partial.delete()
                throw ModelInstallException(applicationContext.getString(R.string.err_checksum))
            }
        }

        report(PHASE_INSTALL, 0.86f, 0, 0, spec, force = true)
        FileInputStream(partial).use { input ->
            ModelInstaller(store).install(input, spec, partial.length(), { isStopped }) { p ->
                report(PHASE_INSTALL, 0.86f + p * 0.14f, 0, 0, spec)
            }
        }
        partial.delete()
    }

    // ------------------------------------------------------------------------------ import

    private fun importArchive(spec: ModelSpec, uri: Uri) {
        checkDisk(DiskSpace.requiredForImport(spec))
        val raw = applicationContext.contentResolver.openInputStream(uri)
            ?: throw ModelInstallException(applicationContext.getString(R.string.err_cannot_open_file))
        val digest = MessageDigest.getInstance("SHA-256")
        raw.use { stream ->
            val input = DigestInputStream(stream, digest)
            ModelInstaller(store).install(input, spec, spec.archiveBytes, { isStopped }) { p ->
                report(PHASE_INSTALL, p * 0.95f, 0, 0, spec)
            }
            if (prefs.verifyChecksums) {
                // The extractor stops at the end of the tar data; read the rest so the hash covers the whole file.
                report(PHASE_VERIFY, 0.95f, 0, 0, spec, force = true)
                val buffer = ByteArray(256 * 1024)
                while (input.read(buffer) >= 0) {
                    if (isStopped) throw InstallCancelledException()
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actual.equals(spec.sha256, ignoreCase = true)) {
                    store.delete(spec)
                    throw ModelInstallException(applicationContext.getString(R.string.err_checksum_import))
                }
            }
        }
    }

    // ------------------------------------------------------------------------------ helpers

    private fun checkDisk(required: Long) {
        val free = Models.freeBytes(applicationContext)
        if (free < required) {
            throw ModelInstallException(
                applicationContext.getString(R.string.err_disk_space, Format.bytes(required), Format.bytes(free)),
            )
        }
    }

    private fun fail(message: String): Result = Result.failure(workDataOf(KEY_ERROR to message))

    /** Publishes progress to the UI and the notification, at most a few times per second. */
    private fun report(phase: Int, fraction: Float, bytes: Long, total: Long, spec: ModelSpec, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastReport < 400 && fraction - lastFraction < 0.02f) return
        lastReport = now
        lastFraction = fraction
        val f = fraction.coerceIn(0f, 1f)
        setProgressAsync(workDataOf(PROGRESS to f, PHASE to phase, BYTES to bytes, TOTAL to total))
        try {
            setForegroundAsync(foregroundInfo(spec, f, indeterminate = false, phase = phase))
        } catch (_: Exception) {
        }
    }

    private fun foregroundInfo(spec: ModelSpec, fraction: Float, indeterminate: Boolean, phase: Int = PHASE_DOWNLOAD): ForegroundInfo {
        val ctx = applicationContext
        val title = ctx.getString(R.string.notif_installing, spec.name)
        val text = when {
            indeterminate -> ctx.getString(R.string.notif_preparing)
            phase == PHASE_VERIFY -> ctx.getString(R.string.phase_verifying)
            phase == PHASE_INSTALL -> ctx.getString(R.string.phase_installing)
            else -> ctx.getString(R.string.phase_downloading, (fraction / 0.80f * 100).toInt().coerceIn(0, 100))
        }
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_MODELS),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val cancel = WorkManager.getInstance(ctx).createCancelPendingIntent(id)
        val notification = NotificationCompat.Builder(ctx, HushtypeApp.CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setProgress(100, (fraction * 100).toInt(), indeterminate)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(R.drawable.ic_close, ctx.getString(R.string.action_cancel), cancel)
            .build()
        val notificationId = NOTIFICATION_BASE + (spec.id.hashCode() and 0xFFFF)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    private fun notifyFinished(spec: ModelSpec, success: Boolean, message: String? = null) {
        val ctx = applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_MODELS),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(ctx, HushtypeApp.CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(
                if (success) ctx.getString(R.string.notif_ready, spec.name)
                else ctx.getString(R.string.notif_failed, spec.name),
            )
            .setContentText(message ?: ctx.getString(R.string.notif_ready_text))
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(NOTIFICATION_BASE + 0x10000 + (spec.id.hashCode() and 0xFFFF), notification)
        } catch (_: SecurityException) {
        }
    }

    companion object {
        const val KEY_MODEL = "model"
        const val KEY_IMPORT_URI = "import_uri"
        const val KEY_ERROR = "error"
        const val PROGRESS = "progress"
        const val PHASE = "phase"
        const val BYTES = "bytes"
        const val TOTAL = "total"
        const val PHASE_DOWNLOAD = 0
        const val PHASE_VERIFY = 1
        const val PHASE_INSTALL = 2
        private const val MAX_ATTEMPTS = 6
        private const val NOTIFICATION_BASE = 4200

        fun input(modelId: String, importUri: String?): Data =
            workDataOf(KEY_MODEL to modelId, KEY_IMPORT_URI to importUri)
    }
}
