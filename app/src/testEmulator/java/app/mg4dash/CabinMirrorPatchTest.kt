package app.mg4dash

import app.mg4dash.pages.cabinMirrorPatch
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The rear-view mirror's paint patch is found in each day picture whatever the files' format (09/12: PNG to WebP). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CabinMirrorPatchTest {
    @Test fun oneMirrorPatchPerPicture() {
        val paint = JSONObject(File("src/main/assets/showroom/cabin.json").readText()).getJSONObject("paint")
        for (key in paint.keys().asSequence().filter { paint.opt(it) is org.json.JSONArray }) {
            val files = paint.getJSONArray(key).let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("file") } }
            assertEquals(key, 1, files.count { cabinMirrorPatch(it) })
            files.forEach { assertEquals(it, true, File("src/main/assets/showroom/$it").exists()) }
        }
    }
}
