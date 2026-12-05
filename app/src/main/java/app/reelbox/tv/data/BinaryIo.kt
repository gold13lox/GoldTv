package app.reelbox.tv.data

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Small, fast binary writer/reader for the on-disk caches (catalog, live index, metadata).
 *
 * JSON through kotlinx.serialization costs seconds for a 100k-title library on a Fire TV Stick;
 * these read a buffer at a time, use variable-length ints and decode strings straight out of the
 * buffer. Plain java.io only (no Android classes), so it can be tested on any JVM.
 */
internal class BinOut(private val out: OutputStream) {
    private val buf = ByteArray(1 shl 16)
    private var n = 0

    private fun room(bytes: Int) {
        if (n + bytes > buf.size) flushBuffer()
    }

    private fun flushBuffer() {
        if (n > 0) { out.write(buf, 0, n); n = 0 }
    }

    /** Writes what is buffered to the underlying stream (does not close it). */
    fun flush() {
        flushBuffer()
        out.flush()
    }

    fun byte(v: Int) {
        room(1)
        buf[n++] = v.toByte()
    }

    fun bool(v: Boolean) = byte(if (v) 1 else 0)

    fun int(v: Int) {
        room(4)
        buf[n++] = (v ushr 24).toByte(); buf[n++] = (v ushr 16).toByte(); buf[n++] = (v ushr 8).toByte(); buf[n++] = v.toByte()
    }

    fun long(v: Long) {
        int((v ushr 32).toInt())
        int(v.toInt())
    }

    fun double(v: Double) = long(java.lang.Double.doubleToRawLongBits(v))

    /** Unsigned variable-length int (1 byte for values below 128). Negative values take 5 bytes. */
    fun uvar(v: Int) {
        room(5)
        var x = v
        while (x and 0x7F.inv() != 0) {
            buf[n++] = ((x and 0x7F) or 0x80).toByte()
            x = x ushr 7
        }
        buf[n++] = x.toByte()
    }

    /** Signed variable-length int (zig-zag): small negative numbers stay small. */
    fun svar(v: Int) = uvar((v shl 1) xor (v shr 31))

    fun uvarLong(v: Long) {
        room(10)
        var x = v
        while (x and 0x7FL.inv() != 0L) {
            buf[n++] = ((x and 0x7F).toInt() or 0x80).toByte()
            x = x ushr 7
        }
        buf[n++] = x.toByte()
    }

    fun svarLong(v: Long) = uvarLong((v shl 1) xor (v shr 63))

    /** Length-prefixed UTF-8. */
    fun str(s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        uvar(b.size)
        if (b.size > buf.size) {
            flushBuffer()
            out.write(b)
        } else {
            room(b.size)
            System.arraycopy(b, 0, buf, n, b.size)
            n += b.size
        }
    }
}

internal class BinIn(private val input: InputStream) {
    private val buf = ByteArray(1 shl 16)
    private var pos = 0
    private var end = 0

    /** Makes sure at least [bytes] (≤ buffer size) unread bytes are in the buffer. */
    private fun need(bytes: Int) {
        if (end - pos >= bytes) return
        if (pos > 0) {
            System.arraycopy(buf, pos, buf, 0, end - pos)
            end -= pos
            pos = 0
        }
        while (end < bytes) {
            val r = input.read(buf, end, buf.size - end)
            if (r < 0) throw EOFException()
            end += r
        }
    }

    fun byte(): Int {
        need(1)
        return buf[pos++].toInt() and 0xFF
    }

    fun bool(): Boolean = byte() != 0

    fun int(): Int {
        need(4)
        val v = ((buf[pos].toInt() and 0xFF) shl 24) or ((buf[pos + 1].toInt() and 0xFF) shl 16) or
            ((buf[pos + 2].toInt() and 0xFF) shl 8) or (buf[pos + 3].toInt() and 0xFF)
        pos += 4
        return v
    }

    fun long(): Long = (int().toLong() shl 32) or (int().toLong() and 0xFFFFFFFFL)

    fun double(): Double = java.lang.Double.longBitsToDouble(long())

    fun uvar(): Int {
        var result = 0
        var shift = 0
        while (true) {
            val b = byte()
            result = result or ((b and 0x7F) shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
            if (shift > 35) throw IOException("Bad varint")
        }
    }

    fun svar(): Int {
        val v = uvar()
        return (v ushr 1) xor -(v and 1)
    }

    fun uvarLong(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            val b = byte()
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
            if (shift > 70) throw IOException("Bad varint")
        }
    }

    fun svarLong(): Long {
        val v = uvarLong()
        return (v ushr 1) xor -(v and 1L)
    }

    /** A count that must be plausible (guards against allocating gigabytes from a corrupt file). */
    fun count(max: Int = MAX_COUNT): Int {
        val v = uvar()
        if (v < 0 || v > max) throw IOException("Bad count $v")
        return v
    }

    fun str(): String {
        val len = uvar()
        if (len == 0) return ""
        if (len < 0 || len > MAX_STRING) throw IOException("Bad string length $len")
        if (len <= buf.size) {
            need(len)
            // Most names and links are plain ASCII: Latin-1 decoding gives the same result for those and
            // is a straight native copy on Android, where the UTF-8 decoder is a slow loop on older versions.
            var ascii = true
            val stop = pos + len
            var i = pos
            while (i < stop) {
                if (buf[i] < 0) { ascii = false; break }
                i++
            }
            val s = String(buf, pos, len, if (ascii) Charsets.ISO_8859_1 else Charsets.UTF_8)
            pos += len
            return s
        }
        val big = ByteArray(len)
        var got = 0
        val have = minOf(end - pos, len)
        System.arraycopy(buf, pos, big, 0, have)
        pos += have
        got += have
        while (got < len) {
            val r = input.read(big, got, len - got)
            if (r < 0) throw EOFException()
            got += r
        }
        return String(big, Charsets.UTF_8)
    }

    companion object {
        const val MAX_STRING = 4 shl 20
        const val MAX_COUNT = 5_000_000
    }
}

/** Assigns each distinct string a number, for a string table written ahead of the records. */
internal class StringTable {
    private val index = HashMap<String, Int>()
    val strings = ArrayList<String>()

    fun id(s: String): Int {
        index[s]?.let { return it }
        val i = strings.size
        index[s] = i
        strings += s
        return i
    }

    fun write(out: BinOut) {
        out.uvar(strings.size)
        for (s in strings) out.str(s)
    }

    companion object {
        fun read(inp: BinIn): Array<String> = Array(inp.count()) { inp.str() }
    }
}
