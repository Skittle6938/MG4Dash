package app.mg4dash.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import app.mg4dash.BuildConfig
import java.io.File

private val A9_141_IDS = listOf(
    "rl_call_dialog_bg", "calling_small_layout", "bt_hangup", "bt_pickup", "bt_hangup_3d", "bt_holdup_3d",
    "calling_time", "calling_name", "calling_number", "call_people_icon", "call_people_display",
    "rl_call_small_type", "call_small_type_tile",
    "calling_name_first", "calling_number_first", "call_people_icon_first",
    "calling_name_second", "calling_number_second", "call_people_icon_second",
)

private val A9_101_IDS = listOf(
    "rl_call_dialog_bg", "calling_small_layout", "bt_hangup", "bt_pickup", "bt_hangup_3d", "bt_holdup_3d",
    "calling_time", "calling_name", "calling_number", "call_people_icon", "call_people_display",
    "rl_call_small_type", "call_small_type_tile", "call_small_type_icon",
    "calling_name_first", "calling_number_first", "call_people_icon_first",
    "calling_name_second", "calling_number_second", "call_people_icon_second",
)

private val A9_72_IDS = listOf(
    "rl_call_dialog_bg", "calling_small_layout", "bt_hangup", "bt_pickup",
    "calling_time", "calling_name", "calling_number", "call_people_icon", "call_people_display",
    "rl_call_small_type", "call_small_type_tile", "call_small_type_icon",
)

private val P_IDS = listOf(
    "root_two_call", "bt_photo_icon", "tv_three_first_phone_name", "bt_phone_num", "bt_phone_answer", "bt_phone_hang_up",
    "root_three_call", "img_three_first_phone_head_icon", "img_three_second_head_icon",
    "tv_three_second_name", "tv_three_second_number", "tv_call_time",
    "bt_answer_and_end", "bt_answer_and_hold", "bt_three_hang_up",
)

/**
 * SAIC's call banners and floating cards hidden by a resource overlay so MG4Dash's global floating banner
 * ([app.mg4dash.ui.GlobalCallBanner]) is the only one on screen.
 *
 * Mirrors [VolumeOverlay]: an overlay is enabled ONLY on the exact firmware version whose every view ID matches
 * ([Variant], same table as overlay/call/gen.py, verified by CallOverlayTest). On A9 (`com.saicmotor.btphone`), the
 * phone app inflates its floating windows once in PhonePresenter.<init>, so it is restarted outside of a call
 * ([pendingRestart] defers any restart while a call is active) and watched for crash loops ([refuse]).
 */
object CallOverlay {
    private const val TAG = "CallOverlay"
    const val BT_PHONE = "com.saicmotor.btphone"
    const val SYSTEMUI = "com.android.systemui"
    val PHONE_SERVICE = ComponentName(BT_PHONE, "$BT_PHONE.service.PhoneService")
    internal const val BUNDLED_VERSION = 1L
    private const val REFUSED = "call_overlay_refused"

    data class Known(val name: String, val numbers: List<Int>)

    enum class Variant(
        val pkg: String,
        val target: String,
        val asset: String,
        val requiredLayouts: List<String>,
        val ids: List<String>,
        val known: List<Known>,
    ) {
        A9_141(
            "app.mg4dash.overlay.call.a9_141", BT_PHONE, "overlay_call_a9_141.apk",
            listOf("activity_bt_incall_small", "activity_bt_incall_small_3d", "activity_bt_calling_small", "activity_bt_calling_str"),
            A9_141_IDS,
            listOf(Known("A9_Btphone_Ob_V1.0.0.141", listOf(
                0x7f080150, 0x7f080097, 0x7f080061, 0x7f080076, 0x7f080062, 0x7f080065,
                0x7f08009b, 0x7f08008f, 0x7f080094, 0x7f080088, 0x7f080087,
                0x7f080152, 0x7f08008c,
                0x7f080090, 0x7f080095, 0x7f080089,
                0x7f080092, 0x7f080096, 0x7f08008a,
            ))),
        ),
        A9_101(
            "app.mg4dash.overlay.call.a9_101", BT_PHONE, "overlay_call_a9_101.apk",
            listOf("activity_bt_incall_small", "activity_bt_incall_small_3d", "activity_bt_calling_small"),
            A9_101_IDS,
            listOf(
                "A9_Btphone_V1.0.0.90", "A9_Btphone_V1.0.0.99", "A9_Btphone_V1.0.0.101", "A9_Btphone_V1.0.0.105",
            ).map {
                Known(it, listOf(
                    0x7f080163, 0x7f080095, 0x7f080061, 0x7f080075, 0x7f080062, 0x7f080064,
                    0x7f080099, 0x7f08008d, 0x7f080092, 0x7f080084, 0x7f080083,
                    0x7f080165, 0x7f080089, 0x7f080088,
                    0x7f08008e, 0x7f080093, 0x7f080085,
                    0x7f080090, 0x7f080094, 0x7f080086,
                ))
            },
        ),
        A9_80(
            "app.mg4dash.overlay.call.a9_80", BT_PHONE, "overlay_call_a9_80.apk",
            listOf("activity_bt_incall_small", "activity_bt_incall_small_3d", "activity_bt_calling_small"),
            A9_101_IDS,
            listOf("A9_Btphone_V1.0.0.76", "A9_Btphone_V1.0.0.80").map {
                Known(it, listOf(
                    0x7f08015e, 0x7f080094, 0x7f080060, 0x7f080074, 0x7f080061, 0x7f080063,
                    0x7f080098, 0x7f08008c, 0x7f080091, 0x7f080083, 0x7f080082,
                    0x7f080160, 0x7f080088, 0x7f080087,
                    0x7f08008d, 0x7f080092, 0x7f080084,
                    0x7f08008f, 0x7f080093, 0x7f080085,
                ))
            },
        ),
        A9_72(
            "app.mg4dash.overlay.call.a9_72", BT_PHONE, "overlay_call_a9_72.apk",
            listOf("activity_bt_incall_small", "activity_bt_calling_small"),
            A9_72_IDS,
            listOf(Known("A9_Btphone_V1.0.0.72", listOf(
                0x7f08014a, 0x7f08008a, 0x7f080060, 0x7f080073,
                0x7f08008c, 0x7f080088, 0x7f080089, 0x7f080082, 0x7f080081,
                0x7f08014c, 0x7f080084, 0x7f080083,
            ))),
        ),
        SWI68R46(
            "app.mg4dash.overlay.call.swi68r46", SYSTEMUI, "overlay_call_swi68r46.apk",
            listOf("bt_phone_two_call", "bt_phone_three_call"),
            P_IDS,
            listOf(Known("SystemUI.45091", listOf(
                0x7f0700f6, 0x7f07005b, 0x7f070169, 0x7f07005a, 0x7f070057, 0x7f070059,
                0x7f0700f5, 0x7f0700a5, 0x7f0700a6, 0x7f07016c, 0x7f07016d, 0x7f070154,
                0x7f070053, 0x7f070054, 0x7f07005c,
            ))),
        ),
        SWI68(
            "app.mg4dash.overlay.call.swi68", SYSTEMUI, "overlay_call_swi68.apk",
            listOf("bt_phone_two_call", "bt_phone_three_call"),
            P_IDS,
            listOf(
                "SystemUI.4C131",
                "1.0.0_EH32_SOP_2407251339",
                "1.0.0_EH32_SOP_2502201113",
                "1.0.0_EH32_SOP_TUR_20241128_2501131435",
            ).map {
                Known(it, listOf(
                    0x7f0800fa, 0x7f08005b, 0x7f08016d, 0x7f08005a, 0x7f080057, 0x7f080059,
                    0x7f0800f9, 0x7f0800a9, 0x7f0800aa, 0x7f080170, 0x7f080171, 0x7f080158,
                    0x7f080053, 0x7f080054, 0x7f08005c,
                ))
            },
        ),
        SWI165(
            "app.mg4dash.overlay.call.swi165", SYSTEMUI, "overlay_call_swi165.apk",
            listOf("bt_phone_two_call", "bt_phone_three_call"),
            P_IDS,
            listOf(Known("SystemUI.48101", listOf(
                0x7f0800f9, 0x7f08005b, 0x7f08016c, 0x7f08005a, 0x7f080057, 0x7f080059,
                0x7f0800f8, 0x7f0800a8, 0x7f0800a9, 0x7f08016f, 0x7f080170, 0x7f080157,
                0x7f080053, 0x7f080054, 0x7f08005c,
            ))),
        ),
        SWI133R22(
            "app.mg4dash.overlay.call.swi133r22", SYSTEMUI, "overlay_call_swi133r22.apk",
            listOf("bt_phone_two_call", "bt_phone_three_call"),
            P_IDS,
            listOf(Known("0.9.0", listOf(
                0x7f0a01be, 0x7f0a0073, 0x7f0a0273, 0x7f0a0072, 0x7f0a006f, 0x7f0a0071,
                0x7f0a01bd, 0x7f0a0105, 0x7f0a0106, 0x7f0a0276, 0x7f0a0277, 0x7f0a025b,
                0x7f0a0068, 0x7f0a0069, 0x7f0a0074,
            ))),
        ),
        SWI133(
            "app.mg4dash.overlay.call.swi133", SYSTEMUI, "overlay_call_swi133.apk",
            listOf("bt_phone_two_call", "bt_phone_three_call"),
            P_IDS,
            listOf(
                "1.0.0", // SWI133 R30 (#264)
                "1.0.0_EH32_MCE24_SOP_20240227_2406281056",
                "1.0.0_EH32_MCE24_SOP_20240227_2502201117",
            ).map {
                Known(it, listOf(
                    0x7f0a01c0, 0x7f0a0073, 0x7f0a0276, 0x7f0a0072, 0x7f0a006f, 0x7f0a0071,
                    0x7f0a01bf, 0x7f0a0106, 0x7f0a0107, 0x7f0a0279, 0x7f0a027a, 0x7f0a025e,
                    0x7f0a0068, 0x7f0a0069, 0x7f0a0074,
                ))
            },
        ),
        ;
        val isA9: Boolean get() = target == BT_PHONE
    }

    val PKGS = Variant.values().map { it.pkg }
    val A9_PKGS = Variant.values().filter { it.isA9 }.map { it.pkg }
    val SYSUI_PKGS = Variant.values().filter { !it.isA9 }.map { it.pkg }

    internal fun match(target: String, name: String?, id: (String, String) -> Int): Variant? =
        if (name == null) null
        else Variant.values().firstOrNull { v ->
            v.target == target &&
                v.requiredLayouts.all { id("layout", it) != 0 } &&
                Known(name, v.ids.map { id("id", it) }) in v.known
        }

    internal fun numbers(target: String, id: (String, String) -> Int): String = when (target) {
        BT_PHONE -> listOf(
            "activity_bt_incall_small", "activity_bt_incall_small_3d", "activity_bt_calling_small", "activity_bt_calling_str",
        ).filter { id("layout", it) != 0 }.joinToString(",") +
            if (A9_101_IDS.any { id("id", it) != 0 }) {
                " " + A9_101_IDS.joinToString(" ") { "0x${Integer.toHexString(id("id", it))}" }
            } else ""
        else -> listOf("bt_phone_two_call", "bt_phone_three_call").filter { id("layout", it) != 0 }.joinToString(",") +
            if (P_IDS.any { id("id", it) != 0 }) {
                " " + P_IDS.joinToString(" ") { "0x${Integer.toHexString(id("id", it))}" }
            } else ""
    }.ifBlank { "no known call layout" }

    private class Read(val target: String, val name: String?, val variant: Variant?, val numbersText: String)
    @Volatile private var read: Read? = null

    @Volatile internal var idsForTest: ((String, String) -> Int)? = null
    @Volatile internal var targetForTest: String? = null
    @Volatile internal var versionNameForTest: String? = null
    @Volatile internal var btPhonePidForTest: (() -> Int?)? = null
    @Volatile internal var killBtPhoneForTest: ((String) -> Boolean)? = null
    @Volatile internal var inCallForTest: ((Context) -> Boolean)? = null
    @Volatile internal var startPhoneServiceForTest: ((Context) -> Unit)? = null

    private fun read(c: Context): Read? {
        read?.let { return it }
        return try {
            val testIds = idsForTest
            val target = targetForTest ?: try {
                c.packageManager.getPackageInfo(BT_PHONE, 0); BT_PHONE
            } catch (_: PackageManager.NameNotFoundException) {
                SYSTEMUI
            }
            val id = testIds ?: c.packageManager.getResourcesForApplication(target).let { r ->
                { type: String, name: String -> r.getIdentifier(name, type, target) }
            }
            val name = versionNameForTest ?: c.packageManager.getPackageInfo(target, 0).versionName
            val variant = match(target, name, id)
            val txt = numbers(target, id)
            Read(target, name, variant, txt).also {
                read = it
                Log.i(TAG, "Call overlay target: $target $name, $txt -> ${variant ?: "left to the car"}")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Call target unreadable for now: ${e.message}")
            null
        }
    }

    fun readable(c: Context) = read(c) != null

    fun variant(c: Context): Variant? =
        read(c)?.takeIf { it.variant != null && Prefs(c).raw.getString(REFUSED, null) != it.name }?.variant

    fun refuse(c: Context) {
        val name = read(c)?.name ?: return
        Log.w(TAG, "$name goes down with its call banner hidden: the car's own from now on")
        Prefs(c).raw.edit().putString(REFUSED, name).commit()
        app.mg4dash.ui.GlobalCallBanner.settingChanged(c)
    }

    fun report(c: Context): String = read(c)?.let {
        if (it.variant != null) {
            "${it.target} ${it.name} (${it.variant}${if (variant(c) == null) ", refused" else ""})"
        } else {
            "${it.target} ${it.name}, ${it.numbersText} (car's banner kept)"
        }
    } ?: "call target unreadable"

    private val worker by lazy { java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "call-overlay").apply { isDaemon = true } } }

    @Volatile var active = false
        internal set

    /** True when an A9 btphone restart could not run because a call was active. */
    @Volatile var pendingRestart = false
        internal set

    @Volatile internal var settleMs = 700L
    @Volatile internal var restartWaitMs = 300L
    @Volatile internal var btPhoneAsked = 0
        private set

    fun apply(c: Context, on: Boolean, why: String) {
        if (BuildConfig.MOCK) return
        val app = c.applicationContext
        worker.execute {
            try { now(app, on, why) }
            catch (e: Throwable) { Log.w(TAG, "$why: ${(e.cause ?: e).message}") }
        }
    }

    private fun isInCall(c: Context): Boolean = inCallForTest?.invoke(c) ?: SaicPhone.inCall(c)

    internal fun isBtPhone(pid: Int): Boolean =
        (try { File("/proc/$pid/cmdline").readText() } catch (_: Exception) { "" }).trimEnd('\u0000') == BT_PHONE

    internal fun btPhonePid(): Int? = btPhonePidForTest?.invoke() ?: try {
        File("/proc").listFiles()?.firstNotNullOfOrNull { d -> d.name.toIntOrNull()?.takeIf { isBtPhone(it) } }
    } catch (_: Exception) { null }

    internal fun killBtPhone(c: Context, why: String): Boolean {
        btPhoneAsked++
        killBtPhoneForTest?.let { return it(why) }
        return try {
            val before = btPhonePid()
            val uid = c.packageManager.getApplicationInfo(BT_PHONE, 0).uid
            val am = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)
            am.javaClass.getMethod("killApplicationProcess", String::class.java, Int::class.javaPrimitiveType).invoke(am, BT_PHONE, uid)
            Log.i(TAG, "$BT_PHONE restarted (pid $before): $why")
            if (restartWaitMs > 0) Thread.sleep(restartWaitMs)
            if (btPhonePid() == null) startPhoneService(c)
            true
        } catch (e: Exception) {
            Log.w(TAG, "btphone restart: ${(e.cause ?: e).message}")
            false
        }
    }

    private fun startPhoneService(c: Context) {
        startPhoneServiceForTest?.let { it(c); return }
        try { c.startService(Intent().setComponent(PHONE_SERVICE).setPackage(BT_PHONE)) }
        catch (e: Exception) { Log.w(TAG, "start PhoneService: ${e.message}") }
    }

    internal fun now(c: Context, on: Boolean, why: String) {
        if (on && !readable(c)) return
        val v = if (on) variant(c) else null
        val om = Overlays.manager() ?: return
        var disabledA9 = false
        for (p in PKGS) if (p != v?.pkg && Overlays.enabled(om, p) == true) {
            Overlays.setEnabled(om, p, false)
            active = false
            Log.i(TAG, "$p disabled ($why)")
            if (p in A9_PKGS) disabledA9 = true
        }
        if (disabledA9) {
            watching++
            if (v?.isA9 != true) {
                if (isInCall(c)) {
                    pendingRestart = true
                    Log.i(TAG, "$BT_PHONE restart deferred until call ends ($why)")
                } else {
                    pendingRestart = false
                    if (settleMs > 0) Thread.sleep(settleMs)
                    killBtPhone(c, "the car's call banner back")
                }
            }
        }
        if (v == null) {
            active = false
            if (pendingRestart && !isInCall(c) && !disabledA9) {
                pendingRestart = false
                if (settleMs > 0) Thread.sleep(settleMs)
                killBtPhone(c, "deferred btphone restart")
            }
            return
        }
        if (!Overlays.ensureInstalled(c, v.pkg, v.asset, BUNDLED_VERSION, Result::class.java, TAG)) {
            if ((disabledA9 && v.isA9) || pendingRestart) {
                if (isInCall(c)) pendingRestart = true
                else {
                    pendingRestart = false
                    if (settleMs > 0) Thread.sleep(settleMs)
                    killBtPhone(c, if (disabledA9 && v.isA9) "the car's call banner back" else "deferred btphone restart")
                }
            }
            return
        }
        val alreadyOn = Overlays.enabled(om, v.pkg) == true
        if (alreadyOn && !pendingRestart) {
            active = true
            return
        }
        if (!alreadyOn) {
            Overlays.setEnabled(om, v.pkg, true)
            if (settleMs > 0) Thread.sleep(settleMs)
            if (Overlays.enabled(om, v.pkg) != true) {
                active = false
                Log.w(TAG, "${v.pkg} not enabled by the system ($why): the car's banner stays")
                if ((disabledA9 && v.isA9) || pendingRestart) {
                    if (isInCall(c)) pendingRestart = true
                    else {
                        pendingRestart = false
                        killBtPhone(c, if (disabledA9 && v.isA9) "the car's call banner back" else "deferred btphone restart")
                    }
                }
                return
            }
            Log.i(TAG, "${v.pkg} enabled ($why)")
        }
        if (v.isA9) {
            if (isInCall(c)) {
                pendingRestart = true
                active = false
                Log.i(TAG, "$BT_PHONE restart deferred until call ends ($why)")
                return
            }
            pendingRestart = false
            if (killBtPhone(c, "the car's call banner hidden")) {
                active = true
                watchBtPhone(c)
            } else {
                active = false
            }
        } else {
            if (!disabledA9) pendingRestart = false
            active = true
        }
    }

    private const val WATCH_S = 60
    @Volatile private var watching = 0

    private fun watchBtPhone(c: Context) {
        val mine = ++watching
        Thread({
            val starts = VolumeOverlay.Starts()
            for (i in 0 until WATCH_S) {
                if (mine != watching) return@Thread
                if (starts.goesDown(btPhonePid(), btPhoneAsked)) {
                    refuse(c)
                    return@Thread
                }
                Thread.sleep(1_000)
            }
            Log.i(TAG, "$BT_PHONE stays up with its call banner hidden")
        }, "call-overlay-watch").apply { isDaemon = true }.start()
    }

    class Result : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
            Log.i(TAG, "overlay install result: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
            if (status == PackageInstaller.STATUS_SUCCESS) app.mg4dash.ui.GlobalCallBanner.settingChanged(context)
        }
    }

    internal fun resetForTests() {
        read = null
        idsForTest = null
        targetForTest = null
        versionNameForTest = null
        btPhonePidForTest = null
        killBtPhoneForTest = null
        inCallForTest = null
        startPhoneServiceForTest = null
        active = false
        pendingRestart = false
        settleMs = 700L
        restartWaitMs = 300L
        btPhoneAsked = 0
        watching++
    }
}
