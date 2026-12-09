package app.mg4dash

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

/**
 * 09/12, size pass: no metadata chunk in the images the app ships (assets, res, the overlays' sources and embedded
 * APKs): C2PA / caBX content credentials took 640 kB. scripts/strip_image_metadata.py takes them out.
 */
class ImageMetadataTest {
    private val banned = setOf("C2PA", "caBX", "iTXt", "tEXt", "zTXt", "eXIf", "EXIF", "XMP ")

    private fun chunks(name: String, b: ByteArray): List<String> = when {
        name.endsWith(".png") && b.size > 8 && b[1] == 'P'.code.toByte() -> {
            val out = ArrayList<String>(); var i = 8
            while (i + 8 <= b.size) {
                val n = ByteBuffer.wrap(b, i, 4).order(ByteOrder.BIG_ENDIAN).int
                out += String(b, i + 4, 4, Charsets.ISO_8859_1); i += 12 + n
            }
            out
        }
        name.endsWith(".webp") && b.size > 12 && String(b, 8, 4, Charsets.ISO_8859_1) == "WEBP" -> {
            val out = ArrayList<String>(); var i = 12
            while (i + 8 <= b.size) {
                val n = ByteBuffer.wrap(b, i + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                out += String(b, i, 4, Charsets.ISO_8859_1); i += 8 + n + (n and 1)
            }
            out
        }
        else -> emptyList()
    }

    @Test fun noMetadataInTheImagesShipped() {
        val found = ArrayList<String>()
        for (root in listOf("src/main/assets", "src/main/res", "../overlay")) File(root).walkTopDown().filter { it.isFile }.forEach { f ->
            chunks(f.name, f.readBytes()).filter { it in banned }.forEach { found += "${f.path}: $it" }
        }
        for (apk in listOf("overlay_nofog.apk", "overlay_hvacpopup.apk")) ZipFile(File("src/car/assets/$apk")).use { z ->
            for (e in z.entries()) chunks(e.name, z.getInputStream(e).readBytes()).filter { it in banned }.forEach { found += "$apk/${e.name}: $it" }
        }
        assertEquals("metadata chunks (py scripts/strip_image_metadata.py)", emptyList<String>(), found)
    }
}
