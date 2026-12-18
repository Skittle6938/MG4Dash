package app.mg4dash.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.graphics.ColorUtils
import app.mg4dash.R

/**
 * The volume bar in MG4Dash's style (1920 × 90 at the top, opaque, 18/12): everything on one line. The car's own does not
 * open meanwhile ([VolumeBar]).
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
        const val H = 90
        private const val MID = H / 2f
        /** The track's ends. */
        const val TRACK_L = 420f
        const val TRACK_R = 1760f
        private const val TRACK_H = 16f
        private const val THUMB = 40f
        private const val NAME_L = 124f
        /** The name's room: smaller rather than cut. */
        internal const val NAME_W = 270f

        /** A finger put down at [x] takes the thumb: on the track or just beside it, not on the name nor on the number. */
        fun onTrack(x: Float): Boolean = x >= TRACK_L - THUMB && x <= TRACK_R + THUMB

        /** The level under a finger at [x], whole steps, the ends beyond the track. */
        fun levelAt(x: Float, min: Int, max: Int): Int = Math.round((x - TRACK_L) / (TRACK_R - TRACK_L) * max).coerceIn(min.coerceIn(0, max), max)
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
    private val chipRadius = if (soft) 18f else Themes.dimen(c, R.attr.mgRadiusButton, 12f)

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
        r.set(40f, 15f, 100f, 75f); canvas.drawRoundRect(r, chipRadius, chipRadius, fill)
        (if (off) mute else icons.getValue(s.kind)).let { it.setTint(if (off) muted else icon); it.setBounds(52, 27, 88, 63); it.draw(canvas) }

        val label = labels.getValue(s.kind)
        text.textSize = 28f; text.color = name; text.textAlign = Paint.Align.LEFT
        val w = text.measureText(label); if (w > NAME_W) text.textSize = 28f * NAME_W / w
        canvas.drawText(label, NAME_L, MID - (text.ascent() + text.descent()) / 2, text)
        text.textSize = 44f; text.color = if (off) muted else number; text.textAlign = Paint.Align.RIGHT
        canvas.drawText(s.level.coerceAtLeast(0).toString(), 1880f, MID + 44f * .711f / 2, text)

        val x = thumbX(s)
        fill.color = track
        r.set(TRACK_L, MID - TRACK_H / 2, TRACK_R, MID + TRACK_H / 2); canvas.drawRoundRect(r, TRACK_H / 2, TRACK_H / 2, fill)
        if (!off) { fill.color = on; r.right = x; canvas.drawRoundRect(r, TRACK_H / 2, TRACK_H / 2, fill) }
        // A light shadow, then the thumb
        fill.color = if (light) 0x1F000000 else 0x47000000
        canvas.drawCircle(x, MID + 2f, THUMB / 2 + 2f, fill)
        fill.color = if (light) 0xFFFFFFFF.toInt() else 0xFFF4FBFF.toInt()
        canvas.drawCircle(x, MID, THUMB / 2, fill)
        if (light) { line.color = 0xFFCFD5DC.toInt(); canvas.drawCircle(x, MID, THUMB / 2 - 1f, line) }
    }
}
