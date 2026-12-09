package app.mg4dash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The effect sounds ship as OGG Vorbis (09/12, size pass): a real Ogg stream each, no WAV left behind. */
class SoundFilesTest {
    @Test fun oggVorbisOnly() {
        val files = File("src/main/res/raw").listFiles()!!.filter { it.name.startsWith("fx_") }
        assertEquals(12, files.size)
        for (f in files) {
            assertTrue(f.name, f.name.endsWith(".ogg"))
            val head = f.readBytes().copyOf(64)
            assertEquals(f.name, "OggS", String(head, 0, 4, Charsets.US_ASCII))
            assertEquals(f.name, "vorbis", String(head, 29, 6, Charsets.US_ASCII))
        }
    }
}
