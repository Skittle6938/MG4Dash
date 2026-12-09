package app.mg4dash

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * 09/12, size pass: the showroom's former PNGs, now lossless WebP, decode by Android to exactly the pixels it drew from
 * the PNGs (SHA-256 of the premultiplied pixels of each PNG as Android decoded it, taken before the change). Six stay
 * PNG: with partly transparent pixels, Android's WebP decoder premultiplies one level apart (scripts/showroom_png_to_webp.py).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28])
class ShowroomWebpTest {
    @Test fun webpDecodesToThePngsPixels() {
        val sums = javaClass.classLoader!!.getResourceAsStream("showroom_pixels.txt")!!.bufferedReader().readLines().filter { it.isNotBlank() }
        assertEquals(28, sums.size)
        val assets = RuntimeEnvironment.getApplication().assets
        val wrong = ArrayList<String>()
        for (line in sums) {
            val (sum, name, size) = line.split(" ")
            val o = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            val b = assets.open("showroom/$name").use { BitmapFactory.decodeStream(it, null, o) }!!
            val buf = ByteBuffer.allocate(b.byteCount)
            b.copyPixelsToBuffer(buf)
            val got = MessageDigest.getInstance("SHA-256").digest(buf.array()).joinToString("") { "%02x".format(it) }
            if (got != sum || "${b.width}x${b.height}" != size) wrong += name
        }
        assertEquals(emptyList<String>(), wrong)
    }
}
