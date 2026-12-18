package app.mg4dash.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.graphics.ColorUtils
import app.mg4dash.R

/**
 * The volume bar in MG4Dash's style, the same size and place as the car's (1920 × 180 at the top, 18/12), opaque: the
 * car's own stays under it and takes the finger, so the track and the thumb are exactly over its slider.
 */
internal class VolumePanel(base: Context) {
    enum class Kind(val label: Int, val icon: Int) {
        MEDIA(R.string.vol_media, R.drawable.ic_music),
        GUIDANCE(R.string.vol_guidance, R.drawable.ic_navigation),
        PHONE(R.string.vol_phone, R.drawable.ic_phone),
        RINGTONE(R.string.vol_ringtone, R.drawable.ic_bell),
        VOICE(R.string.vol_voice, R.drawable.ic_mic),
    }

    data class Shown(val kind: Kind, val level: Int, val max: Int)

    companion object {
        const val W = 1920
        const val H = 180
        /** The car's slider: its track's ends and middle line. */
        const val TRACK_L = 200f
        const val TRACK_R = 1772f
        const val TRACK_Y = 120f
        private const val TRACK_H = 20f
        private const val THUMB = 44f

        fun thumbX(s: Shown): Float = TRACK_L + (TRACK_R - TRACK_L) * (s.level.toFloat() / s.max.coerceAtLeast(1)).coerceIn(0f, 1f)
    }

    private val c = Themes.themed(base, big = false)
    private val soft = Soft.on(c)
    private val light = ColorUtils.calculateLuminance(Themes.color(c, R.color.bg_bottom)) > .5
    private fun solid(res: Int, over: Int) = Themes.color(c, res).let { if (it ushr 24 == 255) it else ColorUtils.compositeColors(it, over) }
    val panel = solid(R.color.panel, Themes.color(c, R.color.bg_bottom) or (0xFF shl 24))
    private val chip = solid(R.color.button_idle, panel)
    private val track = solid(R.color.gauge_off, panel)
    /** What is on: the chosen colour, its full tone in the light Soft look. */
    private val on: Int = if (light && soft) solid(R.color.lit, panel) else Themes.select(c)
    private val icon = Themes.color(c, R.color.icon)
    private val name = Themes.color(c, R.color.text_sub)
    private val number = Themes.color(c, R.color.text_value)
    private val muted = ColorUtils.blendARGB(Themes.color(c, R.color.text_disabled), name, .45f)
    private val chipRadius = if (soft) 28f else Themes.dimen(c, R.attr.mgRadiusButton, 12f)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private val icons = Kind.values().associateWith { c.getDrawable(it.icon)!!.mutate() }
    private val mute = c.getDrawable(R.drawable.ic_volume_off)!!.mutate()
    private val labels = Kind.values().associateWith { c.getString(it.label) }
    private val r = RectF()

    fun draw(canvas: Canvas, s: Shown) {
        val off = s.level <= 0
        fill.color = panel
        canvas.drawRect(0f, 0f, W.toFloat(), H.toFloat(), fill)

        fill.color = chip
        r.set(56f, 47f, 152f, 143f); canvas.drawRoundRect(r, chipRadius, chipRadius, fill)
        (if (off) mute else icons.getValue(s.kind)).let { it.setTint(if (off) muted else icon); it.setBounds(78, 69, 130, 121); it.draw(canvas) }

        text.textSize = 32f; text.color = name; text.textAlign = Paint.Align.LEFT
        canvas.drawText(labels.getValue(s.kind), TRACK_L, 38f - text.ascent(), text)
        text.textSize = 56f; text.color = if (off) muted else number; text.textAlign = Paint.Align.RIGHT
        canvas.drawText(s.level.coerceAtLeast(0).toString(), 1868f, TRACK_Y + 56f * .711f / 2, text)

        val x = thumbX(s)
        fill.color = track
        r.set(TRACK_L, TRACK_Y - TRACK_H / 2, TRACK_R, TRACK_Y + TRACK_H / 2); canvas.drawRoundRect(r, TRACK_H / 2, TRACK_H / 2, fill)
        if (!off) { fill.color = on; r.right = x; canvas.drawRoundRect(r, TRACK_H / 2, TRACK_H / 2, fill) }
        // A light shadow, then the thumb
        fill.color = if (light) 0x1F000000 else 0x47000000
        canvas.drawCircle(x, TRACK_Y + 2f, THUMB / 2 + 2f, fill)
        fill.color = if (light) 0xFFFFFFFF.toInt() else 0xFFF4FBFF.toInt()
        canvas.drawCircle(x, TRACK_Y, THUMB / 2, fill)
        if (light) { line.color = 0xFFCFD5DC.toInt(); canvas.drawCircle(x, TRACK_Y, THUMB / 2 - 1f, line) }
    }
}
