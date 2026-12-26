package app.mg4dash.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import java.io.File

/**
 * Update of Radio Dash (modified SAIC radio app, published on GitHub) from MG4Dash.
 * Radio Dash replaces com.saicmotor.radio. It is built from the SWI69 radio and offered on every firmware
 * whose radio Android lets it replace ([blocker]); the firmwares already tested are named in Settings.
 * As with "adb shell pm install -r -f", installation goes through PackageInstaller (system uid);
 * Android checks the signature. The new radio only applies after a restart of the central screen.
 */
object RadioDashUpdater {
    private const val TAG = "RadioDashUpdate"
    const val PKG = "com.saicmotor.radio"
    private const val API = "https://api.github.com/repos/Skittle6938/MG4Radio/releases?per_page=10"
    /**
     * Firmwares on which Radio Dash has been tested, named in Settings: a whole generation ("SWI69", any revision,
     * the firmware it is built from), or one revision confirmed by a driver's compatibility report on GitHub after a
     * few days of use ("SWI133 R30"). One line per firmware.
     */
    val TESTED = listOf("SWI69", "SWI68", "SWI133", "SWI165 R11")
    /**
     * Firmwares of [TESTED] confirmed only from this Radio Dash on (MG4Radio #30): the first one that takes the place of
     * their radio, another app. An older one runs beside it, and restarted SWI68 R46 (#111).
     */
    private val TESTED_FROM = mapOf("SWI68" to "1.6.5-beta.20", "SWI133" to "1.6.5-beta.20")
    val TESTED_ON: String get() = TESTED.joinToString(", ")

    /**
     * Whether Radio Dash is validated on the firmware [raw] (19/11, discussion #111: on SWI68 R46 it restarted the
     * head unit). Elsewhere it is offered only after a clear warning (25/11, #110), and one already installed still
     * gets its updates.
     */
    fun validatedOn(raw: String?, tested: List<String> = TESTED): Boolean = tested.any { matches(it, raw) }

    /** [entry] ("SWI69", "SWI133 R30") covers the firmware [raw] ("SWI133-29958-1300R30"). */
    internal fun matches(entry: String, raw: String?): Boolean {
        val fw = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val parts = entry.trim().split(Regex("\\s+"))
        if (!fw.substringBefore('-').equals(parts[0], ignoreCase = true)) return false
        if (parts.size == 1) return true
        val rev = Regex("R(\\d+)$", RegexOption.IGNORE_CASE).find(fw)?.groupValues?.get(1) ?: return false
        return parts[1].trimStart('R', 'r').toIntOrNull() == rev.toInt()
    }

    /**
     * Whether Radio Dash [version] is validated on the firmware [raw]. An unknown version (null) is taken for the latest
     * one, new enough only among the betas ([beta]): the latest stable may still be older.
     */
    fun validatedOn(raw: String?, version: String?, beta: Boolean): Boolean {
        if (!validatedOn(raw)) return false
        val from = TESTED_FROM.entries.firstOrNull { matches(it.key, raw) }?.value ?: return true
        return if (version == null) beta else version == from || Updater.isNewer(version, from)
    }

    /** This car's firmware is one Radio Dash was tested on, from some version on. */
    val firmwareTested: Boolean get() = validatedOn(Firmware.version)
    /** Radio Dash [version] is validated on this car's firmware. */
    fun validated(version: String?, beta: Boolean): Boolean = validatedOn(Firmware.version, version, beta)

    /** versionCode of Radio Dash, the one of the stock radio it is built from. */
    private const val RADIO_DASH_CODE = 2L
    private const val CACHE_MS = 30_000L

    private val cacheLock = Any()
    @Volatile private var cacheGen = 0
    @Volatile private var installedAt = 0L
    @Volatile private var installedVal = false
    @Volatile private var declaredAt = 0L
    @Volatile private var declaredVal: String? = null
    @Volatile private var blockerAt = 0L
    @Volatile private var blockerVal: Int? = null

    private fun fresh(at: Long): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        return at > 0L && now - at in 0 until CACHE_MS
    }

    internal fun invalidateCache() = synchronized(cacheLock) {
        cacheGen++
        installedAt = 0L
        declaredAt = 0L
        blockerAt = 0L
    }

    /**
     * Why Android would refuse Radio Dash on this car (string resource), null if nothing is known against it:
     * a newer stock radio (no downgrade), or a radio signed with another key than MG4Dash's platform key.
     */
    @Suppress("DEPRECATION")
    fun blocker(context: Context): Int? {
        val gen = if (!app.mg4dash.BuildConfig.MOCK) synchronized(cacheLock) {
            if (fresh(blockerAt)) return blockerVal
            cacheGen
        } else 0
        val res = if (installed(context)) null else {
            val pm = context.packageManager
            val radio = try { pm.getPackageInfo(PKG, android.content.pm.PackageManager.GET_SIGNATURES) } catch (_: Exception) { null }
            if (radio == null) null
            else if (radio.longVersionCode > RADIO_DASH_CODE) app.mg4dash.R.string.st_rd_newer_radio
            else {
                val own = try { pm.getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_SIGNATURES).signatures } catch (_: Exception) { null }
                val theirs = radio.signatures
                // Unknown on either side: let Android decide
                if (own.isNullOrEmpty() || theirs.isNullOrEmpty()) null
                else if (own.map { it.toCharsString() }.toSet() == theirs.map { it.toCharsString() }.toSet()) null else app.mg4dash.R.string.st_rd_other_key
            }
        }
        if (!app.mg4dash.BuildConfig.MOCK) synchronized(cacheLock) {
            if (gen == cacheGen) {
                blockerVal = res
                blockerAt = android.os.SystemClock.elapsedRealtime()
            }
        }
        return res
    }

    /** Radio Dash is installed (its dock icons are in the radio app). */
    fun installed(context: Context): Boolean {
        val gen = if (!app.mg4dash.BuildConfig.MOCK) synchronized(cacheLock) {
            if (fresh(installedAt)) return installedVal
            cacheGen
        } else 0
        val res = declaredVersion(context) != null || try {
            val resources = context.packageManager.getResourcesForApplication(PKG)
            resources.getIdentifier("rd_ic_home", "drawable", PKG) != 0
        } catch (_: Exception) { false }
        if (!app.mg4dash.BuildConfig.MOCK) synchronized(cacheLock) {
            if (gen == cacheGen) {
                installedVal = res
                installedAt = android.os.SystemClock.elapsedRealtime()
            }
        }
        return res
    }

    /**
     * Version declared by Radio Dash in its manifest, however it was installed (it keeps the stock radio's
     * versionName). Older versions do not declare it: the one installed from MG4Dash, null if unknown.
     */
    fun installedVersion(context: Context): String? = declaredVersion(context) ?: Prefs(context).raw.getString("radio_dash_version", null)

    private fun declaredVersion(context: Context): String? {
        val gen = if (!app.mg4dash.BuildConfig.MOCK) synchronized(cacheLock) {
            if (fresh(declaredAt)) return declaredVal
            cacheGen
        } else 0
        val res = try {
            context.packageManager.getApplicationInfo(PKG, android.content.pm.PackageManager.GET_META_DATA)
                .metaData?.get("radiodash.version")?.toString()
        } catch (_: Exception) { null }
        if (!app.mg4dash.BuildConfig.MOCK) synchronized(cacheLock) {
            if (gen == cacheGen) {
                declaredVal = res
                declaredAt = android.os.SystemClock.elapsedRealtime()
            }
        }
        return res
    }

    /** Latest Radio Dash release; pre-releases included if MG4Dash's "beta versions" option is ticked. */
    fun latest(beta: Boolean, maxAgeMs: Long = Updater.CACHE_MS): Updater.Release? = Updater.latest(beta, api = API, maxAgeMs = maxAgeMs)

    fun download(context: Context, r: Updater.Release, progress: (Int) -> Unit): File =
        Updater.download(context, r, "radio_dash.apk", progress = progress)

    /**
     * First Radio Dash whose process ends itself after an update and starts again on the new code; null: none does yet,
     * MG4Dash ends the old one ([OldProcess]). The stock radio never does.
     */
    private val RESTARTS_ITSELF_FROM: String? = null
    private const val EXTRA_RESTART = "restart"

    internal fun restartsItself(replaced: String?, from: String? = RESTARTS_ITSELF_FROM): Boolean =
        replaced != null && from != null && (replaced == from || Updater.isNewer(replaced, from))

    fun install(context: Context, apk: File, version: String) {
        Prefs(context).raw.edit().putString("radio_dash_pending", version).apply()
        val replaced = declaredVersion(context)
        val id = InstallSession.install(context, PKG, apk, InstallSession.INTERNAL or InstallSession.DONT_KILL) {
            InstallSession.broadcast(context, it, Intent(context, Result::class.java).putExtra(EXTRA_RESTART, !restartsItself(replaced)))
        }
        Log.i(TAG, "Radio Dash $version install started (session $id)")
    }

    /** Installation result: version kept, radio and stock launcher service restarted off the main thread. */
    class Result : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
            val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
            Log.i(TAG, "install result: $status $msg")
            val sp = Prefs(context).raw
            val ok = status == PackageInstaller.STATUS_SUCCESS
            invalidateCache()
            if (!ok) { listener?.invoke(false); return }
            sp.edit().putString("radio_dash_version", sp.getString("radio_dash_pending", null)).apply()
            val killRadio = intent.getBooleanExtra(EXTRA_RESTART, true)
            val pending: PendingResult? = goAsync()
            val appCtx = context.applicationContext
            background {
                try {
                    OldProcess.restartRadio(appCtx, killRadio) {
                        // Its session linked at once, as at start-up: Radio Dash then runs, and puts its bridge in place
                        app.mg4dash.media.MediaHub.radioDashUpdated()
                    }
                } catch (e: Exception) { Log.w(TAG, "restart after the update: ${e.message}") }
                finally { listener?.invoke(true); pending?.finish() }
            }
        }
    }

    /** Tests: run at once. */
    internal var background: (() -> Unit) -> Unit = { Thread(it, "mg4radio-restart").start() }

    /** Settings screen open: notified of the result. */
    @Volatile var listener: ((Boolean) -> Unit)? = null
}
