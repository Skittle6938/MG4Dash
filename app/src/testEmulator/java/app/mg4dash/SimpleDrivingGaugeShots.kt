package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.view.View
import android.view.ViewGroup
import app.mg4dash.SimpleHomeBench.all
import app.mg4dash.SimpleHomeBench.home
import app.mg4dash.ui.DriftGaugeMath.DriftGaugeTelemetry
import app.mg4dash.ui.DriftGaugeMath.GaugeConsSource
import app.mg4dash.ui.DriftGaugeThemes
import app.mg4dash.ui.DriftGaugeThemes.FaceFinish
import app.mg4dash.ui.DriftGaugeThemes.FxLevel
import app.mg4dash.ui.DriftGaugeThemes.ModeLayout
import app.mg4dash.ui.DriftGaugeThemes.NeedleStyle
import app.mg4dash.ui.DriftGaugeThemes.OverrideColor
import app.mg4dash.ui.SimpleDrivingPage
import app.mg4dash.ui.SimplePages.Page
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Generates high-resolution 1920x720 screenshots of the 5 radically different
 * handcrafted Drive-Mode layouts (Normal Arc, Eco Balance, Sport Impact, Snow Dial,
 * Custom Drift), Eco Balance game states, Custom overrides, and Light-mode checks.
 */
@Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class SimpleDrivingGaugeShots {
    private val bench = SimpleHomeBench
    private val dir = File("/Users/test/.gemini/antigravity/brain/0eeab004-4de7-44ae-a8e3-858c6e856094/screenshots/v2").apply { mkdirs() }

    private val fxTime = 1_650L

    private val cover: Bitmap by lazy {
        val n = 720
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(
            0f, 0f, n.toFloat(), n.toFloat(),
            intArrayOf(0xFF0E1330.toInt(), 0xFF7B2B88.toInt(), 0xFFFF8E53.toInt()),
            null, Shader.TileMode.CLAMP,
        )
        c.drawRect(0f, 0f, n.toFloat(), n.toFloat(), p)
        p.shader = null
        p.color = 0xFFFFE5A8.toInt()
        c.drawCircle(n * 0.62f, n * 0.4f, n * 0.16f, p)
        b
    }

    @Before fun fresh() = bench.reset()

    private fun clip(root: View, bmp: Bitmap, ground: Bitmap) {
        fun walk(v: View) {
            if (v.visibility != View.VISIBLE || v.width == 0 || v.alpha == 0f) return
            if (v.clipToOutline) {
                val o = android.graphics.Outline().also { v.outlineProvider?.getOutline(v, it) }
                val r = android.graphics.Rect()
                if (o.getRect(r) && o.radius > 0) {
                    val at = IntArray(2).also { v.getLocationInWindow(it) }
                    val piece = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
                    val c = Canvas(piece)
                    val p = Paint(Paint.ANTI_ALIAS_FLAG)
                    c.drawRoundRect(0f, 0f, v.width.toFloat(), v.height.toFloat(), o.radius, o.radius, p)
                    p.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
                    c.drawBitmap(bmp, -at[0].toFloat(), -at[1].toFloat(), p)
                    val out = Canvas(bmp)
                    out.save()
                    out.clipRect(at[0], at[1], at[0] + v.width, at[1] + v.height)
                    out.drawBitmap(ground, 0f, 0f, null)
                    out.restore()
                    out.drawBitmap(piece, at[0].toFloat(), at[1].toFloat(), null)
                }
            }
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
    }

    private fun save(a: MainActivity, name: String) {
        bench.idle()
        bench.layout(a)
        val bmp = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        a.window.decorView.draw(Canvas(bmp))
        val ground = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888).apply { eraseColor(bmp.getPixel(1916, 1)) }
        clip(a.window.decorView, bmp, ground)
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        ground.recycle()
    }

    private fun openPage(
        themeStyle: Int = 2,
        light: Boolean = false,
        driveMode: Int = DriftGaugeThemes.MODE_NORMAL,
        hv: Boolean = true,
        kw: Float = 128f,
        consPer100: Float = 22.8f,
        tripAvgPer100: Float = 15.6f,
        volts: Float = 374.2f,
        restVolts: Float = 398f,
        minVolts: Float = 366f,
        unit: Int = 2,
        customLayout: Int = 0,
        accentOverride: Int = 0,
        regenOverride: Int = 0,
        needleOverride: Int = 0,
        finishOverride: Int = 0,
        fxLevelId: Int = FxLevel.ARCADE_MAX.id,
        fxTimeMs: Long = fxTime,
    ): MainActivity {
        bench.reset()
        val a = bench.open(themeStyle, light) {
            putInt("simple_start", Page.DRIVING.ordinal)
            putBoolean("simple_gauge_hv", hv)
            putInt("simple_gauge_unit", unit)
            putBoolean("simple_gauge_sweep", false)
            putInt("simple_gauge_layout", customLayout)
            putInt("simple_gauge_accent", accentOverride)
            putInt("simple_gauge_regen_color", regenOverride)
            putInt("simple_gauge_needle", needleOverride)
            putInt("simple_gauge_finish", finishOverride)
            putInt("simple_gauge_fx", fxLevelId)
            putInt("battery_model", 64)
        }
        bench.car.value = bench.car.value.copy(driveMode = driveMode, regenLevel = 2, speedKmh = 92f)
        bench.play(cover)
        val page = all(home(a).pane.view).filterIsInstance<SimpleDrivingPage>().single()
        val resolved = DriftGaugeThemes.resolve(
            driveMode = driveMode,
            customLayout = customLayout,
            accentOverride = accentOverride,
            regenOverride = regenOverride,
            needleOverride = needleOverride,
            finishOverride = finishOverride,
            fxLevelId = fxLevelId,
        )
        page.gauge.setThemeForTest(resolved, fxTimeMs = fxTimeMs)
        val isRegen = kw < 0f
        page.gauge.setSnapshotForTest(
            DriftGaugeTelemetry(
                kw = kw,
                volts = volts,
                amps = kw * 2.67f,
                consPer100 = consPer100,
                tripAvgPer100 = tripAvgPer100,
                consSource = GaugeConsSource.INSTANT,
                speedKmh = if (isRegen) 68f else 92f,
            ),
            holdDrawKw = if (isRegen) 0f else maxOf(144f, kw),
            holdRegenKw = if (isRegen) maxOf(46f, -kw) else 0f,
            peakDrawKw = maxOf(144f, kw),
            peakRegenKw = if (isRegen) maxOf(46f, -kw) else 0f,
            minVolts = minVolts,
            restVolts = restVolts,
        )
        return a
    }

    @Test fun fiveModePersonalitiesDark() {
        // 1. Normal — clean OLED arc
        save(openPage(driveMode = DriftGaugeThemes.MODE_NORMAL, hv = false, kw = 64f, consPer100 = 16.4f), "mode_01_normal_hv_off")
        save(openPage(driveMode = DriftGaugeThemes.MODE_NORMAL, hv = true, kw = 64f, consPer100 = 16.4f), "mode_01_normal_hv_on")
        // 2. Eco Balance — rich efficiency balance game (sweet spot + HV on/off + regen + heavy)
        save(openPage(driveMode = DriftGaugeThemes.MODE_ECO, hv = false, kw = 13f, consPer100 = 13.8f, tripAvgPer100 = 15.6f, volts = 396f, minVolts = 388f), "mode_02_eco_hv_off")
        save(openPage(driveMode = DriftGaugeThemes.MODE_ECO, hv = true, kw = 13f, consPer100 = 13.8f, tripAvgPer100 = 15.6f, volts = 396f, minVolts = 388f), "mode_02_eco_hv_on")
        save(openPage(driveMode = DriftGaugeThemes.MODE_ECO, hv = true, kw = -28f, consPer100 = -8.2f, tripAvgPer100 = 15.6f, volts = 408f, minVolts = 374f), "mode_02_eco_regen")
        save(openPage(driveMode = DriftGaugeThemes.MODE_ECO, hv = true, kw = 86f, consPer100 = 24.4f, tripAvgPer100 = 15.6f, volts = 376f, minVolts = 368f), "mode_02_eco_heavy")
        // 3. Sport Impact — massive bold hero numbers & roaring LED tach
        save(openPage(driveMode = DriftGaugeThemes.MODE_SPORT, hv = true, kw = 136f), "mode_03_sport_hv_on")
        save(openPage(driveMode = DriftGaugeThemes.MODE_SPORT, hv = true, kw = 148f), "mode_03_sport_redline")
        // 4. Snow Subzero — frosted glacier analog dial
        save(openPage(driveMode = DriftGaugeThemes.MODE_SNOW, hv = true, kw = 38f, consPer100 = 18.2f, volts = 389f, minVolts = 378f), "mode_04_snow_hv_on")
        save(openPage(driveMode = DriftGaugeThemes.MODE_SNOW, hv = true, kw = -18f, consPer100 = -5.4f, volts = 404f, minVolts = 378f), "mode_04_snow_regen")
        // 5. Custom Drift — wild Outrun/JDM drift cockpit
        save(openPage(driveMode = DriftGaugeThemes.MODE_CUSTOM, hv = false, kw = 136f), "mode_05_custom_drift_hv_off")
        save(openPage(driveMode = DriftGaugeThemes.MODE_CUSTOM, hv = true, kw = 136f), "mode_05_custom_drift_hv_on")
    }

    @Test fun customOverridesAndLightMode() {
        // Custom Drift with Cyan accent, Acid regen, Katana needle, Carbon weave
        save(
            openPage(
                driveMode = DriftGaugeThemes.MODE_CUSTOM,
                hv = true,
                kw = 132f,
                accentOverride = OverrideColor.CYAN.id,
                regenOverride = OverrideColor.ACID.id,
                needleOverride = NeedleStyle.KATANA_BLADE.id + 1,
                finishOverride = FaceFinish.CARBON_WEAVE.id + 1,
            ),
            "custom_override_cyan_acid_katana_carbon",
        )
        // Custom using Snow Dial layout with Magenta accent & Forged Carbon
        save(
            openPage(
                driveMode = DriftGaugeThemes.MODE_CUSTOM,
                hv = true,
                kw = 118f,
                customLayout = ModeLayout.SNOW_DIAL.id + 1,
                accentOverride = OverrideColor.MAGENTA.id,
                finishOverride = FaceFinish.FORGED_CARBON.id + 1,
                needleOverride = NeedleStyle.TWIN_ARROW.id + 1,
            ),
            "custom_override_snow_dial_magenta",
        )
        // Light mode checks across all 5 modes
        save(openPage(light = true, driveMode = DriftGaugeThemes.MODE_NORMAL, kw = 64f, consPer100 = 16.4f), "light_01_normal")
        save(openPage(light = true, driveMode = DriftGaugeThemes.MODE_ECO, kw = 13f, consPer100 = 13.8f, tripAvgPer100 = 15.6f), "light_02_eco")
        save(openPage(light = true, driveMode = DriftGaugeThemes.MODE_SPORT, kw = 136f), "light_03_sport")
        save(openPage(light = true, driveMode = DriftGaugeThemes.MODE_SNOW, kw = 38f, consPer100 = 18.2f), "light_04_snow")
        save(openPage(light = true, driveMode = DriftGaugeThemes.MODE_CUSTOM, kw = 136f), "light_05_custom")
        // Classic Dark check on Custom Drift
        save(openPage(themeStyle = 1, light = false, driveMode = DriftGaugeThemes.MODE_CUSTOM, kw = 136f), "classic_custom_drift")
    }
}
