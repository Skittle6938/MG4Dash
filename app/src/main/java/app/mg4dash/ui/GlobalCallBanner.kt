package app.mg4dash.ui

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.BuildConfig
import app.mg4dash.R
import app.mg4dash.pages.PhoneActivity
import app.mg4dash.system.CallOverlay
import app.mg4dash.system.CallScreenGuard
import app.mg4dash.system.HomeSwitcher
import app.mg4dash.system.Log
import app.mg4dash.system.Maintenance
import app.mg4dash.system.PhoneNumbers
import app.mg4dash.system.Prefs
import app.mg4dash.system.SaicPhone
import app.mg4dash.system.SystemUiRace
import java.util.Locale
import java.util.concurrent.Executors

/**
 * MG4Dash's global floating call banner (`TYPE_BOOT_PROGRESS`, above SystemUI and btphone), replacing SAIC's
 * incoming/3-way/active call banners when the corresponding [CallOverlay] RRO is active.
 *
 * Event-driven: listens to `AG_CALL_CHANGED`, HFP connection changes, and (on A9) 360° camera broadcasts. Only runs
 * a 1-second timer while a call is actually in progress (0% idle CPU).
 */
@SuppressLint("StaticFieldLeak")
object GlobalCallBanner {
    private const val TAG = "GlobalCallBanner"
    private const val TYPE = 2021
    private const val CAMERA_SHOW = "com.saicmotor.360camera.show"
    private const val CAMERA_CLOSE = "com.saicmotor.360camera.close"
    private const val HFP_CONNECTION_CHANGED = "android.bluetooth.headsetclient.profile.action.CONNECTION_STATE_CHANGED"
    private const val TICK_MS = 1_000L
    private const val CHECK_MS = 400L
    private const val ALIVE_MS = 2_000L
    private const val ANSWER_RETRY_MS = 500L
    private const val LARGE_MIN_PX = 540

    internal enum class Mode { INCOMING, WAITING, ACTIVE }

    internal data class DisplayState(
        val mode: Mode,
        val primaryName: String?,
        val primaryNumber: String?,
        val secondaryName: String?,
        val primaryState: Int,
        val since: Long?,
        val hasHeld: Boolean,
        val isRinging: Boolean,
    )

    // ── Eligibility & Safety ──────────────────────────────────────────────────

    @Volatile internal var fitsForTest: Boolean? = null
    @Volatile internal var cameraForTest: Boolean? = null
    @Volatile internal var suppressedForTest: ((Context) -> Boolean)? = null
    @Volatile internal var leaving = false
    @Volatile internal var drawn = false
        private set

    fun fits(c: Context): Boolean = fitsForTest ?: (CallOverlay.variant(c) != null)
    private fun homeNow(c: Context): Boolean? = try { HomeSwitcher.currentHome(c)?.let { it.packageName == c.packageName } } catch (_: Exception) { null }
    private fun home(c: Context) = homeNow(c) == true
    private fun able(c: Context) = !Maintenance.on(c) && fits(c)
    private fun allowed(c: Context) = !leaving && able(c) && home(c)
    private fun wanted(c: Context) = Prefs(c).callBannerOverlay && allowed(c)

    internal fun draws(able: Boolean, wanted: Boolean, active: Boolean, empty: Boolean): Boolean =
        able && (empty || wanted && active)

    @Volatile private var carsIn: Int? = null
    @Volatile private var emptyIn: Int? = null
    private fun runsA9(pid: Int?): Boolean = pid != null && CallOverlay.isBtPhone(pid)

    private fun draws(c: Context): Boolean =
        draws(able(c), wanted(c), CallOverlay.active, CallOverlay.variant(c)?.isA9 == true && runsA9(emptyIn))

    /** True once [GlobalCallBanner] has been started in this process. */
    fun isStarted(): Boolean = app != null

    /** True when MG4Dash's global banner is replacing SAIC's call banner right now. */
    fun isTakingOver(): Boolean {
        val a = app ?: return false
        return draws(a) && !(CallOverlay.variant(a)?.isA9 == true && runsA9(carsIn))
    }

    internal fun suppressed(c: Context): Boolean {
        suppressedForTest?.let { return it(c) }
        if (cameraForTest ?: camera) return true
        val f = CallScreenGuard.real(c, CallScreenGuard.front(c))?.component ?: return false
        return CallScreenGuard.never(f) || CallScreenGuard.projection(f)
    }

    // ── Threading & State ─────────────────────────────────────────────────────

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val io by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "call-banner-io").apply { isDaemon = true } } }
    @Volatile private var app: Context? = null
    private var receiver: BroadcastReceiver? = null
    @Volatile private var camera = false
    @Volatile private var lastRing = false
    private val pendingPoke = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var lastState: DisplayState? = null
    private val nameCache = HashMap<String, String?>()

    private var hostView: FrameLayout? = null
    private var bannerView: View? = null
    private var builtMode: Mode? = null
    private var answerPending = false

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    fun start(c: Context) {
        if (BuildConfig.MOCK) return
        val a = c.applicationContext
        if (Maintenance.blocks(c, "GlobalCallBanner")) {
            CallOverlay.apply(a, false, "maintenance")
            return
        }
        main.post { if (app == null) begin(a, 0) else settingChanged(a) }
    }

    private fun begin(a: Context, again: Int) {
        if (app != null || Maintenance.on(a)) return
        if (!CallOverlay.readable(a)) {
            if (again < 60) main.postDelayed({ begin(a, again + 1) }, 10_000L)
            return
        }
        if (!fits(a)) {
            CallOverlay.apply(a, false, "not for this firmware")
            return
        }
        app = a
        CallBanner.hfpConnect(a)
        val filter = IntentFilter().apply {
            addAction(CallScreenGuard.ACTION)
            addAction(HFP_CONNECTION_CHANGED)
            if (CallOverlay.variant(a)?.isA9 == true) {
                addAction(CAMERA_SHOW)
                addAction(CAMERA_CLOSE)
            }
        }
        val r = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                when (intent.action) {
                    CAMERA_SHOW -> { camera = true; main.post { hide("360° camera") } }
                    CAMERA_CLOSE -> { camera = false; poke() }
                    else -> poke()
                }
            }
        }
        receiver = r
        try { a.registerReceiver(r, filter) } catch (e: Throwable) { Log.w(TAG, "receiver: ${e.message}") }
        settingChanged(a)
        poke()
    }

    fun settingChanged(c: Context) {
        if (BuildConfig.MOCK) return
        main.post {
            val a = app ?: return@post
            if (!wanted(a) && homeNow(a) != null) CallOverlay.apply(a, false, "call banner not wanted")
            else if (!wanted(a) && CallOverlay.pendingRestart) CallOverlay.apply(a, false, "deferred btphone restart")
            if (!wanted(a) && !draws(a)) {
                hide("switched off")
                return@post
            }
            if (wanted(a)) CallOverlay.apply(a, true, "call banner ready")
            CallBanner.poke()
            poke()
        }
    }

    fun giveBack(c: Context, undone: Boolean = false) {
        if (BuildConfig.MOCK) return
        leaving = !undone
        settingChanged(c.applicationContext)
    }

    fun themeChanged() {
        if (BuildConfig.MOCK) return
        main.post {
            val st = lastState ?: return@post
            val a = app ?: return@post
            if (drawn) {
                builtMode = null
                render(a, st)
            }
        }
    }

    fun poke() {
        val a = app ?: return
        if (BuildConfig.MOCK) return
        if (!pendingPoke.compareAndSet(false, true)) return
        io.execute {
            pendingPoke.set(false)
            try {
                refresh(a)
            } catch (e: Throwable) {
                Log.w(TAG, "refresh: ${e.message}")
            }
        }
    }

    private val ticker = Runnable { poke() }

    private fun refresh(a: Context) {
        val snap = CallBanner.hfpSnapshot(a)
        val hasCall = if (snap != null) snap.calls.isNotEmpty() else audioFallbackInCall(a)
        if (!hasCall) {
            synchronized(nameCache) { nameCache.clear() }
            main.post {
                lastRing = false
                answerPending = false
                main.removeCallbacks(ticker)
                main.removeCallbacks(answerRetry)
                hide("call ended")
                if (CallOverlay.pendingRestart) {
                    CallOverlay.apply(a, wanted(a), "call ended, deferred restart")
                }
            }
            return
        }
        val state = if (snap != null) buildState(a, snap) else fallbackState(a)
        val takingOver = isTakingOver()
        val hideNow = suppressed(a) || !takingOver
        main.post {
            if (hideNow || state == null) {
                hide(if (hideNow) "suppressed or inactive" else "no call state")
            } else {
                lastState = state
                render(a, state)
                if (state.isRinging && !lastRing && CallOverlay.variant(a)?.isA9 == false) {
                    main.removeCallbacks(alive)
                    main.postDelayed(alive, ALIVE_MS)
                }
                lastRing = state.isRinging
            }
            main.removeCallbacks(ticker)
            if (takingOver || wanted(a) || drawn) main.postDelayed(ticker, TICK_MS)
        }
    }

    private fun audioFallbackInCall(a: Context): Boolean {
        val am = a.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val mode = am?.mode ?: AudioManager.MODE_NORMAL
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_RINGTONE
    }

    private fun fallbackState(a: Context): DisplayState {
        val am = a.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val ringing = am?.mode == AudioManager.MODE_RINGTONE
        return DisplayState(
            mode = if (ringing) Mode.INCOMING else Mode.ACTIVE,
            primaryName = null,
            primaryNumber = null,
            secondaryName = null,
            primaryState = if (ringing) CallScreenGuard.INCOMING else CallScreenGuard.ACTIVE,
            since = null,
            hasHeld = false,
            isRinging = ringing,
        )
    }

    private fun resolve(a: Context, number: String?): Pair<String?, String?> {
        val clean = number?.trim()?.takeIf { it.isNotEmpty() } ?: return null to null
        val formatted = PhoneNumbers.show(a, clean)
        val name = synchronized(nameCache) {
            if (nameCache.containsKey(clean)) nameCache[clean]
            else CallBanner.nameOf(a, clean).also { nameCache[clean] = it }
        }
        return name to formatted
    }

    internal fun buildState(a: Context, snap: HfpCalls.Snapshot): DisplayState? {
        val waiting = snap.waiting
        val incoming = snap.incoming
        val primary = snap.primary
        val held = snap.held
        return when {
            waiting != null && primary != null -> {
                val (wName, wNum) = resolve(a, waiting.number)
                val (pName, pNum) = resolve(a, primary.number)
                DisplayState(
                    mode = Mode.WAITING,
                    primaryName = wName ?: wNum,
                    primaryNumber = if (wName != null) wNum else null,
                    secondaryName = pName ?: pNum,
                    primaryState = primary.state,
                    since = snap.since,
                    hasHeld = held != null,
                    isRinging = true,
                )
            }
            incoming != null -> {
                val (iName, iNum) = resolve(a, incoming.number)
                DisplayState(
                    mode = Mode.INCOMING,
                    primaryName = iName ?: iNum,
                    primaryNumber = if (iName != null) iNum else null,
                    secondaryName = null,
                    primaryState = incoming.state,
                    since = null,
                    hasHeld = false,
                    isRinging = true,
                )
            }
            waiting != null -> {
                val (wName, wNum) = resolve(a, waiting.number)
                DisplayState(
                    mode = Mode.INCOMING,
                    primaryName = wName ?: wNum,
                    primaryNumber = if (wName != null) wNum else null,
                    secondaryName = null,
                    primaryState = waiting.state,
                    since = null,
                    hasHeld = false,
                    isRinging = true,
                )
            }
            primary != null -> {
                val (pName, pNum) = resolve(a, primary.number)
                val (hName, hNum) = if (held != null) resolve(a, held.number) else null to null
                DisplayState(
                    mode = Mode.ACTIVE,
                    primaryName = pName ?: pNum,
                    primaryNumber = if (pName != null) pNum else null,
                    secondaryName = hName ?: hNum,
                    primaryState = primary.state,
                    since = snap.since,
                    hasHeld = held != null,
                    isRinging = false,
                )
            }
            else -> null
        }
    }

    // ── Window Management ─────────────────────────────────────────────────────

    private fun wm(c: Context) = c.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private fun render(a: Context, st: DisplayState) {
        val host = hostView ?: FrameLayout(a).also { f ->
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                TYPE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = dp(a, 12f)
                windowAnimations = 0
                title = "MG4Dash call banner"
            }
            try {
                wm(a).addView(f, lp)
                hostView = f
            } catch (e: Throwable) {
                Log.w(TAG, "addView: ${e.message}")
                return
            }
        }
        val wasDrawn = drawn
        if (builtMode != st.mode || bannerView == null) {
            host.removeAllViews()
            val v = BannerUi.build(
                context = a,
                mode = st.mode,
                onOpenPhone = { openPhone(a) },
                onAnswer = {
                    if (CallBanner.answer(a)) {
                        answerPending = true
                        main.removeCallbacks(answerRetry)
                        main.postDelayed(answerRetry, ANSWER_RETRY_MS)
                    } else {
                        answerPending = false
                        main.removeCallbacks(answerRetry)
                    }
                },
                onDecline = {
                    answerPending = false
                    main.removeCallbacks(answerRetry)
                    CallBanner.decline(a)
                },
                onDeclineWaiting = { CallBanner.declineWaiting(a) },
                onHoldAnswer = { CallBanner.answerHold(a) },
                onEndAnswer = { CallBanner.answerEnd(a) },
                onSwap = { CallBanner.swap(a) },
                onHangUp = { CallBanner.hangUpActive(a) },
            )
            host.addView(v, FrameLayout.LayoutParams(-2, -2))
            bannerView = v
            builtMode = st.mode
        }
        bannerView?.let { BannerUi.bind(a, it, st) }
        drawn = true
        if (!wasDrawn && CallOverlay.variant(a)?.isA9 == true && !runsA9(emptyIn)) {
            main.removeCallbacks(checkA9)
            main.postDelayed(checkA9, CHECK_MS)
        }
    }

    private fun hide(why: String) {
        main.removeCallbacks(checkA9)
        val h = hostView
        if (h != null) {
            try { wm(h.context).removeViewImmediate(h) } catch (_: Throwable) {}
            hostView = null
            bannerView = null
            builtMode = null
        }
        if (drawn) {
            drawn = false
            Log.i(TAG, "global call banner hidden: $why")
        }
    }

    private fun openPhone(a: Context) {
        try {
            a.startActivity(
                Intent(a, PhoneActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            )
        } catch (e: Throwable) {
            Log.w(TAG, "open phone: ${e.message}")
        }
    }

    private val answerRetry = Runnable {
        val a = app ?: return@Runnable
        if (!answerPending) return@Runnable
        answerPending = false
        io.execute {
            val snap = CallBanner.hfpSnapshot(a)
            if (snap?.incoming != null) {
                CallBanner.answerAgain(a)
            }
        }
    }

    // ── Self-healing checks ───────────────────────────────────────────────────

    internal fun saicA9CardVisible(dump: List<String>): Boolean {
        val panel = CallBarRoom.phoneFrames(dump, "ty=STATUS_BAR_PANEL").isNotEmpty()
        val smallDialog = CallBarRoom.phoneFrames(dump, "ty=SYSTEM_DIALOG").any { it[3] - it[1] in 1 until LARGE_MIN_PX }
        return panel || smallDialog
    }

    private val checkA9 = Runnable {
        val a = app ?: return@Runnable
        io.execute {
            val dump = CallBarRoom.windowList() ?: return@execute
            val visible = saicA9CardVisible(dump)
            val pid = CallOverlay.btPhonePid()
            main.post {
                if (!visible) {
                    if (drawn) emptyIn = pid
                } else {
                    carsIn = pid
                    emptyIn = null
                    Log.w(TAG, "SAIC A9 call window still visible (pid=$pid): hiding MG4Dash banner until btphone restarts")
                    hide("SAIC call banner still visible")
                    CallBanner.poke()
                }
            }
        }
    }

    private var lastSysuiPid: Int? = null
    private var lastSysuiAsked = 0
    private var sysuiDowns = 0
    private val alive = Runnable {
        val a = app ?: return@Runnable
        io.execute {
            val pid = SystemUiRace.sysuiPid() ?: return@execute
            main.post {
                val asked = SystemUiRace.asked
                if (lastSysuiPid != null && pid != lastSysuiPid && asked == lastSysuiAsked) sysuiDowns++ else sysuiDowns = 0
                lastSysuiPid = pid
                lastSysuiAsked = asked
                if (sysuiDowns >= 2) CallOverlay.refuse(a)
            }
        }
    }

    internal fun formatDuration(since: Long?, now: Long = SystemClock.elapsedRealtime()): String {
        val secs = ((now - (since ?: now)) / 1_000L).coerceAtLeast(0L)
        return String.format(Locale.US, "%02d:%02d", secs / 60L, secs % 60L)
    }

    private fun dp(c: Context, v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.resources.displayMetrics).toInt()

    internal fun resetForTests() {
        fitsForTest = null
        cameraForTest = null
        suppressedForTest = null
        leaving = false
        drawn = false
        camera = false
        lastRing = false
        pendingPoke.set(false)
        lastState = null
        carsIn = null
        emptyIn = null
        builtMode = null
        bannerView = null
        hostView = null
        app = null
        synchronized(nameCache) { nameCache.clear() }
    }

    // ── UI Builder (testable in Robolectric) ──────────────────────────────────

    internal object BannerUi {
        internal const val TAG_PEER = "gcb_peer"
        internal const val TAG_SUB = "gcb_sub"
        internal const val TAG_SECONDARY = "gcb_secondary"
        internal const val TAG_ANSWER = "gcb_answer"
        internal const val TAG_DECLINE = "gcb_decline"
        internal const val TAG_HOLD_ANSWER = "gcb_hold_answer"
        internal const val TAG_END_ANSWER = "gcb_end_answer"
        internal const val TAG_SWAP = "gcb_swap"
        internal const val TAG_HANG_UP = "gcb_hang_up"

        private const val GREEN = 0xFF1F9D55.toInt()
        private const val BLUE = 0xFF1D6FE2.toInt()
        private const val WHITE = 0xFFFFFFFF.toInt()

        fun build(
            context: Context,
            mode: Mode,
            onOpenPhone: () -> Unit,
            onAnswer: () -> Unit,
            onDecline: () -> Unit,
            onDeclineWaiting: () -> Unit,
            onHoldAnswer: () -> Unit,
            onEndAnswer: () -> Unit,
            onSwap: () -> Unit,
            onHangUp: () -> Unit,
        ): View {
            val themed = Themes.themed(context)
            return when (mode) {
                Mode.INCOMING -> buildIncoming(themed, onDecline, onAnswer)
                Mode.WAITING -> buildWaiting(themed, onDeclineWaiting, onHoldAnswer, onEndAnswer)
                Mode.ACTIVE -> buildActive(themed, onOpenPhone, onSwap, onHangUp)
            }
        }

        private fun buildIncoming(c: Context, onDecline: () -> Unit, onAnswer: () -> Unit): View {
            val bg = Themes.color(c, R.color.panel_raised)
            val textMain = Themes.color(c, R.color.text_value)
            val textSub = Themes.color(c, R.color.text_sub)
            val red = Themes.color(c, R.color.accent_danger)
            val pill = LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(c, 28f), dp(c, 16f), dp(c, 20f), dp(c, 16f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(c, 56f).toFloat()
                    setColor(bg)
                    setStroke(dp(c, 3f), GREEN)
                }
                elevation = dp(c, 12f).toFloat()
                contentDescription = c.getString(R.string.call_incoming)
            }
            pill.addView(circleIcon(c, R.drawable.ic_phone, GREEN, WHITE, 64f, 16f))
            val texts = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(TextView(c).apply {
                tag = TAG_PEER
                setTextColor(textMain)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = dp(c, 620f)
            })
            texts.addView(TextView(c).apply {
                tag = TAG_SUB
                setTextColor(textSub)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = dp(c, 620f)
            })
            pill.addView(texts, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(c, 22f); rightMargin = dp(c, 32f) })
            pill.addView(circleIcon(c, R.drawable.ic_call_end, red, WHITE, 88f, 20f).apply {
                tag = TAG_DECLINE
                contentDescription = c.getString(R.string.call_decline)
                isClickable = true
                setOnClickListener { onDecline() }
            })
            pill.addView(circleIcon(c, R.drawable.ic_phone, GREEN, WHITE, 88f, 20f).apply {
                tag = TAG_ANSWER
                contentDescription = c.getString(R.string.call_answer)
                isClickable = true
                setOnClickListener { onAnswer() }
            }, LinearLayout.LayoutParams(dp(c, 88f), dp(c, 88f)).apply { leftMargin = dp(c, 16f) })
            return pill
        }

        private fun buildWaiting(
            c: Context,
            onDeclineWaiting: () -> Unit,
            onHoldAnswer: () -> Unit,
            onEndAnswer: () -> Unit,
        ): View {
            val bg = Themes.color(c, R.color.panel_raised)
            val textMain = Themes.color(c, R.color.text_value)
            val textSub = Themes.color(c, R.color.text_sub)
            val red = Themes.color(c, R.color.accent_danger)
            val card = LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(c, 28f), dp(c, 16f), dp(c, 28f), dp(c, 18f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(c, 32f).toFloat()
                    setColor(bg)
                    setStroke(dp(c, 3f), GREEN)
                }
                elevation = dp(c, 12f).toFloat()
            }
            card.addView(TextView(c).apply {
                tag = TAG_SECONDARY
                setTextColor(textSub)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            card.addView(TextView(c).apply {
                tag = TAG_PEER
                setTextColor(textMain)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 32f)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(c, 2f) })
            card.addView(TextView(c).apply {
                tag = TAG_SUB
                setTextColor(textSub)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                maxLines = 1
            }, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(c, 12f) })
            val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(pillButton(c, R.string.call_decline, red, WHITE).apply {
                tag = TAG_DECLINE
                setOnClickListener { onDeclineWaiting() }
            })
            row.addView(pillButton(c, R.string.call_hold_answer, BLUE, WHITE).apply {
                tag = TAG_HOLD_ANSWER
                setOnClickListener { onHoldAnswer() }
            }, LinearLayout.LayoutParams(-2, dp(c, 64f)).apply { leftMargin = dp(c, 14f) })
            row.addView(pillButton(c, R.string.call_end_answer, GREEN, WHITE).apply {
                tag = TAG_END_ANSWER
                setOnClickListener { onEndAnswer() }
            }, LinearLayout.LayoutParams(-2, dp(c, 64f)).apply { leftMargin = dp(c, 14f) })
            card.addView(row)
            return card
        }

        private fun buildActive(
            c: Context,
            onOpenPhone: () -> Unit,
            onSwap: () -> Unit,
            onHangUp: () -> Unit,
        ): View {
            val red = Themes.color(c, R.color.accent_danger)
            val pill = LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(c, 30f), dp(c, 12f), dp(c, 14f), dp(c, 12f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(c, 56f).toFloat()
                    setColor(red)
                }
                elevation = dp(c, 10f).toFloat()
                contentDescription = c.getString(R.string.call_banner)
                isClickable = true
                setOnClickListener { onOpenPhone() }
            }
            pill.addView(ImageView(c).apply {
                setImageResource(R.drawable.ic_phone)
                setColorFilter(WHITE)
            }, LinearLayout.LayoutParams(dp(c, 48f), dp(c, 48f)))
            val texts = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(TextView(c).apply {
                tag = TAG_PEER
                setTextColor(WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 32f)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = dp(c, 560f)
            })
            texts.addView(TextView(c).apply {
                tag = TAG_SUB
                setTextColor(WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = dp(c, 560f)
            })
            pill.addView(texts, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(c, 20f); rightMargin = dp(c, 28f) })
            pill.addView(pillButton(c, R.string.call_swap, 0x38FFFFFF, WHITE).apply {
                tag = TAG_SWAP
                visibility = View.GONE
                setOnClickListener { onSwap() }
            }, LinearLayout.LayoutParams(-2, dp(c, 64f)).apply { rightMargin = dp(c, 14f) })
            pill.addView(circleIcon(c, R.drawable.ic_call_end, WHITE, red, 88f, 20f).apply {
                tag = TAG_HANG_UP
                contentDescription = c.getString(R.string.call_hang_up)
                isClickable = true
                setOnClickListener { onHangUp() }
            })
            return pill
        }

        fun bind(c: Context, view: View, st: DisplayState) {
            val peer = view.findViewWithTag<TextView>(TAG_PEER)
            val sub = view.findViewWithTag<TextView>(TAG_SUB)
            val secondary = view.findViewWithTag<TextView>(TAG_SECONDARY)
            val swapBtn = view.findViewWithTag<View>(TAG_SWAP)
            when (st.mode) {
                Mode.INCOMING -> {
                    peer?.text = st.primaryName ?: c.getString(R.string.call_incoming)
                    sub?.text = if (st.primaryNumber != null) {
                        "${c.getString(R.string.call_incoming)} · ${st.primaryNumber}"
                    } else {
                        c.getString(R.string.call_incoming)
                    }
                }
                Mode.WAITING -> {
                    val activeLabel = st.secondaryName ?: c.getString(R.string.call_banner)
                    secondary?.text = if (st.since != null) {
                        "$activeLabel · ${formatDuration(st.since)}"
                    } else {
                        activeLabel
                    }
                    peer?.text = st.primaryName ?: c.getString(R.string.call_incoming)
                    sub?.text = if (st.primaryNumber != null) {
                        "${c.getString(R.string.call_incoming)} · ${st.primaryNumber}"
                    } else {
                        c.getString(R.string.call_incoming)
                    }
                }
                Mode.ACTIVE -> {
                    val status = when (st.primaryState) {
                        CallScreenGuard.DIALING, CallScreenGuard.ALERTING -> c.getString(R.string.call_dialing)
                        1 -> c.getString(R.string.call_on_hold)
                        else -> if (st.since != null) formatDuration(st.since) else c.getString(R.string.call_banner)
                    }
                    peer?.text = st.primaryName ?: status
                    sub?.text = buildString {
                        if (st.primaryName != null) append(status) else append(c.getString(R.string.call_banner))
                        if (st.hasHeld) {
                            append(" · ").append(c.getString(R.string.call_on_hold))
                            st.secondaryName?.let { append(": ").append(it) }
                        }
                    }
                    swapBtn?.visibility = if (st.hasHeld) View.VISIBLE else View.GONE
                }
            }
        }

        private fun circleIcon(c: Context, icon: Int, bg: Int, fg: Int, sizeDp: Float, padDp: Float): ImageView =
            ImageView(c).apply {
                setImageResource(icon)
                setColorFilter(fg)
                val pad = dp(c, padDp)
                setPadding(pad, pad, pad, pad)
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(bg) }
                layoutParams = LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp))
            }

        private fun pillButton(c: Context, textRes: Int, bg: Int, fg: Int): TextView =
            TextView(c).apply {
                text = c.getString(textRes)
                setTextColor(fg)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                minHeight = dp(c, 64f)
                setPadding(dp(c, 26f), 0, dp(c, 26f), 0)
                background = GradientDrawable().apply { cornerRadius = dp(c, 32f).toFloat(); setColor(bg) }
                isClickable = true
                layoutParams = LinearLayout.LayoutParams(-2, dp(c, 64f))
            }
    }
}
