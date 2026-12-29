package app.mg4dash.showroom

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * The air over the cabin picture (redesign, 26/11, port of the mock-up's air.js). Each stream is a ribbon on a
 * Bézier curve that starts at a real outlet of the picture (coordinates in the 2400 × 900 source) and widens along
 * its course; waves of light travel along it. Orange heats, blue cools; speed and strength follow the fan. Drawn in
 * a 1808 × 644 frame scaled to the view; mirrored for right-hand drive.
 */
class AirFlow(context: Context) : View(context) {
    /** Heating, cooling or neutral (#34). */
    @Volatile var tone = app.mg4dash.climate.AirTone.COOL
    @Volatile var rhd = false
    /** Smaller picture on the simple page. Same outlets, a tint of its own and a denser body: at this size thin streams are lost on the picture. */
    @Volatile var subtle = false
    /** 0: off (nothing drawn), up to 1 at full fan. */
    @Volatile var power = 0f
        set(v) {
            if (field == v) return
            field = v
            kick(immediate = v <= 0f)
        }
    @Volatile var defrost = false
    private val addXfer = PorterDuffXfermode(PorterDuff.Mode.ADD)
    /** Day photo: drawn in normal blending with deeper colours (additive turned white on the light picture). */
    @Volatile var day = false
    @Volatile var face = false
    @Volatile var feet = false
    @Volatile var screen = false

    private class Line(val path: Path, val core: Path, val ax: Float, val ay: Float, val bx: Float, val by: Float, val v: Float, var ph: Float, val ph2Off: Float)

    private val lines = mapOf("face" to ArrayList<Line>(), "screen" to ArrayList(), "feet" to ArrayList())
    private val streamRng = java.util.Random(0x4D473441L)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = addXfer }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.6f; strokeCap = Paint.Cap.ROUND; xfermode = addXfer }
    private val edgeMask = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    // Reused each frame on the worker thread (26/11: fewer allocations per frame; Style A smooth ribbons #272)
    private val colsBuf = IntArray(N + 1)
    private val whitesBuf = IntArray(N + 1)
    private val posBuf = FloatArray(N + 1) { it / N.toFloat() }
    private val envBuf = FloatArray(N + 1) { i ->
        val u = i / N.toFloat()
        sin(min(1f, u / .18f) * (PI.toFloat() * .5f)) * (1f - u).pow(1.35f)
    }
    private var lastFrameMs = 0L
    private var clockSec = 0f
    private var drawNs = 0L; private var frames = 0; private var since = 0L
    // Cached static glow shaders (only depend on tone/day/subtle/power/defrost, not on animation phase)
    private var glowKey = 0
    private val glowShaders = HashMap<String, List<RadialGradient>>()
    // Optional normalized vertical edge fade so AirFlow can sit outside FadeStage without hard clipping at cabin edges
    @Volatile private var fadeZone = floatArrayOf(0f, 0f, 1f, 1f)
    private var edgeFadeH = -1
    private var edgeFadeZone: FloatArray? = null
    private var topFadeShader: LinearGradient? = null
    private var botFadeShader: LinearGradient? = null

    /** Sets normalized [0..1] vertical fade zones matching [app.mg4dash.pages.ClimatePage]'s cabin edge fade. */
    fun setVerticalFade(top0: Float, top1: Float, bot1: Float, bot0: Float) {
        fadeZone = floatArrayOf(top0, top1, bot1, bot0)
    }

    private fun bez(p: FloatArray, n: Int = 28): List<FloatArray> = (0..n).map { i ->
        val t = i / n.toFloat(); val u = 1 - t; val a = u * u * u; val b = 3 * u * u * t; val c = 3 * u * t * t; val d = t * t * t
        floatArrayOf((a * p[0] + b * p[2] + c * p[4] + d * p[6]) * K, (a * p[1] + b * p[3] + c * p[5] + d * p[7]) * K + OY)
    }

    private fun add(k: String, p: FloatArray, w0: Float, w1: Float, v: Float) {
        val pts = bez(p); val n = pts.size - 1
        val l = ArrayList<FloatArray>(); val r = ArrayList<FloatArray>()
        for (i in 0..n) {
            val a = pts[maxOf(0, i - 1)]; val b = pts[minOf(n, i + 1)]
            val dx = b[0] - a[0]; val dy = b[1] - a[1]; val d = hypot(dx, dy).takeIf { it > 0f } ?: 1f
            val t = i / n.toFloat(); val w = (w0 + (w1 - w0) * t.pow(1.35f)) / 2
            l.add(floatArrayOf(pts[i][0] - dy / d * w, pts[i][1] + dx / d * w)); r.add(floatArrayOf(pts[i][0] + dy / d * w, pts[i][1] - dx / d * w))
        }
        val path = Path(); l.forEachIndexed { i, q -> if (i == 0) path.moveTo(q[0], q[1]) else path.lineTo(q[0], q[1]) }
        for (i in n downTo 0) path.lineTo(r[i][0], r[i][1]); path.close()
        val core = Path(); pts.forEachIndexed { i, q -> if (i == 0) core.moveTo(q[0], q[1]) else core.lineTo(q[0], q[1]) }
        val list = lines.getValue(k)
        // Organic non-synchronized rhythm: distinct float speed, de-correlated phase from neighbor, and varied 2nd wave gap
        var ph = streamRng.nextFloat()
        list.lastOrNull()?.let { prev ->
            val diff = min(abs(ph - prev.ph), 1f - abs(ph - prev.ph))
            if (diff < .22f) ph = (prev.ph + .35f + streamRng.nextFloat() * .30f) % 1f
        }
        val speed = v * (.78f + streamRng.nextFloat() * .44f)
        val ph2Off = .36f + streamRng.nextFloat() * .28f
        list.add(Line(path, core, pts[0][0], pts[0][1], pts[n][0], pts[n][1], speed, ph, ph2Off))
    }

    init {
        // Face: the four outlets of the slim vent band, each fanning out towards the occupant it serves
        listOf(floatArrayOf(452f, 612f, 560f, 900f, 170f), floatArrayOf(1135f, 620f, 905f, 905f, 170f), floatArrayOf(1300f, 620f, 1530f, 905f, 170f), floatArrayOf(1930f, 630f, 1790f, 900f, 170f)).forEach { (x, y, tx, ty, sp) ->
            for (i in 0 until 5) {
                val ex = tx + (i - 2) * sp / 2; val ey = ty - abs(i - 2) * 10
                add("face", floatArrayOf(x + (i - 2) * 8, y, x + (i - 2) * 14 + (ex - x) * .10f, y + 60, ex - (ex - x) * .25f, ey - 150, ex, ey), 3f, 46f, .85f + .07f * i)
            }
        }
        // Windscreen: along the top of the dashboard, rising on the glass and opening out
        for (i in 0 until 12) {
            val x = 690f + i * 100; val dx = (x - 1240) * .34f; val y = 392 + abs(x - 1240) * .012f
            add("screen", floatArrayOf(x, y, x + dx * .12f, y - 90, x + dx * .65f, y - 190, x + dx, y - 300 - ((i * 7) % 3) * 18), 5f, 58f, .8f + .05f * (i % 4))
        }
        // Feet: under the dashboard, down into both footwells
        listOf(640f to 726f, 1500f to 706f).forEach { (x0, y0) ->
            for (i in 0 until 5) {
                val x = x0 + i * 86; val dx = (i - 2) * 34f
                add("feet", floatArrayOf(x, y0, x + dx * .2f, y0 + 50, x + dx * .8f, y0 + 120, x + dx, y0 + 196), 5f, 50f, .8f + .06f * i)
            }
        }
    }

    // ── Drawn off the main thread (26/11; smoothed & triple-buffered #272): 3-bitmap ring + draw backpressure so the
    // worker never overwrites a bitmap RenderThread is still compositing, and pauses completely when hidden in PageDeck ──
    private var worker: android.os.HandlerThread? = null
    private var handler: android.os.Handler? = null
    private var session: Session? = null
    private val renderLock = Any()
    /** Protects [handler], [session], [running], and [kickPending]. Lock order: always [renderLock] -> [scheduleLock]. */
    private val scheduleLock = Any()
    private var running = false
    private var kickPending = false
    private val buffers = arrayOfNulls<android.graphics.Bitmap>(RING_SIZE)
    private val canvases = arrayOfNulls<Canvas>(RING_SIZE)
    private var writeIdx = 0
    @Volatile private var front: android.graphics.Bitmap? = null
    private val pendingDraws = java.util.concurrent.atomic.AtomicInteger(0)
    private val waitingOnDraw = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var awaitingSince = 0L
    @Volatile private var attached = false
    @Volatile private var visible = true
    @Volatile private var windowVisible = true
    private val layPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dst = android.graphics.Rect()

    internal fun shouldRun(w: Int = width, h: Int = height): Boolean =
        attached && visible && windowVisible && power > 0f && w > 0 && h > 0

    /** Wakes the worker if parked (e.g. HVAC turned on or page shown), without disturbing steady frame cadence. */
    fun refresh() {
        kick(immediate = false)
    }

    private fun kick(immediate: Boolean = false) {
        synchronized(scheduleLock) {
            if (!immediate && running) return
            val h = handler ?: return
            val s = session ?: return
            if (!s.active) return
            kickPending = true
            h.removeCallbacks(s)
            h.post(s)
        }
    }

    private inner class Session(private val h: android.os.Handler) : Runnable {
        @Volatile var active = true
        override fun run() {
            if (!active) return
            synchronized(scheduleLock) { kickPending = false }
            val t0 = android.os.SystemClock.uptimeMillis()
            var nextDelay = -1L
            synchronized(renderLock) {
                if (!active) return
                val vw = width; val vh = height
                val w = (vw * RES).toInt(); val ht = (vh * RES).toInt()
                if (!shouldRun(vw, vh) || w <= 0 || ht <= 0) {
                    lastFrameMs = 0L
                    pendingDraws.set(0)
                    waitingOnDraw.set(false)
                    if (power <= 0f && front != null) {
                        front = null
                        postInvalidate()
                    }
                    synchronized(scheduleLock) {
                        if (!active || kickPending) return
                        val rw = width; val rh = height
                        if (shouldRun(rw, rh) && (rw * RES).toInt() > 0 && (rh * RES).toInt() > 0) {
                            running = true
                            nextDelay = 0L
                        } else {
                            running = false
                            return
                        }
                    }
                } else {
                    synchronized(scheduleLock) {
                        if (!active) return
                        running = true
                    }
                    // Pipelined backpressure: allow 1 frame in flight while rendering the next into our ring,
                    // only pausing when 2+ frames are still unconsumed (with Dekker re-check so onDraw never misses a wakeup).
                    var waitForDraw = false
                    if (pendingDraws.get() >= MAX_PENDING_DRAWS && t0 - awaitingSince < DRAW_WAIT_CAP_MS) {
                        waitingOnDraw.set(true)
                        if (pendingDraws.get() >= MAX_PENDING_DRAWS && t0 - awaitingSince < DRAW_WAIT_CAP_MS) {
                            waitForDraw = true
                            nextDelay = (DRAW_WAIT_CAP_MS - (t0 - awaitingSince)).coerceIn(16L, DRAW_WAIT_CAP_MS)
                        } else {
                            waitingOnDraw.set(false)
                        }
                    }
                    if (!waitForDraw) {
                        waitingOnDraw.set(false)
                        val i = writeIdx
                        writeIdx = (writeIdx + 1) % RING_SIZE
                        var b = buffers[i]
                        var c = canvases[i]
                        if (b == null || b.width != w || b.height != ht || c == null) {
                            b = android.graphics.Bitmap.createBitmap(w, ht, android.graphics.Bitmap.Config.ARGB_8888)
                            c = Canvas(b)
                            buffers[i] = b
                            canvases[i] = c
                        }
                        b.eraseColor(0)
                        render(c, w, ht, t0)
                        front = b
                        awaitingSince = android.os.SystemClock.uptimeMillis()
                        pendingDraws.incrementAndGet()
                        postInvalidate()
                        nextDelay = (FRAME_MS - (android.os.SystemClock.uptimeMillis() - t0)).coerceAtLeast(1L)
                    }
                }
            }
            synchronized(scheduleLock) {
                if (active && nextDelay >= 0L && !kickPending) {
                    h.removeCallbacks(this)
                    h.postDelayed(this, nextDelay)
                }
            }
        }
    }

    private fun syncShown() {
        val nowShown = isShown
        val wasShown = visible
        visible = nowShown
        if (!wasShown && nowShown && windowVisible) kick(immediate = false)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        windowVisible = true
        visible = isShown
        val ht = android.os.HandlerThread("airflow").also { it.start() }
        val h = android.os.Handler(ht.looper)
        val s = Session(h)
        worker = ht
        synchronized(scheduleLock) {
            handler = h
            session = s
            running = false
            kickPending = true
            h.post(s)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        attached = false
        synchronized(scheduleLock) {
            running = false
            kickPending = false
            session?.let { s -> s.active = false; handler?.removeCallbacks(s) }
            session = null
            handler = null
        }
        worker?.quitSafely(); worker = null
        synchronized(renderLock) {
            front = null
            lastFrameMs = 0L
            pendingDraws.set(0)
            waitingOnDraw.set(false)
            buffers.fill(null)
            canvases.fill(null)
            glowShaders.clear()
            glowKey = 0
            topFadeShader = null
            botFadeShader = null
            edgeFadeH = -1
            edgeFadeZone = null
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncShown()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        val nowWin = visibility == VISIBLE
        val wasWin = windowVisible
        windowVisible = nowWin
        visible = isShown
        if (!wasWin && nowWin && visible) kick(immediate = false)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        syncShown()
        if (w > 0 && h > 0) kick(immediate = false)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val b = front
        if (b != null) {
            // Night: added to the picture as the streams were; day: laid over it
            layPaint.xfermode = if (day) null else addXfer
            dst.set(0, 0, width, height)
            canvas.drawBitmap(b, null, dst, layPaint)
        }
        pendingDraws.set(0)
        if (waitingOnDraw.getAndSet(false)) kick(immediate = true)
    }

    /** One frame of the streams, in a [w] × [h] picture (always called on the worker thread). */
    private fun render(canvas: Canvas, w: Int, h: Int, nowMs: Long) {
        val pwr = power
        if (pwr <= 0f || w == 0) return
        val n0 = System.nanoTime()
        val dtMs = if (lastFrameMs == 0L) 0L else nowMs - lastFrameMs
        lastFrameMs = nowMs
        val dtSec = dtMs.coerceIn(0L, MAX_DT_MS) / 1000f
        clockSec = (clockSec + dtSec) % TWO_PI_BREATH

        val isDay = day
        val isRhd = rhd
        val isSubtle = subtle
        val curTone = tone
        val isDefrost = defrost
        val showScreen = screen
        val showFace = face
        val showFeet = feet

        val xfer = if (isDay) null else addXfer
        fill.xfermode = xfer
        stroke.xfermode = xfer

        canvas.save()
        canvas.scale(w / CW, h / CH)
        if (isRhd) { canvas.scale(-1f, 1f, CW / 2, 0f) }
        val c = if (isSubtle) when (curTone) {
            app.mg4dash.climate.AirTone.HEAT -> if (isDay) 0xFFD0661C.toInt() else 0xFFFFB066.toInt()
            app.mg4dash.climate.AirTone.COOL -> if (isDay) 0xFF0E7FB8.toInt() else 0xFF74CBFF.toInt()
            else -> colour(curTone, isDay)
        } else colour(curTone, isDay)
        val r = android.graphics.Color.red(c); val g = android.graphics.Color.green(c); val b = android.graphics.Color.blue(c)
        val hr = r + ((255 - r) * .55f).toInt()
        val hg = g + ((255 - g) * .55f).toInt()
        val hb = b + ((255 - b) * .55f).toInt()
        val step = phaseStep(dtMs, pwr)

        // Rebuild static glow shaders only when visual parameters change (saves up to 11 JNI allocations/frame)
        val gKey = (((curTone.ordinal * 31 + (if (isDay) 1 else 0)) * 31 + (if (isSubtle) 1 else 0)) * 31 + (if (isDefrost) 1 else 0)) * 31 + Math.round(pwr * 100f)
        if (gKey != glowKey || glowShaders.isEmpty()) {
            glowKey = gKey
            glowShaders.clear()
            for ((zone, list) in GLOW) {
                val boost = if (zone == "screen") (if (isDefrost) 1.5f else 1.15f) else 1f
                val a0 = (.3f + .7f * pwr) * boost
                val edge = argb(0f, r, g, b)
                val center = argb(min(1f, .40f * a0), r, g, b)
                glowShaders[zone] = list.map { gl ->
                    val cx = gl[0] * K; val cy = gl[1] * K + OY; val rr = gl[2] * K * (1 + .25f * pwr)
                    RadialGradient(cx, cy, rr, center, edge, Shader.TileMode.CLAMP)
                }
            }
        }

        val cols = colsBuf; val whites = whitesBuf; val pos = posBuf; val envs = envBuf
        for (zi in 0 until 3) {
            val k = when (zi) { 0 -> if (showScreen) "screen" else continue; 1 -> if (showFace) "face" else continue; else -> if (showFeet) "feet" else continue }
            val boost = if (k == "screen") (if (isDefrost) 1.5f else 1.15f) else 1f
            val a0 = (.3f + .7f * pwr) * boost
            val breath = .90f + .10f * sin(clockSec * BREATH_RAD_S + if (k == "face") 1f else 0f)
            fill.alpha = (breath * 255f).toInt().coerceIn(0, 255)
            val glows = GLOW.getValue(k)
            val shaders = glowShaders[k]
            for (gi in glows.indices) {
                val gl = glows[gi]
                val cx = gl[0] * K; val cy = gl[1] * K + OY; val rr = gl[2] * K * (1 + .25f * pwr)
                fill.shader = shaders?.getOrNull(gi) ?: RadialGradient(cx, cy, rr, argb(min(1f, .40f * a0), r, g, b), argb(0f, r, g, b), Shader.TileMode.CLAMP)
                canvas.drawRect(cx - rr, cy - rr, cx + rr, cy + rr, fill)
            }
            fill.alpha = 255
            for (l in lines.getValue(k)) {
                val head = advancePhase(l.ph, step, l.v)
                l.ph = head
                for (i in 0..N) {
                    val u = pos[i]; val e = envs[i]
                    val d1 = (((head - u) % 1f) + 1f) % 1f
                    val d2Raw = d1 + l.ph2Off
                    val d2 = if (d2Raw >= 1f) d2Raw - 1f else d2Raw
                    val wv = sampleWave(d1) + .75f * sampleWave(d2)
                    cols[i] = argb(min(1f, e * a0 * (if (isSubtle) .28f + .56f * wv else .08f + .42f * wv)), r, g, b)
                    whites[i] = argb(min(1f, e * a0 * (.03f + .34f * wv)), hr, hg, hb)
                }
                fill.shader = LinearGradient(l.ax, l.ay, l.bx, l.by, cols, pos, Shader.TileMode.CLAMP)
                canvas.drawPath(l.path, fill)
                stroke.shader = LinearGradient(l.ax, l.ay, l.bx, l.by, whites, pos, Shader.TileMode.CLAMP)
                canvas.drawPath(l.core, stroke)
            }
        }
        canvas.restore()

        // Apply cabin vertical edge fade directly on the worker bitmap so AirFlow needs no FadeStage saveLayer per frame
        val fz = fadeZone
        val t0 = fz[0]; val t1 = fz[1]; val b1 = fz[2]; val b0 = fz[3]
        if (edgeFadeH != h || edgeFadeZone !== fz) {
            edgeFadeH = h; edgeFadeZone = fz
            val fh = h.toFloat()
            topFadeShader = if (t1 > t0 && t1 > 0f) LinearGradient(0f, t0 * fh, 0f, t1 * fh, 0, 0xFF000000.toInt(), Shader.TileMode.CLAMP) else null
            botFadeShader = if (b0 > b1 && b1 < 1f) LinearGradient(0f, b1 * fh, 0f, b0 * fh, 0xFF000000.toInt(), 0, Shader.TileMode.CLAMP) else null
        }
        topFadeShader?.let { s ->
            edgeMask.shader = s
            canvas.drawRect(0f, 0f, w.toFloat(), (t1 * h).coerceAtMost(h.toFloat()), edgeMask)
        }
        botFadeShader?.let { s ->
            edgeMask.shader = s
            canvas.drawRect(0f, (b1 * h).coerceAtLeast(0f), w.toFloat(), h.toFloat(), edgeMask)
        }
        edgeMask.shader = null
        // Timing in the log every 30 s (to follow the page's cost on the car)
        drawNs += System.nanoTime() - n0; frames++
        val now = android.os.SystemClock.uptimeMillis()
        if (since == 0L) since = now
        if (now - since > 30_000) { app.mg4dash.system.Log.i("Perf", "airflow ${drawNs / frames / 1000} µs a frame (drawn apart at ${(RES * 100).toInt()} %), ${frames * 1000 / (now - since)} fps"); drawNs = 0; frames = 0; since = now }
    }

    private fun argb(a: Float, r: Int, g: Int, b: Int) = ((a.coerceIn(0f, 1f) * 255).toInt() shl 24) or (r shl 16) or (g shl 8) or b

    companion object {
        /** The streams' colour for [tone]: orange, blue, or neutral (#34: a bluish white, grey in the day). Also the tags'. */
        fun colour(tone: app.mg4dash.climate.AirTone, day: Boolean): Int = when (tone) {
            app.mg4dash.climate.AirTone.NEUTRAL -> if (day) android.graphics.Color.rgb(118, 130, 146) else android.graphics.Color.rgb(214, 228, 244)
            else -> colour(tone == app.mg4dash.climate.AirTone.HEAT, day)
        }

        /** The streams' colour: orange heats, blue cools; deeper in the day. Also the seats' (29/11). */
        fun colour(heat: Boolean, day: Boolean): Int = when {
            day && heat -> android.graphics.Color.rgb(240, 96, 0)
            day -> android.graphics.Color.rgb(0, 128, 230)
            heat -> android.graphics.Color.rgb(255, 140, 36)
            else -> android.graphics.Color.rgb(36, 200, 255)
        }
        const val CW = 1808f
        const val CH = 644f
        const val K = 1808f / 2400f
        const val OY = -20f
        private const val N = 20
        private const val WAVE_LUT_SIZE = 512
        private const val BREATH_RAD_S = 2.4f
        private const val TWO_PI_BREATH = (2.0 * PI / BREATH_RAD_S).toFloat()
        private const val RING_SIZE = 4
        private const val MAX_PENDING_DRAWS = 2
        private const val FRAME_MS = 16L
        private const val MAX_DT_MS = 80L
        private const val DRAW_WAIT_CAP_MS = 250L

        /** Smooth C1-continuous wave (soft leading bell over 0.14 + long trailing fade over 0.36; zero cliff #272). */
        internal fun smoothWave(d: Float): Float {
            val wrapped = ((d % 1f) + 1f) % 1f
            val dist = if (wrapped > .5f) wrapped - 1f else wrapped
            return if (dist < 0f) {
                val x = -dist / .14f
                if (x < 1f) { val c = cos(x * (PI.toFloat() * .5f)); c * c } else 0f
            } else {
                val x = dist / .36f
                if (x < 1f) { val c = cos(x * (PI.toFloat() * .5f)); c * c } else 0f
            }
        }

        private val WAVE_LUT = FloatArray(WAVE_LUT_SIZE + 1) { i ->
            smoothWave(i.toFloat() / WAVE_LUT_SIZE)
        }

        /** Linearly interpolated lookup into [WAVE_LUT] for d in [0, 1). */
        internal fun sampleWave(d: Float): Float {
            val f = d.coerceIn(0f, 1f) * WAVE_LUT_SIZE
            val i = f.toInt().coerceAtMost(WAVE_LUT_SIZE - 1)
            val frac = f - i
            return WAVE_LUT[i] + (WAVE_LUT[i + 1] - WAVE_LUT[i]) * frac
        }

        /** Base phase advance for one frame, clamped so hiccups never teleport waves (#272). */
        internal fun phaseStep(dtMs: Long, power: Float): Float {
            val dtSec = dtMs.coerceIn(0L, MAX_DT_MS) / 1000f
            val sp = .14f + .42f * power.coerceIn(0f, 1f)
            return dtSec * sp
        }

        /** Advances one stream's phase smoothly within [0, 1) without jumps on speed changes (#272). */
        internal fun advancePhase(phase: Float, step: Float, lineSpeed: Float): Float =
            (((phase + step * lineSpeed) % 1f) + 1f) % 1f
        /** The streams' picture against the view's size (half-res silky Style A with bilinear filter: 2.25× faster CPU+GPU for 60 fps #272). */
        @JvmField var RES = .5f
        private val GLOW = mapOf(
            "face" to listOf(floatArrayOf(452f, 612f, 64f), floatArrayOf(1135f, 622f, 54f), floatArrayOf(1300f, 622f, 54f), floatArrayOf(1930f, 632f, 64f)),
            "screen" to listOf(floatArrayOf(760f, 392f, 100f), floatArrayOf(1000f, 388f, 100f), floatArrayOf(1240f, 386f, 100f), floatArrayOf(1480f, 388f, 100f), floatArrayOf(1720f, 392f, 100f)),
            "feet" to listOf(floatArrayOf(812f, 736f, 120f), floatArrayOf(1672f, 716f, 120f)),
        )
    }
}
