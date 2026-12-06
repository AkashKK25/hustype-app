package app.hushtype.keyboard.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import app.hushtype.keyboard.BuildConfig
import app.hushtype.keyboard.R
import app.hushtype.keyboard.model.InstallStatus
import app.hushtype.keyboard.model.Mode
import app.hushtype.keyboard.model.ModelInstallWorker
import app.hushtype.keyboard.model.ModelSpec
import app.hushtype.keyboard.model.Models
import app.hushtype.keyboard.util.Format
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator

/** Everything the list needs to draw one model. A data class, so unchanged rows are not redrawn. */
data class ModelRow(
    val spec: ModelSpec,
    val installed: Boolean,
    val selected: Boolean,
    val crashed: Boolean,
    val status: InstallStatus,
    val fit: Models.Fit,
    val ramMb: Int,
    val recommended: Boolean,
)

enum class ModelAction { DOWNLOAD, IMPORT, CANCEL, DELETE, SELECT }

class ModelAdapter(private val onAction: (ModelSpec, ModelAction) -> Unit) :
    RecyclerView.Adapter<ModelAdapter.Holder>() {

    private var rows: List<ModelRow> = emptyList()

    init {
        setHasStableIds(true)
    }

    fun submit(newRows: List<ModelRow>) {
        val old = rows
        rows = newRows
        if (old.size != newRows.size || old.indices.any { old[it].spec.id != newRows[it].spec.id }) {
            notifyDataSetChanged()
        } else {
            for (i in newRows.indices) if (old[i] != newRows[i]) notifyItemChanged(i)
        }
    }

    override fun getItemCount() = rows.size
    override fun getItemId(position: Int) = rows[position].spec.id.hashCode().toLong()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_model, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(rows[position])

    inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
        private val name: TextView = view.findViewById(R.id.model_name)
        private val badge: TextView = view.findViewById(R.id.model_badge)
        private val summary: TextView = view.findViewById(R.id.model_summary)
        private val facts: TextView = view.findViewById(R.id.model_facts)
        private val note: TextView = view.findViewById(R.id.model_note)
        private val progress: LinearProgressIndicator = view.findViewById(R.id.model_progress)
        private val progressText: TextView = view.findViewById(R.id.model_progress_text)
        private val primary: MaterialButton = view.findViewById(R.id.model_primary)
        private val secondary: MaterialButton = view.findViewById(R.id.model_secondary)

        fun bind(row: ModelRow) {
            val ctx: Context = itemView.context
            val spec = row.spec
            name.text = spec.name
            summary.text = spec.summary
            facts.text = ctx.getString(
                R.string.model_facts,
                Format.bytes(spec.installedBytes),
                spec.languages,
                ctx.getString(if (spec.mode == Mode.STREAMING) R.string.mode_live else R.string.mode_phrase),
            )

            // Badge
            val badgeText = when {
                row.selected -> R.string.badge_in_use
                row.recommended -> R.string.badge_recommended
                else -> 0
            }
            badge.visibility = if (badgeText == 0) View.GONE else View.VISIBLE
            if (badgeText != 0) badge.setText(badgeText)

            // Note: warnings about this phone
            var noteText: String? = null
            when {
                row.crashed -> noteText = ctx.getString(R.string.note_crashed)
                row.status is InstallStatus.Failed -> noteText = row.status.message
                row.fit == Models.Fit.TOO_BIG ->
                    noteText = ctx.getString(R.string.note_too_big, Format.ramGb(spec.minRamMb), Format.ramGb(row.ramMb))
                row.fit == Models.Fit.TIGHT && !row.installed ->
                    noteText = ctx.getString(R.string.note_tight, Format.ramGb(spec.recommendedRamMb))
            }
            note.visibility = if (noteText == null) View.GONE else View.VISIBLE
            note.text = noteText

            // Progress
            val st = row.status
            val running = st is InstallStatus.Running
            val queued = st is InstallStatus.Queued
            progress.visibility = if (running || queued) View.VISIBLE else View.GONE
            progressText.visibility = progress.visibility
            if (st is InstallStatus.Running) {
                progress.isIndeterminate = false
                progress.setProgressCompat((st.fraction * 100).toInt(), false)
                progressText.text = when (st.phase) {
                    ModelInstallWorker.PHASE_VERIFY -> ctx.getString(R.string.phase_verifying)
                    ModelInstallWorker.PHASE_INSTALL -> ctx.getString(R.string.phase_installing)
                    else -> ctx.getString(R.string.phase_downloading, (st.fraction / 0.80f * 100).toInt().coerceIn(0, 100))
                }
            } else if (queued) {
                progress.isIndeterminate = true
                progressText.setText(R.string.status_queued)
            }

            // Buttons
            primary.isEnabled = true
            secondary.visibility = View.VISIBLE
            when {
                running || queued -> {
                    primary.setText(R.string.action_cancel)
                    primary.setOnClickListener { onAction(spec, ModelAction.CANCEL) }
                    secondary.visibility = View.GONE
                }
                row.installed -> {
                    if (row.selected && !row.crashed) {
                        primary.setText(R.string.action_selected)
                        primary.isEnabled = false
                    } else {
                        primary.setText(if (row.crashed) R.string.action_try_again else R.string.action_use)
                        primary.setOnClickListener { onAction(spec, ModelAction.SELECT) }
                    }
                    secondary.setText(R.string.action_delete)
                    secondary.setOnClickListener { onAction(spec, ModelAction.DELETE) }
                }
                BuildConfig.DOWNLOADS_ENABLED -> {
                    primary.setText(
                        if (st is InstallStatus.Failed) R.string.action_try_again else R.string.action_download,
                    )
                    primary.isEnabled = row.fit != Models.Fit.TOO_BIG
                    primary.setOnClickListener { onAction(spec, ModelAction.DOWNLOAD) }
                    secondary.setText(R.string.action_import)
                    secondary.setOnClickListener { onAction(spec, ModelAction.IMPORT) }
                }
                else -> {
                    primary.setText(R.string.action_import)
                    primary.isEnabled = row.fit != Models.Fit.TOO_BIG
                    primary.setOnClickListener { onAction(spec, ModelAction.IMPORT) }
                    secondary.visibility = View.GONE
                }
            }
        }
    }
}
