package app.mg4dash.map

import android.content.Context
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.location.Location
import android.os.Build
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import app.mg4dash.R
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import java.io.File

/**
 * Dark OpenStreetMap map centred on the car (replaces the Android Auto tile,
 * already in the dock). Follows the position as long as the user does not move it;
 * the "recentre" button resumes following.
 */
class MapCard(private val context: Context, private val holder: ViewGroup) {

    private val map: MapView?
    private val marker: Marker?
    /** Screenshots (PC): fixed map extract, OpenStreetMap tiles provided by the tests. */
    private var preview: android.view.View? = null
    private var follow = true
    private var lastTouch = 0L
    /** One finger moves the map: awake, in full screen or in its window; otherwise (edit mode) it is left to the swipes. */
    var oneFingerPan = false

    /** Double tap on the map: full screen and back (#98), instead of osmdroid's zoom. */
    var onDoubleTap: (() -> Unit)? = null
    /** Wanted zoom level: following uses it, otherwise each position cancelled the zoom in progress. */
    private var zoomLevel = app.mg4dash.system.Prefs(context).mapZoom.coerceIn(9, 18).toDouble()
    /** Map oriented to the car's heading (otherwise north up); second press on "recentre". */
    var headingUp = app.mg4dash.system.Prefs(context).mapHeadingUp
        private set
    private companion object {
        const val RESUME_FOLLOW_MS = 20_000L
        const val TILES_CHECK_MS = 5_000L
        const val MIN_MOVE_PX = 2f
        const val DEFAULT_MAP_W = 600
        const val DEFAULT_MAP_H = 420
        /** Car below the centre in heading mode, as a share of the map's height. */
        const val HEADING_OFFSET = 0.38f
    }

    init {
        // Robolectric (PC screenshots) cannot draw osmdroid: leave the background.
        if (Build.FINGERPRINT == "robolectric") {
            map = null; marker = null
            preview = screenshotPreview(holder)
        } else {
            val conf = Configuration.getInstance()
            conf.userAgentValue = "MG4Launcher/${context.packageName}"
            conf.osmdroidBasePath = File(context.filesDir, "osmdroid")
            conf.osmdroidTileCache = File(context.cacheDir, "osmdroid-tiles")
            // 200 MB of tiles at most, the least recently shown going first (#111, 06/12): see TileCache
            TileCache.prepare(conf.osmdroidTileCache)
            TileCache.configure(conf)
            // Tiles counted in the 4G data counter (map)
            val m = MapView(context, TaggedTileProvider(context.applicationContext)).apply {
                setTileSource(TileSourceFactory.MAPNIK)
                setMultiTouchControls(true)
                zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
                isTilesScaledToDpi = true
                minZoomLevel = 5.0
                maxZoomLevel = 19.0
                controller.setZoom(zoomLevel)
                // Dark map in dark theme; original tiles in light theme
                dark = darkMap(); darkCheckedAt = System.currentTimeMillis()
                if (dark == true) overlayManager.tilesOverlay.setColorFilter(darkFilter())
                overlayManager.tilesOverlay.loadingBackgroundColor = app.mg4dash.ui.Themes.color(context, R.color.bg_top)
                overlayManager.tilesOverlay.loadingLineColor = app.mg4dash.ui.Themes.color(context, R.color.panel_border)
            }
            val mk = Marker(m).apply {
                icon = ContextCompat.getDrawable(context, R.drawable.ic_car_marker)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                setFlat(true)
                setInfoWindow(null)
            }
            m.overlays.add(mk)
            // The rain radar (#200), when on: the visible tiles fetched once the map stops moving
            m.addMapListener(org.osmdroid.events.DelayedMapListener(object : org.osmdroid.events.MapListener {
                override fun onScroll(event: org.osmdroid.events.ScrollEvent?): Boolean { radar?.moved(); return false }
                override fun onZoom(event: org.osmdroid.events.ZoomEvent?): Boolean { radar?.moved(); return false }
            }, 600))
            // Following only stops on a real finger move (scroll events from the
            // animation cut following while driving), and resumes by itself after 20 s.
            var downX = 0f; var downY = 0f
            // The double tap's second touch, kept from osmdroid (its zoom) up to its end
            var doubled = false
            val taps = android.view.GestureDetector(context, object : android.view.GestureDetector.SimpleOnGestureListener() {
                override fun onDoubleTap(e: MotionEvent): Boolean { if (onDoubleTap == null) return false; doubled = true; onDoubleTap?.invoke(); return true }
            })
            m.setOnTouchListener { _, ev ->
                taps.onTouchEvent(ev)
                if (doubled) {
                    if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) doubled = false
                    return@setOnTouchListener true
                }
                // At rest home takes the touches (swipe between cards, a touch wakes it, #98); here, the edit mode's swipes
                if (ev.actionMasked == MotionEvent.ACTION_MOVE && ev.pointerCount == 1 && !oneFingerPan) return@setOnTouchListener true
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { downX = ev.x; downY = ev.y }
                    MotionEvent.ACTION_MOVE -> if (Math.hypot((ev.x - downX).toDouble(), (ev.y - downY).toDouble()) > 24) {
                        follow = false; lastTouch = System.currentTimeMillis()
                    }
                    // Pinch zoom: keep the chosen level for following
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> zoomLevel = m.zoomLevelDouble
                }
                false
            }
            holder.addView(m, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            map = m; marker = mk
        }
    }

    /** Map theme (#15): auto (the car's day / night, whatever the app's theme), light or dark. */
    private fun darkMap(): Boolean = when (app.mg4dash.system.Prefs(context).mapTheme) {
        1 -> false
        2 -> true
        else -> app.mg4dash.ui.Themes.isNight(context)
    }
    private var dark: Boolean? = null
    private var darkCheckedAt = 0L

    /** In auto, the map follows day / night changes without waiting for the screen to be rebuilt. */
    private fun refreshDark(m: MapView) {
        val now = System.currentTimeMillis()
        if (now - darkCheckedAt < 30_000L) return
        darkCheckedAt = now
        val d = darkMap()
        if (d == dark) return
        dark = d
        m.overlayManager.tilesOverlay.setColorFilter(if (d) darkFilter() else null)
    }

    /** Colour inversion + desaturation: readable "night" look, with no key or paid style. */
    private fun darkFilter(): ColorMatrixColorFilter {
        val invert = ColorMatrix(floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f,
        ))
        val desat = ColorMatrix().apply { setSaturation(0.25f) }
        val dim = ColorMatrix(floatArrayOf(
            0.75f, 0f, 0f, 0f, 0f,
            0f, 0.8f, 0f, 0f, 0f,
            0f, 0f, 0.95f, 0f, 8f,
            0f, 0f, 0f, 1f, 0f,
        ))
        invert.postConcat(desat)
        invert.postConcat(dim)
        return ColorMatrixColorFilter(invert)
    }

    val available: Boolean get() = map != null || preview != null

    /** The map's own tile cache: one database writer only (#111: a second one was opened here). */
    private val tileCache get() = (map?.tileProvider as? org.osmdroid.tileprovider.MapTileProviderBasic)?.tileWriter

    private var tilesCheckedAt = 0L
    private var tilesCached = false

    /**
     * All displayed tiles are cached, at the right zoom level (known route): without internet, the map
     * stays useful and does not give way to consumption. A single missing tile would leave an empty
     * or blurred area (#15). Checked every 5 s at most: this test goes through the cache database, on the main thread.
     */
    fun hasCachedTiles(location: Location?): Boolean {
        val m = map
        if (m == null || location == null) return false
        val now = android.os.SystemClock.uptimeMillis()
        if (tilesCheckedAt != 0L && now - tilesCheckedAt < TILES_CHECK_MS) return tilesCached
        tilesCheckedAt = now
        // Map hidden: its last size stays known, and following is still around the car
        val w = m.width.takeIf { it > 0 } ?: DEFAULT_MAP_W
        val h = m.height.takeIf { it > 0 } ?: DEFAULT_MAP_H
        val center = if (follow) null else m.mapCenter
        val tiles = VisibleTiles.around(center?.latitude ?: location.latitude, center?.longitude ?: location.longitude, zoomLevel,
            org.osmdroid.util.TileSystem.getTileSize(), w, h, m.mapOrientation, if (follow && headingUp) (h * HEADING_OFFSET).toInt() else 0)
        tilesCached = try {
            tiles.all { tileCache?.exists(TileSourceFactory.MAPNIK, org.osmdroid.util.MapTileIndex.getTileIndex(it.z, it.x, it.y)) == true }
        } catch (_: Throwable) { false }
        return tilesCached
    }


    private fun screenshotPreview(holder: ViewGroup): android.view.View? = try {
        val cl = javaClass.classLoader!!
        val (cx, cy) = cl.getResourceAsStream("map_preview/center.txt")!!.bufferedReader().readText().trim().split(" ").map { it.toFloat() }
        val mosaic = android.graphics.Bitmap.createBitmap(5 * 256, 5 * 256, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(mosaic)
        for (x in 0..4) for (y in 0..4) {
            cl.getResourceAsStream("map_preview/tile_${x}_$y.png")?.use { android.graphics.BitmapFactory.decodeStream(it) }
                ?.let { canvas.drawBitmap(it, x * 256f, y * 256f, null) }
        }
        // Area centred on the point, at the widget's size
        val frame = object : android.widget.FrameLayout(context) {
            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
                super.onLayout(changed, l, t, r, b)
                val w = r - l; val h = b - t
                if (w <= 0 || h <= 0) return
                val img = getChildAt(0) as android.widget.ImageView
                val scale = maxOf(1.3f, w / 1000f, h / 1000f)
                img.imageMatrix = android.graphics.Matrix().apply { setTranslate(w / 2f / scale - cx, h / 2f / scale - cy); postScale(scale, scale) }
            }
        }
        frame.addView(android.widget.ImageView(context).apply {
            scaleType = android.widget.ImageView.ScaleType.MATRIX
            setImageBitmap(mosaic)
            if (darkMap()) colorFilter = darkFilter()
        }, android.widget.FrameLayout.LayoutParams(-1, -1))
        val d = context.resources.displayMetrics.density
        frame.addView(android.widget.ImageView(context).apply {
            setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_car_marker))
        }, android.widget.FrameLayout.LayoutParams((44 * d).toInt(), (44 * d).toInt(), android.view.Gravity.CENTER))
        holder.addView(frame, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        frame
    } catch (_: Throwable) { null }

    private var shownLocation: Location? = null
    private var shownState = ""

    /**
     * Position really changed on screen. GPS answers every second even when stopped: the 0.8 s animation that
     * followed kept the map moving 80 % of the time, at 30 frames per second, and loaded the whole screen.
     */
    private fun needsDrawing(m: MapView, location: Location, state: String): Boolean {
        val last = shownLocation
        val moved = last == null || location.distanceTo(last) / VisibleTiles.metersPerPixel(location.latitude, zoomLevel,
            org.osmdroid.util.TileSystem.getTileSize()) >= MIN_MOVE_PX
        if (!moved && state == shownState) return false
        shownLocation = location
        shownState = state
        return true
    }

    fun update(location: Location) {
        val m = map ?: return
        refreshDark(m)
        val p = GeoPoint(location.latitude, location.longitude)
        if (!follow && System.currentTimeMillis() - lastTouch > RESUME_FOLLOW_MS) follow = true
        // Heading rounded to 2°: when stopped it oscillates with no need for the icon to turn
        val state = "$follow|$headingUp|${m.height}|${if (location.hasBearing()) Math.round(location.bearing / 2f) else -1}"
        if (!needsDrawing(m, location, state)) return
        marker?.position = p
        if (location.hasBearing()) marker?.rotation = -location.bearing
        if (follow && headingUp && location.hasBearing() && location.speed > 1f) m.mapOrientation = -location.bearing
        // Heading up: the car moves towards the bottom of the widget to show more road ahead (issue #6)
        m.setMapCenterOffset(0, if (headingUp && follow) (m.height * HEADING_OFFSET).toInt() else 0)
        if (follow) m.controller.animateTo(p, zoomLevel, 800L)
        m.invalidate()
    }

    /** First press: resume following; next press (already centred): north up ↔ car heading. */
    fun recenter(location: Location?) {
        if (follow) {
            headingUp = !headingUp
            app.mg4dash.system.Prefs(context).mapHeadingUp = headingUp
            if (!headingUp) map?.mapOrientation = 0f
        }
        follow = true
        shownLocation = null
        location?.let { update(it) }
    }

    fun zoom(delta: Int) {
        val m = map ?: return
        zoomLevel = (zoomLevel + delta).coerceIn(m.minZoomLevel, m.maxZoomLevel)
        m.controller.setZoom(zoomLevel)
    }

    private var radar: RainRadar? = null
    private var radarCredit: android.widget.TextView? = null
    private var resumed = false

    /** The rain radar as set in the map's options (#200, off by default): fetched only while on, map resumed and shown. */
    fun applyRadar() {
        val m = map ?: return
        val on = app.mg4dash.system.Prefs(context).mapRadar
        if (!on) {
            radar?.let { it.stop(); m.overlays.remove(it); m.invalidate() }
            radar = null; radarCredit?.visibility = android.view.View.GONE
            return
        }
        val r = radar ?: RainRadar(context).also { r ->
            radar = r
            // Under the car's marker
            m.overlays.add(0, r)
            r.onCredit = { text -> credit().apply { this.text = text; visibility = if (text == null) android.view.View.GONE else android.view.View.VISIBLE } }
        }
        if (resumed) r.start(m) else r.stop(free = false)
    }

    /** RainViewer's credit, required by its terms, at the map's bottom left. */
    private fun credit(): android.widget.TextView = radarCredit ?: android.widget.TextView(context).apply {
        val d = context.resources.displayMetrics.density
        textSize = 12f
        setTextColor(app.mg4dash.ui.Themes.color(context, R.color.text_title))
        setBackgroundColor(app.mg4dash.ui.Themes.color(context, R.color.bg_top) and 0x00FFFFFF or 0xB0000000.toInt())
        setPadding((8 * d).toInt(), (2 * d).toInt(), (8 * d).toInt(), (2 * d).toInt())
        visibility = android.view.View.GONE
        holder.addView(this, android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.BOTTOM or android.view.Gravity.START).apply {
            setMargins((12 * d).toInt(), 0, 0, (10 * d).toInt())
        })
        radarCredit = this
    }

    fun onResume() { map?.onResume(); resumed = true; applyRadar() }
    fun onPause() { map?.onPause(); resumed = false; radar?.stop(free = false) }
}
