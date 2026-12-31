package app.mg4dash.settings

import android.app.AlertDialog
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.R
import app.mg4dash.system.AirlinkUpdater
import app.mg4dash.system.DataUsage
import app.mg4dash.system.InstallGate
import app.mg4dash.system.Log
import app.mg4dash.system.Mg4PlayUpdater
import app.mg4dash.system.UpdateAll
import app.mg4dash.system.Updater
import app.mg4dash.ui.Rows
import app.mg4dash.ui.Windows
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Coordinates multi-app "Check all" / "Update all" UI and execution inside [SettingsActivity]'s System tab.
 */
internal class UpdateAllCoordinator(
    private val activity: SettingsActivity,
    private val entries: List<UpdateEntry>,
    private val upd: SettingsPanel,
    private val allState: TextView,
) {
    private val prefs get() = activity.prefs

    private val checkBtn = activity.button(activity.getString(R.string.st_check_updates)) {
        entries.forEach { it.check() }
    }.apply { minHeight = activity.dp(48) }

    private val updateAllBtn = activity.button("") {}.apply {
        visibility = View.GONE
        minHeight = activity.dp(48)
        setBackgroundResource(R.drawable.bg_chip)
        isSelected = true
        setTextColor(ContextCompat.getColorStateList(activity, R.color.chip_text))
    }

    private fun readyCandidates(): List<UpdateCandidate> =
        entries.mapNotNull { it.candidate() }
            .filter { it.current.isNotBlank() }
            .sortedBy { it.target.ordinal }

    fun refresh() {
        val running = UpdateAll.status.value.running
        val count = readyCandidates().size
        updateAllBtn.visibility = if (count >= 2 || running) View.VISIBLE else View.GONE
        if (count >= 2) updateAllBtn.text = activity.getString(R.string.st_upd_all_count, count)
        updateAllBtn.isEnabled = !running && count >= 2
    }

    fun attach() {
        updateAllBtn.setOnClickListener { onUpdateAllClicked() }
        activity.row(upd, checkBtn, updateAllBtn)
        (upd.getChildAt(upd.childCount - 1).layoutParams as? LinearLayout.LayoutParams)?.topMargin = activity.dp(8)
        // Global status message directly under the buttons row (each app shows its own progress bar inside its card)
        (allState.parent as? LinearLayout)?.removeView(allState)
        upd.addView(allState, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(6) })
        refresh()
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                UpdateAll.status.collect { s ->
                    val busy = s.running
                    checkBtn.isEnabled = !busy
                    entries.forEach { it.setEnabled(!busy) }
                    entries.forEach { it.renderBatch(s) }
                    when (s) {
                        is UpdateAll.Status.Idle -> allState.visibility = View.GONE
                        is UpdateAll.Status.Running -> allState.visibility = View.GONE
                        is UpdateAll.Status.Done -> {
                            allState.text = activity.getString(R.string.st_upd_all_done)
                            allState.visibility = View.VISIBLE
                        }
                        is UpdateAll.Status.Failed -> {
                            allState.text = activity.getString(R.string.st_upd_all_failed, s.item.name, s.message)
                            allState.visibility = View.VISIBLE
                        }
                    }
                    refresh()
                }
            }
        }
    }

    private fun onUpdateAllClicked() {
        if (UpdateAll.running || Updater.state.value.busy || AirlinkUpdater.running || Mg4PlayUpdater.running) return
        if (DataUsage.updatesBlocked(activity)) {
            allState.text = activity.getString(R.string.du_updates_wait)
            allState.visibility = View.VISIBLE
            return
        }
        val list = readyCandidates()
        if (list.size < 2) return
        activity.lifecycleScope.launch {
            updateAllBtn.isEnabled = false
            checkBtn.isEnabled = false
            val resolved = mutableListOf<UpdateAll.Item>()
            var error: Exception? = null
            val ok = withContext(Dispatchers.IO) {
                try {
                    for (c in list) {
                        val rel = c.release ?: when (c.target) {
                            UpdateAll.Target.LINK -> AirlinkUpdater.latest(prefs.updateBeta, Updater.CACHE_MS)
                            UpdateAll.Target.PLAY -> Mg4PlayUpdater.latest(prefs.updateBeta, Updater.CACHE_MS)
                            UpdateAll.Target.DASH -> Updater.latest(prefs.updateBeta, maxAgeMs = Updater.CACHE_MS)
                        } ?: throw IllegalStateException("missing release for ${c.name}")
                        resolved += UpdateAll.Item(c.target, c.name, rel)
                    }
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("Update", "update all resolve: ${e.message}")
                    error = e
                    false
                }
            }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            checkBtn.isEnabled = !UpdateAll.running
            refresh()
            if (!ok) {
                allState.text = Updater.errorText(activity, error)
                allState.visibility = View.VISIBLE
                return@launch
            }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            val ordered = UpdateAll.order(resolved)
            val byTarget = list.associateBy { it.target }
            val lines = ordered.mapIndexed { idx, item ->
                val cur = byTarget[item.target]?.current.orEmpty()
                val note = if (item.target == UpdateAll.Target.DASH) " " + activity.getString(R.string.st_upd_all_dash_note) else ""
                "${idx + 1}. ${item.name} $cur → ${item.release.version}$note"
            }.joinToString("\n")
            val totalMb = String.format(Locale.getDefault(), "%.1f", ordered.sumOf { it.release.size } / 1_000_000f)
            val msg = SpannableStringBuilder(activity.getString(R.string.st_upd_all_size, totalMb)).apply {
                setSpan(ForegroundColorSpan(activity.color(R.color.accent_heat)), 0, length, 0)
                append("\n\n").append(lines)
            }
            lateinit var w: AlertDialog
            w = Windows.show(
                activity,
                activity.getString(R.string.st_upd_all_title, ordered.size),
                Windows.message(activity, msg),
                widthDp = 900,
                buttons = listOf(
                    Rows.actionButton(activity, activity.getString(R.string.st_update_install)) {
                        w.dismiss()
                        if (!UpdateAll.start(activity, ordered)) {
                            allState.text = activity.getString(
                                if (InstallGate.allowed(activity)) R.string.st_update_busy else R.string.valet_banner_title,
                            )
                            allState.visibility = View.VISIBLE
                        }
                    },
                ),
            )
        }
    }
}
