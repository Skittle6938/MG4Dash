package app.mg4dash.ui

import android.graphics.Color
import androidx.core.graphics.ColorUtils
import app.mg4dash.R

/**
 * Pure 5-mode theme and layout catalog for [DriftPowerGaugeView] and Simple Home drive/regen
 * chips. No Android View dependencies.
 *
 * Locked mode rule:
 * - Snow (6) -> [ModeLayout.SNOW_DIAL] (locked glacier analog dial, frost crystals)
 * - Eco (2) -> [ModeLayout.ECO_BALANCE] (locked emerald balance-game cockpit, bio orbs)
 * - Normal (3) -> [ModeLayout.NORMAL_ARC] (locked ultra-clean luminous EV arc, zero FX)
 * - Sport (4) -> [ModeLayout.SPORT_IMPACT] (locked high-impact carbon LED tach, embers)
 * - Custom (7) -> starts on [ModeLayout.CUSTOM_DRIFT] and unlocks layout, accent, regen,
 *   needle, face finish, and FX level customization.
 *
 * Override ID convention (shared with Prefs & SimpleGaugeOptions):
 * - `customLayout`: 0 = Custom Drift default, 1..5 = [ModeLayout.id] + 1.
 * - `accentOverride`, `regenOverride`: 0 = default, 1..10 = [OverrideColor.id].
 * - `needleOverride`: 0 = default, 1..5 = [NeedleStyle.id] + 1.
 * - `finishOverride`: 0 = default, 1..6 = [FaceFinish.id] + 1.
 * - `fxLevelId`: [FxLevel.id] (0 = OFF, 1 = SUBTLE, 2 = ARCADE_MAX).
 */
object DriftGaugeThemes {

    /** Drive mode IDs matching `DriveSettings.DRIVE_MODES`. */
    const val MODE_ECO = 2
    const val MODE_NORMAL = 3
    const val MODE_SPORT = 4
    const val MODE_SNOW = 6
    const val MODE_CUSTOM = 7

    /** Distinct gauge layout rendered for each MG4 drive mode (selectable in Custom mode). */
    enum class ModeLayout(val id: Int, val labelRes: Int) {
        CUSTOM_DRIFT(0, R.string.sg_t_custom),
        NORMAL_ARC(1, R.string.sg_t_normal),
        ECO_BALANCE(2, R.string.sg_t_eco),
        SPORT_IMPACT(3, R.string.sg_t_sport),
        SNOW_DIAL(4, R.string.sg_t_snow);

        companion object {
            fun of(id: Int): ModeLayout = entries.firstOrNull { it.id == id } ?: CUSTOM_DRIFT

            /** Maps option value (0 = Custom Drift default, 1..5 = layout id + 1) to an override. */
            fun fromOverride(overrideId: Int): ModeLayout? =
                if (overrideId <= 0) null else entries.firstOrNull { it.id == overrideId - 1 }
        }
    }

    /** Selectable needle silhouette rendered on analog dial and pod gauges. */
    enum class NeedleStyle(val id: Int, val labelRes: Int) {
        CLASSIC_TAPER(0, R.string.sg_n_classic),
        KATANA_BLADE(1, R.string.sg_n_katana),
        LASER_HALO(2, R.string.sg_n_laser),
        SPLIT_HOLLOW(3, R.string.sg_n_split),
        TWIN_ARROW(4, R.string.sg_n_arrow);

        companion object {
            fun of(id: Int): NeedleStyle = entries.firstOrNull { it.id == id } ?: CLASSIC_TAPER

            /** Maps option value (0 = default, 1..5 = style id + 1) to an override. */
            fun fromOverride(overrideId: Int): NeedleStyle? =
                if (overrideId <= 0) null else entries.firstOrNull { it.id == overrideId - 1 }
        }
    }

    /** Procedural cockpit face texture finish layered inside the dark gauge well. */
    enum class FaceFinish(val id: Int, val labelRes: Int) {
        SMOKED_GLASS(0, R.string.sg_f_smoked),
        CARBON_WEAVE(1, R.string.sg_f_carbon),
        BRUSHED_ALLOY(2, R.string.sg_f_brushed),
        CRT_GRID(3, R.string.sg_f_crt),
        FORGED_CARBON(4, R.string.sg_f_forged),
        OLED_PURE(5, R.string.sg_f_oled);

        companion object {
            fun of(id: Int): FaceFinish = entries.firstOrNull { it.id == id } ?: SMOKED_GLASS

            /** Maps option value (0 = default, 1..6 = finish id + 1) to an override. */
            fun fromOverride(overrideId: Int): FaceFinish? =
                if (overrideId <= 0) null else entries.firstOrNull { it.id == overrideId - 1 }
        }
    }

    /** FX intensity (locked per built-in mode; user-selectable in Custom mode). */
    enum class FxLevel(val id: Int, val labelRes: Int) {
        OFF(0, R.string.sg_fx_off),
        SUBTLE(1, R.string.sg_fx_subtle),
        ARCADE_MAX(2, R.string.sg_fx_max);

        companion object {
            fun of(id: Int): FxLevel = entries.firstOrNull { it.id == id } ?: ARCADE_MAX
        }
    }

    /** Ambient procedural FX signature rendered inside the gauge well. */
    enum class FxKind {
        NONE,
        FROST,
        BIO_ORBS,
        EMBERS,
        RETRO_GRID,
        SPEED_LINES,
    }

    /** Accent & regen override palette unlocked in Custom drive mode. */
    enum class OverrideColor(val id: Int, val labelRes: Int, val argb: Int) {
        PRESET(0, R.string.sg_preset, 0),
        CYAN(1, R.string.sg_c_cyan, 0xFF00E5FF.toInt()),
        AMBER(2, R.string.sg_c_amber, 0xFFFF9500.toInt()),
        CRIMSON(3, R.string.sg_c_crimson, 0xFFFF2A44.toInt()),
        EMERALD(4, R.string.sg_c_emerald, 0xFF00E676.toInt()),
        YELLOW(5, R.string.sg_c_yellow, 0xFFFFE600.toInt()),
        MAGENTA(6, R.string.sg_c_magenta, 0xFFFF2E97.toInt()),
        VIOLET(7, R.string.sg_c_violet, 0xFF9B5CFF.toInt()),
        ICE(8, R.string.sg_c_ice, 0xFF8EEAFF.toInt()),
        ACID(9, R.string.sg_c_acid, 0xFFB8FF00.toInt()),
        WHITE(10, R.string.sg_c_white, 0xFFF2F7FF.toInt());

        companion object {
            fun of(id: Int): OverrideColor = entries.firstOrNull { it.id == id } ?: PRESET
        }
    }

    /** Authored theme + layout definition for one MG4 drive mode. */
    data class DriftGaugeTheme(
        val id: Int,
        val key: String,
        val nameRes: Int,
        val layout: ModeLayout,
        val wellTop: Int,
        val wellBottom: Int,
        val wellAmbient: Int,
        val bezelOuter: Int,
        val bezelInner: Int,
        val bezelHighlight: Int,
        val accent: Int,
        val cruise: Int,
        val boost: Int,
        val redline: Int,
        val regen: Int,
        val hv: Int,
        val trackOff: Int,
        val tickMinor: Int,
        val tickMajor: Int,
        val textHero: Int,
        val textSub: Int,
        val needleCore: Int,
        val needleGlow: Int,
        val chipBg: Int,
        val chipStroke: Int,
        val chipText: Int,
        val chipActiveBg: Int,
        val chipActiveGlow: Int,
        val bloomStrength: Float,
        val scanlineAlpha: Float,
        val gridAlpha: Float,
        val vignettePulse: Float,
        val needleStyle: NeedleStyle,
        val faceFinish: FaceFinish,
        val fxKind: FxKind,
        val fxLevel: FxLevel,
    ) {
        fun toResolved(hasOverrides: Boolean = false): ResolvedTheme = ResolvedTheme(
            sourceId = id,
            nameRes = nameRes,
            layout = layout,
            hasOverrides = hasOverrides,
            wellTop = wellTop,
            wellBottom = wellBottom,
            wellAmbient = wellAmbient,
            bezelOuter = bezelOuter,
            bezelInner = bezelInner,
            bezelHighlight = bezelHighlight,
            accent = accent,
            cruise = cruise,
            boost = boost,
            redline = redline,
            regen = regen,
            hv = hv,
            trackOff = trackOff,
            tickMinor = tickMinor,
            tickMajor = tickMajor,
            textHero = textHero,
            textSub = textSub,
            needleCore = needleCore,
            needleGlow = needleGlow,
            chipBg = chipBg,
            chipStroke = chipStroke,
            chipText = chipText,
            chipActiveBg = chipActiveBg,
            chipActiveGlow = chipActiveGlow,
            bloomStrength = bloomStrength.coerceIn(0.4f, 1.4f),
            scanlineAlpha = scanlineAlpha.coerceIn(0f, 0.35f),
            gridAlpha = gridAlpha.coerceIn(0f, 0.4f),
            vignettePulse = vignettePulse.coerceIn(0f, 0.8f),
            needleStyle = needleStyle,
            faceFinish = faceFinish,
            fxKind = fxKind,
            fxLevel = fxLevel,
        )
    }

    /** Fully resolved theme snapshot ready for cross-fade lerp and rendering. */
    data class ResolvedTheme(
        val sourceId: Int,
        val nameRes: Int,
        val layout: ModeLayout,
        val hasOverrides: Boolean,
        val wellTop: Int,
        val wellBottom: Int,
        val wellAmbient: Int,
        val bezelOuter: Int,
        val bezelInner: Int,
        val bezelHighlight: Int,
        val accent: Int,
        val cruise: Int,
        val boost: Int,
        val redline: Int,
        val regen: Int,
        val hv: Int,
        val trackOff: Int,
        val tickMinor: Int,
        val tickMajor: Int,
        val textHero: Int,
        val textSub: Int,
        val needleCore: Int,
        val needleGlow: Int,
        val chipBg: Int,
        val chipStroke: Int,
        val chipText: Int,
        val chipActiveBg: Int,
        val chipActiveGlow: Int,
        val bloomStrength: Float,
        val scanlineAlpha: Float,
        val gridAlpha: Float,
        val vignettePulse: Float,
        val needleStyle: NeedleStyle,
        val faceFinish: FaceFinish,
        val fxKind: FxKind,
        val fxLevel: FxLevel,
    )

    // -------------------------------------------------------------------------
    // 5 Handcrafted Drive-Mode Personalities
    // -------------------------------------------------------------------------

    private val SNOW_THEME = DriftGaugeTheme(
        id = MODE_SNOW,
        key = "snow",
        nameRes = R.string.sg_t_snow,
        layout = ModeLayout.SNOW_DIAL,
        wellTop = 0xFF0A1D32.toInt(),
        wellBottom = 0xFF040C16.toInt(),
        wellAmbient = 0x424CD8FF,
        bezelOuter = 0xFF1B3552.toInt(),
        bezelInner = 0xFF0B1A2B.toInt(),
        bezelHighlight = 0xD0D8F6FF.toInt(),
        accent = 0xFF7CE4FF.toInt(),
        cruise = 0xFF5AD6FF.toInt(),
        boost = 0xFFEAFBFF.toInt(),
        redline = 0xFFFF528B.toInt(),
        regen = 0xFF42FFE0.toInt(),
        hv = 0xFFB0EEFF.toInt(),
        trackOff = 0xFF172E44.toInt(),
        tickMinor = 0x739FD6EE,
        tickMajor = 0xFFF2FCFF.toInt(),
        textHero = 0xFFF7FDFF.toInt(),
        textSub = 0xFFB2DCEF.toInt(),
        needleCore = 0xFFFFFFFF.toInt(),
        needleGlow = 0xFF6AE4FF.toInt(),
        chipBg = 0xFF0E2033.toInt(),
        chipStroke = 0x8C7CE4FF.toInt(),
        chipText = 0xFFE6F7FF.toInt(),
        chipActiveBg = 0xFF144B68.toInt(),
        chipActiveGlow = 0xCC7CE4FF.toInt(),
        bloomStrength = 1.04f,
        scanlineAlpha = 0.0f,
        gridAlpha = 0.0f,
        vignettePulse = 0.26f,
        needleStyle = NeedleStyle.LASER_HALO,
        faceFinish = FaceFinish.SMOKED_GLASS,
        fxKind = FxKind.FROST,
        fxLevel = FxLevel.SUBTLE,
    )

    private val ECO_THEME = DriftGaugeTheme(
        id = MODE_ECO,
        key = "eco",
        nameRes = R.string.sg_t_eco,
        layout = ModeLayout.ECO_BALANCE,
        wellTop = 0xFF061B14.toInt(),
        wellBottom = 0xFF030B08.toInt(),
        wellAmbient = 0x3F00EB8C,
        bezelOuter = 0xFF123A2C.toInt(),
        bezelInner = 0xFF071913.toInt(),
        bezelHighlight = 0xC474FFCA.toInt(),
        accent = 0xFF00F08A.toInt(),
        cruise = 0xFF1FE896.toInt(),
        boost = 0xFFFFB300.toInt(),
        redline = 0xFFFF6D00.toInt(),
        regen = 0xFF00F5DF.toInt(),
        hv = 0xFF6BFFCC.toInt(),
        trackOff = 0xFF112B22.toInt(),
        tickMinor = 0x6E6AC9A3,
        tickMajor = 0xFFDBFFF1.toInt(),
        textHero = 0xFFF2FFF9.toInt(),
        textSub = 0xFF9DDCC1.toInt(),
        needleCore = 0xFFF2FFF9.toInt(),
        needleGlow = 0xFF00F08A.toInt(),
        chipBg = 0xFF0A2119.toInt(),
        chipStroke = 0x8C00F08A.toInt(),
        chipText = 0xFFE0FFEF.toInt(),
        chipActiveBg = 0xFF0C4D35.toInt(),
        chipActiveGlow = 0xCC00F08A.toInt(),
        bloomStrength = 0.96f,
        scanlineAlpha = 0.0f,
        gridAlpha = 0.07f,
        vignettePulse = 0.22f,
        needleStyle = NeedleStyle.SPLIT_HOLLOW,
        faceFinish = FaceFinish.SMOKED_GLASS,
        fxKind = FxKind.BIO_ORBS,
        fxLevel = FxLevel.SUBTLE,
    )

    private val NORMAL_THEME = DriftGaugeTheme(
        id = MODE_NORMAL,
        key = "normal",
        nameRes = R.string.sg_t_normal,
        layout = ModeLayout.NORMAL_ARC,
        wellTop = 0xFF0B1220.toInt(),
        wellBottom = 0xFF04070E.toInt(),
        wellAmbient = 0x2E00D9FF,
        bezelOuter = 0xFF1E293D.toInt(),
        bezelInner = 0xFF0C1321.toInt(),
        bezelHighlight = 0xB89EEBFF.toInt(),
        accent = 0xFF00D9FF.toInt(),
        cruise = 0xFF42E2FF.toInt(),
        boost = 0xFFEBF9FF.toInt(),
        redline = 0xFFFF3B5C.toInt(),
        regen = 0xFF00E6A8.toInt(),
        hv = 0xFF75C2FF.toInt(),
        trackOff = 0xFF182436.toInt(),
        tickMinor = 0x618AB0D4,
        tickMajor = 0xFFF2F8FF.toInt(),
        textHero = 0xFFFFFFFF.toInt(),
        textSub = 0xFFA6C0D8.toInt(),
        needleCore = 0xFFFFFFFF.toInt(),
        needleGlow = 0xFF00D9FF.toInt(),
        chipBg = 0xFF0F1828.toInt(),
        chipStroke = 0x8000D9FF.toInt(),
        chipText = 0xFFE6F4FF.toInt(),
        chipActiveBg = 0xFF0D415E.toInt(),
        chipActiveGlow = 0xBF00D9FF.toInt(),
        bloomStrength = 0.85f,
        scanlineAlpha = 0.0f,
        gridAlpha = 0.0f,
        vignettePulse = 0.0f,
        needleStyle = NeedleStyle.CLASSIC_TAPER,
        faceFinish = FaceFinish.OLED_PURE,
        fxKind = FxKind.NONE,
        fxLevel = FxLevel.OFF,
    )

    private val SPORT_THEME = DriftGaugeTheme(
        id = MODE_SPORT,
        key = "sport",
        nameRes = R.string.sg_t_sport,
        layout = ModeLayout.SPORT_IMPACT,
        wellTop = 0xFF1C080B.toInt(),
        wellBottom = 0xFF080203.toInt(),
        wellAmbient = 0x52FF2640,
        bezelOuter = 0xFF42161E.toInt(),
        bezelInner = 0xFF1A070B.toInt(),
        bezelHighlight = 0xD9FF7A59.toInt(),
        accent = 0xFFFF2640.toInt(),
        cruise = 0xFFFF7A1F.toInt(),
        boost = 0xFFFFC400.toInt(),
        redline = 0xFFFF142E.toInt(),
        regen = 0xFF00E5C4.toInt(),
        hv = 0xFFFF9642.toInt(),
        trackOff = 0xFF2D1216.toInt(),
        tickMinor = 0x7AD98A8E,
        tickMajor = 0xFFFFF1EF.toInt(),
        textHero = 0xFFFFFFFF.toInt(),
        textSub = 0xFFE8A9AF.toInt(),
        needleCore = 0xFFFFF4F0.toInt(),
        needleGlow = 0xFFFF2640.toInt(),
        chipBg = 0xFF210B0F.toInt(),
        chipStroke = 0xA6FF2640.toInt(),
        chipText = 0xFFFFECEC.toInt(),
        chipActiveBg = 0xFF6B0F1E.toInt(),
        chipActiveGlow = 0xE6FF2640.toInt(),
        bloomStrength = 1.28f,
        scanlineAlpha = 0.04f,
        gridAlpha = 0.06f,
        vignettePulse = 0.70f,
        needleStyle = NeedleStyle.KATANA_BLADE,
        faceFinish = FaceFinish.CARBON_WEAVE,
        fxKind = FxKind.EMBERS,
        fxLevel = FxLevel.ARCADE_MAX,
    )

    private val CUSTOM_THEME = DriftGaugeTheme(
        id = MODE_CUSTOM,
        key = "custom",
        nameRes = R.string.sg_t_custom,
        layout = ModeLayout.CUSTOM_DRIFT,
        wellTop = 0xFF1B0733.toInt(),
        wellBottom = 0xFF080214.toInt(),
        wellAmbient = 0x52FF2A9D,
        bezelOuter = 0xFF4D1470.toInt(),
        bezelInner = 0xFF1A072E.toInt(),
        bezelHighlight = 0xD900F2FF.toInt(),
        accent = 0xFFFF2A9D.toInt(),
        cruise = 0xFF00F2FF.toInt(),
        boost = 0xFFFF8C1A.toInt(),
        redline = 0xFFFF1F6A.toInt(),
        regen = 0xFF28F5E0.toInt(),
        hv = 0xFFC56CFF.toInt(),
        trackOff = 0xFF2B1047.toInt(),
        tickMinor = 0x78D982E6,
        tickMajor = 0xFFFFF0FA.toInt(),
        textHero = 0xFFFFFFFF.toInt(),
        textSub = 0xFFF2ADEB.toInt(),
        needleCore = 0xFFFFF5FD.toInt(),
        needleGlow = 0xFF00F2FF.toInt(),
        chipBg = 0xFF200938.toInt(),
        chipStroke = 0xBFFF2A9D.toInt(),
        chipText = 0xFFFFE8F9.toInt(),
        chipActiveBg = 0xFF630E4F.toInt(),
        chipActiveGlow = 0xE6FF2A9D.toInt(),
        bloomStrength = 1.38f,
        scanlineAlpha = 0.22f,
        gridAlpha = 0.30f,
        vignettePulse = 0.52f,
        needleStyle = NeedleStyle.TWIN_ARROW,
        faceFinish = FaceFinish.CRT_GRID,
        fxKind = FxKind.RETRO_GRID,
        fxLevel = FxLevel.ARCADE_MAX,
    )

    /** All 5 handcrafted drive-mode themes in `DriveSettings.DRIVE_MODES` order. */
    val ALL_MODES: List<DriftGaugeTheme> = listOf(
        SNOW_THEME,
        ECO_THEME,
        NORMAL_THEME,
        SPORT_THEME,
        CUSTOM_THEME,
    )

    /** Returns the authored theme for [driveMode]; null or unknown falls back to Normal. */
    fun modeFor(driveMode: Int?): DriftGaugeTheme = when (driveMode) {
        MODE_SNOW -> SNOW_THEME
        MODE_ECO -> ECO_THEME
        MODE_NORMAL -> NORMAL_THEME
        MODE_SPORT -> SPORT_THEME
        MODE_CUSTOM -> CUSTOM_THEME
        else -> NORMAL_THEME
    }

    /**
     * Resolves the active drive-mode theme & layout.
     *
     * Locked rule: Snow (6), Eco (2), Normal (3), Sport (4), and null/unknown ALWAYS return their
     * exact locked layout, palette, finish, needle, and built-in [FxLevel], ignoring all overrides.
     * Custom (7) starts from [CUSTOM_THEME] ([ModeLayout.CUSTOM_DRIFT]) and applies layout, accent,
     * regen, needle, face finish, and FX level overrides.
     */
    fun resolve(
        driveMode: Int?,
        customLayout: Int = 0,
        accentOverride: Int = 0,
        regenOverride: Int = 0,
        needleOverride: Int = 0,
        finishOverride: Int = 0,
        fxLevelId: Int = FxLevel.ARCADE_MAX.id,
    ): ResolvedTheme {
        if (driveMode != MODE_CUSTOM) {
            return modeFor(driveMode).toResolved(hasOverrides = false)
        }

        val base = CUSTOM_THEME
        val layoutOv = ModeLayout.fromOverride(customLayout)
        val accentOv = OverrideColor.of(accentOverride)
        val regenOv = OverrideColor.of(regenOverride)
        val needleOv = NeedleStyle.fromOverride(needleOverride)
        val finishOv = FaceFinish.fromOverride(finishOverride)
        val fx = FxLevel.of(fxLevelId)

        val hasOverrides = layoutOv != null ||
            accentOv != OverrideColor.PRESET ||
            regenOv != OverrideColor.PRESET ||
            needleOv != null ||
            finishOv != null ||
            fx != base.fxLevel

        if (!hasOverrides) {
            return base.toResolved(hasOverrides = false)
        }

        val accentColor = if (accentOv != OverrideColor.PRESET) accentOv.argb else base.accent
        val cruiseColor = if (accentOv != OverrideColor.PRESET) accentOv.argb else base.cruise
        val boostColor = if (accentOv != OverrideColor.PRESET) {
            ColorUtils.blendARGB(accentOv.argb, Color.WHITE, 0.25f)
        } else {
            base.boost
        }
        val needleGlowColor = if (accentOv != OverrideColor.PRESET) accentOv.argb else base.needleGlow
        val bezelHi = if (accentOv != OverrideColor.PRESET) {
            ColorUtils.setAlphaComponent(ColorUtils.blendARGB(accentOv.argb, Color.WHITE, 0.30f), 210)
        } else {
            base.bezelHighlight
        }
        val ambient = if (accentOv != OverrideColor.PRESET) {
            ColorUtils.setAlphaComponent(accentOv.argb, 72)
        } else {
            base.wellAmbient
        }
        val chipStroke = if (accentOv != OverrideColor.PRESET) {
            ColorUtils.setAlphaComponent(accentOv.argb, 190)
        } else {
            base.chipStroke
        }
        val chipActiveBg = if (accentOv != OverrideColor.PRESET) {
            ColorUtils.blendARGB(accentOv.argb, Color.BLACK, 0.70f)
        } else {
            base.chipActiveBg
        }
        val chipActiveGlow = if (accentOv != OverrideColor.PRESET) {
            ColorUtils.setAlphaComponent(accentOv.argb, 224)
        } else {
            base.chipActiveGlow
        }
        val regenColor = if (regenOv != OverrideColor.PRESET) regenOv.argb else base.regen

        return ResolvedTheme(
            sourceId = base.id,
            nameRes = base.nameRes,
            layout = layoutOv ?: base.layout,
            hasOverrides = true,
            wellTop = base.wellTop,
            wellBottom = base.wellBottom,
            wellAmbient = ambient,
            bezelOuter = base.bezelOuter,
            bezelInner = base.bezelInner,
            bezelHighlight = bezelHi,
            accent = accentColor,
            cruise = cruiseColor,
            boost = boostColor,
            redline = base.redline,
            regen = regenColor,
            hv = base.hv,
            trackOff = base.trackOff,
            tickMinor = base.tickMinor,
            tickMajor = base.tickMajor,
            textHero = base.textHero,
            textSub = base.textSub,
            needleCore = base.needleCore,
            needleGlow = needleGlowColor,
            chipBg = base.chipBg,
            chipStroke = chipStroke,
            chipText = base.chipText,
            chipActiveBg = chipActiveBg,
            chipActiveGlow = chipActiveGlow,
            bloomStrength = base.bloomStrength.coerceIn(0.4f, 1.4f),
            scanlineAlpha = base.scanlineAlpha.coerceIn(0f, 0.35f),
            gridAlpha = base.gridAlpha.coerceIn(0f, 0.4f),
            vignettePulse = base.vignettePulse.coerceIn(0f, 0.8f),
            needleStyle = needleOv ?: base.needleStyle,
            faceFinish = finishOv ?: base.faceFinish,
            fxKind = base.fxKind,
            fxLevel = fx,
        )
    }

    /**
     * Smoothly interpolates visual colors and float strengths between [a] and [b] at fraction [t].
     * Discrete layout/FX enums and identity metadata snap from [a] to [b] at `t >= 0.5f`.
     */
    fun lerp(a: ResolvedTheme, b: ResolvedTheme, t: Float): ResolvedTheme {
        val k = t.coerceIn(0f, 1f)
        if (k <= 0f) return a
        if (k >= 1f) return b
        val snap = if (k >= 0.5f) b else a
        return ResolvedTheme(
            sourceId = snap.sourceId,
            nameRes = snap.nameRes,
            layout = snap.layout,
            hasOverrides = snap.hasOverrides,
            wellTop = ColorUtils.blendARGB(a.wellTop, b.wellTop, k),
            wellBottom = ColorUtils.blendARGB(a.wellBottom, b.wellBottom, k),
            wellAmbient = ColorUtils.blendARGB(a.wellAmbient, b.wellAmbient, k),
            bezelOuter = ColorUtils.blendARGB(a.bezelOuter, b.bezelOuter, k),
            bezelInner = ColorUtils.blendARGB(a.bezelInner, b.bezelInner, k),
            bezelHighlight = ColorUtils.blendARGB(a.bezelHighlight, b.bezelHighlight, k),
            accent = ColorUtils.blendARGB(a.accent, b.accent, k),
            cruise = ColorUtils.blendARGB(a.cruise, b.cruise, k),
            boost = ColorUtils.blendARGB(a.boost, b.boost, k),
            redline = ColorUtils.blendARGB(a.redline, b.redline, k),
            regen = ColorUtils.blendARGB(a.regen, b.regen, k),
            hv = ColorUtils.blendARGB(a.hv, b.hv, k),
            trackOff = ColorUtils.blendARGB(a.trackOff, b.trackOff, k),
            tickMinor = ColorUtils.blendARGB(a.tickMinor, b.tickMinor, k),
            tickMajor = ColorUtils.blendARGB(a.tickMajor, b.tickMajor, k),
            textHero = ColorUtils.blendARGB(a.textHero, b.textHero, k),
            textSub = ColorUtils.blendARGB(a.textSub, b.textSub, k),
            needleCore = ColorUtils.blendARGB(a.needleCore, b.needleCore, k),
            needleGlow = ColorUtils.blendARGB(a.needleGlow, b.needleGlow, k),
            chipBg = ColorUtils.blendARGB(a.chipBg, b.chipBg, k),
            chipStroke = ColorUtils.blendARGB(a.chipStroke, b.chipStroke, k),
            chipText = ColorUtils.blendARGB(a.chipText, b.chipText, k),
            chipActiveBg = ColorUtils.blendARGB(a.chipActiveBg, b.chipActiveBg, k),
            chipActiveGlow = ColorUtils.blendARGB(a.chipActiveGlow, b.chipActiveGlow, k),
            bloomStrength = a.bloomStrength + (b.bloomStrength - a.bloomStrength) * k,
            scanlineAlpha = a.scanlineAlpha + (b.scanlineAlpha - a.scanlineAlpha) * k,
            gridAlpha = a.gridAlpha + (b.gridAlpha - a.gridAlpha) * k,
            vignettePulse = a.vignettePulse + (b.vignettePulse - a.vignettePulse) * k,
            needleStyle = snap.needleStyle,
            faceFinish = snap.faceFinish,
            fxKind = snap.fxKind,
            fxLevel = snap.fxLevel,
        )
    }

    /** Returns true if [a] and [b] produce identical rendered visuals (ignoring identity metadata). */
    fun sameVisuals(a: ResolvedTheme, b: ResolvedTheme): Boolean =
        a.layout == b.layout &&
            a.fxLevel == b.fxLevel &&
            a.needleStyle == b.needleStyle &&
            a.faceFinish == b.faceFinish &&
            a.fxKind == b.fxKind &&
            a.wellTop == b.wellTop &&
            a.wellBottom == b.wellBottom &&
            a.wellAmbient == b.wellAmbient &&
            a.bezelOuter == b.bezelOuter &&
            a.bezelInner == b.bezelInner &&
            a.bezelHighlight == b.bezelHighlight &&
            a.accent == b.accent &&
            a.cruise == b.cruise &&
            a.boost == b.boost &&
            a.redline == b.redline &&
            a.regen == b.regen &&
            a.hv == b.hv &&
            a.trackOff == b.trackOff &&
            a.tickMinor == b.tickMinor &&
            a.tickMajor == b.tickMajor &&
            a.textHero == b.textHero &&
            a.textSub == b.textSub &&
            a.needleCore == b.needleCore &&
            a.needleGlow == b.needleGlow &&
            a.chipBg == b.chipBg &&
            a.chipStroke == b.chipStroke &&
            a.chipText == b.chipText &&
            a.chipActiveBg == b.chipActiveBg &&
            a.chipActiveGlow == b.chipActiveGlow &&
            a.bloomStrength == b.bloomStrength &&
            a.scanlineAlpha == b.scanlineAlpha &&
            a.gridAlpha == b.gridAlpha &&
            a.vignettePulse == b.vignettePulse
}
