package app.mg4dash.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import app.mg4dash.ui.DriftGaugeThemes.FaceFinish
import app.mg4dash.ui.DriftGaugeThemes.FxKind
import app.mg4dash.ui.DriftGaugeThemes.FxLevel
import app.mg4dash.ui.DriftGaugeThemes.NeedleStyle
import app.mg4dash.ui.DriftGaugeThemes.ResolvedTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Procedural face-texture shader cache, deterministic zero-GC ambient FX particle engine,
 * scanline/grid/redline-vignette overlays, additive-feel neon bloom strokes, and custom
 * motorsport needle renderers for [DriftPowerGaugeView].
 *
 * Robolectric & 60fps safe:
 *  - Zero BlurMaskFilter usage (layered translucent shapes & radial gradients only).
 *  - Cached small tile BitmapShaders created lazily once per [FaceFinish].
 *  - Pre-allocated particle pools & scratch geometry (zero per-frame heap allocations).
 *  - Fully deterministic rendering for any fixed `timeMs` so static previews look vibrant.
 */
object DriftGaugeEffects {

    private const val TWO_PI = (PI * 2.0).toFloat()

    // Cached procedural face textures keyed by FaceFinish ordinal.
    private val shaderCache = arrayOfNulls<BitmapShader>(FaceFinish.entries.size)
    private val shaderBuilt = BooleanArray(FaceFinish.entries.size)
    private val shaderLock = Any()

    // Shared zero-GC scratch paints/geometry (main UI thread).
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val texP = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { style = Paint.Style.FILL }
    private val lineP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()
    private val path2 = Path()
    private val clipPath = Path()
    private val tmpRect = RectF()
    private val tmpMatrix = Matrix()

    // Shared ambient FX engine used by drawFaceOverlay; callers may also instantiate their own.
    val defaultFxEngine = DriftFxEngine()

    // Cached ambient radial glow state so we don't recreate RadialGradient when geometry/color match.
    private var lastGlowCx = Float.NaN
    private var lastGlowCy = Float.NaN
    private var lastGlowR = Float.NaN
    private var lastGlowColor = 0
    private var cachedAmbientShader: RadialGradient? = null

    // Cached hub cap specular dome shader.
    private var lastHubR = Float.NaN
    private var lastHubColor = 0
    private var cachedHubShader: RadialGradient? = null

    // Cached top glass sheen gradient.
    private var lastSheenTop = Float.NaN
    private var lastSheenH = Float.NaN
    private var cachedSheenShader: LinearGradient? = null

    // Cached synthwave horizon gradient for RETRO_GRID (shared helper).
    private var lastHorizonY = Float.NaN
    private var lastHorizonSpan = Float.NaN
    private var lastHorizonColor = 0
    private var cachedHorizonShader: LinearGradient? = null

    // ─────────────────────────────────────────────────────────────────────────
    // Procedural Face Finish BitmapShader Cache
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Returns a repeating [BitmapShader] for the given [finish], or `null` for clean glass/OLED
     * finishes (`SMOKED_GLASS`, `OLED_PURE`) so the underlying radial well shines cleanly.
     */
    fun textureShader(finish: FaceFinish): BitmapShader? {
        val idx = finish.ordinal
        if (shaderBuilt[idx]) return shaderCache[idx]
        synchronized(shaderLock) {
            if (shaderBuilt[idx]) return shaderCache[idx]
            val bmp = when (finish) {
                FaceFinish.CARBON_WEAVE -> buildCarbonWeaveTile(64)
                FaceFinish.FORGED_CARBON -> buildForgedCarbonTile(96)
                FaceFinish.BRUSHED_ALLOY -> buildBrushedAlloyTile(96)
                FaceFinish.CRT_GRID -> buildCrtGridTile(32)
                FaceFinish.SMOKED_GLASS, FaceFinish.OLED_PURE -> null
            }
            val shader = bmp?.let {
                BitmapShader(it, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            }
            shaderCache[idx] = shader
            shaderBuilt[idx] = true
            return shader
        }
    }

    /** Crisp 2×2 diagonal twill carbon weave with directional fiber sheen & bevel highlights. */
    private fun buildCarbonWeaveTile(size: Int): Bitmap {
        val px = IntArray(size * size)
        val cell = 8 // 8px per tow -> 32px full 2x2 twill period, tiles cleanly in 64px
        for (y in 0 until size) {
            for (x in 0 until size) {
                val tx = x / cell
                val ty = y / cell
                val lx = x % cell
                val ly = y % cell
                val phase = (tx + ty) and 3
                val warp = phase < 2
                // Normalized position across the tow (0..1)
                val across = if (warp) ly / (cell - 1f) else lx / (cell - 1f)
                val along = if (warp) lx / (cell - 1f) else ly / (cell - 1f)
                // Curved convex crown of carbon bundle + subtle edge trough
                val crown = sin(across * PI).toFloat()
                val microFiber = 0.90f + 0.10f * sin((along * 6f + across * 2f) * PI).toFloat()
                val bevel = if (across < 0.16f || across > 0.84f) 0.58f else 1f
                // Warp tows catch slightly brighter specular sheen than weft tows
                val base = if (warp) 26f + 34f * crown * microFiber else 12f + 21f * crown * microFiber
                val specular = if (warp && across in 0.25f..0.46f) 14f * (1f - abs(along - 0.38f) * 1.4f).coerceAtLeast(0f) else 0f
                val lum = (base * bevel + specular).toInt().coerceIn(8, 86)
                val b = (lum + 5).coerceAtMost(255)
                val g = (lum + 2).coerceAtMost(255)
                px[y * size + x] = Color.argb(145, lum, g, b)
            }
        }
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
    }

    /** Deterministic tileable Voronoi/shard forged carbon flakes in dark graphite tones. */
    private fun buildForgedCarbonTile(size: Int): Bitmap {
        val count = 34
        val sx = FloatArray(count)
        val sy = FloatArray(count)
        val tone = IntArray(count)
        val ang = FloatArray(count)
        for (i in 0 until count) {
            sx[i] = hash01(i * 197 + 13) * size
            sy[i] = hash01(i * 353 + 29) * size
            tone[i] = 16 + (hash01(i * 613 + 7) * 46f).toInt()
            ang[i] = hash01(i * 887 + 41) * TWO_PI
        }
        val px = IntArray(size * size)
        val half = size * 0.5f
        for (y in 0 until size) {
            for (x in 0 until size) {
                var d1 = Float.MAX_VALUE
                var d2 = Float.MAX_VALUE
                var best = 0
                for (i in 0 until count) {
                    var dx = x - sx[i]
                    var dy = y - sy[i]
                    if (dx > half) dx -= size else if (dx < -half) dx += size
                    if (dy > half) dy -= size else if (dy < -half) dy += size
                    // Mild anisotropic stretch gives angular chopped-tow carbon shard feel
                    val ca = cos(ang[i])
                    val sa = sin(ang[i])
                    val rx = dx * ca - dy * sa
                    val ry = (dx * sa + dy * ca) * 1.38f
                    val dist = rx * rx + ry * ry
                    if (dist < d1) {
                        d2 = d1
                        d1 = dist
                        best = i
                    } else if (dist < d2) {
                        d2 = dist
                    }
                }
                val edgeDiff = sqrt(d2) - sqrt(d1)
                val edgeShadow = if (edgeDiff < 1.35f) 0.52f else 1f
                val rimHighlight = if (edgeDiff in 1.35f..2.6f && tone[best] > 42) 12 else 0
                val lum = (tone[best] * edgeShadow + rimHighlight).toInt().coerceIn(8, 88)
                val a = if (lum > 46) 150 else 118
                px[y * size + x] = Color.argb(a, lum, lum + 2, (lum + 6).coerceAtMost(255))
            }
        }
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
    }

    /** Fine anisotropic horizontal brushed titanium/alloy hairlines. */
    private fun buildBrushedAlloyTile(size: Int): Bitmap {
        val px = IntArray(size * size)
        for (y in 0 until size) {
            val rowBase = 24f + hash01(y * 131 + 5) * 24f
            val rowPhase = hash01(y * 271 + 19) * size
            val brightStreak = if (hash01(y * 419 + 3) > 0.86f) 18f else 0f
            val darkStreak = if (hash01(y * 509 + 11) > 0.88f) -10f else 0f
            for (x in 0 until size) {
                val u = ((x + rowPhase) % size) / size
                val wave = sin(u * TWO_PI) * 5f + sin(u * TWO_PI * 3f + y * 0.4f) * 3f
                val grain = (hash01(x * 73 + y * 997) - 0.5f) * 7f
                val lum = (rowBase + brightStreak + darkStreak + wave + grain).toInt().coerceIn(10, 92)
                px[y * size + x] = Color.argb(122, lum, lum + 2, (lum + 5).coerceAtMost(255))
            }
        }
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
    }

    /** Subtle CRT aperture-grille phosphor dot micro-grid texture. */
    private fun buildCrtGridTile(size: Int): Bitmap {
        val px = IntArray(size * size)
        for (y in 0 until size) {
            val scan = y % 4 == 0
            for (x in 0 until size) {
                val triad = x % 3
                val gridLine = (x % 8 == 0) || (y % 8 == 0)
                if (scan) {
                    px[y * size + x] = Color.argb(90, 2, 4, 6)
                } else if (gridLine) {
                    px[y * size + x] = Color.argb(56, 36, 56, 68)
                } else {
                    val r = if (triad == 0) 26 else 6
                    val g = if (triad == 1) 28 else 8
                    val b = if (triad == 2) 32 else 10
                    px[y * size + x] = Color.argb(38, r, g, b)
                }
            }
        }
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Cockpit Face Overlay (Finish + Glow + Scanlines + Grid + FX + Vignette)
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Renders the complete layered cockpit surface treatment clipped to `rect`/`cornerRadius`:
     *  1. Procedural [FaceFinish] texture tile shader.
     *  2. Reactive radial ambient glow inside the well.
     *  3. Subtle micro-grid (`theme.gridAlpha`).
     *  4. Ambient FX engine particles/effects ([DriftFxEngine.draw]).
     *  5. Subtle CRT scanlines (`theme.scanlineAlpha`).
     *  6. Pulsing redline edge vignette (`theme.vignettePulse * redlineAmt`).
     *  7. Curved smoked-glass top specular reflection.
     *
     * Pass `drawFx = false` if the caller prefers to invoke [DriftFxEngine.draw] separately
     * on its own z-layer (e.g., behind ticks or in front of dial well).
     */
    fun drawFaceOverlay(
        canvas: Canvas,
        rect: RectF,
        cornerRadius: Float,
        theme: ResolvedTheme,
        powerFrac: Float,
        redlineAmt: Float,
        timeMs: Long,
        density: Float = 1f,
        drawFx: Boolean = true,
        fxEngine: DriftFxEngine = defaultFxEngine,
    ) {
        if (rect.width() <= 1f || rect.height() <= 1f) return
        val pFrac = powerFrac.coerceIn(0f, 1.35f)
        val rAmt = redlineAmt.coerceIn(0f, 1f)
        val d = density.coerceAtLeast(0.75f)
        val fxScale = fxAlphaScale(theme.fxLevel)

        clipPath.reset()
        clipPath.addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(clipPath)

        // 1. Procedural face finish shader
        val finishShader = textureShader(theme.faceFinish)
        if (finishShader != null) {
            tmpMatrix.reset()
            val scale = when (theme.faceFinish) {
                FaceFinish.CARBON_WEAVE -> 0.85f * d
                FaceFinish.FORGED_CARBON -> 1.0f * d
                FaceFinish.BRUSHED_ALLOY -> 1.0f * d
                FaceFinish.CRT_GRID -> 1.0f * d
                else -> 1.0f * d
            }
            tmpMatrix.setScale(scale, scale)
            finishShader.setLocalMatrix(tmpMatrix)
            texP.shader = finishShader
            texP.alpha = when (theme.faceFinish) {
                FaceFinish.CARBON_WEAVE -> 148
                FaceFinish.FORGED_CARBON -> 165
                FaceFinish.BRUSHED_ALLOY -> 126
                FaceFinish.CRT_GRID -> 132
                else -> 0
            }
            canvas.drawRect(rect, texP)
        }

        // 2. Reactive ambient radial bloom inside the well (kept whisper-subtle on clean OLED/OFF Normal)
        val isMinimalClean = theme.faceFinish == FaceFinish.OLED_PURE &&
            theme.fxLevel == FxLevel.OFF &&
            theme.fxKind == FxKind.NONE &&
            theme.scanlineAlpha <= 0.005f &&
            theme.gridAlpha <= 0.005f
        val cx = rect.centerX()
        val cy = rect.centerY()
        val glowR = max(rect.width(), rect.height()) * 0.68f
        val glowBaseColor = if (rAmt > 0.35f) {
            ColorUtils.blendARGB(theme.wellAmbient, theme.redline, (rAmt - 0.35f) * 0.85f)
        } else {
            theme.wellAmbient
        }
        val bloom = (0.65f + 0.35f * theme.bloomStrength).coerceIn(0.4f, 1.45f)
        val glowAlpha = if (isMinimalClean) {
            ((22f + 22f * pFrac) * bloom).toInt().coerceIn(0, 62)
        } else {
            ((44f + 42f * pFrac + 48f * rAmt) * bloom).toInt().coerceIn(0, 145)
        }
        if (glowAlpha > 2) {
            if (cachedAmbientShader == null || lastGlowCx != cx || lastGlowCy != cy ||
                lastGlowR != glowR || lastGlowColor != glowBaseColor
            ) {
                lastGlowCx = cx
                lastGlowCy = cy
                lastGlowR = glowR
                lastGlowColor = glowBaseColor
                cachedAmbientShader = RadialGradient(
                    cx, cy, glowR,
                    intArrayOf(
                        ColorUtils.setAlphaComponent(glowBaseColor, 170),
                        ColorUtils.setAlphaComponent(glowBaseColor, 58),
                        Color.TRANSPARENT,
                    ),
                    floatArrayOf(0f, 0.52f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            fillP.shader = cachedAmbientShader
            fillP.alpha = glowAlpha
            canvas.drawRect(rect, fillP)
            fillP.shader = null
            fillP.alpha = 255
        }

        // 3. Subtle technical cockpit grid
        if (theme.gridAlpha > 0.005f) {
            val gridA = (theme.gridAlpha * 255f * (0.72f + 0.28f * fxScale)).toInt().coerceIn(0, 130)
            if (gridA > 2) {
                lineP.color = ColorUtils.setAlphaComponent(theme.accent, gridA)
                lineP.strokeWidth = max(0.75f, 0.8f * d)
                val step = max(14f, 24f * d)
                var gx = rect.left + step
                while (gx < rect.right) {
                    canvas.drawLine(gx, rect.top, gx, rect.bottom, lineP)
                    gx += step
                }
                var gy = rect.top + step
                while (gy < rect.bottom) {
                    canvas.drawLine(rect.left, gy, rect.right, gy, lineP)
                    gy += step
                }
            }
        }

        // 4. Ambient arcade/drift FX particle layer
        if (drawFx && theme.fxLevel != FxLevel.OFF && theme.fxKind != FxKind.NONE) {
            fxEngine.draw(canvas, rect, theme, pFrac, rAmt, timeMs, d)
        }

        // 5. Subtle CRT scanlines
        if (theme.scanlineAlpha > 0.005f) {
            val scanA = (theme.scanlineAlpha * 255f).toInt().coerceIn(0, 110)
            if (scanA > 2) {
                lineP.color = Color.argb(scanA, 0, 0, 0)
                val step = max(3f, 3.2f * d)
                lineP.strokeWidth = max(1f, 1.25f * d)
                var sy = rect.top + step * 0.5f
                while (sy < rect.bottom) {
                    canvas.drawLine(rect.left, sy, rect.right, sy, lineP)
                    sy += step
                }
            }
        }

        // 6. Pulsing redline edge vignette
        if (theme.vignettePulse > 0.005f && rAmt > 0.01f) {
            val pulse = 0.62f + 0.38f * sin(timeMs * 0.0115f)
            val intensity = (theme.vignettePulse * rAmt * pulse).coerceIn(0f, 1f)
            val baseA = (intensity * 165f).toInt().coerceIn(0, 190)
            if (baseA > 2) {
                strokeP.strokeCap = Paint.Cap.ROUND
                strokeP.strokeJoin = Paint.Join.ROUND
                // 3 nested translucent border passes produce a buttery additive redline glow
                strokeP.strokeWidth = 22f * d
                strokeP.color = ColorUtils.setAlphaComponent(theme.redline, (baseA * 0.24f).toInt())
                canvas.drawRoundRect(rect, cornerRadius, cornerRadius, strokeP)
                strokeP.strokeWidth = 10f * d
                strokeP.color = ColorUtils.setAlphaComponent(theme.redline, (baseA * 0.44f).toInt())
                canvas.drawRoundRect(rect, cornerRadius, cornerRadius, strokeP)
                strokeP.strokeWidth = 3f * d
                strokeP.color = ColorUtils.setAlphaComponent(
                    ColorUtils.blendARGB(theme.redline, Color.WHITE, 0.28f),
                    (baseA * 0.80f).toInt(),
                )
                canvas.drawRoundRect(rect, cornerRadius, cornerRadius, strokeP)
            }
        }

        // 7. Crisp curved smoked-glass upper sheen (very subtle on OLED_PURE)
        val sheenH = rect.height() * 0.38f
        if (cachedSheenShader == null || lastSheenTop != rect.top || lastSheenH != sheenH) {
            lastSheenTop = rect.top
            lastSheenH = sheenH
            cachedSheenShader = LinearGradient(
                0f, rect.top, 0f, rect.top + sheenH,
                Color.argb(30, 255, 255, 255),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
        }
        fillP.shader = cachedSheenShader
        fillP.alpha = when {
            isMinimalClean -> 85
            theme.faceFinish == FaceFinish.OLED_PURE -> 120
            else -> 255
        }
        tmpRect.set(rect.left, rect.top, rect.right, rect.top + sheenH)
        canvas.drawRect(tmpRect, fillP)
        fillP.shader = null
        fillP.alpha = 255

        canvas.restoreToCount(save)
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Multi-Pass Additive-Feel Neon Bloom Helpers (Robolectric-Safe)
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Draws a crisp neon arc wrapped in 3 layered translucent halo strokes behind the core.
     * Scales smoothly with [bloomStrength] and [fxLevel].
     */
    fun drawBloomArc(
        canvas: Canvas,
        oval: RectF,
        startAngle: Float,
        sweepAngle: Float,
        strokeWidth: Float,
        color: Int,
        bloomStrength: Float = 0.85f,
        fxLevel: FxLevel = FxLevel.ARCADE_MAX,
        strokeCap: Paint.Cap = Paint.Cap.BUTT,
    ) {
        if (abs(sweepAngle) < 0.05f || strokeWidth <= 0f) return
        strokeP.strokeCap = strokeCap
        val bloomMult = when (fxLevel) {
            FxLevel.OFF -> 0f
            FxLevel.SUBTLE -> bloomStrength.coerceIn(0f, 1.5f) * 0.45f
            FxLevel.ARCADE_MAX -> bloomStrength.coerceIn(0f, 1.5f)
        }
        if (bloomMult > 0.04f) {
            // Outer soft haze
            strokeP.strokeWidth = strokeWidth * (2.65f + bloomMult * 0.35f)
            strokeP.color = ColorUtils.setAlphaComponent(color, (26f * bloomMult).toInt().coerceIn(0, 75))
            canvas.drawArc(oval, startAngle, sweepAngle, false, strokeP)

            // Mid neon halo
            strokeP.strokeWidth = strokeWidth * (1.75f + bloomMult * 0.18f)
            strokeP.color = ColorUtils.setAlphaComponent(color, (56f * bloomMult).toInt().coerceIn(0, 125))
            canvas.drawArc(oval, startAngle, sweepAngle, false, strokeP)

            // Tight bright corona
            strokeP.strokeWidth = strokeWidth * 1.24f
            strokeP.color = ColorUtils.setAlphaComponent(color, (96f * bloomMult).toInt().coerceIn(0, 175))
            canvas.drawArc(oval, startAngle, sweepAngle, false, strokeP)
        }
        // Crisp primary arc core
        strokeP.strokeWidth = strokeWidth
        strokeP.color = color
        canvas.drawArc(oval, startAngle, sweepAngle, false, strokeP)

        // Inner hot specular filament for unmistakable arcade neon tube glow
        if (bloomMult > 0.55f && strokeWidth >= 2.2f) {
            strokeP.strokeWidth = (strokeWidth * 0.32f).coerceAtLeast(1f)
            strokeP.color = ColorUtils.setAlphaComponent(
                ColorUtils.blendARGB(color, Color.WHITE, 0.58f),
                (115f * (bloomMult - 0.3f)).toInt().coerceIn(0, 195),
            )
            canvas.drawArc(oval, startAngle, sweepAngle, false, strokeP)
        }
    }

    /** Multi-pass glowing line segment (handy for LED tach bars, tick flares, and accents). */
    fun drawBloomLine(
        canvas: Canvas,
        x1: Float, y1: Float, x2: Float, y2: Float,
        strokeWidth: Float,
        color: Int,
        bloomStrength: Float = 0.85f,
        fxLevel: FxLevel = FxLevel.ARCADE_MAX,
        strokeCap: Paint.Cap = Paint.Cap.ROUND,
    ) {
        strokeP.strokeCap = strokeCap
        val bloomMult = when (fxLevel) {
            FxLevel.OFF -> 0f
            FxLevel.SUBTLE -> bloomStrength.coerceIn(0f, 1.5f) * 0.45f
            FxLevel.ARCADE_MAX -> bloomStrength.coerceIn(0f, 1.5f)
        }
        if (bloomMult > 0.04f) {
            strokeP.strokeWidth = strokeWidth * 2.8f
            strokeP.color = ColorUtils.setAlphaComponent(color, (28f * bloomMult).toInt().coerceIn(0, 80))
            canvas.drawLine(x1, y1, x2, y2, strokeP)

            strokeP.strokeWidth = strokeWidth * 1.7f
            strokeP.color = ColorUtils.setAlphaComponent(color, (68f * bloomMult).toInt().coerceIn(0, 140))
            canvas.drawLine(x1, y1, x2, y2, strokeP)
        }
        strokeP.strokeWidth = strokeWidth
        strokeP.color = color
        canvas.drawLine(x1, y1, x2, y2, strokeP)
    }

    /** Multi-pass glowing rounded rectangle (handy for LED tach segments & active chips). */
    fun drawBloomRoundRect(
        canvas: Canvas,
        oval: RectF,
        cornerRadius: Float,
        color: Int,
        bloomStrength: Float = 0.85f,
        fxLevel: FxLevel = FxLevel.ARCADE_MAX,
    ) {
        val bloomMult = when (fxLevel) {
            FxLevel.OFF -> 0f
            FxLevel.SUBTLE -> bloomStrength.coerceIn(0f, 1.5f) * 0.45f
            FxLevel.ARCADE_MAX -> bloomStrength.coerceIn(0f, 1.5f)
        }
        if (bloomMult > 0.04f) {
            val expandOuter = max(2f, cornerRadius * 0.7f + 2.5f)
            tmpRect.set(oval.left - expandOuter, oval.top - expandOuter, oval.right + expandOuter, oval.bottom + expandOuter)
            fillP.shader = null
            fillP.color = ColorUtils.setAlphaComponent(color, (36f * bloomMult).toInt().coerceIn(0, 86))
            canvas.drawRoundRect(tmpRect, cornerRadius + expandOuter * 0.5f, cornerRadius + expandOuter * 0.5f, fillP)

            val expandInner = max(1f, cornerRadius * 0.35f + 1f)
            tmpRect.set(oval.left - expandInner, oval.top - expandInner, oval.right + expandInner, oval.bottom + expandInner)
            fillP.color = ColorUtils.setAlphaComponent(color, (82f * bloomMult).toInt().coerceIn(0, 145))
            canvas.drawRoundRect(tmpRect, cornerRadius + expandInner * 0.5f, cornerRadius + expandInner * 0.5f, fillP)
        }
        fillP.shader = null
        fillP.color = color
        canvas.drawRoundRect(oval, cornerRadius, cornerRadius, fillP)
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Custom Motorsport Needle Geometry Renderers (All 5 NeedleStyles)
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Draws a full center-pivoting motorsport needle extending from `-tailR` to `+outerR`
     * at angle [angleRad] (standard Canvas screen radians: `0 = right`, `PI/2 = down`).
     */
    fun drawNeedle(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        outerR: Float,
        tailR: Float,
        angleRad: Float,
        coreColor: Int,
        glowColor: Int,
        style: NeedleStyle,
        density: Float = 1f,
    ) {
        drawNeedleSpan(canvas, cx, cy, startR = -tailR.coerceAtLeast(0f), endR = outerR, angleRad, coreColor, glowColor, style, density, isRim = false)
    }

    /**
     * Draws a rim-floating motorsport needle from [innerR] to [outerR] so the center digital
     * hero readout remains 100% unobstructed while showcasing the full custom [style] silhouette!
     */
    fun drawRimNeedle(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        innerR: Float,
        outerR: Float,
        angleRad: Float,
        coreColor: Int,
        glowColor: Int,
        style: NeedleStyle,
        density: Float = 1f,
    ) {
        drawNeedleSpan(canvas, cx, cy, startR = innerR, endR = outerR, angleRad, coreColor, glowColor, style, density, isRim = true)
    }

    private fun drawNeedleSpan(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        startR: Float,
        endR: Float,
        angleRad: Float,
        coreColor: Int,
        glowColor: Int,
        style: NeedleStyle,
        density: Float,
        isRim: Boolean,
    ) {
        val d = density.coerceAtLeast(0.75f)
        val deg = Math.toDegrees(angleRad.toDouble()).toFloat()
        val hotCore = ColorUtils.blendARGB(coreColor, Color.WHITE, 0.55f)
        val save = canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(deg)

        val len = (endR - startR).coerceAtLeast(4f)
        when (style) {
            NeedleStyle.CLASSIC_TAPER -> drawClassicTaper(canvas, startR, endR, len, d, coreColor, glowColor, hotCore, isRim)
            NeedleStyle.KATANA_BLADE -> drawKatanaBlade(canvas, startR, endR, len, d, coreColor, glowColor, hotCore, isRim)
            NeedleStyle.LASER_HALO -> drawLaserHalo(canvas, startR, endR, len, d, coreColor, glowColor, hotCore)
            NeedleStyle.SPLIT_HOLLOW -> drawSplitHollow(canvas, startR, endR, len, d, coreColor, glowColor, hotCore, isRim)
            NeedleStyle.TWIN_ARROW -> drawTwinArrow(canvas, startR, endR, len, d, coreColor, glowColor, hotCore, isRim)
        }

        canvas.restoreToCount(save)
    }

    private fun drawClassicTaper(
        c: Canvas, startR: Float, endR: Float, len: Float, d: Float,
        coreColor: Int, glowColor: Int, hotCore: Int, isRim: Boolean,
    ) {
        val baseHalf = (if (isRim) 4.4f else 4.8f) * d
        val tipHalf = 0.7f * d

        // Multi-pass soft neon shadow/halo
        path.reset()
        path.moveTo(startR, -baseHalf)
        path.lineTo(endR, -tipHalf)
        path.lineTo(endR + 1.2f * d, 0f)
        path.lineTo(endR, tipHalf)
        path.lineTo(startR, baseHalf)
        path.close()

        strokeP.strokeJoin = Paint.Join.ROUND
        strokeP.strokeCap = Paint.Cap.ROUND
        strokeP.strokeWidth = 9.5f * d
        strokeP.color = ColorUtils.setAlphaComponent(glowColor, 46)
        c.drawPath(path, strokeP)
        strokeP.strokeWidth = 4.6f * d
        strokeP.color = ColorUtils.setAlphaComponent(glowColor, 108)
        c.drawPath(path, strokeP)

        // Primary needle body
        fillP.shader = null
        fillP.color = coreColor
        c.drawPath(path, fillP)

        // Subtle beveled lower dark flank for crisp 3D Defi realism
        path2.reset()
        path2.moveTo(startR, 0f)
        path2.lineTo(endR + 1.2f * d, 0f)
        path2.lineTo(endR, tipHalf)
        path2.lineTo(startR, baseHalf)
        path2.close()
        fillP.color = Color.argb(56, 0, 0, 0)
        c.drawPath(path2, fillP)

        // Glowing luminous spine
        strokeP.strokeWidth = 1.65f * d
        strokeP.color = hotCore
        c.drawLine(startR + len * 0.08f, 0f, endR, 0f, strokeP)

        // Crisp illuminated tip bead
        fillP.color = Color.WHITE
        c.drawCircle(endR, 0f, 1.45f * d, fillP)
    }

    private fun drawKatanaBlade(
        c: Canvas, startR: Float, endR: Float, len: Float, d: Float,
        coreColor: Int, glowColor: Int, hotCore: Int, isRim: Boolean,
    ) {
        val spineY = -(if (isRim) 2.2f else 2.6f) * d
        val bellyY = (if (isRim) 5.2f else 5.8f) * d
        val kissakiX = endR - len * 0.22f

        // Swept single-bevel Japanese katana silhouette
        path.reset()
        path.moveTo(startR, spineY)
        path.lineTo(endR - len * 0.08f, spineY * 0.45f)
        path.lineTo(endR + 2.2f * d, -spineY * 0.25f) // sharp swept tip (kissaki)
        path.lineTo(kissakiX, bellyY * 0.72f)
        path.quadTo(startR + len * 0.35f, bellyY, startR + len * 0.08f, bellyY * 0.78f)
        path.lineTo(startR, 0f)
        path.close()

        // Outer neon hamon glow along blade
        strokeP.strokeJoin = Paint.Join.ROUND
        strokeP.strokeWidth = 9.0f * d
        strokeP.color = ColorUtils.setAlphaComponent(glowColor, 44)
        c.drawPath(path, strokeP)
        strokeP.strokeWidth = 4.2f * d
        strokeP.color = ColorUtils.setAlphaComponent(glowColor, 102)
        c.drawPath(path, strokeP)

        // Dark brushed steel mune/body
        fillP.shader = null
        fillP.color = ColorUtils.blendARGB(coreColor, Color.rgb(18, 22, 28), 0.52f)
        c.drawPath(path, fillP)

        // Luminous razor cutting edge (ha)
        path2.reset()
        path2.moveTo(startR + len * 0.08f, bellyY * 0.78f)
        path2.quadTo(startR + len * 0.35f, bellyY, kissakiX, bellyY * 0.72f)
        path2.lineTo(endR + 2.2f * d, -spineY * 0.25f)
        strokeP.strokeCap = Paint.Cap.ROUND
        strokeP.strokeWidth = 2.4f * d
        strokeP.color = coreColor
        c.drawPath(path2, strokeP)
        strokeP.strokeWidth = 1.15f * d
        strokeP.color = ColorUtils.blendARGB(hotCore, Color.WHITE, 0.45f)
        c.drawPath(path2, strokeP)

        // Subtle tsuba guard tick near base
        if (!isRim) {
            strokeP.strokeWidth = 2.4f * d
            strokeP.color = hotCore
            c.drawLine(startR + len * 0.16f, spineY * 1.4f, startR + len * 0.16f, bellyY * 1.05f, strokeP)
        }
        // Tip flash glint
        fillP.color = Color.WHITE
        c.drawCircle(endR + 1.8f * d, -spineY * 0.22f, 1.35f * d, fillP)
    }

    private fun drawLaserHalo(
        c: Canvas, startR: Float, endR: Float, len: Float, d: Float,
        coreColor: Int, glowColor: Int, hotCore: Int,
    ) {
        strokeP.strokeCap = Paint.Cap.ROUND
        // 4-pass incandescent plasma beam bloom
        strokeP.strokeWidth = 15f * d
        strokeP.color = ColorUtils.setAlphaComponent(glowColor, 26)
        c.drawLine(startR, 0f, endR, 0f, strokeP)

        strokeP.strokeWidth = 9.0f * d
        strokeP.color = ColorUtils.setAlphaComponent(glowColor, 58)
        c.drawLine(startR, 0f, endR, 0f, strokeP)

        strokeP.strokeWidth = 4.6f * d
        strokeP.color = ColorUtils.setAlphaComponent(coreColor, 145)
        c.drawLine(startR, 0f, endR, 0f, strokeP)

        strokeP.strokeWidth = 2.1f * d
        strokeP.color = hotCore
        c.drawLine(startR, 0f, endR + 1f * d, 0f, strokeP)

        strokeP.strokeWidth = 1.05f * d
        strokeP.color = Color.WHITE
        c.drawLine(startR + len * 0.04f, 0f, endR + 1.2f * d, 0f, strokeP)

        // Diamond laser focus flare at the tip
        val flare = 5.4f * d
        fillP.shader = null
        fillP.color = ColorUtils.setAlphaComponent(glowColor, 95)
        c.drawCircle(endR, 0f, flare * 1.15f, fillP)
        strokeP.strokeWidth = 1.2f * d
        strokeP.color = Color.WHITE
        c.drawLine(endR, -flare, endR, flare, strokeP)
        c.drawLine(endR - flare * 0.65f, 0f, endR + flare * 0.85f, 0f, strokeP)
        fillP.color = Color.WHITE
        c.drawCircle(endR, 0f, 1.8f * d, fillP)
    }

    private fun drawSplitHollow(
        c: Canvas, startR: Float, endR: Float, len: Float, d: Float,
        coreColor: Int, glowColor: Int, hotCore: Int, isRim: Boolean,
    ) {
        val outerHalf = (if (isRim) 4.8f else 5.4f) * d
        val innerHalf = (if (isRim) 2.2f else 2.5f) * d
        val convergeX = endR - len * 0.16f

        // Soft glowing core slot aura
        strokeP.strokeCap = Paint.Cap.ROUND
        strokeP.strokeWidth = 7.5f * d
        strokeP.color = ColorUtils.setAlphaComponent(glowColor, 44)
        c.drawLine(startR, 0f, endR, 0f, strokeP)

        // Top rail
        path.reset()
        path.moveTo(startR, -outerHalf)
        path.lineTo(convergeX, -innerHalf * 0.92f)
        path.lineTo(endR + 1.5f * d, 0f)
        path.lineTo(convergeX, -innerHalf * 0.25f)
        path.lineTo(startR, -innerHalf)
        path.close()

        // Bottom rail
        path2.reset()
        path2.moveTo(startR, outerHalf)
        path2.lineTo(convergeX, innerHalf * 0.92f)
        path2.lineTo(endR + 1.5f * d, 0f)
        path2.lineTo(convergeX, innerHalf * 0.25f)
        path2.lineTo(startR, innerHalf)
        path2.close()

        // Outer neon stroke around both twin rails
        strokeP.strokeJoin = Paint.Join.ROUND
        strokeP.strokeWidth = 3.2f * d
        strokeP.color = ColorUtils.setAlphaComponent(glowColor, 92)
        c.drawPath(path, strokeP)
        c.drawPath(path2, strokeP)

        fillP.shader = null
        fillP.color = coreColor
        c.drawPath(path, fillP)
        c.drawPath(path2, fillP)

        // Subtle glowing hollow core slot line
        strokeP.strokeWidth = 1.4f * d
        strokeP.color = ColorUtils.setAlphaComponent(hotCore, 210)
        c.drawLine(startR + len * 0.08f, 0f, convergeX, 0f, strokeP)

        // Bright nose bridge
        fillP.color = Color.WHITE
        c.drawCircle(endR + 1.2f * d, 0f, 1.5f * d, fillP)
    }

    private fun drawTwinArrow(
        c: Canvas, startR: Float, endR: Float, len: Float, d: Float,
        coreColor: Int, glowColor: Int, hotCore: Int, isRim: Boolean,
    ) {
        val wingHalf = (if (isRim) 6.4f else 7.2f) * d
        val shaftHalf = (if (isRim) 2.2f else 2.5f) * d
        val headBack = endR - len * 0.42f
        val notchX = headBack + len * 0.14f

        // Forward-swept aggressive dart/chevron arrowhead
        path.reset()
        path.moveTo(endR + 2f * d, 0f)
        path.lineTo(headBack, -wingHalf)
        path.lineTo(notchX, -shaftHalf)
        path.lineTo(startR, -shaftHalf * 0.85f)
        path.lineTo(startR + len * 0.08f, 0f)
        path.lineTo(startR, shaftHalf * 0.85f)
        path.lineTo(notchX, shaftHalf)
        path.lineTo(headBack, wingHalf)
        path.close()

        // Glow halo
        strokeP.strokeJoin = Paint.Join.MITER
        strokeP.strokeWidth = 8.5f * d
        strokeP.color = ColorUtils.setAlphaComponent(glowColor, 46)
        c.drawPath(path, strokeP)
        strokeP.strokeWidth = 4.0f * d
        strokeP.color = ColorUtils.setAlphaComponent(glowColor, 112)
        c.drawPath(path, strokeP)

        fillP.shader = null
        fillP.color = coreColor
        c.drawPath(path, fillP)

        // Inner rear stabilizer chevron (second arrow echo!)
        val tailFinX = startR + len * 0.24f
        path2.reset()
        path2.moveTo(tailFinX + 4f * d, 0f)
        path2.lineTo(tailFinX - 4f * d, -wingHalf * 0.72f)
        path2.lineTo(tailFinX - 1f * d, 0f)
        path2.lineTo(tailFinX - 4f * d, wingHalf * 0.72f)
        path2.close()
        fillP.color = ColorUtils.setAlphaComponent(hotCore, 200)
        c.drawPath(path2, fillP)

        // Glowing spine vein
        strokeP.strokeCap = Paint.Cap.ROUND
        strokeP.strokeWidth = 1.6f * d
        strokeP.color = hotCore
        c.drawLine(startR + len * 0.14f, 0f, endR + 0.5f * d, 0f, strokeP)

        fillP.color = Color.WHITE
        c.drawCircle(endR + 1.5f * d, 0f, 1.35f * d, fillP)
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Themed Motorsport Center Hub Cap
    // ─────────────────────────────────────────────────────────────────────────

    /** Draws a layered machined motorsport center cap with neon ring & specular dome. */
    fun drawHubCap(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        accentColor: Int,
        bezelColor: Int,
        innerColor: Int,
        density: Float = 1f,
    ) {
        if (radius <= 0.5f) return
        val d = density.coerceAtLeast(0.75f)

        // Contact drop shadow
        fillP.shader = null
        fillP.color = Color.argb(120, 0, 0, 0)
        canvas.drawCircle(cx, cy + 1.5f * d, radius * 1.18f, fillP)

        // Outer neon aura ring
        strokeP.strokeWidth = 3.2f * d
        strokeP.color = ColorUtils.setAlphaComponent(accentColor, 62)
        canvas.drawCircle(cx, cy, radius * 1.05f, strokeP)

        // Outer machined bezel ring
        fillP.color = bezelColor
        canvas.drawCircle(cx, cy, radius, fillP)

        // Inner dark anodized recess
        fillP.color = innerColor
        canvas.drawCircle(cx, cy, radius * 0.76f, fillP)

        // Subtle radial dome highlight
        if (cachedHubShader == null || lastHubR != radius || lastHubColor != accentColor) {
            lastHubR = radius
            lastHubColor = accentColor
            cachedHubShader = RadialGradient(
                -radius * 0.25f, -radius * 0.28f, radius * 0.9f,
                intArrayOf(
                    Color.argb(88, 255, 255, 255),
                    ColorUtils.setAlphaComponent(accentColor, 34),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        val save = canvas.save()
        canvas.translate(cx, cy)
        fillP.shader = cachedHubShader
        canvas.drawCircle(0f, 0f, radius * 0.74f, fillP)
        fillP.shader = null
        canvas.restoreToCount(save)

        // Crisp glowing accent ring
        strokeP.strokeWidth = max(1.1f, 1.35f * d)
        strokeP.color = ColorUtils.setAlphaComponent(accentColor, 220)
        canvas.drawCircle(cx, cy, radius * 0.76f, strokeP)

        // Hot center pin dot
        fillP.color = ColorUtils.blendARGB(accentColor, Color.WHITE, 0.52f)
        canvas.drawCircle(cx, cy, max(1.6f, radius * 0.24f), fillP)
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Deterministic Utils
    // ─────────────────────────────────────────────────────────────────────────

    internal fun fxAlphaScale(level: FxLevel): Float = when (level) {
        FxLevel.OFF -> 0f
        FxLevel.SUBTLE -> 0.38f
        FxLevel.ARCADE_MAX -> 1.0f
    }

    internal fun hash01(seed: Int): Float {
        var h = seed
        h = (h xor 61) xor (h ushr 16)
        h += (h shl 3)
        h = h xor (h ushr 4)
        h *= 0x27d4eb2d
        h = h xor (h ushr 15)
        return (h and 0x7FFFFFFF).toFloat() / 2147483647f
    }

    internal fun getHorizonShader(horizonY: Float, span: Float, color: Int): LinearGradient {
        if (cachedHorizonShader == null || lastHorizonY != horizonY || lastHorizonSpan != span || lastHorizonColor != color) {
            lastHorizonY = horizonY
            lastHorizonSpan = span
            lastHorizonColor = color
            cachedHorizonShader = LinearGradient(
                0f, horizonY - span, 0f, horizonY + span * 1.4f,
                intArrayOf(
                    Color.TRANSPARENT,
                    ColorUtils.setAlphaComponent(color, 150),
                    ColorUtils.setAlphaComponent(color, 44),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 0.42f, 0.72f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        return cachedHorizonShader!!
    }
}

/**
 * Lightweight, zero-GC, deterministically seeded particle & ambient theater engine supporting
 * all 6 [FxKind] modes across all 3 [FxLevel] intensities.
 *
 * All particle slots are pre-allocated once (size [POOL_SIZE] = 36). Calling [draw] with any
 * fixed `timeMs` produces a richly composed, animated-mid-flight frame immediately (ideal for
 * Robolectric previews and live 60fps animation alike).
 */
class DriftFxEngine {

    companion object {
        const val POOL_SIZE = 36
        private const val TWO_PI = (PI * 2.0).toFloat()
    }

    // Pre-allocated deterministic seed arrays (zero per-frame allocations).
    private val seedX = FloatArray(POOL_SIZE)
    private val seedY = FloatArray(POOL_SIZE)
    private val seedSpeed = FloatArray(POOL_SIZE)
    private val seedSize = FloatArray(POOL_SIZE)
    private val seedPhase = FloatArray(POOL_SIZE)
    private val seedVariant = FloatArray(POOL_SIZE)

    // Instance paints so tests/views never allocate during draw.
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    init {
        for (i in 0 until POOL_SIZE) {
            seedX[i] = DriftGaugeEffects.hash01(i * 157 + 11)
            seedY[i] = DriftGaugeEffects.hash01(i * 293 + 37)
            seedSpeed[i] = 0.45f + DriftGaugeEffects.hash01(i * 467 + 53) * 0.95f
            seedSize[i] = 0.55f + DriftGaugeEffects.hash01(i * 641 + 79) * 0.90f
            seedPhase[i] = DriftGaugeEffects.hash01(i * 829 + 101) * TWO_PI
            seedVariant[i] = DriftGaugeEffects.hash01(i * 1013 + 127)
        }
    }

    /** Returns the active particle count for a given [FxLevel] (always within `0..POOL_SIZE`). */
    fun activeCount(level: FxLevel): Int = when (level) {
        FxLevel.OFF -> 0
        FxLevel.SUBTLE -> (POOL_SIZE * 0.44f).toInt().coerceIn(1, POOL_SIZE)
        FxLevel.ARCADE_MAX -> POOL_SIZE
    }

    /** Renders ambient FX for [theme] inside [bounds]. Returns immediately if `OFF` or `NONE`. */
    fun draw(
        canvas: Canvas,
        bounds: RectF,
        theme: ResolvedTheme,
        powerFrac: Float,
        redlineAmt: Float,
        timeMs: Long,
        density: Float = 1f,
    ) {
        if (theme.fxLevel == FxLevel.OFF || theme.fxKind == FxKind.NONE) return
        val w = bounds.width()
        val h = bounds.height()
        if (w <= 2f || h <= 2f) return

        val d = density.coerceAtLeast(0.75f)
        val alphaMult = DriftGaugeEffects.fxAlphaScale(theme.fxLevel) *
            (0.75f + 0.25f * theme.bloomStrength).coerceIn(0.6f, 1.35f)
        val count = activeCount(theme.fxLevel)
        // Use a non-zero phase offset when timeMs == 0 so static previews look rich and mid-motion.
        val t = (timeMs * 0.001f) + 7.35f
        val pFrac = powerFrac.coerceIn(0f, 1.35f)
        val rAmt = redlineAmt.coerceIn(0f, 1f)

        when (theme.fxKind) {
            FxKind.NONE -> Unit
            FxKind.FROST -> drawFrost(canvas, bounds, w, h, t, count, alphaMult, d, theme)
            FxKind.BIO_ORBS -> drawBioOrbs(canvas, bounds, w, h, t, count, alphaMult, d, theme)
            FxKind.EMBERS -> drawEmbers(canvas, bounds, w, h, t, count, alphaMult, d, pFrac, rAmt, theme)
            FxKind.SPEED_LINES -> drawSpeedLines(canvas, bounds, w, h, t, count, alphaMult, d, pFrac, theme)
            FxKind.RETRO_GRID -> drawRetroGrid(canvas, bounds, w, h, t, count, alphaMult, d, pFrac, theme)
        }
    }

    // 1. FROST: Crystalline 6-point drifting snow/ice sparkles
    private fun drawFrost(
        c: Canvas, b: RectF, w: Float, h: Float, t: Float,
        count: Int, alphaMult: Float, d: Float, theme: ResolvedTheme,
    ) {
        val ice = ColorUtils.blendARGB(theme.accent, Color.WHITE, 0.52f)
        strokeP.strokeCap = Paint.Cap.ROUND
        for (i in 0 until count) {
            val sp = seedSpeed[i]
            val py = b.top + wrap01(seedY[i] + t * 0.048f * sp) * h
            val drift = sin(t * 0.7f * sp + seedPhase[i]) * 18f * d
            val px = b.left + wrap01(seedX[i] + t * 0.018f * sp) * w + drift
            val twinkle = 0.45f + 0.55f * sin(t * 2.4f + seedPhase[i] * 2f)
            val a = (155f * twinkle * alphaMult).toInt().coerceIn(0, 220)
            if (a < 8) continue
            val rad = (2.6f + 3.8f * seedSize[i]) * d

            // Soft arctic halo
            fillP.color = ColorUtils.setAlphaComponent(theme.accent, (a * 0.28f).toInt())
            c.drawCircle(px, py, rad * 1.9f, fillP)

            if (seedVariant[i] > 0.35f) {
                // 6-point ice crystal star
                val rot = t * 0.45f * sp + seedPhase[i]
                strokeP.strokeWidth = max(0.9f, 1.05f * d)
                strokeP.color = ColorUtils.setAlphaComponent(ice, a)
                for (arm in 0 until 3) {
                    val ang = rot + arm * (PI.toFloat() / 3f)
                    val dx = cos(ang) * rad
                    val dy = sin(ang) * rad
                    c.drawLine(px - dx, py - dy, px + dx, py + dy, strokeP)
                }
                fillP.color = ColorUtils.setAlphaComponent(Color.WHITE, (a * 0.9f).toInt())
                c.drawCircle(px, py, 1.0f * d, fillP)
            } else {
                fillP.color = ColorUtils.setAlphaComponent(Color.WHITE, (a * 0.85f).toInt())
                c.drawCircle(px, py, rad * 0.48f, fillP)
            }
        }
    }

    // 2. BIO_ORBS: Rising translucent glowing energy bubbles
    private fun drawBioOrbs(
        c: Canvas, b: RectF, w: Float, h: Float, t: Float,
        count: Int, alphaMult: Float, d: Float, theme: ResolvedTheme,
    ) {
        val orbMax = min(count, 26)
        val mint = ColorUtils.blendARGB(theme.accent, Color.WHITE, 0.36f)
        for (i in 0 until orbMax) {
            val sp = seedSpeed[i]
            val progress = wrap01(seedY[i] - t * 0.055f * sp)
            val py = b.top + progress * h
            val px = b.left + seedX[i] * w + sin(t * 0.9f * sp + seedPhase[i]) * 16f * d
            val edgeFade = sin(progress * PI).toFloat().coerceIn(0f, 1f)
            val rad = (4.5f + 11.5f * seedSize[i]) * d
            val a = (135f * edgeFade * alphaMult).toInt().coerceIn(0, 195)
            if (a < 6) continue

            // Outer translucent glow aura
            fillP.color = ColorUtils.setAlphaComponent(theme.accent, (a * 0.19f).toInt())
            c.drawCircle(px, py, rad * 1.48f, fillP)

            // Bubble interior fill
            fillP.color = ColorUtils.setAlphaComponent(theme.accent, (a * 0.24f).toInt())
            c.drawCircle(px, py, rad, fillP)

            // Glowing bubble rim
            strokeP.strokeWidth = max(1f, 1.2f * d)
            strokeP.color = ColorUtils.setAlphaComponent(mint, (a * 0.85f).toInt())
            c.drawCircle(px, py, rad, strokeP)

            // Specular highlight bead
            fillP.color = ColorUtils.setAlphaComponent(Color.WHITE, (a * 0.88f).toInt())
            c.drawCircle(px - rad * 0.32f, py - rad * 0.32f, max(1f, rad * 0.20f), fillP)
        }
    }

    // 3. EMBERS: Rising orange/crimson drift sparks accelerating with powerFraction
    private fun drawEmbers(
        c: Canvas, b: RectF, w: Float, h: Float, t: Float,
        count: Int, alphaMult: Float, d: Float, pFrac: Float, rAmt: Float, theme: ResolvedTheme,
    ) {
        val accel = 0.16f + pFrac * 0.28f + rAmt * 0.18f
        val emberColor = if (theme.boost != 0) theme.boost else theme.accent
        val cx = b.centerX()
        val cy = b.centerY()
        strokeP.strokeCap = Paint.Cap.ROUND
        for (i in 0 until count) {
            val sp = seedSpeed[i]
            val progress = wrap01(seedY[i] - t * accel * sp)
            val py = b.top + progress * h
            val sway = sin(t * 3.2f * sp + seedPhase[i]) * 14f * d
            val px = b.left + wrap01(seedX[i] + t * 0.03f * (seedVariant[i] - 0.5f)) * w + sway
            val fade = sin(progress * PI).toFloat().coerceIn(0f, 1f)
            // Keep the hero numeric readout razor legible by gently dimming embers in the very center.
            val centerMask = if (abs(px - cx) < w * 0.20f && abs(py - cy) < h * 0.26f) 0.28f else 1f
            val a = (205f * fade * centerMask * (0.75f + 0.35f * pFrac) * alphaMult).toInt().coerceIn(0, 240)
            if (a < 8) continue

            val sparkColor = when {
                seedVariant[i] > 0.72f -> ColorUtils.blendARGB(theme.redline, Color.WHITE, 0.35f)
                seedVariant[i] > 0.32f -> emberColor
                else -> theme.redline
            }
            val tailLen = (8f + 16f * pFrac + 8f * seedSize[i]) * d
            val driftX = cos(t * 3.2f * sp + seedPhase[i]) * 4.5f * d

            // Soft streak halo
            strokeP.strokeWidth = 4.2f * d
            strokeP.color = ColorUtils.setAlphaComponent(sparkColor, (a * 0.30f).toInt())
            c.drawLine(px, py, px - driftX, py + tailLen, strokeP)

            // Crisp ember velocity streak
            strokeP.strokeWidth = (1.35f + 0.9f * seedSize[i]) * d
            strokeP.color = ColorUtils.setAlphaComponent(sparkColor, a)
            c.drawLine(px, py, px - driftX * 0.85f, py + tailLen * 0.75f, strokeP)

            // White-hot ember head
            fillP.color = ColorUtils.setAlphaComponent(Color.WHITE, (a * 0.92f).toInt())
            c.drawCircle(px, py, (1.1f + 0.8f * seedSize[i]) * d, fillP)
        }
    }

    // 4. SPEED_LINES: Radial warp/tunnel streaks intensifying with power
    private fun drawSpeedLines(
        c: Canvas, b: RectF, w: Float, h: Float, t: Float,
        count: Int, alphaMult: Float, d: Float, pFrac: Float, theme: ResolvedTheme,
    ) {
        val cx = b.centerX()
        val cy = b.centerY()
        val maxR = hypot(w * 0.54f, h * 0.54f)
        val rate = 0.38f + pFrac * 0.65f
        strokeP.strokeCap = Paint.Cap.ROUND
        for (i in 0 until count) {
            val sp = seedSpeed[i]
            val ang = (i.toFloat() / count) * TWO_PI + (seedPhase[i] - PI.toFloat()) * 0.14f
            val prog = wrap01(seedY[i] + t * rate * sp)
            val rStart = maxR * (0.20f + prog * 0.78f)
            val len = maxR * (0.09f + 0.14f * pFrac + 0.08f * seedSize[i]) * (0.4f + prog)
            val rEnd = min(maxR * 1.12f, rStart + len)
            val ca = cos(ang)
            val sa = sin(ang)
            val x1 = cx + ca * rStart
            val y1 = cy + sa * rStart
            val x2 = cx + ca * rEnd
            val y2 = cy + sa * rEnd
            val fade = sin(prog * PI).toFloat().coerceIn(0f, 1f)
            val a = (175f * fade * (0.58f + 0.48f * pFrac) * alphaMult).toInt().coerceIn(0, 225)
            if (a < 8) continue

            val col = if (seedVariant[i] > 0.68f) theme.boost else theme.accent
            strokeP.strokeWidth = (3.4f * seedSize[i]) * d
            strokeP.color = ColorUtils.setAlphaComponent(col, (a * 0.28f).toInt())
            c.drawLine(x1, y1, x2, y2, strokeP)

            strokeP.strokeWidth = max(0.95f, 1.35f * seedSize[i] * d)
            strokeP.color = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(col, Color.WHITE, 0.38f), a)
            c.drawLine(x1, y1, x2, y2, strokeP)
        }
    }

    // 5. RETRO_GRID: Scrolling synthwave perspective grid + starlight + optional speed-line streaks (Custom Drift!)
    private fun drawRetroGrid(
        c: Canvas, b: RectF, w: Float, h: Float, t: Float,
        count: Int, alphaMult: Float, d: Float, pFrac: Float, theme: ResolvedTheme,
    ) {
        val horizonY = b.top + h * 0.56f
        val cx = b.centerX()
        val floorH = (b.bottom - horizonY).coerceAtLeast(8f)
        val gridCol = theme.accent
        val sunCol = theme.boost

        // Warm glowing synthwave horizon wash
        fillP.shader = DriftGaugeEffects.getHorizonShader(horizonY, h * 0.16f, sunCol)
        fillP.alpha = (180f * alphaMult).toInt().coerceIn(0, 220)
        c.drawRect(b.left, horizonY - h * 0.18f, b.right, horizonY + h * 0.22f, fillP)
        fillP.shader = null
        fillP.alpha = 255

        // Crisp glowing horizon line
        strokeP.strokeCap = Paint.Cap.BUTT
        strokeP.strokeWidth = 3.8f * d
        strokeP.color = ColorUtils.setAlphaComponent(sunCol, (78f * alphaMult).toInt().coerceIn(0, 130))
        c.drawLine(b.left, horizonY, b.right, horizonY, strokeP)
        strokeP.strokeWidth = 1.4f * d
        strokeP.color = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(sunCol, Color.WHITE, 0.45f), (175f * alphaMult).toInt().coerceIn(0, 220))
        c.drawLine(b.left, horizonY, b.right, horizonY, strokeP)

        // Perspective radiating floor lines (fan from vanishing point)
        val fanCount = 12
        val halfSpan = w * 1.15f
        strokeP.strokeWidth = max(0.9f, 1.15f * d)
        strokeP.color = ColorUtils.setAlphaComponent(gridCol, (130f * alphaMult).toInt().coerceIn(0, 185))
        for (i in -fanCount / 2..fanCount / 2) {
            val bx = cx + (i.toFloat() / (fanCount / 2)) * halfSpan
            c.drawLine(cx, horizonY, bx, b.bottom, strokeP)
        }

        // Scrolling perspective horizontal depth lines (exponentially spaced!)
        val rows = 8
        val scroll = wrap01(t * (0.42f + pFrac * 0.35f))
        for (r in 0 until rows) {
            val lin = (r + scroll) / rows
            val persp = lin * lin // authentic receding horizon acceleration
            val ry = horizonY + persp * floorH
            val rowA = ((45f + 135f * persp) * alphaMult).toInt().coerceIn(0, 200)
            strokeP.strokeWidth = max(0.85f, (0.9f + 0.9f * persp) * d)
            strokeP.color = ColorUtils.setAlphaComponent(gridCol, rowA)
            c.drawLine(b.left, ry, b.right, ry, strokeP)
        }

        // Crisp upper-sky twinkling starlight flecks above the horizon
        val starCount = min(count, 22)
        for (i in 0 until starCount) {
            val sx = b.left + seedX[i] * w
            val sy = b.top + seedY[i] * (horizonY - b.top) * 0.92f
            val twinkle = 0.40f + 0.60f * sin(t * 2.2f + seedPhase[i] * 2f)
            val a = (175f * twinkle * alphaMult).toInt().coerceIn(0, 225)
            val sr = (0.95f + 1.25f * seedSize[i]) * d
            fillP.color = ColorUtils.setAlphaComponent(
                if (seedVariant[i] > 0.72f) sunCol else Color.WHITE,
                a,
            )
            c.drawCircle(sx, sy, sr, fillP)
        }

        // Signature Custom Drift outer-edge radial speed-line streaks in ARCADE_MAX
        if (theme.fxLevel == FxLevel.ARCADE_MAX) {
            val maxR = hypot(w * 0.54f, h * 0.54f)
            val rate = 0.42f + pFrac * 0.58f
            val streaks = 16
            strokeP.strokeCap = Paint.Cap.ROUND
            for (i in 0 until streaks) {
                // Concentrate streaks along left & right flanks so the center hero readout stays razor crisp
                val side = if (i % 2 == 0) 0f else PI.toFloat()
                val spread = (seedPhase[i] / TWO_PI - 0.5f) * 1.15f
                val ang = side + spread
                val prog = wrap01(seedY[i] + t * rate * seedSpeed[i])
                val rStart = maxR * (0.48f + prog * 0.44f)
                val len = maxR * (0.08f + 0.11f * pFrac + 0.05f * seedSize[i])
                val rEnd = min(maxR * 1.12f, rStart + len)
                val ca = cos(ang)
                val sa = sin(ang)
                val x1 = cx + ca * rStart
                val y1 = horizonY + sa * rStart * 0.72f
                val x2 = cx + ca * rEnd
                val y2 = horizonY + sa * rEnd * 0.72f
                val fade = sin(prog * PI).toFloat().coerceIn(0f, 1f)
                val a = (145f * fade * (0.65f + 0.35f * pFrac) * alphaMult).toInt().coerceIn(0, 195)
                if (a < 8) continue
                val col = if (seedVariant[i] > 0.5f) sunCol else theme.accent
                strokeP.strokeWidth = 2.6f * d
                strokeP.color = ColorUtils.setAlphaComponent(col, (a * 0.30f).toInt())
                c.drawLine(x1, y1, x2, y2, strokeP)
                strokeP.strokeWidth = max(0.9f, 1.15f * d)
                strokeP.color = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(col, Color.WHITE, 0.4f), a)
                c.drawLine(x1, y1, x2, y2, strokeP)
            }
        }
    }

    private fun wrap01(v: Float): Float {
        val m = v % 1f
        return if (m < 0f) m + 1f else m
    }
}
