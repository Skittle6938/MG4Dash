package app.mg4dash

import android.location.Location
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.car.VehicleState
import app.mg4dash.map.LocationRepo
import app.mg4dash.media.MediaHub
import app.mg4dash.pages.PhoneActivity
import app.mg4dash.system.Apps
import app.mg4dash.ui.HomeSlots.Card
import app.mg4dash.ui.put
import app.mg4dash.ui.putImage

internal fun MainActivity.wireMedia() {
    b.mediaPlay.setOnClickListener { MediaHub.playPause() }
    // Long press on play / pause: sound settings (Sound page)
    b.mediaPlay.setOnLongClickListener { startActivity(android.content.Intent(this, app.mg4dash.pages.SoundActivity::class.java)); true }
    b.mediaNext.setOnClickListener { MediaHub.next() }
    b.mediaPrev.setOnClickListener { MediaHub.previous() }
    // The chips switch the displayed source; the app only opens by touching the cover / info.
    // Source at the top left ("Radio ▾"): a touch opens the list of available sources
    listOf(b.srcRadio, b.srcMedia, b.srcAa).forEach { it.visibility = View.GONE }
    app.mg4dash.ui.SourceMenu.attach(this, b.mediaSource)
    // Its options on a long press, as the other cards (28/11): the start source and playback, from Settings
    listOf(b.mediaCard, b.mediaInfo).forEach { it.setOnLongClickListener { mediaOptions(); true } }
    b.mediaInfo.setOnClickListener {
        if (MediaHub.openCarPlayNowPlaying() || MediaHub.openServiceMediaApp()) return@setOnClickListener
        val integratedRadio = app.mg4dash.radio.bridge.BridgeInstall.isIntegratedActive(this)
        when (val t = MediaHub.tapTarget()) {
            is MediaHub.Tap.Open -> {
                if (integratedRadio &&
                    (t.cn.packageName == app.mg4dash.radio.bridge.BridgeInstall.A9_PKG ||
                        t.cn.packageName == app.mg4dash.radio.bridge.BridgeInstall.P_SCREEN) &&
                    showPage(app.mg4dash.ui.Dock.Page.RADIO)) {
                    return@setOnClickListener
                }
                Apps.open(this, t.cn, "Media")
            }
            MediaHub.Tap.Radio -> {
                if (integratedRadio && showPage(app.mg4dash.ui.Dock.Page.RADIO)) return@setOnClickListener
                Apps.openStockRadio(this)
            }
            MediaHub.Tap.Web -> showWebPage()
            MediaHub.Tap.Nothing -> app.mg4dash.system.Log.i("Media", "media card touched: no app to open for this source")
        }
    }
}

internal fun MainActivity.renderMediaUi(m: MediaHub.NowPlaying) {
    if (!m.available) {
        b.mediaSource.put(getString(R.string.title_media) + "  ▾")
        b.mediaTitle.put(getString(R.string.no_media))
        b.mediaArtist.put(getString(R.string.media_hint))
        b.mediaAlbum.put("")
    } else {
        b.mediaSource.put(m.source.ifEmpty { getString(R.string.title_media) } + "  ▾")
        b.mediaTitle.put(m.title.ifEmpty { m.source })
        b.mediaArtist.put(m.artist)
        b.mediaAlbum.put(m.album)
    }
    // The card's option (#36, 05/12): no cover, the card see-through as without one, title and artist kept
    val art = m.art.takeUnless { prefs.mediaHideArt }
    if (shownArt !== art) { shownArt = art; b.mediaArt.setImageBitmap(art) }
    mediaStyle?.update(art, m.packageName == "com.saicmotor.radio", m.artLogo)
    mediaStyle?.radioLines(m.analog, m.radioText)
    b.mediaArtPlaceholder.visibility = if (art == null) View.VISIBLE else View.INVISIBLE
    b.mediaPlay.putImage(if (m.playing) R.drawable.ic_pause else R.drawable.ic_play)
    // Without a picture the texts are centred: the missing bar must not keep its place
    b.mediaProgress.visibility = if (m.durationMs > 0) View.VISIBLE else if (m.art == null) View.GONE else View.INVISIBLE
    if (m.durationMs > 0) b.mediaProgress.progress = (m.positionMs * 1000 / m.durationMs).toInt()
    val controls = m.available
    b.mediaPlay.isEnabled = controls; b.mediaNext.isEnabled = controls; b.mediaPrev.isEnabled = controls
}

/** The media in a quarter: a smaller title and play button, the buttons closer, so that they never leave the place. */
internal fun MainActivity.mediaQuarter(on: Boolean) {
    val sp = resources.displayMetrics.scaledDensity
    val base = mediaBase ?: floatArrayOf(b.mediaTitle.textSize / sp, b.mediaPlay.layoutParams.height.toFloat(), b.mediaControls.paddingTop.toFloat())
        .also { mediaBase = it }
    b.mediaTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (on) minOf(22f, base[0]) else base[0])
    val h = if (on) minOf(dp(58).toFloat(), base[1]) else base[1]
    if (b.mediaPlay.layoutParams.height != h.toInt()) b.mediaPlay.layoutParams = b.mediaPlay.layoutParams.apply { height = h.toInt() }
    // Its icon as big as before: less padding in the lower button
    val pad = (h * 14f / 72f).toInt()
    b.mediaPlay.setPadding(pad, pad, pad, pad)
    b.mediaControls.setPadding(b.mediaControls.paddingLeft, if (on) dp(4) else base[2].toInt(), b.mediaControls.paddingRight, b.mediaControls.paddingBottom)
}

internal fun MainActivity.renderShortcuts() {
    // Grid by the size of the place (#97) and the size step chosen there (Shortcuts.grid)
    app.mg4dash.shortcuts.Shortcuts.render(this, shortcutsHolder, shortcutsPage, frameOf(Card.SHORTCUTS)?.slot?.size) { p ->
        shortcutsPage = p; renderShortcuts()
    }
}

/** Three favourite contacts, chosen from the phone book; touch = call, long press = change. */
internal fun MainActivity.renderPhoneFavs() {
    val g = secondary[Card.PHONE]?.grid ?: return
    g.removeAllViews()
    // 2 or 3 shortcuts on one line, 4, 6 or 8 on two lines; icon and name reduced on two lines
    val n = app.mg4dash.shortcuts.PhoneFavorites.count(prefs)
    val cols = app.mg4dash.shortcuts.PhoneFavorites.columns(n)
    val twoRows = n > 3
    g.orientation = if (twoRows) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
    val d = resources.displayMetrics.density
    val refresh = { renderPhoneFavs() }
    var line: LinearLayout? = null
    for (i in 0 until n) {
        val target = if (!twoRows) g else {
            if (i % cols == 0) line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }.also {
                g.addView(it, LinearLayout.LayoutParams(-1, 0, 1f))
            }
            line!!
        }
        val fav = app.mg4dash.shortcuts.PhoneFavorites.get(prefs, i)
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding((8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt())
            setBackgroundResource(R.drawable.bg_dock_item)
            isClickable = true; isFocusable = true
            setOnClickListener {
                if (fav == null) app.mg4dash.shortcuts.PhoneFavorites.edit(this@renderPhoneFavs, i, refresh)
                else PhoneActivity.placeCall(this@renderPhoneFavs, fav.number)
            }
            setOnLongClickListener { app.mg4dash.shortcuts.PhoneFavorites.edit(this@renderPhoneFavs, i, refresh); true }
        }
        val icon = when { !twoRows && n == 2 -> 64; !twoRows -> 56; cols <= 2 -> 40; else -> 34 }
        val textSp = when { !twoRows -> 24f; cols <= 2 -> 21f; cols == 3 -> 19f; else -> 17f }
        if (twoRows) cell.setPadding((6 * d).toInt(), (4 * d).toInt(), (6 * d).toInt(), (4 * d).toInt())
        cell.addView(ImageView(this).apply {
            setImageResource(if (fav == null) R.drawable.ic_plus else R.drawable.ic_phone)
            setColorFilter(color(if (fav == null) R.color.text_title else R.color.accent_energy))
        }, LinearLayout.LayoutParams((icon * d).toInt(), (icon * d).toInt()))
        if (fav != null) cell.addView(TextView(this).apply {
            text = app.mg4dash.system.PhoneNumbers.name(this@renderPhoneFavs, fav.name, fav.number); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER
            setTextColor(color(R.color.text_value)); setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ((if (twoRows) 4 else 8) * d).toInt() })
        target.addView(cell, LinearLayout.LayoutParams(0, -1, 1f).apply {
            marginStart = (4 * d).toInt(); marginEnd = (4 * d).toInt(); topMargin = ((if (twoRows) 4 else 6) * d).toInt()
        })
    }
}

internal fun MainActivity.renderLocation(loc: Location?, s: VehicleState) {
    b.mapEmpty.visibility = if ((isShown(Card.MAP) || floatHost.mapDetached) && mapAppController.view == null && (loc == null || !mapCard.available)) View.VISIBLE else View.GONE
    if (!mapCard.available) b.mapEmpty.text = getString(R.string.map_unavailable)
    val speed = s.speedKmh?.takeIf { it >= 0f } ?: loc?.takeIf { it.hasSpeed() }?.speed?.times(3.6f)
    b.mapSpeed.put(speed?.let { app.mg4dash.system.Units.speedText(this, it) } ?: "— ${app.mg4dash.system.Units.speedUnit(this)}")
    b.mapInfo.put(listOfNotNull(
        loc?.takeIf { it.hasBearing() }?.let { getString(R.string.heading, LocationRepo.cardinal(it.bearing)) },
        loc?.takeIf { it.hasAltitude() }?.let { getString(R.string.altitude, Math.round(it.altitude).toInt()) },
    ).joinToString(" · "))
    loc?.let { mapCard.update(it) }
}
