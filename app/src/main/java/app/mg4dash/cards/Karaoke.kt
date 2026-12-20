package app.mg4dash.cards

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.media.LyricsRepo
import app.mg4dash.media.MediaHub
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Fullscreen
import app.mg4dash.ui.LyricsOverlay
import app.mg4dash.ui.Soft
import app.mg4dash.ui.Themes
import app.mg4dash.ui.Windows

/**
 * The full-screen lyrics, opened from the Lyrics card or from the media card's button ([MediaLyrics]): its song, its
 * lyrics and what its buttons do come from its [Host].
 */
class Karaoke(private val context: Context, private val host: Host) {
    interface Host {
        val karaokeNow: MediaHub.NowPlaying
        val karaokeTrack: LyricsRepo.Track?
        /** The song's own shift of its lyrics, in ms. */
        val karaokeShiftMs: Long
        /** Said when there are no lyrics (yet). */
        val karaokeStatus: String
        fun karaokePosition(): Long
        fun setShift(ms: Long)
        fun openPicker()
        fun searchAgain()
        fun toggleOverlay()
        fun karaokeClosed()
    }

    private val prefs = LyricsCardPrefs(context)
    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()
    var isOpen = false; private set
    private var dialog: Dialog? = null
    private var rootView: View? = null
    private var rowViews: List<TextView> = emptyList()
    private var overlayButton: ImageButton? = null
    private var titleView: TextView? = null
    private var artistView: TextView? = null
    private var syncedView: LinearLayout? = null
    private var plainView: ScrollView? = null
    private var plainText: TextView? = null
    private val lyricsFace: Typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    private var textPx = 0f
    private var gap = 0
    private var screenHeight = 0
    private var reel: LyricsReel? = null
    private var shift: LyricsShift? = null
    private var box: FrameLayout? = null
    private var emptyView: View? = null
    private var emptySaid: TextView? = null
    private var emptySong: TextView? = null
    private var emptyAgain: View? = null

    private fun roundButton(on: Boolean = false) = CardKit.buttonBackground(context, on).apply { cornerRadius = dp(60).toFloat() }

    private fun rowAlpha(i: Int) = when (kotlin.math.abs(i - 3)) { 0 -> 1f; 1 -> if (i == NEXT) NEXT_ALPHA else .50f; 2 -> .36f; else -> .25f }

    fun open(activity: Activity) {
        if (isOpen || activity.isFinishing || activity.isDestroyed) return
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(32), dp(24), dp(32), dp(24))
            setBackgroundColor(Themes.color(activity, R.color.bg_bottom))
        }
        val header = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val labels = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val songTitle = TextView(activity).apply {
            text = host.karaokeNow.title.ifBlank { activity.getString(R.string.wc_lyrics) }; maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END; setTextSize(TypedValue.COMPLEX_UNIT_SP, 48f); includeFontPadding = false
            setTextColor(Themes.color(activity, R.color.text_value)); typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        val artist = TextView(activity).apply {
            text = host.karaokeNow.artist; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 33f); includeFontPadding = false; setTextColor(Themes.color(activity, R.color.text_sub)); alpha = .7f
        }
        labels.addView(songTitle)
        labels.addView(artist, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
        header.addView(labels, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(24) })
        val cross = TextView(activity).apply {
            text = "×"; gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f); includeFontPadding = false
            setTextColor(Themes.color(activity, R.color.text_value)); background = CardKit.buttonBackground(activity)
            contentDescription = activity.getString(R.string.st_close)
            setOnClickListener { close() }
        }
        val overlayToggle = ImageButton(activity).apply {
            setImageResource(R.drawable.ic_lyrics_overlay); scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setPadding(dp(26), dp(26), dp(26), dp(26)); background = roundButton(LyricsOverlay.active)
            isSelected = LyricsOverlay.active
            imageTintList = android.content.res.ColorStateList.valueOf(if (isSelected) Soft.onLit(activity, Themes.select(activity)) else Themes.color(activity, R.color.text_value))
            contentDescription = activity.getString(R.string.lyrics_shortcut_short)
            setOnClickListener { host.toggleOverlay() }
        }
        val chooseKaraoke = ImageButton(activity).apply {
            setImageResource(R.drawable.ic_lyrics_choose); scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setPadding(dp(29), dp(29), dp(29), dp(29)); background = roundButton()
            imageTintList = android.content.res.ColorStateList.valueOf(Themes.color(activity, R.color.text_value))
            contentDescription = activity.getString(R.string.ly_choose)
            setOnClickListener { host.openPicker() }
        }
        cross.background = roundButton(); cross.setTextSize(TypedValue.COMPLEX_UNIT_SP, 58f)
        header.addView(overlayToggle, LinearLayout.LayoutParams(dp(BUTTON), dp(BUTTON)).apply { marginEnd = dp(16) })
        header.addView(chooseKaraoke, LinearLayout.LayoutParams(dp(BUTTON), dp(BUTTON)).apply { marginEnd = dp(16) })
        header.addView(cross, LinearLayout.LayoutParams(dp(BUTTON), dp(BUTTON)))
        header.setOnClickListener { close() }
        root.addView(header, LinearLayout.LayoutParams(-1, -2))

        val content = FrameLayout(activity)
        val lyricsBox = FrameLayout(activity)
        content.addView(lyricsBox, FrameLayout.LayoutParams(-1, -1))
        val synced = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        val rows = (0 until 7).map { i -> TextView(activity).apply {
            gravity = Gravity.CENTER; setTextColor(if (i == 3) Themes.color(activity, R.color.text_value) else Themes.color(activity, R.color.text_sub)); includeFontPadding = false
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 1f)
            maxLines = if (i == 3 || i == NEXT) 2 else 1; ellipsize = android.text.TextUtils.TruncateAt.END
            alpha = rowAlpha(i)
            if (i == 3 || i == NEXT) setLineSpacing(0f, 1.08f)
        } }
        rows.forEachIndexed { i, line ->
            val lp = LinearLayout.LayoutParams(-1, -2)
            if (i == 3) { lp.topMargin = dp(18); lp.bottomMargin = dp(18) } else { lp.topMargin = dp(7); lp.bottomMargin = dp(7) }
            synced.addView(line, lp)
        }
        lyricsBox.addView(synced, FrameLayout.LayoutParams(-1, -1))
        synced.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) synced.post { fit(); draw() } }
        val lyricsReel = LyricsReel(activity).apply { visibility = View.GONE; position = { host.karaokePosition() }; setPadding(dp(12), 0, dp(12), 0) }
        lyricsBox.addView(lyricsReel, FrameLayout.LayoutParams(-1, -1))
        reel = lyricsReel
        val scroll = ScrollView(activity).apply { isFillViewport = true; visibility = View.GONE }
        val plain = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f); setTextColor(Themes.color(activity, R.color.text_value))
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); gravity = Gravity.CENTER_HORIZONTAL
            setLineSpacing(dp(7).toFloat(), 1.12f); setPadding(dp(12), dp(24), dp(12), dp(32))
        }
        scroll.addView(plain, android.widget.FrameLayout.LayoutParams(-1, -2))
        lyricsBox.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        // No lyrics (yet): what is going on, for which song, and "search again" when nothing was found (26/11)
        val empty = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; visibility = View.GONE }
        val emptyText = TextView(activity).apply {
            gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_SP, 44f); typeface = Typeface.DEFAULT_BOLD
            setTextColor(Themes.color(activity, R.color.text_sub))
        }
        val emptyFor = TextView(activity).apply {
            gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f); setTextColor(Themes.color(activity, R.color.text_title))
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val emptyButton = app.mg4dash.ui.Rows.actionButton(activity, activity.getString(R.string.ly_search_again)) { host.searchAgain() }.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f); minHeight = dp(76); setPadding(dp(40), 0, dp(40), 0)
        }
        empty.addView(emptyText, LinearLayout.LayoutParams(-1, -2))
        empty.addView(emptyFor, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        empty.addView(emptyButton, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(36) })
        content.addView(empty, FrameLayout.LayoutParams(-1, -1))
        val shiftColumn = LyricsShift(activity, big = true) { host.setShift(it) }.apply { visibility = View.GONE }
        content.addView(shiftColumn, FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = dp(8) })
        shift = shiftColumn; box = lyricsBox
        emptyView = empty; emptySaid = emptyText; emptySong = emptyFor; emptyAgain = emptyButton
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(12) })

        rowViews = rows; titleView = songTitle; artistView = artist
        syncedView = synced; plainView = scroll; plainText = plain; rootView = root
        isOpen = true
        MediaHub.karaokeShown = true
        overlayButton = overlayToggle
        dialog = Windows.fullscreen(activity, root,
            prepare = { d ->
                d.window?.apply {
                    addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
                    decorView.systemUiVisibility = activity.window.decorView.systemUiVisibility
                    decorView.viewTreeObserver.addOnWindowFocusChangeListener { hasFocus ->
                        if (hasFocus && decorView.viewTreeObserver.isAlive) Fullscreen.applyDecor(decorView, Prefs(activity).fullscreen)
                    }
                }
            },
            shown = { d ->
                d.window?.apply {
                    Fullscreen.applyDecor(decorView, Prefs(activity).fullscreen)
                    clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
                    setBackgroundDrawable(ColorDrawable(Themes.color(activity, R.color.bg_bottom)))
                    setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                    addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                    attributes = attributes.apply { dimAmount = .18f }
                }
                d.window?.decorView?.post {
                    val dialogHeight = d.window?.decorView?.height ?: 0
                    if (dialogHeight > 0) {
                        screenHeight = dialogHeight
                        fitSong()
                        gap = (dialogHeight * .012f).toInt()
                        rowViews.forEach { row ->
                            val lp = row.layoutParams as? LinearLayout.LayoutParams
                            if (lp != null) { lp.topMargin = gap; lp.bottomMargin = gap; row.layoutParams = lp }
                        }
                        syncedView?.post { fit() }
                    }
                }
                paintShift()
                root.alpha = .5f; root.scaleX = .97f; root.scaleY = .97f
                root.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start()
                draw()
            },
            onDismiss = {
                isOpen = false; MediaHub.karaokeShown = false; dialog = null; rowViews = emptyList(); rootView = null; reel?.run(false); reel = null
                shift = null; box = null; emptyView = null; emptySaid = null; emptySong = null; emptyAgain = null
                titleView = null; artistView = null
                overlayButton = null
                syncedView = null; plainView = null; plainText = null
                host.karaokeClosed()
            }
        )
    }

    /** The karaoke's text size from its room and the song, as for the card. */
    fun fit() {
        val area = syncedView ?: return
        val w = area.width; val h = area.height
        if (w <= 0 || h <= 0) return
        val t = host.karaokeTrack
        val lyrics = t?.synced?.map { it.second } ?: t?.plain?.lines().orEmpty()
        val others = rowViews.size - 2
        val px = LyricsFit.size(w - dp(24), h - rowViews.size * 2 * gap - dp(12), lyrics, 2, others, .58f, 0,
            minPx = dp(18).toFloat(), maxPx = h * .2f)
        rowViews.forEachIndexed { index, row ->
            row.setTextSize(TypedValue.COMPLEX_UNIT_PX, if (index == 3 || index == NEXT) px else px * .58f)
        }
        textPx = px
    }

    private fun close() {
        val d = dialog ?: return
        rootView?.animate()?.alpha(.4f)?.setDuration(130)?.withEndAction { d.dismiss() } ?: d.dismiss()
    }

    fun draw() {
        if (!isOpen) return
        val t = host.karaokeTrack
        val synced = t?.synced
        paintShift()
        if (synced == null) {
            reel?.let { it.visibility = View.GONE; it.run(false) }
            val none = t?.plain == null
            syncedView?.visibility = View.INVISIBLE
            plainView?.visibility = if (!none) View.VISIBLE else View.GONE
            plainText?.let { pt ->
                pt.text = t?.plain.orEmpty()
                // Near the synced karaoke's current line (27/11: the fixed 22 sp was tiny on the full screen), scrolled
                val px = maxOf(textPx * PLAIN_SCALE, dp(30).toFloat())
                if (pt.textSize != px) pt.setTextSize(TypedValue.COMPLEX_UNIT_PX, px)
            }
            emptyView?.visibility = if (none) View.VISIBLE else View.GONE
            if (none) {
                val said = host.karaokeStatus
                emptySaid?.text = said
                val m = host.karaokeNow
                emptySong?.text = if (LyricsRepo.searchable(m)) context.getString(R.string.ly_for, m.title, m.artist) else ""
                // "Search again" once a search ended without lyrics, not while one runs nor without a song
                val ended = LyricsRepo.searchable(m) && said.isNotBlank() && said != context.getString(R.string.ly_searching) &&
                    said != context.getString(R.string.ly_wifi_only)
                emptyAgain?.visibility = if (ended) View.VISIBLE else View.GONE
            }
            return
        }
        emptyView?.visibility = View.GONE
        // The rows keep their place (their size fits the text), the reel draws the lines and scrolls (26/11)
        syncedView?.visibility = View.INVISIBLE
        plainView?.visibility = View.GONE
        reel?.let { r ->
            r.visibility = View.VISIBLE
            r.setLines(synced)
            if (textPx > 0f) r.style(textPx, .58f, 2, Themes.color(context, R.color.text_value), Themes.color(context, R.color.text_sub), lyricsFace)
            r.run(isOpen && host.karaokeNow.playing)
            r.invalidate()
        }
    }

    /** The arrows: with synced lyrics only, when the setting allows them. */
    fun paintShift() {
        val k = shift ?: return
        val on = host.karaokeTrack?.synced != null && prefs.shiftArrows
        k.paint(host.karaokeShiftMs)
        if ((k.visibility == View.VISIBLE) == on) return
        k.visibility = if (on) View.VISIBLE else View.GONE
        // The lyrics kept in the middle, clear of the arrows on both sides
        box?.let { b ->
            val lp = b.layoutParams as FrameLayout.LayoutParams
            lp.marginStart = if (on) dp(208) else 0; lp.marginEnd = lp.marginStart; b.layoutParams = lp
        }
    }

    /** The pill's button, on or off. */
    fun paintOverlayButton() { overlayButton?.let { paintOverlay(it); it.background = roundButton(LyricsOverlay.active) } }

    /** Another song: its title and artist. */
    fun song(m: MediaHub.NowPlaying) { titleView?.text = m.title; artistView?.text = m.artist; fitSong() }

    /** The title and the artist as large as the buttons' row allows (the lyrics lose no room), a long one smaller so it shows whole. */
    private fun fitSong() {
        if (screenHeight <= 0) return
        fun fit(v: TextView?, large: Float, small: Float) {
            v ?: return
            val px = screenHeight * large
            v.setTextSize(TypedValue.COMPLEX_UNIT_PX, px)
            val room = (v.parent as? View)?.width ?: 0
            val wide = v.paint.measureText(v.text.toString())
            if (room > 0 && wide > room) v.setTextSize(TypedValue.COMPLEX_UNIT_PX, maxOf(px * room / wide * .99f, screenHeight * small))
        }
        fit(titleView, .068f, .042f); fit(artistView, .046f, .030f)
    }

    fun dismiss() { dialog?.dismiss() }

    companion object {
        /** Every round button of the full screen, in dp: closing, choosing, the pill, and the shift's arrows. */
        const val BUTTON = 100

        /** The plain lyrics, relative to the synced current line's size. */
        private const val PLAIN_SCALE = .8f

        /** The pill's button, here and on the Lyrics card. */
        fun paintOverlay(b: ImageButton) {
            val on = LyricsOverlay.active
            b.isSelected = on
            b.imageTintList = android.content.res.ColorStateList.valueOf(if (on) Soft.onLit(b.context, Themes.select(b.context)) else Themes.color(b.context, R.color.text_value))
            b.background = CardKit.buttonBackground(b.context, on)
        }
    }
}
