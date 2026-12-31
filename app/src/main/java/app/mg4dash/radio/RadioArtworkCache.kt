package app.mg4dash.radio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.SystemClock
import android.util.LruCache
import app.mg4dash.radio.core.FmLogoStore
import app.mg4dash.radio.model.DabStation
import app.mg4dash.radio.model.RadioBands
import app.mg4dash.radio.store.RadioStore
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Manages DAB+ slideshow LRU (5 min freshness window), in-memory SPI logo cache,
 * negative lookup cache, and async SPI logo loading off the UI thread.
 */
internal class RadioArtworkCache(
    private val main: Handler,
    private val storeProvider: () -> RadioStore,
    private val logosProvider: () -> FmLogoStore,
    private val onArtUpdated: () -> Unit,
) {
    private val dabSlides = LruCache<Long, Pair<Bitmap, Long>>(12)
    private val dabLogosMem = LruCache<Long, Bitmap>(64)
    private val dabLogosNegative = ConcurrentHashMap.newKeySet<Long>()
    private val dabLogosLoading = ConcurrentHashMap.newKeySet<Long>()
    private val logoIo = Executors.newSingleThreadExecutor { r ->
        Thread(r, "mg4-radio-spi").apply { isDaemon = true }
    }

    @Volatile
    var artRev: Long = 0L
        private set

    fun bumpRev() {
        artRev++
    }

    fun clearNegativeCache() {
        dabLogosNegative.clear()
    }

    fun onDabLogo(serviceId: Long, ensembleId: Int, buffer: ByteArray) {
        storeProvider().saveDabLogo(serviceId, ensembleId, buffer)
        dabLogosNegative.remove(serviceId)
        BitmapFactory.decodeByteArray(buffer, 0, buffer.size)?.let {
            dabLogosMem.put(serviceId, it)
            artRev++
        }
    }

    fun onDabSlideshow(serviceId: Long, bitmap: Bitmap) {
        val normalized = RadioLogoHelper.cropUniformSideBars(bitmap)
        dabSlides.put(serviceId, normalized to SystemClock.elapsedRealtime())
        artRev++
    }

    fun lookupDabSpiLogoAsync(serviceId: Long): Bitmap? {
        if (serviceId <= 0L) return null
        dabLogosMem.get(serviceId)?.let { if (!it.isRecycled) return it }
        if (serviceId in dabLogosNegative) return null
        if (dabLogosLoading.add(serviceId)) {
            logoIo.execute {
                try {
                    val bytes = storeProvider().getDabLogo(serviceId)
                    val bmp = bytes?.takeIf { it.isNotEmpty() }?.let {
                        BitmapFactory.decodeByteArray(it, 0, it.size)
                    }
                    if (bmp != null) {
                        dabLogosMem.put(serviceId, bmp)
                        main.post {
                            artRev++
                            onArtUpdated()
                        }
                    } else {
                        dabLogosNegative.add(serviceId)
                    }
                } catch (_: Throwable) {
                    dabLogosNegative.add(serviceId)
                } finally {
                    dabLogosLoading.remove(serviceId)
                }
            }
        }
        return null
    }

    /** Returns tile artwork (Bitmap + isLogo flag) without blocking the UI thread on disk/SQLite/network I/O. */
    fun tileLogo(targetBand: Int, khz: Int, serviceId: Long, name: String): Pair<Bitmap, Boolean>? {
        val logos = logosProvider()
        return if (targetBand == RadioBands.DAB) {
            val slide = dabSlides.get(serviceId)?.first?.takeUnless { it.isRecycled }
            val fmLogo = logos.forDab(serviceId, name)
            val spi = lookupDabSpiLogoAsync(serviceId)
            when {
                fmLogo != null -> fmLogo to true
                spi != null -> spi to true
                slide != null -> slide to false
                else -> null
            }
        } else if (targetBand == RadioBands.FM) {
            logos.forChannel(khz)?.let { it to true }
        } else null
    }

    /**
     * Resolves the active station artwork.
     * MG4Radio priority: 1) SLS < 5 min (COVER) -> 2) Station logo (LOGO) -> 3) Last SLS even if older -> 4) initials.
     */
    fun currentArt(band: Int, currentDab: DabStation?, currentFmKhz: Int): Pair<Bitmap, Boolean>? {
        val logos = logosProvider()
        return if (band == RadioBands.DAB) {
            val d = currentDab ?: return null
            val slide = dabSlides.get(d.serviceId)
            val slideBmp = slide?.first?.takeUnless { it.isRecycled }
            val recentSlide = slide?.takeIf {
                SystemClock.elapsedRealtime() - it.second < SLIDESHOW_MAX_AGE_MS
            }?.first?.takeUnless { it.isRecycled }
            val fmLogo = logos.forDab(d.serviceId, d.serviceName)
            val spi = lookupDabSpiLogoAsync(d.serviceId)
            when {
                recentSlide != null -> recentSlide to false
                fmLogo != null -> fmLogo to true
                spi != null -> spi to true
                slideBmp != null -> slideBmp to false
                else -> null
            }
        } else if (band == RadioBands.FM) {
            logos.forChannel(currentFmKhz)?.let { it to true }
        } else null
    }

    companion object {
        const val SLIDESHOW_MAX_AGE_MS = 5L * 60L * 1000L
    }
}
