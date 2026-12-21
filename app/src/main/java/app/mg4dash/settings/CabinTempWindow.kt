package app.mg4dash.settings

import android.app.Activity
import android.view.View
import android.widget.LinearLayout
import app.mg4dash.R
import app.mg4dash.climate.BleCabinTemp
import app.mg4dash.climate.CabinTempRepo
import app.mg4dash.climate.CabinTempRepo.Source
import app.mg4dash.climate.SaicIsmartClient
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Ask
import app.mg4dash.ui.Rows
import app.mg4dash.ui.Toasts
import app.mg4dash.ui.Windows
import java.util.Locale

/**
 * Cabin temperature source settings window: lets the driver choose between MG iSMART (the vehicle's built-in
 * interior thermistor via SAIC cloud), a Home Assistant sensor entity, or a passive Bluetooth LE thermometer.
 * Never falls back to outdoor temperature or weather forecast.
 */
object CabinTempWindow {
    private const val TAG = "CabinTempUI"

    internal data class IsmartImport(
        val user: String? = null,
        val pass: String? = null,
        val region: String? = null,
        val vin: String? = null,
    )

    fun show(a: Activity, closed: () -> Unit = {}) {
        val prefs = Prefs(a)
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val help = Rows.Help(a, a.getString(R.string.cabin_temp_title), a.getString(R.string.cabin_temp_desc))
        box.addView(help.caption(bottomDp = 8), LinearLayout.LayoutParams(-1, -2))

        val sources = listOf(
            Source.NONE to R.string.cabin_src_none,
            Source.OUTSIDE to R.string.cabin_src_outside,
            Source.WEATHER to R.string.cabin_src_weather,
            Source.ISMART to R.string.cabin_src_ismart,
            Source.HA to R.string.cabin_src_ha,
            Source.BLE to R.string.cabin_src_ble,
        )

        // ── General: active source & live reading ──
        val general = Rows.group(a)
        val srcVal = Rows.value(a, "")
        val fallbackVal = Rows.value(a, "")
        val nowVal = Rows.value(a, "")
        lateinit var nowRow: LinearLayout
        lateinit var ismartSection: LinearLayout
        lateinit var haSection: LinearLayout
        lateinit var bleSection: LinearLayout

        // iSMART controls
        val regionVal = Rows.value(a, "")
        val userVal = Rows.value(a, "")
        val passVal = Rows.value(a, "")
        val vinVal = Rows.value(a, "")

        // Home Assistant controls
        val haServerVal = Rows.value(a, "")
        val haEntityVal = Rows.value(a, "")

        // BLE controls
        val bleSensorVal = Rows.value(a, "")

        fun formatTemp(c: Float): String = String.format(Locale.US, "%.1f °C", c)

        fun refresh() {
            val src = Source.of(prefs.cabinTempSource)
            val srcLabel = a.getString(sources.first { it.first == src }.second)
            srcVal.text = "$srcLabel  ▾"
            fallbackVal.text = a.getString(if (prefs.cabinTempFallback) R.string.st_on else R.string.st_off)

            val r = CabinTempRepo.shown.value ?: CabinTempRepo.reading.value?.takeIf {
                CabinTempRepo.freshOrNull(it, System.currentTimeMillis()) != null
            }
            nowVal.text = when (src) {
                Source.OUTSIDE -> app.mg4dash.car.CarBridge.state.value.outsideTemp?.let { formatTemp(it) } ?: "—"
                Source.WEATHER -> app.mg4dash.weather.WeatherRepo.shown.value?.let { "${it.tempC} °C" } ?: "—"
                else -> r?.let { formatTemp(it.tempC) } ?: "—"
            }
            nowRow.visibility = if (src == Source.NONE) View.GONE else View.VISIBLE
            Rows.tidyDividers(general)

            ismartSection.visibility = if (src == Source.ISMART) View.VISIBLE else View.GONE
            haSection.visibility = if (src == Source.HA) View.VISIBLE else View.GONE
            bleSection.visibility = if (src == Source.BLE) View.VISIBLE else View.GONE

            val reg = SaicIsmartClient.Region.byId(prefs.cabinIsmartRegion)
            regionVal.text = "${reg.label}  ▾"
            userVal.text = "${prefs.cabinIsmartUser.ifBlank { "—" }}  ▾"
            passVal.text = "${a.getString(if (prefs.cabinIsmartPass.isBlank()) R.string.ha_token_off else R.string.ha_token_on)}  ▾"
            vinVal.text = "${prefs.cabinIsmartVin.ifBlank { a.getString(R.string.cabin_ismart_vin_auto) }}  ▾"

            haServerVal.text = "${if (prefs.haConfigured) prefs.haUrl else a.getString(R.string.sm_ha_none)}  ▾"
            haEntityVal.text = "${prefs.cabinHaEntity.ifBlank { "—" }}  ▾"

            val bleLabel = when {
                prefs.cabinBleMac.isBlank() -> a.getString(R.string.cabin_ble_any)
                prefs.cabinBleName.isNotBlank() -> "${prefs.cabinBleName} (${prefs.cabinBleMac})"
                else -> prefs.cabinBleMac
            }
            bleSensorVal.text = "$bleLabel  ▾"
        }

        Rows.add(general, Rows.row(a, a.getString(R.string.cabin_temp_source), null, srcVal) {
            val cur = sources.indexOfFirst { it.first == Source.of(prefs.cabinTempSource) }.coerceAtLeast(0)
            Windows.pick(a, a.getString(R.string.cabin_temp_source), sources.map { a.getString(it.second) }, selected = cur) { idx ->
                prefs.cabinTempSource = sources[idx].first.id
                CabinTempRepo.reconfigure(a)
                refresh()
            }
        })
        Rows.add(general, Rows.rowWithHelp(a, a.getString(R.string.cabin_temp_fallback), a.getString(R.string.cabin_temp_fallback_desc), fallbackVal) {
            prefs.cabinTempFallback = !prefs.cabinTempFallback
            refresh()
        })
        val refreshBtn = Rows.actionButton(a, a.getString(R.string.cabin_temp_refresh)) {
            Toasts.show(a, R.string.cabin_temp_refreshing)
            CabinTempRepo.refreshNow(a) { r ->
                a.runOnUiThread {
                    if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                    refresh()
                    if (r != null) Toasts.show(a, a.getString(R.string.cabin_test_ok, formatTemp(r.tempC)))
                    else Toasts.show(a, R.string.cabin_test_no_temp, long = true)
                }
            }
        }
        val nowControl = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(nowVal, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = (16 * a.resources.displayMetrics.density).toInt() })
            addView(refreshBtn)
        }
        nowRow = Rows.row(a, a.getString(R.string.cabin_temp_now), null, nowControl, null)
        Rows.add(general, nowRow)
        box.addView(general)

        // ── MG iSMART section ──
        ismartSection = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        ismartSection.addView(Rows.header(a, a.getString(R.string.cabin_src_ismart)))
        val ismartGroup = Rows.group(a)
        Rows.add(ismartGroup, Rows.row(a, a.getString(R.string.cabin_ismart_region), null, regionVal) {
            val regs = SaicIsmartClient.Region.values()
            val cur = regs.indexOf(SaicIsmartClient.Region.byId(prefs.cabinIsmartRegion)).coerceAtLeast(0)
            Windows.pick(a, a.getString(R.string.cabin_ismart_region), regs.map { it.label }, selected = cur) { idx ->
                prefs.cabinIsmartRegion = regs[idx].id
                prefs.cabinIsmartToken = ""
                prefs.cabinIsmartTokenExp = 0L
                CabinTempRepo.reconfigure(a)
                refresh()
            }
        })
        Rows.add(ismartGroup, Rows.rowWithHelp(a, a.getString(R.string.cabin_ismart_user), a.getString(R.string.cabin_ismart_user_desc), userVal) {
            Ask.show(a, a.getString(R.string.cabin_ismart_user), prefs.cabinIsmartUser, secret = false, address = true) {
                prefs.cabinIsmartUser = it.trim()
                prefs.cabinIsmartToken = ""
                prefs.cabinIsmartTokenExp = 0L
                CabinTempRepo.reconfigure(a)
                refresh()
            }
        })
        Rows.add(ismartGroup, Rows.row(a, a.getString(R.string.cabin_ismart_pass), null, passVal) {
            Ask.show(a, a.getString(R.string.cabin_ismart_pass), "", secret = true, address = false) {
                prefs.cabinIsmartPass = it
                prefs.cabinIsmartToken = ""
                prefs.cabinIsmartTokenExp = 0L
                CabinTempRepo.reconfigure(a)
                refresh()
            }
        })
        Rows.add(ismartGroup, Rows.rowWithHelp(a, a.getString(R.string.cabin_ismart_vin), a.getString(R.string.cabin_ismart_vin_desc), vinVal) {
            Ask.show(a, a.getString(R.string.cabin_ismart_vin), prefs.cabinIsmartVin, secret = false, address = true) {
                prefs.cabinIsmartVin = it.trim().uppercase(Locale.US)
                CabinTempRepo.reconfigure(a)
                refresh()
            }
        })
        Rows.add(ismartGroup, Rows.row(a, a.getString(R.string.ha_test_title), null, Rows.actionButton(a, a.getString(R.string.st_ha_test)) {
            if (prefs.cabinIsmartUser.isBlank() || prefs.cabinIsmartPass.isBlank()) {
                Toasts.show(a, R.string.cabin_ismart_missing, long = true)
                return@actionButton
            }
            Toasts.show(a, R.string.cabin_temp_refreshing)
            Thread {
                try {
                    val res = CabinTempRepo.testIsmart(a)
                    a.runOnUiThread {
                        if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                        refresh()
                        val t = res.interiorTempC
                        if (t != null) Toasts.show(a, a.getString(R.string.cabin_test_ok, formatTemp(t)), long = true)
                        else Toasts.show(a, R.string.cabin_test_no_temp, long = true)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "iSMART test failed: ${e.message}")
                    a.runOnUiThread {
                        if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                        Toasts.show(a, a.getString(R.string.cabin_test_fail, e.message ?: e.javaClass.simpleName), long = true)
                    }
                }
            }.start()
        }, null))
        ismartSection.addView(ismartGroup)

        ismartSection.addView(Rows.header(a, a.getString(R.string.ha_usb)))
        val ismartUsb = Rows.group(a)
        Rows.add(ismartUsb, Rows.rowWithHelp(a, a.getString(R.string.cabin_ismart_import), a.getString(R.string.cabin_ismart_import_desc),
            Rows.actionButton(a, a.getString(R.string.opt_import)) { importIsmart(a) { CabinTempRepo.reconfigure(a); refresh() } }, null))
        ismartSection.addView(ismartUsb)
        box.addView(ismartSection)

        // ── Home Assistant section ──
        haSection = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        haSection.addView(Rows.header(a, a.getString(R.string.cabin_src_ha)))
        val haGroup = Rows.group(a)
        Rows.add(haGroup, Rows.row(a, a.getString(R.string.st_ha_settings), null, haServerVal) {
            HaWindow.show(a) { CabinTempRepo.reconfigure(a); refresh() }
        })
        Rows.add(haGroup, Rows.row(a, a.getString(R.string.cabin_ha_pick), null, Rows.actionButton(a, a.getString(R.string.cabin_ha_pick_btn)) {
            if (!prefs.haConfigured) {
                Toasts.show(a, R.string.ha_not_configured, long = true)
                return@actionButton
            }
            Toasts.show(a, R.string.cabin_temp_refreshing)
            Thread {
                try {
                    val list = CabinTempRepo.fetchHaTempEntities(prefs)
                    a.runOnUiThread {
                        if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                        if (list.isEmpty()) {
                            Toasts.show(a, R.string.cabin_ha_none_found, long = true)
                            return@runOnUiThread
                        }
                        val labels = list.map { e ->
                            val v = e.currentC?.let { formatTemp(it) } ?: "—"
                            "${e.friendlyName} · $v\n${e.entityId}"
                        }
                        val sel = list.indexOfFirst { it.entityId == prefs.cabinHaEntity }
                        Windows.pick(a, a.getString(R.string.cabin_ha_pick), labels, selected = sel) { idx ->
                            prefs.cabinHaEntity = list[idx].entityId
                            CabinTempRepo.reconfigure(a)
                            refresh()
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "HA list failed: ${e.message}")
                    a.runOnUiThread {
                        if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                        Toasts.show(a, R.string.ha_error, long = true)
                    }
                }
            }.start()
        }, null))
        Rows.add(haGroup, Rows.row(a, a.getString(R.string.cabin_ha_entity), null, haEntityVal) {
            Ask.show(a, a.getString(R.string.cabin_ha_entity), prefs.cabinHaEntity.ifBlank { "sensor." }, secret = false, address = true) {
                prefs.cabinHaEntity = it.trim()
                CabinTempRepo.reconfigure(a)
                refresh()
            }
        })
        haSection.addView(haGroup)
        box.addView(haSection)

        // ── Bluetooth LE thermometer section ──
        bleSection = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        bleSection.addView(Rows.header(a, a.getString(R.string.cabin_src_ble)))
        val bleGroup = Rows.group(a)
        Rows.add(bleGroup, Rows.rowWithHelp(a, a.getString(R.string.cabin_ble_sensor), a.getString(R.string.cabin_ble_desc), bleSensorVal) {
            showBleScanner(a) { mac, name ->
                prefs.cabinBleMac = mac
                prefs.cabinBleName = name
                CabinTempRepo.reconfigure(a)
                refresh()
            }
        })
        Rows.add(bleGroup, Rows.row(a, a.getString(R.string.cabin_ble_scan_title), null, Rows.actionButton(a, a.getString(R.string.cabin_ble_scan_btn)) {
            showBleScanner(a) { mac, name ->
                prefs.cabinBleMac = mac
                prefs.cabinBleName = name
                CabinTempRepo.reconfigure(a)
                refresh()
            }
        }, null))
        bleSection.addView(bleGroup)
        box.addView(bleSection)

        refresh()
        Windows.show(a, a.getString(R.string.cabin_temp_title), box, R.drawable.ic_cabin_temp, widthDp = 1100, help = help, onDismiss = closed)
    }

    private fun showBleScanner(a: Activity, onPick: (mac: String, name: String) -> Unit) {
        val found = linkedMapOf<String, BleCabinTemp.Sample>()
        val content = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val status = Windows.message(a, a.getString(R.string.cabin_ble_scanning))
        content.addView(status, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (12 * a.resources.displayMetrics.density).toInt() })
        val listGroup = Rows.group(a)
        content.addView(listGroup)

        lateinit var dialog: android.app.AlertDialog
        var stopScan: () -> Unit = {}

        fun rebuild() {
            listGroup.removeAllViews()
            Rows.add(listGroup, Rows.row(a, a.getString(R.string.cabin_ble_any), a.getString(R.string.cabin_ble_any_desc), null) {
                dialog.dismiss()
                onPick("", "")
            })
            for (s in found.values) {
                val label = s.name.ifBlank { s.protocol }
                val tempTxt = String.format(Locale.US, "%.1f °C", s.tempC)
                val sub = "${s.mac} · ${s.protocol} · ${s.rssi} dBm"
                Rows.add(listGroup, Rows.row(a, "$label · $tempTxt", sub, null) {
                    dialog.dismiss()
                    onPick(s.mac, label)
                })
            }
        }

        rebuild()
        dialog = Windows.show(a, a.getString(R.string.cabin_ble_scan_title), content, R.drawable.ic_cabin_temp, widthDp = 920) {
            stopScan()
            if (Source.of(Prefs(a).cabinTempSource) == Source.BLE) CabinTempRepo.reconfigure(a)
        }
        stopScan = BleCabinTemp.discover(a) { sample ->
            a.runOnUiThread {
                if (!dialog.isShowing || a.isFinishing || a.isDestroyed) return@runOnUiThread
                found[sample.mac] = sample
                rebuild()
            }
        }
    }

    /**
     * Parses `mg4dash_ismart.txt` from a USB stick.
     * Supports either `key=value` lines (`user=`, `password=`, `region=`, `vin=`) or positional lines
     * (`line 1 = user`, `line 2 = password`, optional `region` / 17-char `VIN`).
     */
    internal fun parseIsmartImport(lines: List<String>): IsmartImport {
        val clean = lines.map { it.trim().trimStart('\uFEFF') }.filter { it.isNotEmpty() && !it.startsWith("#") }
        if (clean.isEmpty()) return IsmartImport()
        var user: String? = null
        var pass: String? = null
        var region: String? = null
        var vin: String? = null
        val positional = mutableListOf<String>()
        val validRegions = SaicIsmartClient.Region.values().map { it.id }.toSet()
        for (line in clean) {
            val eq = line.indexOf('=')
            if (eq > 0) {
                val k = line.substring(0, eq).trim().lowercase(Locale.US)
                val v = line.substring(eq + 1).trim()
                if (v.isEmpty()) continue
                when (k) {
                    "user", "username", "email", "phone", "account" -> user = v
                    "pass", "password" -> pass = v
                    "region" -> if (v.lowercase(Locale.US) in validRegions) region = v.lowercase(Locale.US)
                    "vin" -> vin = v.uppercase(Locale.US)
                    else -> positional += line
                }
            } else {
                positional += line
            }
        }
        if (user == null && positional.isNotEmpty()) user = positional.removeAt(0)
        if (pass == null && positional.isNotEmpty()) pass = positional.removeAt(0)
        for (extra in positional) {
            val low = extra.lowercase(Locale.US)
            if (region == null && low in validRegions) region = low
            else if (vin == null && extra.length == 17 && extra.all { it.isLetterOrDigit() }) vin = extra.uppercase(Locale.US)
        }
        return IsmartImport(user = user, pass = pass, region = region, vin = vin)
    }

    fun importIsmart(a: Activity, done: () -> Unit) {
        val prefs = Prefs(a)
        val sm = a.getSystemService(Activity.STORAGE_SERVICE) as? android.os.storage.StorageManager
        val file = try {
            sm?.storageVolumes
                ?.filter { it.isRemovable && it.state == android.os.Environment.MEDIA_MOUNTED }
                ?.mapNotNull { v -> try { v.javaClass.getMethod("getPathFile").invoke(v) as? java.io.File } catch (_: Throwable) { null } }
                ?.flatMap { dir -> dir.listFiles()?.toList().orEmpty() }
                ?.firstOrNull { it.isFile && it.name.equals("mg4dash_ismart.txt", ignoreCase = true) }
        } catch (_: Throwable) { null }
        if (file == null) { Toasts.show(a, R.string.cabin_ismart_import_none, long = true); return }
        val lines = try { file.readLines() } catch (_: Exception) { emptyList() }
        val parsed = parseIsmartImport(lines)
        val found = mutableListOf<String>()
        parsed.region?.let { prefs.cabinIsmartRegion = it; found += a.getString(R.string.cabin_ismart_region) }
        parsed.user?.let { prefs.cabinIsmartUser = it; found += a.getString(R.string.cabin_ismart_user) }
        parsed.pass?.let { prefs.cabinIsmartPass = it; found += a.getString(R.string.cabin_ismart_pass) }
        parsed.vin?.let { prefs.cabinIsmartVin = it; found += a.getString(R.string.cabin_ismart_vin) }
        if (found.isEmpty()) { Toasts.show(a, R.string.cabin_ismart_import_none, long = true); return }
        prefs.cabinIsmartToken = ""
        prefs.cabinIsmartTokenExp = 0L
        Log.i(TAG, "MG iSMART imported from ${file.name}: ${found.size} fields")
        Toasts.show(a, a.getString(R.string.st_ha_import_done, found.joinToString(", ")), long = true)
        done()
    }
}
