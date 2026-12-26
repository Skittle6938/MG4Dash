package app.mg4dash.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Handler
import android.os.Looper
import java.io.File
import java.security.MessageDigest

/**
 * "Recent web engine" option (#98): the car's WebView (Chromium 66, 2018) cannot read the JavaScript of today's
 * sites (ABRP, Waze, OpenStreetMap: black or empty in the web app card). On head units whose WebView is signed with
 * AOSP's public test key, as the MG4's, a newer one installs as an update of that system app: Chromium 138, the last
 * for Android 9, LineageOS's prebuilt (android_external_chromium-webview_prebuilt_arm64, commit f6f994f9) signed with
 * that public key, in a release of its own repository, MG4Dash-WebView (checked by its SHA-256 before installing).
 * Its system partition is left as it is; [revert] takes the update off, Chromium 66 coming back.
 */
object WebEngine {
    private const val TAG = "WebEngine"
    const val PKG = "com.android.webview"
    const val VERSION = "138.0.7204.63"
    private const val VERSION_CODE = 720406301L
    private const val URL = "https://github.com/Skittle6938/MG4Dash-WebView/releases/download/138.0.7204.63/webview-138.0.7204.63-aosp-testkey.apk"
    const val SIZE = 243562802L
    /** SHA-256 of that file, checked before installing it. */
    private const val SHA256 = "d057f4921330fe59853eb79a9f4d4e9f980c1c0cf65651dbfbd9bf09f0b59c3c"
    /** AOSP's test key, which signs the car's WebView. */
    private const val TESTKEY = "a40da80a59d170caa950cf15c18c454d47a39b26989d8b640ecd745ba71bf5dc"
    private const val ACTION_RESULT = "app.mg4dash.WEB_ENGINE_RESULT"
    private const val CACHE_MS = 30_000L

    private val cacheLock = Any()
    @Volatile private var cacheGen = 0
    @Volatile private var currentAt = 0L
    @Volatile private var currentVal: String? = null
    @Volatile private var installedAt = 0L
    @Volatile private var installedVal = false
    @Volatile private var possibleAt = 0L
    @Volatile private var possibleVal = false

    private fun fresh(at: Long): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        return at > 0L && now - at in 0 until CACHE_MS
    }

    internal fun invalidateCache() = synchronized(cacheLock) {
        cacheGen++
        currentAt = 0L
        installedAt = 0L
        possibleAt = 0L
    }

    @Suppress("DEPRECATION")
    private fun info(context: Context) = try {
        context.packageManager.getPackageInfo(PKG, android.content.pm.PackageManager.GET_SIGNATURES)
    } catch (_: Exception) { null }

    @Suppress("DEPRECATION")
    private fun code(i: android.content.pm.PackageInfo) = i.versionCode.toLong()

    /** Version of the WebView in use ("66.0.3359.158"), or null. */
    fun current(context: Context): String? {
        val gen = if (!app.mg4dash.BuildConfig.MOCK) synchronized(cacheLock) {
            if (fresh(currentAt)) return currentVal
            cacheGen
        } else 0
        val res = info(context)?.versionName
        if (!app.mg4dash.BuildConfig.MOCK) synchronized(cacheLock) {
            if (gen == cacheGen) {
                currentVal = res
                currentAt = android.os.SystemClock.elapsedRealtime()
            }
        }
        return res
    }

    /** The recent engine is installed (an update of the system WebView, at least this version). */
    fun installed(context: Context): Boolean {
        val gen = if (!app.mg4dash.BuildConfig.MOCK) synchronized(cacheLock) {
            if (fresh(installedAt)) return installedVal
            cacheGen
        } else 0
        val res = info(context)?.let { i ->
            code(i) >= VERSION_CODE && (i.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        } == true
        if (!app.mg4dash.BuildConfig.MOCK) synchronized(cacheLock) {
            if (gen == cacheGen) {
                installedVal = res
                installedAt = android.os.SystemClock.elapsedRealtime()
            }
        }
        return res
    }

    /** This head unit can take it: Android 9, 64-bit ARM, its WebView signed with AOSP's test key and older. */
    fun possible(context: Context): Boolean {
        val gen = if (!app.mg4dash.BuildConfig.MOCK) synchronized(cacheLock) {
            if (fresh(possibleAt)) return possibleVal
            cacheGen
        } else 0
        val res = if (android.os.Build.VERSION.SDK_INT != 28 || "arm64-v8a" !in android.os.Build.SUPPORTED_ABIS) false
        else {
            val i = info(context)
            if (i == null || code(i) >= VERSION_CODE) false
            else {
                @Suppress("DEPRECATION")
                val cert = i.signatures?.firstOrNull()?.toByteArray()
                cert != null && hex(MessageDigest.getInstance("SHA-256").digest(cert)) == TESTKEY
            }
        }
        if (!app.mg4dash.BuildConfig.MOCK) synchronized(cacheLock) {
            if (gen == cacheGen) {
                possibleVal = res
                possibleAt = android.os.SystemClock.elapsedRealtime()
            }
        }
        return res
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** What [install] is doing, for the settings' line. */
    enum class Step { DOWNLOAD, INSTALL }

    /** Why an install did not end with the new engine, for the settings' line (#180). */
    sealed class Failure {
        /** Not enough room on the head unit's storage: [needMb] needed, [freeMb] free. */
        data class Space(val needMb: Long, val freeMb: Long) : Failure()
        /** The car's installer refused it, in its own words. */
        data class Refused(val message: String) : Failure()
        /** The download, or its check, did not complete. */
        object Download : Failure()
        /** No answer from the installer after [ANSWER_MS]; its answer, if it comes later, is still shown. */
        object NoAnswer : Failure()
        /** An install of the engine already running (Settings opened again). */
        object Busy : Failure()
    }

    /**
     * Room the install takes on /data: the download, the installer's own copy of it and a margin (#180: about
     * 0.64 GB of a 4.9 GB partition, never checked before).
     */
    const val NEEDED = 2 * SIZE + 150_000_000L

    /**
     * The installer's answer waited for this long before saying it did not come (the test car, 07/11: 3 s from the
     * commit to INSTALL_SUCCEEDED); a confirmation window shown meanwhile counts in it. A later answer still shows.
     */
    const val ANSWER_MS = 15 * 60_000L

    /** The installer's refusal as shown: its code and its own words ("-4 INSTALL_FAILED_INSUFFICIENT_STORAGE: …"). */
    internal fun refusal(status: Int, message: String?) = if (message.isNullOrBlank()) "status $status" else "$status $message"

    /** Whether [free] bytes (plus a download already there, [partial]) leave room for the install. */
    internal fun roomFor(free: Long, partial: Long = 0L) = free + partial >= NEEDED

    /**
     * Downloads, checks and installs it (off the main thread): [progress] gets the step and 0..100 while it
     * downloads; [done] on the main thread, null once installed, otherwise why not.
     */
    fun install(context: Context, progress: (Step, Int) -> Unit, done: (Failure?) -> Unit) {
        val app = context.applicationContext
        val main = Handler(Looper.getMainLooper())
        // One install at a time: another one would share the download and delete it on failure
        if (!Jobs.take(JOB)) { main.post { done(Failure.Busy) }; return }
        Thread {
            try { installAlone(app, main, progress, done) } finally { Jobs.give(JOB) }
        }.start()
    }
    private const val JOB = "install:webview"

    private fun installAlone(app: Context, main: Handler, progress: (Step, Int) -> Unit, done: (Failure?) -> Unit) {
        run {
            val dir = app.getExternalFilesDir(null) ?: app.filesDir
            val signed = File(dir, "webview.apk")
            fun clean() { signed.delete() }
            // Both the download's folder and the apps' are /data on the car: the smaller free room counts
            val free = minOf(dir.usableSpace, android.os.Environment.getDataDirectory().usableSpace)
            // What an earlier try downloaded (the .part, resumed) counts as room already taken
            val partial = File(dir, signed.name + ".part").let { if (it.exists()) it.length() else 0L }
            if (!roomFor(free, partial)) {
                Log.w(TAG, "not enough room: ${free / 1_000_000} MB free (+${partial / 1_000_000} MB downloaded), ${NEEDED / 1_000_000} MB needed")
                clean()
                main.post { done(Failure.Space(NEEDED / 1_000_000, (free + partial) / 1_000_000)) }
                return
            }
            var installing = false
            // The installer's answer ends it; without one after [ANSWER_MS] the line says so (never "Installing" for ever),
            // and an answer coming even later is still shown
            val answered = java.util.concurrent.atomic.AtomicBoolean(false)
            try {
                Updater.download(app, Updater.Release(VERSION, URL, SIZE, ""), signed.name) { progress(Step.DOWNLOAD, it) }
                val sum = MessageDigest.getInstance("SHA-256").let { md ->
                    signed.inputStream().use { i -> val buf = ByteArray(1 shl 16); while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
                    hex(md.digest())
                }
                if (sum != SHA256) throw IllegalStateException("checksum $sum")
                installing = true
                progress(Step.INSTALL, 0)
                lateinit var receiver: BroadcastReceiver
                val noAnswer = Runnable {
                    if (answered.get()) return@Runnable
                    Log.w(TAG, "no answer from the installer after ${ANSWER_MS / 1000} s")
                    done(Failure.NoAnswer)
                }
                val token = InstallAnswer.newToken()
                receiver = result(app, token) { status, message ->
                    if (!answered.compareAndSet(false, true)) return@result
                    main.removeCallbacks(noAnswer)
                    clean()
                    done(if (status == PackageInstaller.STATUS_SUCCESS) null else Failure.Refused(refusal(status, message)))
                }
                app.registerReceiver(receiver, IntentFilter(ACTION_RESULT), Senders.PERMISSION, main)
                main.postDelayed(noAnswer, ANSWER_MS)
                InstallSession.install(app, PKG, signed) { InstallSession.broadcast(app, it, InstallAnswer.tagged(Intent(ACTION_RESULT).setPackage(app.packageName), token)) }
                Log.i(TAG, "installing WebView $VERSION (in use: ${current(app)}, ${free / 1_000_000} MB free)")
            } catch (e: Throwable) {
                Log.w(TAG, "${if (installing) "install" else "download"} failed: ${e.message}")
                clean()
                if (answered.compareAndSet(false, true)) main.post { done(if (installing) Failure.Refused(e.message ?: e.javaClass.simpleName) else Failure.Download) }
            }
        }
    }

    /** Takes the update off: the car's own WebView (Chromium 66) again. [done] on the main thread. */
    fun revert(context: Context, done: (Boolean) -> Unit) {
        val app = context.applicationContext
        try {
            val token = InstallAnswer.newToken()
            app.registerReceiver(result(app, token) { status, _ -> done(status == PackageInstaller.STATUS_SUCCESS) },
                IntentFilter(ACTION_RESULT), Senders.PERMISSION, Handler(Looper.getMainLooper()))
            app.packageManager.packageInstaller.uninstall(PKG, InstallSession.broadcast(app, 0, InstallAnswer.tagged(Intent(ACTION_RESULT).setPackage(app.packageName), token)))
            Log.i(TAG, "WebView update removed")
        } catch (e: Exception) { Log.w(TAG, "revert failed: ${e.message}"); done(false) }
    }

    /** The installer's answer for the install or removal holding [token]; any other sender is ignored. */
    private fun result(app: Context, token: String, done: (Int, String?) -> Unit) = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            if (!InstallAnswer.ours(intent, token)) { Log.w(TAG, "answer ignored: not from this install"); return }
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
            val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
            // The system wants the driver's OK: its window rather than a line stuck on "Installing" (#180); the
            // final status comes back to this receiver afterwards
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Log.i(TAG, "the installer asks for a confirmation")
                if (InstallAnswer.confirm(app, intent)) return
                try { app.unregisterReceiver(this) } catch (_: Exception) {}
                done(PackageInstaller.STATUS_FAILURE, "no confirmation window")
                return
            }
            try { app.unregisterReceiver(this) } catch (_: Exception) {}
            Log.i(TAG, "result: $status $message")
            invalidateCache()
            // MG4Dash Web starts again on the engine now in use
            if (status == PackageInstaller.STATUS_SUCCESS) try {
                val am = app.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
                am.javaClass.getMethod("forceStopPackage", String::class.java).invoke(am, WebViewer.PKG)
            } catch (_: Throwable) {}
            done(status, message)
        }
    }
}
