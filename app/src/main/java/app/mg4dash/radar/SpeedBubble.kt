package app.mg4dash.radar

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import app.mg4dash.R
import app.mg4dash.cards.CardScope
import app.mg4dash.system.Prefs
import app.mg4dash.system.Units
import kotlinx.coroutines.launch

/**
 * The speed over the Android Auto card's map (21/12), an option of the alerter, off by default: a round bubble with the
 * speed, orange then red at the alerter's own thresholds, the limit sign on its lower right, and in a camera zone a red
 * ring with a small camera on its upper right. Only "in a zone": never where the camera is. It takes no touch.
 * Always dark, over a light or a dark map.
 */
class SpeedBubble(context: Context) : View(context) {
    private val prefs = Prefs(context)
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val camera = context.getDrawable(R.drawable.ic_radar_zone)!!
    private var s = RadarRepo.State()

    init { visibility = GONE; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    private val follow = CardScope()
    /** The option, the colours or the unit changed while the map is there: at once. Held here, the settings keep it weakly. */
    private val changed = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> show(s) }

    /** The map is on screen, or not. */
    fun follow(on: Boolean) {
        if (on == follow.running) return
        if (on) prefs.raw.registerOnSharedPreferenceChangeListener(changed) else prefs.raw.unregisterOnSharedPreferenceChangeListener(changed)
        follow.set(on) { launch { RadarRepo.state.collect { show(it) } } }
        if (!on) show(RadarRepo.State())
    }

    /** Shown with the option on and a speed: the alerter gives none while off. */
    internal fun show(state: RadarRepo.State) {
        s = state
        visibility = if (prefs.radarOnMap && state.speedKmh != null) VISIBLE else GONE
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((WIDTH * d).toInt(), (HEIGHT * d).toInt())

    override fun onDraw(c: Canvas) {
        val speed = s.speedKmh ?: return
        val miles = Units.miles(context)
        val zone = s.zone != null
        c.save(); c.scale(d, d)
        // The bubble and its ring
        p.style = Paint.Style.FILL; p.color = 0xE60A0D12.toInt(); c.drawCircle(CX, CY, RADIUS, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 4f; p.color = if (zone) RED else 0xFF39424E.toInt()
        c.drawCircle(CX, CY, RADIUS - 2f, p)
        p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER
        val txt = Speeds.toUnit(speed, miles).toString()
        p.typeface = medium; p.textSize = if (txt.length >= 3) 37f else 45f
        p.color = when {
            !prefs.radarVisual -> WHITE
            s.level == Level.STRONG -> RED
            s.level == Level.LIGHT -> ORANGE
            else -> WHITE
        }
        c.drawText(txt, CX, CY + 7f, p)
        p.typeface = Typeface.DEFAULT; p.textSize = 16f; p.color = 0xFFA0AEC0.toInt()
        c.drawText(Units.speedUnit(context), CX, CY + 26f, p)
        // The sign, when the limit is known; the camera in a zone
        s.shownLimit?.let { limit ->
            badge(c, SIGN_Y, SIGN_R)
            RadarCard.drawSign(c, p, BADGE_X, SIGN_Y, SIGN_R, Speeds.toUnit(limit.toFloat(), miles).toString(), grey = !zone && s.estimated)
        }
        if (zone) {
            badge(c, CAMERA_Y, BADGE_R)
            p.color = 0xFFD32F2F.toInt(); c.drawCircle(BADGE_X, CAMERA_Y, BADGE_R, p)
            val r = 16
            camera.setBounds(BADGE_X.toInt() - r, CAMERA_Y.toInt() - r, BADGE_X.toInt() + r, CAMERA_Y.toInt() + r); camera.draw(c)
        }
        c.restore()
    }

    /** The dark edge between a badge and the bubble's ring. */
    private fun badge(c: Canvas, y: Float, r: Float) { p.style = Paint.Style.FILL; p.color = 0xFF0A0D12.toInt(); c.drawCircle(BADGE_X, y, r + 3f, p) }

    companion object {
        /** The view's size, and its place over the map, in dp: on the left, above Maps' arrival bar. */
        const val WIDTH = 130
        const val HEIGHT = 121
        const val LEFT = 14
        const val BOTTOM = 79
        private const val RADIUS = 49f
        private const val CX = 49f
        private const val CY = 59f
        /** The limit sign a little larger than the camera's badge (21/12). */
        private const val SIGN_R = 27f
        private const val BADGE_R = 23f
        private const val BADGE_X = 100f
        private const val SIGN_Y = 91f
        private const val CAMERA_Y = 27f
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val ORANGE = 0xFFFF9100.toInt()
        private const val RED = 0xFFFF5252.toInt()
    }
}
