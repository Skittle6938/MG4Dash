package app.mg4dash

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.mg4dash.showroom.Patched
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * The showroom pictures rebuilt from a base and a patch (09/12, size pass): the same pixels as when they were checked
 * against the original pictures (resources/showroom_patched.txt: the data pictures bit for bit, the photos within the
 * encoder's noise), and every entry of patches.json readable and in its base's bounds.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28])
class ShowroomPatchedTest {
    private val ctx = RuntimeEnvironment.getApplication()

    private fun sha(b: Bitmap): String {
        val buf = ByteBuffer.allocate(b.byteCount); b.copyPixelsToBuffer(buf)
        return MessageDigest.getInstance("SHA-256").digest(buf.array()).joinToString("") { "%02x".format(it) }
    }

    @Test fun rebuiltAsChecked() {
        val lines = javaClass.classLoader!!.getResourceAsStream("showroom_patched.txt")!!.bufferedReader().readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
        assertEquals(2 * Patched.table(ctx).size, lines.size)
        val wrong = ArrayList<String>()
        for (l in lines) {
            val (name, premul, sum) = l.split(" ")
            val o = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888; inPremultiplied = premul.toBoolean(); inScaled = false }
            val b = Patched.decode(ctx, name, o)
            if (b == null || sha(b) != sum) wrong += "$name premultiplied=$premul"
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun patchesFitTheirBase() {
        val names = ctx.assets.list("showroom")!!.toSet()
        for ((name, e) in Patched.table(ctx)) {
            assertTrue("$name: base ${e.base}", e.base in names)
            assertTrue("$name: shipped whole too", name !in names)
            val patch = e.patch ?: continue
            assertTrue("$name: patch", patch in names)
            val bo = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.assets.open("showroom/${e.base}").use { BitmapFactory.decodeStream(it, null, bo) }
            val po = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.assets.open("showroom/$patch").use { BitmapFactory.decodeStream(it, null, po) }
            assertTrue(name, e.x >= 0 && e.y >= 0 && e.x + po.outWidth <= bo.outWidth && e.y + po.outHeight <= bo.outHeight)
        }
    }

    /** The climate page still finds the right-hand drive's day picture (no file of its own any more). */
    @Test fun rebuiltPicturesExist() {
        assertTrue(Patched.exists(ctx, "cabin_r_day.webp"))
        assertTrue(Patched.exists(ctx, "cabin_l_day.webp"))
        assertTrue(!Patched.exists(ctx, "cabin_x_day.webp"))
    }
}
