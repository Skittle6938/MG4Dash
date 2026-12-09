package app.mg4dash.props

import android.content.SharedPreferences
import app.mg4dash.system.DataFiles
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** D5: the buffered data files tell the truth about a write, and lose nothing when one fails. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class StorageProps {
    /** A file whose writes succeed or fail as [ok] says (a full disk). */
    class Disk : SharedPreferences {
        val saved = HashMap<String, Any?>()
        var ok = true
        override fun getAll(): MutableMap<String, *> = HashMap(saved)
        override fun getString(k: String, d: String?) = saved[k] as String? ?: d
        override fun getStringSet(k: String, d: MutableSet<String>?) = @Suppress("UNCHECKED_CAST") (saved[k] as MutableSet<String>?) ?: d
        override fun getInt(k: String, d: Int) = saved[k] as Int? ?: d
        override fun getLong(k: String, d: Long) = saved[k] as Long? ?: d
        override fun getFloat(k: String, d: Float) = saved[k] as Float? ?: d
        override fun getBoolean(k: String, d: Boolean) = saved[k] as Boolean? ?: d
        override fun contains(k: String) = saved.containsKey(k)
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            val c = LinkedHashMap<String, Any?>(); var clear = false
            override fun putString(k: String, v: String?) = apply { c[k] = v }
            override fun putStringSet(k: String, v: MutableSet<String>?) = apply { c[k] = v }
            override fun putInt(k: String, v: Int) = apply { c[k] = v }
            override fun putLong(k: String, v: Long) = apply { c[k] = v }
            override fun putFloat(k: String, v: Float) = apply { c[k] = v }
            override fun putBoolean(k: String, v: Boolean) = apply { c[k] = v }
            override fun remove(k: String) = apply { c[k] = null }
            override fun clear() = apply { clear = true }
            override fun commit(): Boolean { if (!ok) return false; if (clear) saved.clear(); c.forEach { (k, v) -> if (v == null) saved.remove(k) else saved[k] = v }; return true }
            override fun apply() { commit() }
        }
    }

    /**
     * D5: commit() is true exactly when the disk holds every value written so far (a value already there needs no
     * write); after a failed one, the next good write still holds every value.
     */
    @Test fun aFailedWriteIsSaidAndKept() = runBlocking<Unit> {
        checkAll(Props.config(), Arb.list(Arb.bind(Arb.int(0, 5), Arb.int(), Arb.boolean()) { k, v, ok -> Triple("k$k", v, ok) }, 1..20)) { writes ->
            val disk = Disk(); val b = DataFiles.Buffered(disk, "t")
            val expected = HashMap<String, Int>()
            for ((k, v, ok) in writes) {
                disk.ok = ok; expected[k] = v
                val said = b.edit().putInt(k, v).commit()
                val held = disk.saved == (expected as Map<String, Any?>)
                assertEquals("$writes: commit of $k=$v said $said, disk ok $ok, the disk holds all: $held", held, said)
                if (ok) assertTrue("$writes: after a good write the disk holds all", held)
            }
        }
    }
}
