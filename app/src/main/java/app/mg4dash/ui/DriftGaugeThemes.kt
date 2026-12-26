package app.mg4dash.ui

import android.graphics.Color
import androidx.core.graphics.ColorUtils

/**
 * The looks the gauges are drawn with, and how they are made for the page they are on. Pure: no view here.
 * Each is only a starting point: see [GaugeLook].
 */
object DriftGaugeThemes {

    /** Drive mode IDs matching `DriveSettings.DRIVE_MODES`. */
    const val MODE_ECO = 2
    const val MODE_NORMAL = 3
    const val MODE_SPORT = 4
    const val MODE_SNOW = 6
    const val MODE_CUSTOM = 7

    /** How a power dial is drawn. */
    enum class ModeLayout {
        CUSTOM_DRIFT, NORMAL_ARC, WAVES
    }

    /** The share of the car's peak where a gauge gets red, and the share of that up to which it does not change. */
    const val RED = 0.8f
    const val CALM = 0.82f

    /** How much the part of a gauge that is not lit stands out of the page. */
    const val TRACK_SEEN = 1.3

    /** A gauge's look in full. */
    data class ResolvedTheme(
        val layout: ModeLayout,
        /** The background it is made for; only the glass of the Liquid orb keeps a trace of it. */
        val wellTop: Int,
        val wellBottom: Int,
        val accent: Int,
        /** The lit power: usual, high, near the peak; then the regeneration. */
        val cruise: Int,
        val boost: Int,
        val redline: Int,
        val regen: Int,
        /** The high-voltage battery's voltage. */
        val hv: Int,
        /** What is not lit. */
        val trackOff: Int,
        val tickMinor: Int,
        val textHero: Int,
        val textSub: Int,
        val needleCore: Int,
        val needleGlow: Int,
        val bloomStrength: Float,
        /** The small graph under the gauge. */
        val strip: Strip = Strip.OFF,
        /** The drive's highest power is pinned there. */
        val peak: Boolean = false,
        /** The battery's charge: the theme's own colour. */
        val charge: Int = regen,
    ) {
        /** Whether the gauge leaves room for something under it. */
        val under: Boolean get() = strip != Strip.OFF || peak

        /** The colour of the power [kw]: the drive mode's, then quickly the red zone's; the regeneration's below zero. */
        fun powerAt(kw: Float, scale: DriftGaugeMath.PowerScale): Int {
            val red = scale.peakKw * RED; val calm = red * CALM
            return when {
                kw < 0f -> regen
                kw <= calm -> cruise
                kw < red -> vivid(cruise, redline, (kw - calm) / (red - calm))
                else -> redline
            }
        }
    }

    private val ARC = ResolvedTheme(
        layout = ModeLayout.NORMAL_ARC,
        wellTop = 0xFF0B1220.toInt(),
        wellBottom = 0xFF04070E.toInt(),
        accent = 0xFF00D9FF.toInt(),
        cruise = 0xFF42E2FF.toInt(),
        boost = 0xFFEBF9FF.toInt(),
        redline = 0xFFFF3B5C.toInt(),
        regen = 0xFF00E6A8.toInt(),
        hv = 0xFF75C2FF.toInt(),
        trackOff = 0xFF182436.toInt(),
        tickMinor = 0x618AB0D4,
        textHero = 0xFFFFFFFF.toInt(),
        textSub = 0xFFA6C0D8.toInt(),
        needleCore = 0xFFFFFFFF.toInt(),
        needleGlow = 0xFF00D9FF.toInt(),
        bloomStrength = 0.85f,
    )

    private val DRIFT = ResolvedTheme(
        layout = ModeLayout.CUSTOM_DRIFT,
        wellTop = 0xFF1B0733.toInt(),
        wellBottom = 0xFF080214.toInt(),
        accent = 0xFFFF2A9D.toInt(),
        cruise = 0xFF00F2FF.toInt(),
        boost = 0xFFFF8C1A.toInt(),
        redline = 0xFFFF1F6A.toInt(),
        regen = 0xFF28F5E0.toInt(),
        hv = 0xFFC56CFF.toInt(),
        trackOff = 0xFF2B1047.toInt(),
        tickMinor = 0x78D982E6,
        textHero = 0xFFFFFFFF.toInt(),
        textSub = 0xFFF2ADEB.toInt(),
        needleCore = 0xFFFFF5FD.toInt(),
        needleGlow = 0xFF00F2FF.toInt(),
        bloomStrength = 1.38f,
    )

    private val WAVES = ResolvedTheme(
        layout = ModeLayout.WAVES,
        wellTop = 0xFF090D15.toInt(),
        wellBottom = 0xFF03050A.toInt(),
        accent = 0xFF339DFF.toInt(),
        cruise = 0xFF339DFF.toInt(),
        boost = 0xFF7DC0FF.toInt(),
        redline = 0xFFFF3B5C.toInt(),
        regen = 0xFF00E6A8.toInt(),
        hv = 0xFF75C2FF.toInt(),
        trackOff = 0xFF1B2432.toInt(),
        tickMinor = 0x669FB2CC,
        textHero = 0xFFFFFFFF.toInt(),
        textSub = 0xFFA3B2C7.toInt(),
        needleCore = 0xFFFFFFFF.toInt(),
        needleGlow = 0xFF339DFF.toInt(),
        bloomStrength = 1.2f,
    )

    /** The look [layout] comes with. */
    fun design(layout: ModeLayout): ResolvedTheme = when (layout) {
        ModeLayout.NORMAL_ARC -> ARC
        ModeLayout.CUSTOM_DRIFT -> DRIFT
        ModeLayout.WAVES -> WAVES
    }

    /** Between two colours by their hue: never through grey. */
    fun vivid(a: Int, b: Int, k: Float): Int = if (k <= 0f) a else if (k >= 1f) b else Tone.of(a).to(Tone.of(b), k.toDouble()).colour

    /** [colour] made lighter or darker, whichever is read best on [back], only as far as the contrast needs: a red stays a red. [ink]: words, near grey. */
    fun onFace(colour: Int, back: Int, contrast: Double, ink: Boolean = false): Int {
        val b = back or (0xFF shl 24); val c = colour or (0xFF shl 24)
        fun read(it: Int) = ColorUtils.calculateContrast(it, b) >= contrast
        if (read(c)) return c
        val end = if (ColorUtils.calculateContrast(Color.WHITE, b) >= ColorUtils.calculateContrast(Color.BLACK, b)) Color.WHITE else Color.BLACK
        val from = Tone.of(c); var near = from.l; var far = if (end == Color.WHITE) 1.0 else 0.0; var found = end
        repeat(9) { val at = (near + far) / 2; val it = from.at(at, ink).colour; if (read(it)) { far = at; found = it } else near = at }
        return found
    }

    /**
     * [t] drawn straight on a page of the colour [page]: the looks are made for a dark one. What is written is made lighter, or darker
     * on a light page, until it is read there.
     */
    fun onPage(t: ResolvedTheme, page: Int): ResolvedTheme {
        val paper = page or (0xFF shl 24)
        // What is not lit stays faint, never lost in the page
        val off = Tone.of(t.trackOff); val sheet = Tone.of(paper)
        if (ColorUtils.calculateLuminance(paper) < 0.35) {
            fun seen(c: Int, contrast: Double = 3.1) = onFace(c, paper, contrast)
            return t.copy(
                trackOff = onFace(off.copy(l = off.l.coerceAtLeast(sheet.l)).colour, paper, TRACK_SEEN),
                accent = seen(t.accent, 4.5), cruise = seen(t.cruise), boost = seen(t.boost), redline = seen(t.redline), regen = seen(t.regen), hv = seen(t.hv), charge = seen(t.charge),
                textHero = seen(t.textHero, 4.5), textSub = seen(t.textSub, 4.5), needleCore = seen(t.needleCore),
            )
        }
        // What is lit is large: as strong a colour as is still well seen by day. The words need more
        fun lit(c: Int, contrast: Double = 3.3) = onFace(c, paper, contrast)
        fun ink(c: Int, contrast: Double) = onFace(c, paper, contrast, ink = true)
        val hsv = FloatArray(3); Color.colorToHSV(t.wellTop, hsv)
        val tint = ColorUtils.blendARGB(paper, Color.HSVToColor(floatArrayOf(hsv[0], hsv[1] * 0.16f, 1f)), 0.75f)
        return t.copy(
            wellTop = tint, wellBottom = tint,
            accent = lit(t.accent, 4.5), cruise = lit(t.cruise), boost = lit(t.boost), redline = lit(t.redline), regen = lit(t.regen), hv = lit(t.hv), charge = lit(t.charge),
            trackOff = onFace(Tone(sheet.l, off.c.coerceAtMost(0.03), off.h).colour, paper, TRACK_SEEN), tickMinor = ColorUtils.blendARGB(paper, Color.BLACK, 0.38f),
            textHero = ink(t.textHero, 12.0), textSub = ink(t.textSub, 5.6), needleCore = lit(t.needleCore, 4.5), needleGlow = lit(t.needleGlow),
        )
    }

    /** [t] of the way from [a] to [b]: the colours little by little, the dial at half of it, what is under it at once. */
    fun lerp(a: ResolvedTheme, b: ResolvedTheme, t: Float): ResolvedTheme {
        if (t <= 0f) return a
        if (t >= 1f) return b
        fun mix(of: (ResolvedTheme) -> Int) = ColorUtils.blendARGB(of(a), of(b), t)
        return ResolvedTheme(
            layout = if (t >= 0.5f) b.layout else a.layout,
            wellTop = mix { it.wellTop },
            wellBottom = mix { it.wellBottom },
            accent = mix { it.accent },
            cruise = mix { it.cruise },
            boost = mix { it.boost },
            redline = mix { it.redline },
            regen = mix { it.regen },
            hv = mix { it.hv },
            trackOff = mix { it.trackOff },
            tickMinor = mix { it.tickMinor },
            textHero = mix { it.textHero },
            textSub = mix { it.textSub },
            needleCore = mix { it.needleCore },
            needleGlow = mix { it.needleGlow },
            bloomStrength = a.bloomStrength + (b.bloomStrength - a.bloomStrength) * t,
            strip = b.strip,
            peak = b.peak,
            charge = mix { it.charge },
        )
    }

    /** Whether the dial itself is drawn the same in [a] and [b], whatever is under it. */
    fun sameVisuals(a: ResolvedTheme, b: ResolvedTheme): Boolean = a.copy(strip = b.strip, peak = b.peak) == b
}
