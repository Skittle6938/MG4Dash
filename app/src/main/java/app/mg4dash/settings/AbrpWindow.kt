package app.mg4dash.settings

import android.app.Activity
import android.widget.LinearLayout
import app.mg4dash.R
import app.mg4dash.energy.AbrpUploader
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Ask
import app.mg4dash.ui.Rows
import app.mg4dash.ui.SwitchView
import app.mg4dash.ui.Toasts
import app.mg4dash.ui.Windows
import java.io.File

/**
 * ABRP live telemetry settings: enable switch (off by default), vehicle token, optional personal
 * API key, live test button, and USB stick import (for keyboards without paste on SWI68).
 */
object AbrpWindow {
    private const val TAG = "ABRP"
    private const val USB_FILE = "mg4dash_abrp.txt"

    fun show(a: Activity, closed: () -> Unit = {}) {
        val prefs = Prefs(a)
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val help = Rows.Help(a, "ABRP", a.getString(R.string.abrp_desc))
        box.addView(help.caption(bottomDp = 8), LinearLayout.LayoutParams(-1, -2))

        box.addView(Rows.header(a, a.getString(R.string.ha_connection)))
        val conn = Rows.group(a)
        val enableSwitch = SwitchView(a)
        val tokenValue = Rows.value(a, "")
        val apiKeyValue = Rows.value(a, "")
        var open = true

        fun refresh() {
            enableSwitch.on = prefs.abrpEnabled && prefs.abrpToken.isNotBlank()
            tokenValue.text = "${masked(a, prefs.abrpToken, R.string.ha_token_off)}  ▾"
            apiKeyValue.text = "${masked(a, prefs.abrpApiKey, R.string.abrp_key_default)}  ▾"
        }
        refresh()

        Rows.add(conn, Rows.row(a, a.getString(R.string.abrp_enable), null, enableSwitch) {
            val next = !enableSwitch.on
            if (next && prefs.abrpToken.isBlank()) {
                enableSwitch.on = false
                Ask.show(a, a.getString(R.string.abrp_token), "", secret = true) { entered ->
                    val t = entered.trim()
                    if (t.isNotEmpty()) {
                        prefs.abrpToken = t
                        prefs.abrpEnabled = true
                        AbrpUploader.sync(a)
                    }
                    refresh()
                }
            } else {
                prefs.abrpEnabled = next
                AbrpUploader.sync(a)
                refresh()
            }
        })
        Rows.add(conn, Rows.row(a, a.getString(R.string.abrp_token), null, tokenValue) {
            Ask.show(a, a.getString(R.string.abrp_token), "", secret = true) { entered ->
                val t = entered.trim()
                prefs.abrpToken = t
                if (t.isEmpty()) prefs.abrpEnabled = false
                AbrpUploader.sync(a)
                refresh()
            }
        })
        Rows.add(conn, Rows.rowWithHelp(a, a.getString(R.string.abrp_api_key), a.getString(R.string.abrp_api_key_desc), apiKeyValue) {
            Ask.show(a, a.getString(R.string.abrp_api_key), "", secret = true) { entered ->
                prefs.abrpApiKey = entered.trim()
                AbrpUploader.sync(a)
                refresh()
            }
        })
        val testButton = Rows.actionButton(a, a.getString(R.string.st_ha_test)) {}
        testButton.setOnClickListener {
            val token = prefs.abrpToken.trim()
            if (token.isEmpty()) {
                Toasts.show(a, R.string.abrp_test_no_token, long = true)
                return@setOnClickListener
            }
            val personalKey = prefs.abrpApiKey.isNotBlank()
            val apiKey = AbrpUploader.effectiveApiKey(prefs)
            val appCtx = a.applicationContext
            testButton.isEnabled = false
            Thread({
                val (outcome, detail) = try {
                    AbrpUploader.test(appCtx, token, apiKey)
                } catch (e: Throwable) {
                    Log.w(TAG, "test failed: ${e.javaClass.simpleName}")
                    AbrpUploader.Outcome.REFUSED to e.javaClass.simpleName
                }
                a.runOnUiThread {
                    if (!open || a.isFinishing || a.isDestroyed) return@runOnUiThread
                    testButton.isEnabled = true
                    when (outcome) {
                        AbrpUploader.Outcome.ACCEPTED -> Toasts.show(a, R.string.abrp_test_ok, long = true)
                        AbrpUploader.Outcome.REFUSED -> Toasts.show(a, a.getString(R.string.abrp_test_refused, detail), long = true)
                        AbrpUploader.Outcome.RATE_LIMITED -> Toasts.show(a, if (personalKey) R.string.abrp_test_rate_personal else R.string.abrp_test_rate, long = true)
                        AbrpUploader.Outcome.NO_INTERNET -> Toasts.show(a, R.string.abrp_test_offline, long = true)
                        AbrpUploader.Outcome.NO_CHARGE -> Toasts.show(a, R.string.abrp_test_no_soc, long = true)
                        AbrpUploader.Outcome.NO_TOKEN -> Toasts.show(a, R.string.abrp_test_no_token, long = true)
                    }
                }
            }, "mg4dash-abrp-test").apply { isDaemon = true }.start()
        }
        Rows.add(conn, Rows.row(a, a.getString(R.string.ha_test_title), null, testButton, null))
        box.addView(conn)

        // #63: keyboard without "paste" (SWI68): token and optional API key read from a text file on the USB stick
        box.addView(Rows.header(a, a.getString(R.string.ha_usb)))
        val usb = Rows.group(a)
        Rows.add(usb, Rows.rowWithHelp(a, a.getString(R.string.st_ha_import), a.getString(R.string.abrp_import_desc),
            Rows.actionButton(a, a.getString(R.string.opt_import)) { import(a) { refresh() } }, null))
        box.addView(usb)

        Windows.show(a, "ABRP", box, R.drawable.ic_navigation, widthDp = 1100, help = help, onDismiss = { open = false; closed() })
    }

    private fun masked(a: Activity, value: String, emptyRes: Int): String =
        if (value.isBlank()) a.getString(emptyRes) else "••••" + value.takeLast(4)

    /**
     * Parses `mg4dash_abrp.txt`: strips UTF-8 BOM, trims, ignores blank lines, `#` comments, lines
     * with spaces/tabs, and non-printable-ASCII characters. First remaining line is the ABRP token,
     * optional second line is a personal API key.
     */
    internal fun parseUsbLines(lines: List<String>): Pair<String?, String?> {
        val values = lines
            .map { it.trimStart('\uFEFF').trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && it.all { ch -> ch in '\u0021'..'\u007E' } }
        return values.getOrNull(0) to values.getOrNull(1)
    }

    /**
     * Reads `mg4dash_abrp.txt` from the root of a mounted removable USB stick.
     */
    fun import(a: Activity, done: () -> Unit) {
        val prefs = Prefs(a)
        val sm = a.getSystemService(Activity.STORAGE_SERVICE) as android.os.storage.StorageManager
        val file = sm.storageVolumes.filter { it.isRemovable && it.state == android.os.Environment.MEDIA_MOUNTED }
            .mapNotNull { v -> try { v.javaClass.getMethod("getPathFile").invoke(v) as? File } catch (_: Throwable) { null } }
            .flatMap { dir -> dir.listFiles()?.toList().orEmpty() }
            .firstOrNull { it.isFile && it.name.equals(USB_FILE, ignoreCase = true) }
        if (file == null) {
            Toasts.show(a, R.string.abrp_import_none, long = true)
            return
        }
        val (token, apiKey) = parseUsbLines(try { file.readLines() } catch (_: Exception) { emptyList() })
        val found = listOfNotNull(
            token?.let { a.getString(R.string.abrp_token) },
            apiKey?.let { a.getString(R.string.abrp_api_key) },
        )
        if (found.isEmpty()) {
            Toasts.show(a, R.string.abrp_import_invalid, long = true)
            return
        }
        if (token != null) prefs.abrpToken = token
        if (apiKey != null) prefs.abrpApiKey = apiKey
        AbrpUploader.sync(a)
        Log.i(TAG, "ABRP imported from ${file.name}: token ${token != null}, apiKey ${apiKey != null}")
        Toasts.show(a, a.getString(R.string.st_ha_import_done, found.joinToString(", ")), long = true)
        done()
    }
}
