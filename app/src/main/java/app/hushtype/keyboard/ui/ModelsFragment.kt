package app.hushtype.keyboard.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.work.WorkInfo
import androidx.work.WorkManager
import app.hushtype.keyboard.BuildConfig
import app.hushtype.keyboard.R
import app.hushtype.keyboard.asr.EngineHost
import app.hushtype.keyboard.model.DiskSpace
import app.hushtype.keyboard.model.ModelCatalog
import app.hushtype.keyboard.model.ModelInstallManager
import app.hushtype.keyboard.model.ModelSpec
import app.hushtype.keyboard.model.Models
import app.hushtype.keyboard.settings.Prefs
import app.hushtype.keyboard.util.Format
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The model library: what can be installed, what is installed, which one is in use. */
class ModelsFragment : Fragment(R.layout.fragment_models) {

    private lateinit var prefs: Prefs
    private val adapter = ModelAdapter { spec, action -> onAction(spec, action) }
    private var infos: List<WorkInfo> = emptyList()
    private var importTarget: ModelSpec? = null
    private var pendingDownload: ModelSpec? = null
    private lateinit var storageText: TextView

    private val importPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val spec = importTarget
        importTarget = null
        if (uri != null && spec != null) {
            try {
                requireContext().contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
                // Not every provider allows it; the install starts right away, so it usually does not matter.
            }
            ModelInstallManager.import(requireContext(), spec, uri)
        }
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Downloads work without the notification; continue whatever the answer was.
        pendingDownload?.let { startDownload(it) }
        pendingDownload = null
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        prefs = Prefs.get(requireContext())
        storageText = view.findViewById(R.id.storage_text)
        view.findViewById<View>(R.id.offline_hint).visibility = if (BuildConfig.DOWNLOADS_ENABLED) View.GONE else View.VISIBLE
        val list = view.findViewById<RecyclerView>(R.id.model_list)
        list.layoutManager = LinearLayoutManager(requireContext())
        list.adapter = adapter
        list.itemAnimator = null
        WorkManager.getInstance(requireContext())
            .getWorkInfosByTagLiveData(ModelInstallManager.TAG_ALL)
            .observe(viewLifecycleOwner) {
                infos = it
                refresh()
            }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val ctx = context ?: return
        val store = Models.store(ctx)
        val ram = Models.totalRamMb(ctx)
        val selectedId = prefs.modelId
        val crashed = prefs.crashedModelId
        val recommendedId = ModelCatalog.DEFAULT_MODEL_ID
        adapter.submit(
            ModelCatalog.all.map { spec ->
                val installed = store.isInstalled(spec)
                ModelRow(
                    spec = spec,
                    installed = installed,
                    selected = installed && spec.id == selectedId,
                    crashed = installed && spec.id == crashed,
                    status = ModelInstallManager.statusOf(spec, infos),
                    fit = Models.fit(spec, ram),
                    ramMb = ram,
                    recommended = spec.id == recommendedId && Models.fit(spec, ram) != Models.Fit.TOO_BIG,
                )
            },
        )
        storageText.text = getString(
            R.string.storage_summary,
            Format.bytes(Models.freeBytes(ctx)),
            Format.bytes(store.installedBytes()),
        )
    }

    private fun onAction(spec: ModelSpec, action: ModelAction) {
        val ctx = context ?: return
        when (action) {
            ModelAction.DOWNLOAD -> confirmDownload(spec)
            ModelAction.IMPORT -> {
                importTarget = spec
                importPicker.launch(arrayOf("*/*"))
            }
            ModelAction.CANCEL -> ModelInstallManager.cancel(ctx, spec)
            ModelAction.SELECT -> {
                prefs.modelId = spec.id
                prefs.crashedModelId = null
                EngineHost.get(ctx).release()
                refresh()
            }
            ModelAction.DELETE -> MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.delete_title)
                .setMessage(getString(R.string.delete_message, spec.name, Format.bytes(spec.installedBytes)))
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_delete) { _, _ ->
                    val app = ctx.applicationContext
                    EngineHost.get(app).release()
                    viewLifecycleOwner.lifecycleScope.launch {
                        withContext(Dispatchers.IO) { Models.store(app).delete(spec) }
                        refresh()
                    }
                }
                .show()
        }
    }

    private fun confirmDownload(spec: ModelSpec) {
        val ctx = requireContext()
        val free = Models.freeBytes(ctx)
        val need = DiskSpace.requiredForDownload(spec, 0)
        if (free < need) {
            view?.let {
                Snackbar.make(it, getString(R.string.err_disk_space, Format.bytes(need), Format.bytes(free)), Snackbar.LENGTH_LONG).show()
            }
            return
        }
        val fit = Models.fit(spec, Models.totalRamMb(ctx))
        if (fit == Models.Fit.TIGHT) {
            MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.tight_title)
                .setMessage(getString(R.string.note_tight, Format.ramGb(spec.recommendedRamMb)))
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_download_anyway) { _, _ -> startDownloadWithPermission(spec) }
                .show()
        } else {
            startDownloadWithPermission(spec)
        }
    }

    private fun startDownloadWithPermission(spec: ModelSpec) {
        val ctx = requireContext()
        val asked = prefs.raw.getBoolean(ASKED_NOTIFICATIONS, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !asked &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            prefs.raw.edit().putBoolean(ASKED_NOTIFICATIONS, true).apply()
            pendingDownload = spec
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startDownload(spec)
        }
    }

    private fun startDownload(spec: ModelSpec) {
        ModelInstallManager.download(requireContext(), spec)
    }

    private companion object {
        const val ASKED_NOTIFICATIONS = "asked_notifications"
    }
}
