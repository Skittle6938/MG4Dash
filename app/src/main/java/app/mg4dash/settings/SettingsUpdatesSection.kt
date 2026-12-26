package app.mg4dash.settings

import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.Editable
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.BuildConfig
import app.mg4dash.R
import app.mg4dash.system.DataUsage
import app.mg4dash.system.Log
import app.mg4dash.ui.Rows
import app.mg4dash.ui.corners
import app.mg4dash.ui.windowTextSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class UpdateCandidate(
    val target: app.mg4dash.system.UpdateAll.Target,
    val name: String,
    val current: String,
    val version: String,
    val release: app.mg4dash.system.Updater.Release?,
)

internal class UpdateEntry(
    val check: () -> Unit,
    val candidate: () -> UpdateCandidate?,
    val setEnabled: (Boolean) -> Unit,
    val renderBatch: (app.mg4dash.system.UpdateAll.Status) -> Unit = {},
)

internal class UpdateRow(
    val card: LinearLayout,
    val state: TextView,
    val button: Button,
    val bar: ProgressBar,
)

/** Marks an update available text, for [updateLine]. */
internal class NewMark

internal fun SettingsActivity.withVersion(version: String?, text: String): String =
    if (version.isNullOrBlank()) text else "$version · $text"

internal fun SettingsActivity.applyBatchItem(
    row: UpdateRow,
    version: String?,
    itemState: app.mg4dash.system.UpdateAll.ItemState?,
    installingRes: Int,
    onDone: () -> Unit,
) {
    when (itemState) {
        null -> {}
        app.mg4dash.system.UpdateAll.ItemState.Queued -> {
            row.state.text = withVersion(version, getString(R.string.st_upd_queued))
            row.bar.visibility = View.GONE
        }
        is app.mg4dash.system.UpdateAll.ItemState.Downloading -> {
            row.state.text = withVersion(version, getString(R.string.st_update_downloading, itemState.pct))
            row.bar.visibility = View.VISIBLE
            row.bar.isIndeterminate = false
            row.bar.progress = itemState.pct
        }
        app.mg4dash.system.UpdateAll.ItemState.Downloaded -> {
            row.state.text = withVersion(version, getString(R.string.st_upd_downloaded))
            row.bar.visibility = View.VISIBLE
            row.bar.isIndeterminate = false
            row.bar.progress = 100
        }
        app.mg4dash.system.UpdateAll.ItemState.Installing -> {
            row.state.text = withVersion(version, getString(installingRes))
            row.bar.visibility = View.VISIBLE
            row.bar.isIndeterminate = true
        }
        app.mg4dash.system.UpdateAll.ItemState.Done -> {
            row.bar.visibility = View.GONE
            onDone()
        }
        is app.mg4dash.system.UpdateAll.ItemState.Failed -> {
            row.bar.visibility = View.GONE
            row.state.text = withVersion(version, itemState.message)
        }
    }
}

internal fun SettingsActivity.applyBatchFailedItem(
    row: UpdateRow,
    version: String?,
    itemState: app.mg4dash.system.UpdateAll.ItemState?,
    onDone: () -> Unit,
    onRestore: () -> Unit,
) {
    when (itemState) {
        null -> {}
        is app.mg4dash.system.UpdateAll.ItemState.Failed -> {
            row.bar.visibility = View.GONE
            row.state.text = withVersion(version, itemState.message)
        }
        app.mg4dash.system.UpdateAll.ItemState.Done -> {
            row.bar.visibility = View.GONE
            onDone()
        }
        else -> {
            row.bar.visibility = View.GONE
            onRestore()
        }
    }
}

/** MG4Dash's own line; returns its handle. */
internal fun SettingsActivity.dashUpdate(upd: LinearLayout, onUpdateChanged: () -> Unit = {}): UpdateEntry {
    val appNew = prefs.raw.getString("upd_new_app", null)?.takeIf { app.mg4dash.system.Updater.isNewer(it) }
    val checked = prefs.raw.getLong("upd_checked_at", 0L) > 0L
    val row = updateLine(upd, "MG4Dash", when {
        appNew != null -> updateAvailableText(BuildConfig.VERSION_NAME, appNew)
        checked -> getString(R.string.st_upd_current, BuildConfig.VERSION_NAME)
        else -> BuildConfig.VERSION_NAME
    }, appNew)
    val updState = row.state
    val updButton = row.button
    val updBar = row.bar
    diagTouches(row.card)
    val U = app.mg4dash.system.Updater
    var externalEnabled = true
    var activeVersion: String? = null
    var found: app.mg4dash.system.Updater.Release? = null
    lifecycleScope.launch {
        repeatOnLifecycle(Lifecycle.State.STARTED) {
            U.state.collect { s ->
                if (app.mg4dash.system.UpdateAll.status.value.running) return@collect
                U.stateText(this@dashUpdate, s)?.let { txt ->
                    updState.text = if (s.busy) withVersion(
                        activeVersion ?: found?.version ?: prefs.raw.getString("upd_new_app", null)?.takeIf { U.isNewer(it) },
                        txt,
                    ) else txt
                }
                updBar.visibility = if (s.busy) View.VISIBLE else View.GONE
                updBar.isIndeterminate = s !is app.mg4dash.system.Updater.State.Downloading
                if (s is app.mg4dash.system.Updater.State.Downloading) updBar.progress = s.pct
                // Greyed while it runs; Try again after a failure
                updButton.isEnabled = externalEnabled && !s.busy
                if (s is app.mg4dash.system.Updater.State.Failed) { updButton.text = getString(R.string.upd_try_again); updButton.visibility = View.VISIBLE }
            }
        }
    }
    fun install(r: app.mg4dash.system.Updater.Release) {
        activeVersion = r.version
        if (!U.start(this, r)) updState.text = getString(if (app.mg4dash.system.InstallGate.allowed(this)) R.string.st_update_busy else R.string.st_update_error)
    }
    /** Release notes and Install, for a newer version. */
    fun offer(newer: app.mg4dash.system.Updater.Release) {
        val notes = ScrollView(this).apply {
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(LinearLayout(this@dashUpdate).apply {
                orientation = LinearLayout.VERTICAL
                // Download size and advised connection, in orange and before the notes
                addView(TextView(this@dashUpdate).apply {
                    text = U.dataWarning(this@dashUpdate, newer); windowTextSize(20f)
                    setTextColor(color(R.color.accent_heat)); setPadding(0, 0, 0, dp(10))
                })
                addView(TextView(this@dashUpdate).apply {
                    text = U.plainNotes(newer.notes); windowTextSize(20f)
                    setTextColor(color(R.color.text_value)); setLineSpacing(0f, 1.15f)
                })
            })
        }
        lateinit var w: AlertDialog
        w = app.mg4dash.ui.Windows.show(this, getString(R.string.st_update_available, BuildConfig.VERSION_NAME, newer.version), notes,
            widthDp = 1100, buttons = listOf(app.mg4dash.ui.Rows.actionButton(this, getString(R.string.st_update_install)) { w.dismiss(); install(newer) }))
    }
    fun check(offerIt: Boolean) {
        if (U.state.value.busy) return
        U.forget()
        if (app.mg4dash.system.DataUsage.updatesBlocked(this)) { updState.text = getString(R.string.du_updates_wait); return }
        updState.text = getString(R.string.st_update_checking)
        lifecycleScope.launch {
            var failed = false
            var error: Exception? = null
            // Updates on Wi-Fi only: one more try a moment later before an error (02/12: the Wi-Fi just joined)
            fun once(): app.mg4dash.system.Updater.Release? = U.latest(prefs.updateBeta, maxAgeMs = U.MANUAL_CACHE_MS)
            val r = withContext(Dispatchers.IO) { try { try { once() } catch (first: Exception) {
                if (!U.retryCheck(DataUsage.updatesWifiOnly(this@dashUpdate))) throw first
                Log.i("Update", "check failed (${first.message}), Wi-Fi only: once more in ${U.RETRY_MS / 1000} s")
                Thread.sleep(U.RETRY_MS); once()
            } } catch (e: Exception) {
                // "No internet" only when Android has no working network either; otherwise GitHub was not reached (02/12)
                Log.w("Update", "${e.message}"); failed = true; error = e; null } }
            val newer = r?.takeIf { U.isNewer(it.version) }
            found = newer
            if (!failed) app.mg4dash.ui.UpdatePrompt.remember(this@dashUpdate, app = r?.version)
            if (newer != null) updButton.text = getString(R.string.st_update_install)
            updState.text = when {
                failed -> U.errorText(this@dashUpdate, error)
                newer != null -> updateAvailableText(BuildConfig.VERSION_NAME, r.version)
                else -> getString(R.string.st_upd_current, BuildConfig.VERSION_NAME)
            }
            onUpdateChanged()
            if (offerIt && newer != null && !isFinishing) offer(newer)
        }
    }
    updButton.setOnClickListener {
        // After a failure: the same release again, at once, if it is still newer; otherwise a new check (02/12:
        // an old failure stayed on the line and "Try again" never checked GitHub)
        U.retries(U.state.value)?.let { install(it); return@setOnClickListener }
        found?.let { offer(it) } ?: check(offerIt = true)
    }
    return UpdateEntry(
        check = { check(offerIt = false) },
        candidate = {
            val rel = found?.takeIf { U.isNewer(it.version) }
            val ver = rel?.version ?: prefs.raw.getString("upd_new_app", null)?.takeIf { U.isNewer(it) }
            ver?.let { UpdateCandidate(app.mg4dash.system.UpdateAll.Target.DASH, "MG4Dash", BuildConfig.VERSION_NAME, it, rel) }
        },
        setEnabled = { en -> externalEnabled = en; updButton.isEnabled = en && !U.state.value.busy },
        renderBatch = { st ->
            val restoreDash = {
                val newer = found?.version ?: prefs.raw.getString("upd_new_app", null)?.takeIf { U.isNewer(it) }
                updState.text = when {
                    newer != null -> updateAvailableText(BuildConfig.VERSION_NAME, newer)
                    prefs.raw.getLong("upd_checked_at", 0L) > 0L -> getString(R.string.st_upd_current, BuildConfig.VERSION_NAME)
                    else -> BuildConfig.VERSION_NAME
                }
            }
            when (st) {
                is app.mg4dash.system.UpdateAll.Status.Running -> applyBatchItem(
                    row,
                    st.versions[app.mg4dash.system.UpdateAll.Target.DASH],
                    st.items[app.mg4dash.system.UpdateAll.Target.DASH],
                    R.string.st_update_installing,
                ) {
                    updState.text = getString(R.string.st_upd_current, BuildConfig.VERSION_NAME)
                }
                is app.mg4dash.system.UpdateAll.Status.Failed -> applyBatchFailedItem(
                    row,
                    st.versions[app.mg4dash.system.UpdateAll.Target.DASH],
                    st.items[app.mg4dash.system.UpdateAll.Target.DASH],
                    onDone = { updState.text = getString(R.string.st_upd_current, BuildConfig.VERSION_NAME) },
                    onRestore = restoreDash,
                )
                is app.mg4dash.system.UpdateAll.Status.Done -> {
                    updBar.visibility = View.GONE
                    updState.text = getString(R.string.st_upd_current, BuildConfig.VERSION_NAME)
                }
                is app.mg4dash.system.UpdateAll.Status.Idle -> {}
            }
        },
    )
}

/**
 * Name and state on the left; on the right, a short Install button shown only when a newer version is known
 * (the check itself is one button for all the lines) or when its caller shows it; inline progress bar below.
 */
internal fun SettingsActivity.updateLine(parent: LinearLayout, name: String, state: CharSequence, @Suppress("UNUSED_PARAMETER") newVersion: String?): UpdateRow {
    val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val topRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    texts.addView(TextView(pageContext).apply {
        text = name
        setTextColor(color(R.color.text_value))
        windowTextSize(Rows.SUB_SP)
        setPadding(0, 0, 0, 0)
        includeFontPadding = false
    })
    val stateView = TextView(pageContext).apply {
        setTextColor(color(R.color.text_title))
        windowTextSize(Rows.SUB_SP)
        setPadding(0, dp(1), 0, 0)
        includeFontPadding = false
    }
    texts.addView(stateView)
    topRow.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
    val b = button(getString(R.string.st_update_install)) {}.apply {
        visibility = View.GONE
        maxLines = 1
        minHeight = dp(44)
        minWidth = dp(140)
        setPadding(dp(18), dp(4), dp(18), dp(4))
    }
    topRow.addView(b, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(12) })
    card.addView(topRow, LinearLayout.LayoutParams(-1, -2))
    val accent = TypedValue().also { theme.resolveAttribute(R.attr.mgSelect, it, true) }.data
    val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        visibility = View.GONE
        progressTintList = ColorStateList.valueOf(accent)
        indeterminateTintList = ColorStateList.valueOf(accent)
    }
    card.addView(bar, LinearLayout.LayoutParams(-1, dp(6)).apply { topMargin = dp(6) })
    parent.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
    // An update available (text from [updateAvailableText]): the card tinted with the theme's selection colour, a bar
    // on its left and the button as the OUI toggles; back to plain as soon as the state says something else
    val plainBg = b.background; val plainText = b.textColors
    stateView.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) {
            val on = (stateView.text as? Spanned)?.getSpans(0, stateView.text.length, NewMark::class.java)?.isNotEmpty() == true
            markAvailable(card, b, on, plainBg, plainText)
        }
    })
    stateView.text = state
    return UpdateRow(card, stateView, b, bar)
}

/** Compact "current → new", the arrow larger, marked for [updateLine]'s highlight. */
internal fun SettingsActivity.updateAvailableText(current: String, newer: String): CharSequence {
    val s = SpannableString("$current → $newer")
    val arrow = s.indexOf('→')
    if (arrow >= 0) s.setSpan(RelativeSizeSpan(1.25f), arrow, arrow + 1, 0)
    s.setSpan(NewMark(), 0, s.length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
    return s
}

internal fun SettingsActivity.markAvailable(line: LinearLayout, b: Button, on: Boolean, plainBg: Drawable?, plainText: ColorStateList) {
    if (b.tag != SettingsActivity.ALWAYS) b.visibility = if (on) View.VISIBLE else View.GONE
    if (on) {
        val accent = TypedValue().also { theme.resolveAttribute(R.attr.mgSelect, it, true) }.data
        val tint = GradientDrawable().apply { setColor((accent and 0x00ffffff) or 0x1f000000); corners(this@markAvailable, dp(10).toFloat()) }
        val bar = GradientDrawable().apply { setColor(accent); cornerRadius = dp(2).toFloat() }
        line.background = LayerDrawable(arrayOf(tint, bar)).apply {
            setLayerSize(1, dp(4), -1); setLayerGravity(1, Gravity.START or Gravity.FILL_VERTICAL)
        }
        line.setPadding(dp(12), dp(6), dp(8), dp(6))
        b.setBackgroundResource(R.drawable.bg_chip); b.isSelected = true
        b.setTextColor(ContextCompat.getColorStateList(this, R.color.chip_text))
    } else {
        line.background = null; line.setPadding(0, 0, 0, 0)
        b.background = plainBg; b.isSelected = false; b.setTextColor(plainText)
    }
}

/**
 * MG4-AA-Airlink (wireless Android Auto, formerly DiAuto MG4+): checked and updated from here when it is
 * installed. One check or update at a time ([app.mg4dash.system.AirlinkUpdater.begin]).
 */
internal fun SettingsActivity.airlinkUpdate(parent: LinearLayout, onUpdateChanged: () -> Unit = {}): UpdateEntry? {
    val A = app.mg4dash.system.AirlinkUpdater
    var cur = A.installedVersion(this)
    val aaNew = prefs.raw.getString("upd_new_aa", null)?.takeIf { cur != null && app.mg4dash.system.Updater.isNewer(it, cur!!) }
    var found: app.mg4dash.system.Updater.Release? = null
    fun stateText() = when {
        cur == null -> getString(R.string.st_aa_none)
        A.running -> getString(R.string.st_aa_busy)
        found != null && app.mg4dash.system.Updater.isNewer(found!!.version, cur!!) -> updateAvailableText(cur!!, found!!.version)
        found != null -> getString(R.string.st_upd_current, cur)
        aaNew != null && app.mg4dash.system.Updater.isNewer(aaNew, cur!!) -> updateAvailableText(cur!!, aaNew)
        else -> cur!!
    }
    val row = updateLine(parent, A.NAME, stateText(), aaNew)
    val state = row.state
    val button = row.button
    val bar = row.bar
    fun showState() { state.text = stateText() }
    if (cur == null) return null
    /**
     * The "one at a time" flag taken for this screen: given back whenever Settings goes away before the install
     * starts (Back, day/night recreation). A check cut short or a dialog closed with the screen would leave
     * MG4Link "busy". Null when something already runs, said on the line.
     */
    class Lease : DefaultLifecycleObserver {
        var started = false
        init { lifecycle.addObserver(this) }
        override fun onDestroy(owner: LifecycleOwner) { if (!started) A.end() }
        /** This one stops watching once given back or handed over. */
        fun release() { lifecycle.removeObserver(this); A.end() }
    }
    fun lease(): Lease? = if (A.begin()) Lease() else null.also { state.text = getString(R.string.st_aa_busy) }

    /** Release notes and Install, for a newer version. */
    fun offer(r: app.mg4dash.system.Updater.Release) {
        val lease = lease() ?: return
        fun release() = lease.release()
        run { var dialogRef: AlertDialog? = null; dialogRef = app.mg4dash.ui.Windows.show(this@airlinkUpdate, getString(R.string.st_aa_available, r.version),
                app.mg4dash.ui.Windows.message(this@airlinkUpdate, SpannableStringBuilder(app.mg4dash.system.Updater.dataWarning(this@airlinkUpdate, r) + "\n" + getString(R.string.st_aa_session_warning)).apply {
                    setSpan(ForegroundColorSpan(color(R.color.accent_heat)), 0, length, 0)
                    append("\n\n").append(app.mg4dash.system.Updater.plainNotes(r.notes))
                }), widthDp = 1100,
                onDismiss = { if (!lease.started) { release(); showState() } },
                buttons = listOf(app.mg4dash.ui.Rows.actionButton(this@airlinkUpdate, getString(R.string.st_update_install)) { dialogRef?.dismiss();
                    lease.started = true
                    lifecycle.removeObserver(lease)
                    lifecycleScope.launch {
                        val installStarted = java.util.concurrent.atomic.AtomicBoolean(false)
                        var l: ((Boolean) -> Unit)? = null
                        try {
                            val apk = withContext(Dispatchers.IO) {
                                A.download(this@airlinkUpdate, r) { pct ->
                                    runOnUiThread {
                                        state.text = withVersion(r.version, getString(R.string.st_update_downloading, pct))
                                        bar.visibility = View.VISIBLE
                                        bar.isIndeterminate = false
                                        bar.progress = pct
                                    }
                                }
                            }
                            // Maintenance mode turned on during the download: not installed
                            if (!app.mg4dash.system.InstallGate.allowed(this@airlinkUpdate)) {
                                release()
                                bar.visibility = View.GONE
                                state.text = getString(R.string.valet_banner_title)
                                return@launch
                            }
                            state.text = withVersion(r.version, getString(R.string.st_aa_installing))
                            bar.visibility = View.VISIBLE
                            bar.isIndeterminate = true
                            l = { ok ->
                                if (A.listener === l) A.listener = null
                                if (airlinkListener === l) airlinkListener = null
                                runOnUiThread {
                                    if (isFinishing || isDestroyed) return@runOnUiThread
                                    bar.visibility = View.GONE
                                    cur = A.installedVersion(this@airlinkUpdate) ?: cur
                                    showState()
                                    app.mg4dash.ui.Windows.show(this@airlinkUpdate, getString(R.string.st_update),
                                        app.mg4dash.ui.Windows.message(this@airlinkUpdate, getString(if (ok) R.string.st_aa_done else R.string.st_update_error)), widthDp = 760)
                                }
                            }
                            airlinkListener = l
                            A.listener = l
                            withContext(Dispatchers.IO) {
                                A.install(this@airlinkUpdate, apk, r.version)
                                installStarted.set(true)
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            if (!installStarted.get()) {
                                if (l != null) {
                                    if (A.listener === l) A.listener = null
                                    if (airlinkListener === l) airlinkListener = null
                                }
                                release()
                            }
                            throw e
                        } catch (e: Exception) {
                            Log.w("Update", "${A.NAME}: ${e.message}")
                            if (!installStarted.get()) {
                                if (l != null) {
                                    if (A.listener === l) A.listener = null
                                    if (airlinkListener === l) airlinkListener = null
                                }
                                release()
                            }
                            bar.visibility = View.GONE
                            state.text = getString(R.string.st_update_error)
                        }
                    }
                })) }
    }

    fun check(offerIt: Boolean) {
        if (app.mg4dash.system.DataUsage.updatesBlocked(this)) { state.text = getString(R.string.du_updates_wait); return }
        val lease = lease() ?: return
        state.text = getString(R.string.st_update_checking)
        lifecycleScope.launch {
            var error: Exception? = null
            val r = withContext(Dispatchers.IO) { try { A.latest(prefs.updateBeta, maxAgeMs = app.mg4dash.system.Updater.MANUAL_CACHE_MS) } catch (e: Exception) { Log.w("Update", "${A.NAME}: ${e.message}"); error = e; null } }
            lease.release()
            if (r == null) { state.text = app.mg4dash.system.Updater.errorText(this@airlinkUpdate, error); return@launch }
            found = r
            cur = A.installedVersion(this@airlinkUpdate) ?: cur
            app.mg4dash.ui.UpdatePrompt.remember(this@airlinkUpdate, aa = r.version)
            button.text = getString(R.string.st_update_install)
            showState()
            onUpdateChanged()
            if (offerIt && app.mg4dash.system.Updater.isNewer(r.version, cur!!) && !isFinishing) offer(r)
        }
    }
    button.setOnClickListener { found?.let { offer(it) } ?: check(offerIt = true) }
    return UpdateEntry(
        check = { check(offerIt = false) },
        candidate = {
            val c = A.installedVersion(this) ?: cur ?: return@UpdateEntry null
            val rel = found?.takeIf { app.mg4dash.system.Updater.isNewer(it.version, c) }
            val ver = rel?.version ?: prefs.raw.getString("upd_new_aa", null)?.takeIf { app.mg4dash.system.Updater.isNewer(it, c) }
            ver?.let { UpdateCandidate(app.mg4dash.system.UpdateAll.Target.LINK, A.NAME, c, it, rel) }
        },
        setEnabled = { button.isEnabled = it },
        renderBatch = { st ->
            val refreshCur = {
                cur = A.installedVersion(this@airlinkUpdate) ?: cur
                state.text = getString(R.string.st_upd_current, cur ?: "")
            }
            when (st) {
                is app.mg4dash.system.UpdateAll.Status.Running -> applyBatchItem(
                    row,
                    st.versions[app.mg4dash.system.UpdateAll.Target.LINK],
                    st.items[app.mg4dash.system.UpdateAll.Target.LINK],
                    R.string.st_aa_installing,
                    refreshCur,
                )
                is app.mg4dash.system.UpdateAll.Status.Failed -> applyBatchFailedItem(
                    row,
                    st.versions[app.mg4dash.system.UpdateAll.Target.LINK],
                    st.items[app.mg4dash.system.UpdateAll.Target.LINK],
                    onDone = refreshCur,
                    onRestore = { showState() },
                )
                is app.mg4dash.system.UpdateAll.Status.Done -> { bar.visibility = View.GONE; refreshCur() }
                is app.mg4dash.system.UpdateAll.Status.Idle -> {}
            }
        },
    )
}

/** Radio Dash: on every firmware, the firmwares already tested are named in the note below. */
internal fun SettingsActivity.radioDashUpdate(parent: LinearLayout, onUpdateChanged: () -> Unit = {}): UpdateEntry? {
    val R2 = app.mg4dash.system.RadioDashUpdater
    val installed = R2.installed(this)
    val cur = R2.installedVersion(this)
    val rdNew = prefs.raw.getString("upd_new_rd", null)?.takeIf { !installed || cur == null || app.mg4dash.system.Updater.isNewer(it, cur) }
    // Installed: the version in place; else the one that would be installed (unknown: the latest)
    val validated = if (installed) R2.validated(cur, false) else R2.validated(rdNew, prefs.updateBeta)
    fun stateText(): CharSequence {
        val base: CharSequence = when {
            !installed && rdNew != null -> getString(R.string.st_upd_none_new, rdNew)
            !installed -> getString(R.string.st_rd_none)
            cur == null -> getString(R.string.st_rd_unknown)
            rdNew != null -> updateAvailableText(cur, rdNew)
            prefs.raw.getLong("upd_checked_at", 0L) > 0L -> getString(R.string.st_upd_current, cur)
            else -> cur
        }
        // Installed anyway on a firmware not validated (#110): updated as elsewhere, said discreetly
        return if (installed && !validated) SpannableStringBuilder(base).append(" · ").append(getString(R.string.st_rd_not_validated)) else base
    }
    // What Android would refuse anyway comes first (a newer stock radio, another signing key)
    val blocker = R2.blocker(this)
    // Not validated on this firmware (#111) and not installed: offered only after a clear warning (#110)
    // A firmware tested from some version on (SWI68, SWI133), nothing looked up yet: as elsewhere, the check then decides
    var anyway = blocker == null && !validated && !installed && !(R2.firmwareTested && rdNew == null)
    val how = getString(if (R2.firmwareTested) R.string.st_rd_version_unconfirmed else R.string.st_rd_not_validated_how)
    val row = updateLine(parent, "MG4Radio",
        blocker?.let { getString(it) } ?: if (anyway) how else stateText(),
        rdNew.takeIf { blocker == null && !anyway })
    val state = row.state
    val rdButton = row.button
    val bar = row.bar
    fun showState() { state.text = stateText() }
    if (blocker != null) return null
    if (anyway) { rdButton.text = getString(R.string.st_rd_install_anyway); rdButton.tag = SettingsActivity.ALWAYS; rdButton.visibility = View.VISIBLE }
    // Not installed, a version known: its Install button, without the highlight of an update
    else if (!installed && rdNew != null) { rdButton.tag = SettingsActivity.ALWAYS; rdButton.visibility = View.VISIBLE }
    lateinit var warn: () -> Unit
    var found: app.mg4dash.system.Updater.Release? = null
    fun check(offerIt: Boolean, warned: Boolean = false) {
        if (app.mg4dash.system.DataUsage.updatesBlocked(this)) { state.text = getString(R.string.du_updates_wait); return }
        state.text = getString(R.string.st_update_checking)
        lifecycleScope.launch {
            var error: Exception? = null
            val r = withContext(Dispatchers.IO) { try { R2.latest(prefs.updateBeta, maxAgeMs = app.mg4dash.system.Updater.MANUAL_CACHE_MS) } catch (e: Exception) { Log.w("Update", "Radio Dash: ${e.message}"); error = e; null } }
            if (r == null) { state.text = app.mg4dash.system.Updater.errorText(this@radioDashUpdate, error); return@launch }
            found = r
            app.mg4dash.ui.UpdatePrompt.remember(this@radioDashUpdate, rd = r.version)
            // The version found decides (the one remembered may be a beta, the betas unticked since): never without the warning
            if (!warned && !R2.installed(this@radioDashUpdate) && !R2.validated(r.version, prefs.updateBeta)) {
                anyway = true
                state.text = how
                rdButton.text = getString(R.string.st_rd_install_anyway); rdButton.tag = SettingsActivity.ALWAYS; rdButton.visibility = View.VISIBLE
                onUpdateChanged()
                if (offerIt && !isFinishing) warn()
                return@launch
            }
            anyway = false
            val cur = R2.installedVersion(this@radioDashUpdate)
            if (cur != null && !app.mg4dash.system.Updater.isNewer(r.version, cur)) {
                state.text = getString(R.string.st_upd_current, cur)
                onUpdateChanged()
                return@launch
            }
            rdButton.text = getString(R.string.st_update_install)
            if (cur == null) { rdButton.tag = SettingsActivity.ALWAYS; rdButton.visibility = View.VISIBLE }
            state.text = if (cur == null) (if (R2.installed(this@radioDashUpdate)) getString(R.string.st_rd_unknown) else getString(R.string.st_upd_none_new, r.version)) else updateAvailableText(cur, r.version)
            onUpdateChanged()
            if (!offerIt || isFinishing) return@launch
            run { var dialogRef: AlertDialog? = null; dialogRef = app.mg4dash.ui.Windows.show(this@radioDashUpdate, getString(R.string.st_rd_available, r.version),
                app.mg4dash.ui.Windows.message(this@radioDashUpdate, SpannableStringBuilder(app.mg4dash.system.Updater.dataWarning(this@radioDashUpdate, r)).apply {
                    setSpan(ForegroundColorSpan(color(R.color.accent_heat)), 0, length, 0)
                    append("\n\n").append(app.mg4dash.system.Updater.plainNotes(r.notes))
                }), widthDp = 1100,
                onDismiss = {},
                buttons = listOf(app.mg4dash.ui.Rows.actionButton(this@radioDashUpdate, getString(R.string.st_update_install)) { dialogRef?.dismiss();
                    lifecycleScope.launch {
                        val installStarted = java.util.concurrent.atomic.AtomicBoolean(false)
                        var l: ((Boolean) -> Unit)? = null
                        try {
                            val apk = withContext(Dispatchers.IO) {
                                R2.download(this@radioDashUpdate, r) { pct ->
                                    runOnUiThread {
                                        state.text = withVersion(r.version, getString(R.string.st_update_downloading, pct))
                                        bar.visibility = View.VISIBLE
                                        bar.isIndeterminate = false
                                        bar.progress = pct
                                    }
                                }
                            }
                            if (!app.mg4dash.system.InstallGate.allowed(this@radioDashUpdate)) {
                                bar.visibility = View.GONE
                                state.text = getString(R.string.valet_banner_title)
                                return@launch
                            }
                            state.text = withVersion(r.version, getString(R.string.st_rd_installing))
                            bar.visibility = View.VISIBLE
                            bar.isIndeterminate = true
                            l = { ok ->
                                if (R2.listener === l) R2.listener = null
                                if (radioDashListener === l) radioDashListener = null
                                runOnUiThread {
                                    if (isFinishing || isDestroyed) return@runOnUiThread
                                    bar.visibility = View.GONE
                                    showState()
                                    app.mg4dash.ui.Windows.show(this@radioDashUpdate, getString(R.string.st_update),
                                        app.mg4dash.ui.Windows.message(this@radioDashUpdate, getString(if (ok) R.string.st_rd_done else R.string.st_update_error)), widthDp = 760)
                                }
                            }
                            radioDashListener = l
                            R2.listener = l
                            withContext(Dispatchers.IO) {
                                R2.install(this@radioDashUpdate, apk, r.version)
                                installStarted.set(true)
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            if (!installStarted.get() && l != null) {
                                if (R2.listener === l) R2.listener = null
                                if (radioDashListener === l) radioDashListener = null
                            }
                            throw e
                        } catch (e: Exception) {
                            Log.w("Update", "Radio Dash: ${e.message}")
                            if (!installStarted.get() && l != null) {
                                if (R2.listener === l) R2.listener = null
                                if (radioDashListener === l) radioDashListener = null
                            }
                            bar.visibility = View.GONE
                            state.text = getString(R.string.st_update_error)
                        }
                    }
                })) }
        }
    }
    warn = {
        app.mg4dash.ui.Windows.confirm(this, "MG4Radio",
            getString(R.string.st_rd_anyway_msg), getString(R.string.st_rd_install_anyway)) { check(offerIt = true, warned = true) }
    }
    // Where a newer version may be out, it is looked up first; the check warns if it is still too old
    rdButton.setOnClickListener { if (anyway && !R2.firmwareTested && !R2.installed(this)) warn() else check(offerIt = true) }
    // A firmware never tested, not installed: only its own button, behind its warning. Tested from a version on: the
    // check tells whether the one offered now is new enough
    return if (anyway && !R2.firmwareTested) null else UpdateEntry(
        check = { check(offerIt = false) },
        candidate = {
            if (!R2.installed(this)) return@UpdateEntry null
            val c = R2.installedVersion(this) ?: return@UpdateEntry null
            val rel = found?.takeIf { app.mg4dash.system.Updater.isNewer(it.version, c) }
            val ver = rel?.version ?: prefs.raw.getString("upd_new_rd", null)?.takeIf { app.mg4dash.system.Updater.isNewer(it, c) }
            ver?.let { UpdateCandidate(app.mg4dash.system.UpdateAll.Target.RADIO, "MG4Radio", c, it, rel) }
        },
        setEnabled = { rdButton.isEnabled = it },
        renderBatch = { st ->
            val refreshCur = {
                val v = R2.installedVersion(this@radioDashUpdate)
                state.text = if (v != null) getString(R.string.st_upd_current, v) else stateText()
            }
            when (st) {
                is app.mg4dash.system.UpdateAll.Status.Running -> applyBatchItem(
                    row,
                    st.versions[app.mg4dash.system.UpdateAll.Target.RADIO],
                    st.items[app.mg4dash.system.UpdateAll.Target.RADIO],
                    R.string.st_rd_installing,
                    refreshCur,
                )
                is app.mg4dash.system.UpdateAll.Status.Failed -> applyBatchFailedItem(
                    row,
                    st.versions[app.mg4dash.system.UpdateAll.Target.RADIO],
                    st.items[app.mg4dash.system.UpdateAll.Target.RADIO],
                    onDone = refreshCur,
                    onRestore = { showState() },
                )
                is app.mg4dash.system.UpdateAll.Status.Done -> { bar.visibility = View.GONE; refreshCur() }
                is app.mg4dash.system.UpdateAll.Status.Idle -> {}
            }
        },
    )
}
