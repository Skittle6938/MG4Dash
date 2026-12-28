package app.mg4dash.radio.core

import java.util.Locale
import java.util.regex.Pattern

/**
 * Parser for SAIC/YFVE DAB+ tuner logcat frames (`Respond#86: 0d 0a 86 00 <len> <type> <data...> <sum>`)
 * and FM signal info (`RadioSignal [signalStrength=..., usn=..., wam=...]`).
 */
object Reception {
    private const val MARK = "Respond#86: "
    private val SIGNAL_PATTERN = Pattern.compile("signalStrength=(-?\\d+).*?usn=(-?\\d+).*?wam=(-?\\d+)")

    private fun hexDigit(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    /** Parses a `Respond#86` line and verifies its checksum; returns `{type, bytes...}` or null. */
    fun frame(line: String?): IntArray? {
        if (line == null) return null
        val at = line.indexOf(MARK)
        if (at < 0) return null
        var pos = at + MARK.length
        val n = line.length
        var b = IntArray(64)
        var count = 0
        while (pos < n) {
            while (pos < n && line[pos] <= ' ') pos++
            if (pos >= n) break
            if (pos + 2 > n) return null
            val hi = hexDigit(line[pos])
            val lo = hexDigit(line[pos + 1])
            if (hi < 0 || lo < 0) return null
            pos += 2
            if (pos < n && line[pos] > ' ') return null
            if (count == b.size) b = b.copyOf(b.size * 2)
            b[count++] = (hi shl 4) or lo
        }
        if (count < 7) return null
        if (b[0] != 0x0d || b[1] != 0x0a || b[2] != 0x86 || b[3] != 0) return null
        val len = b[4]
        if (len < 2 || count < 5 + len) return null
        var sum = 0
        for (i in 0 until 4 + len) sum += b[i]
        if ((sum and 0xff) != b[4 + len]) return null
        val f = IntArray(len - 1)
        System.arraycopy(b, 5, f, 0, len - 1)
        return f
    }

    /** Extracts `HH:mm:ss` from a `logcat -v time` line. */
    fun time(line: String?): String? {
        if (line == null || line.length < 14 || line[2] != '-' || line[5] != ' ' ||
            line[8] != ':' || line[11] != ':'
        ) return null
        return line.substring(6, 14)
    }

    fun fmRow(time: String?, station: String?, signal: String?): String? {
        if (time == null || signal == null) return null
        val m = SIGNAL_PATTERN.matcher(signal)
        if (!m.find()) return null
        return "$time;M;${station.orEmpty()};${m.group(1)};${m.group(2)};${m.group(3)}"
    }

    class Frames {
        private var service = ""
        private var level = ""
        private var following = ""
        private val last = HashMap<Int, String>()

        fun row(time: String?, f: IntArray?): String? {
            if (f == null || f.isEmpty() || time == null) return null
            val type = f[0]
            val data = hex(f, 1, f.size)
            return when (type) {
                0x09 -> { level = data; null }
                0x0c -> {
                    val r = "$time;D;$service;$level;$data;$following"
                    level = ""
                    r
                }
                0x0b -> {
                    if (data == following) null
                    else { following = data; "$time;F;$data" }
                }
                0x01 -> {
                    if (f.size < 11) "$time;X;01;$data"
                    else {
                        service = String.format(Locale.ROOT, "%X", number(f, 7, 11))
                        last.clear()
                        "$time;T;${number(f, 1, 5)};${String.format(Locale.ROOT, "%04X", number(f, 5, 7))};$service"
                    }
                }
                0x05 -> null
                else -> {
                    if (f.size > 9 || data == last[type]) null
                    else {
                        last[type] = data
                        "$time;X;${String.format(Locale.ROOT, "%02x", type)};$data"
                    }
                }
            }
        }

        private fun hex(f: IntArray, from: Int, to: Int): String = buildString {
            for (i in from until minOf(to, f.size)) append(String.format(Locale.ROOT, "%02x", f[i] and 0xff))
        }

        private fun number(f: IntArray, from: Int, to: Int): Long {
            var v = 0L
            for (i in from until to) v = (v shl 8) or (f[i].toLong() and 0xffL)
            return v
        }
    }
}
