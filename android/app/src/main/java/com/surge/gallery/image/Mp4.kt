package com.surge.gallery.image

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.Locale

/**
 * Changes the date and the place of an MP4 without touching picture and sound. Both live in its table of contents ("moov").
 * When that keeps its size, only the changed bytes are written. Otherwise a new one goes to the end of the file, and only once
 * it is complete the old one is marked as unused, so the video can be played at every moment.
 */
object Mp4 {
    private const val EPOCH = 2_082_844_800L // from 1904, where MP4 starts counting, to 1970
    private const val MOOV = 0x6D6F6F76
    private const val UDTA = 0x75647461
    private const val PLACE = 0xA978797A.toInt() // ©xyz
    private const val LOCI = 0x6C6F6369
    private const val FREE = 0x66726565
    private val inside = setOf(MOOV, 0x7472616B /* trak */, 0x6D646961 /* mdia */)
    private val dated = setOf(0x6D766864 /* mvhd */, 0x746B6864 /* tkhd */, 0x6D646864 /* mdhd */)

    fun can(mime: String) = mime == "video/mp4" || mime == "video/quicktime" || mime == "video/3gpp"

    fun edit(f: File, date: Long?, place: DoubleArray?, noPlace: Boolean) = RandomAccessFile(f, "rw").use { r ->
        var at = 0L
        var moov = -1L
        var len = 0L
        var open = false // the last box may say "up to the end", or parts of the table follow later
        while (at + 8 <= r.length()) {
            r.seek(at)
            var n = r.readInt().toLong() and 0xFFFFFFFFL
            val kind = r.readInt()
            if (n == 1L) n = r.readLong() else if (n == 0L) { n = r.length() - at; open = true }
            if (n < 8 || at + n > r.length()) error("this video can’t be changed")
            if (kind == MOOV && moov < 0) { moov = at; len = n }
            if (kind == 0x6D6F6F66 /* moof */) open = true
            at += n
        }
        if (moov < 0 || len > 60_000_000) error("this video can’t be changed")
        val old = ByteArray(len.toInt()).also { r.seek(moov); r.readFully(it) }
        val new = old.copyOf().also { if (date != null) dates(it, 0, it.size, date) }.let { b -> if (place != null || noPlace) place(b, place) else b }
        if (new.size == old.size) {
            var i = 0
            while (i < new.size) {
                if (new[i] == old[i]) { i++; continue }
                val a = i
                while (i < new.size && new[i] != old[i]) i++
                r.seek(moov + a); r.write(new, a, i - a)
            }
        } else {
            if (open) error("this video can’t be changed")
            r.seek(r.length()); r.write(new); r.fd.sync()
            r.seek(moov + 4); r.writeInt(FREE)
        }
        r.fd.sync()
    }

    private fun int(b: ByteArray, at: Int) = ByteBuffer.wrap(b).getInt(at)

    /** The boxes between [from] and [to]: kind, start and end of each. */
    private inline fun boxes(b: ByteArray, from: Int, to: Int, f: (Int, Int, Int) -> Unit) {
        var at = from
        while (at + 8 <= to) {
            val n = int(b, at)
            if (n < 8 || at + n > to) return
            f(int(b, at + 4), at, at + n)
            at += n
        }
    }

    private fun dates(b: ByteArray, from: Int, to: Int, ms: Long) {
        boxes(b, from, to) { kind, a, z ->
            if (kind in inside) dates(b, a + 8, z, ms)
            else if (kind in dated) {
                val s = ms / 1000 + EPOCH
                val w = ByteBuffer.wrap(b)
                if (b[a + 8].toInt() == 1) { w.putLong(a + 12, s); w.putLong(a + 20, s) } else { w.putInt(a + 12, s.toInt()); w.putInt(a + 16, s.toInt()) }
            }
        }
    }

    private fun box(kind: Int, body: ByteArray): ByteArray = ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).putInt(kind).put(body).array()

    /** The table of contents with this place, or without any. */
    private fun place(moov: ByteArray, place: DoubleArray?): ByteArray {
        val new = place?.let {
            val t = "%+08.4f%+09.4f/".format(Locale.US, it[0], it[1]).encodeToByteArray()
            box(PLACE, ByteBuffer.allocate(4 + t.size).putShort(t.size.toShort()).putShort(0x15C7).put(t).array())
        }
        var a = -1
        var z = -1
        boxes(moov, 8, moov.size) { kind, x, y -> if (kind == UDTA && a < 0) { a = x; z = y } }
        val body = java.io.ByteArrayOutputStream()
        var there = false
        if (a >= 0) boxes(moov, a + 8, z) { kind, x, y ->
            when {
                kind == PLACE && new != null && !there -> { body.write(new); there = true }
                // the same room without the words, so nothing has to move
                kind == PLACE || kind == LOCI -> body.write(box(FREE, ByteArray(y - x - 8)))
                else -> body.write(moov, x, y - x)
            }
        }
        if (new != null && !there) body.write(new)
        if (a < 0 && new == null) return moov
        val udta = box(UDTA, body.toByteArray())
        val rest = if (a >= 0) moov.copyOfRange(8, a) + udta + moov.copyOfRange(z, moov.size) else moov.copyOfRange(8, moov.size) + udta
        return box(MOOV, rest)
    }
}
