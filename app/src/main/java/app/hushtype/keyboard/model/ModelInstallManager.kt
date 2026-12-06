package app.hushtype.keyboard.model

import android.content.Context
import android.net.Uri
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import app.hushtype.keyboard.settings.Prefs
import java.util.concurrent.TimeUnit

/** What the models screen shows for one model besides "installed". */
sealed interface InstallStatus {
    data object Idle : InstallStatus
    data object Queued : InstallStatus
    data class Running(val phase: Int, val fraction: Float) : InstallStatus
    data class Failed(val message: String) : InstallStatus
}

/** Starts, cancels and reports model installs. All real work happens in [ModelInstallWorker]. */
object ModelInstallManager {
    const val TAG_ALL = "model-install"
    private const val QUEUE = "model-install-queue"

    fun tag(spec: ModelSpec) = "model:${spec.id}"

    fun download(context: Context, spec: ModelSpec) {
        val network = if (Prefs.get(context).wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
        enqueue(context, spec, null, Constraints.Builder().setRequiredNetworkType(network).build())
    }

    fun import(context: Context, spec: ModelSpec, archive: Uri) {
        enqueue(context, spec, archive.toString(), Constraints.NONE)
    }

    private fun enqueue(context: Context, spec: ModelSpec, importUri: String?, constraints: Constraints) {
        val wm = WorkManager.getInstance(context)
        wm.pruneWork() // forget old finished runs, so an old failure is not shown again
        val request = OneTimeWorkRequestBuilder<ModelInstallWorker>()
            .setInputData(ModelInstallWorker.input(spec.id, importUri))
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .addTag(TAG_ALL)
            .addTag(tag(spec))
            .build()
        // One install at a time; a cancelled or failed one does not block the next.
        wm.enqueueUniqueWork(QUEUE, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    /** Cancels a running or waiting install of [spec] and removes its partial download. */
    fun cancel(context: Context, spec: ModelSpec) {
        WorkManager.getInstance(context).cancelAllWorkByTag(tag(spec))
        Models.store(context).deletePartial(spec)
    }

    fun statusOf(spec: ModelSpec, infos: List<WorkInfo>): InstallStatus {
        val mine = infos.filter { tag(spec) in it.tags }
        mine.firstOrNull { it.state == WorkInfo.State.RUNNING }?.let {
            return InstallStatus.Running(
                phase = it.progress.getInt(ModelInstallWorker.PHASE, ModelInstallWorker.PHASE_DOWNLOAD),
                fraction = it.progress.getFloat(ModelInstallWorker.PROGRESS, 0f),
            )
        }
        if (mine.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }) {
            return InstallStatus.Queued
        }
        mine.firstOrNull { it.state == WorkInfo.State.FAILED }?.let {
            val msg = it.outputData.getString(ModelInstallWorker.KEY_ERROR)
            if (!msg.isNullOrEmpty()) return InstallStatus.Failed(msg)
        }
        return InstallStatus.Idle
    }
}
