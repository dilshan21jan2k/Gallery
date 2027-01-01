package com.surge.gallery.image

import com.surge.gallery.data.Item
import com.surge.gallery.data.Strange
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.abs

/** How a photo is found again on another phone, where it has another number: by its folder and name, its size and when it was taken. */
data class Snap(val id: Long, val path: String, val size: Long, val date: Long, val w: Int, val h: Int) {
    val name get() = path.substringAfterLast('/')
    private fun sameTime(o: Snap) = abs(date - o.date) <= 2000
    private fun sameForm(o: Snap) = w <= 0 || h <= 0 || o.w <= 0 || o.h <= 0 || abs(w.toFloat() / h - o.w.toFloat() / o.h) < .02f * w / h

    companion object {
        private val card = Regex("^/storage/(emulated/\\d+|[^/]+)/")
        /** The path without the part that says which storage it is in. */
        fun of(it: Item) = Snap(it.id, it.path.replace(card, ""), it.size, it.date, it.w, it.h)

        /**
         * Finds each of [l] among [items], by its id. Every photo is found only once, the surest ones first. One that was cropped
         * since isn't found: its faces are somewhere else now, so it has to be looked at again anyway.
         */
        fun find(l: Collection<Snap>, items: List<Item>): Map<Long, Item> {
            val out = HashMap<Long, Item>()
            val used = HashSet<Long>()
            val here = items.map { it to of(it) }
            var left: Collection<Snap> = l
            fun <K> go(key: (Snap) -> K, fits: (Snap, Snap) -> Boolean) {
                if (left.isEmpty()) return
                val by = here.filter { it.first.id !in used }.groupBy { key(it.second) }
                left = left.filter { s ->
                    val hit = by[key(s)]?.firstOrNull { (it, o) -> it.id !in used && s.sameForm(o) && fits(s, o) } ?: return@filter true
                    used += hit.first.id
                    out[s.id] = hit.first
                    false
                }
            }
            go({ it.path }) { a, b -> a.size == b.size || a.sameTime(b) }
            // moved to another folder
            go({ it.name to it.size }) { _, _ -> true }
            // sent through an app that makes photos smaller
            go({ it.name }) { a, b -> a.sameTime(b) }
            // renamed
            go({ it.size to it.w * 100_000L + it.h }) { a, b -> a.sameTime(b) }
            return out
        }
    }
}

/** Everything that is known about the people, ready to be kept somewhere else. The numbers in it are only good within it. */
class Copy(val photos: List<Snap>, val faces: List<Face>, val people: List<Who>) {
    class Face(val n: Long, val photo: Long, val f: Found, val who: Long, val not: Set<Long>)
    /** [cover] is a picture the user made, cut out of the photo [from]. */
    class Who(val id: Long, val first: String, val last: String, val link: String?, val off: Boolean, val from: Long, val cover: ByteArray?) { val named get() = first.isNotEmpty() || last.isNotEmpty() }

    /** How many people have a name. */
    val named get() = people.count { it.named && !it.off }
    val empty get() = faces.isEmpty() && people.isEmpty()

    /** Always the same for the same content. */
    fun write(): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(GZIPOutputStream(out).buffered(1 shl 16)).use { o ->
            o.writeInt(VERSION)
            o.writeInt(photos.size)
            for (p in photos) { o.writeLong(p.id); o.text(p.path); o.writeLong(p.size); o.writeLong(p.date); o.writeInt(p.w); o.writeInt(p.h) }
            o.writeInt(people.size)
            for (p in people) { o.writeLong(p.id); o.text(p.first); o.text(p.last); o.text(p.link.orEmpty()); o.writeBoolean(p.off); o.writeLong(p.from); o.writeInt(p.cover?.size ?: -1); p.cover?.let(o::write) }
            o.writeInt(faces.size)
            for (f in faces) {
                o.writeLong(f.n); o.writeLong(f.photo); o.writeFloat(f.f.l); o.writeFloat(f.f.t); o.writeFloat(f.f.r); o.writeFloat(f.f.b); o.writeFloat(f.f.fit); o.writeBoolean(f.f.weak)
                o.writeLong(f.who); o.writeInt(f.not.size); f.not.sorted().forEach(o::writeLong); o.writeShort(f.f.code.size); o.write(f.f.code)
            }
        }
        return out.toByteArray()
    }

    companion object {
        private const val VERSION = 1
        private fun DataOutputStream.text(s: String) { val b = s.toByteArray(); writeInt(b.size); write(b) }
        private fun DataInputStream.some(n: Int): ByteArray { if (n !in 0..50_000_000) throw IOException("size $n"); return ByteArray(n).also(::readFully) }
        private fun DataInputStream.text() = some(readInt()).decodeToString()
        private fun DataInputStream.many(): Int = readInt().also { if (it !in 0..20_000_000) throw IOException("count $it") }

        fun read(b: ByteArray): Copy = try {
            DataInputStream(GZIPInputStream(ByteArrayInputStream(b)).buffered(1 shl 16)).use { i ->
                if (i.readInt() != VERSION) throw Strange("This backup was made by a newer version of Gallery")
                val photos = List(i.many()) { Snap(i.readLong(), i.text(), i.readLong(), i.readLong(), i.readInt(), i.readInt()) }
                val people = List(i.many()) { Who(i.readLong(), i.text(), i.text(), i.text().ifEmpty { null }, i.readBoolean(), i.readLong(), i.readInt().let { n -> if (n < 0) null else i.some(n) }) }
                val faces = List(i.many()) {
                    val n = i.readLong(); val photo = i.readLong()
                    val l = i.readFloat(); val t = i.readFloat(); val r = i.readFloat(); val d = i.readFloat(); val fit = i.readFloat(); val weak = i.readBoolean()
                    val who = i.readLong(); val not = List(i.many()) { i.readLong() }.toSet()
                    val code = i.some(i.readShort().toInt())
                    if (code.size != 512) throw IOException("code ${code.size}")
                    Face(n, photo, Found(l, t, r, d, fit, weak, code), who, not)
                }
                Copy(photos, faces, people)
            }
        } catch (e: IOException) { throw Strange("The backup is damaged") }
    }
}
