package app.mg4dash.props

import app.mg4dash.system.Updater
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** E6: the update check orders release tags as SemVer does (core numbers, then final above any pre-release, then label, then number). */
class VersionProps {
    data class V(val core: List<Int>, val label: String?, val n: Int, val prefix: String, val build: String?) {
        fun tag() = prefix + core.joinToString(".") + (label?.let { "-$it$n" } ?: "") + (build?.let { "+$it" } ?: "")
        override fun toString() = tag()
    }
    private val labels = listOf("alpha", "beta", "rc")
    private fun cmp(a: V, b: V): Int {
        for (i in 0 until maxOf(a.core.size, b.core.size)) { val c = a.core.getOrElse(i) { 0 }.compareTo(b.core.getOrElse(i) { 0 }); if (c != 0) return c }
        if (a.label == null || b.label == null) return if (a.label == b.label) 0 else if (a.label == null) 1 else -1
        val l = labels.indexOf(a.label).compareTo(labels.indexOf(b.label)); if (l != 0) return l
        return a.n.compareTo(b.n)
    }
    private val versions = Arb.bind(
        Arb.list(Arb.int(0, 12), 2..3), Arb.element(labels).orNull(0.4), Arb.int(1, 12), Arb.element("", "v", "V"), Arb.element("1", "7").orNull(0.8),
    ) { core, label, n, prefix, build -> V(core, label, n, prefix, build) }

    @Test fun newerExactlyWhenSemVerSaysSo() = runBlocking<Unit> {
        checkAll(Props.config(), versions, versions) { a, b ->
            assertEquals("isNewer(${a.tag()}, ${b.tag()})", cmp(a, b) > 0, Updater.isNewer(a.tag(), b.tag()))
        }
    }

    /** E6: a version printed then read again is the same version. */
    @Test fun printThenParseIsTheSame() = runBlocking<Unit> {
        checkAll(Props.config(), versions) { v ->
            val p = Updater.Version.parse(v.tag())
            assertEquals(v.tag(), p, p?.let { Updater.Version.parse(it.toString()) })
            assertEquals(v.tag(), true, p != null)
        }
    }

    /** E6: a tag that is not a version is never offered, never read as 0. */
    @Test fun aMalformedTagIsNull() = runBlocking<Unit> {
        checkAll(Props.config(), versions, Arb.element("x", "1..2", "1.9.2-beta2.1", "1.9.2-beta99999999999", "", "release", "1.2-")) { v, bad ->
            assertEquals(bad, null, Updater.Version.parse(bad))
            assertEquals(bad, false, Updater.isNewer(bad, v.tag()))
        }
    }
}
