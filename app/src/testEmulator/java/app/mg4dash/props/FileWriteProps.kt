package app.mg4dash.props

import app.mg4dash.radar.RadarData
import app.mg4dash.system.FileWrites
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** D6: a small file cut at any byte by the process dying: a reader sees the old one or the new one, whole. */
class FileWriteProps {
    @get:Rule val tmp = TemporaryFolder()
    @After fun restore() { FileWrites.cutAfter = null }

    @Test fun oldOrNewNeverPart() = runBlocking<Unit> {
        checkAll(Props.config(), Arb.string(0, 200), Arb.string(1, 200), Arb.int(0, 400)) { old, new, cut ->
            val f = File(tmp.root, "f.txt"); f.writeText(old)
            FileWrites.cutAfter = cut
            try { FileWrites.write(f, new) } catch (_: FileWrites.Cut) {}
            FileWrites.cutAfter = null
            val seen = f.readText()
            assertTrue("old ${old.length} chars, new ${new.length}, cut after $cut bytes: read ${seen.length} chars", seen == old || seen == new)
        }
    }
}
