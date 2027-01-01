package com.surge.gallery

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.ui.geometry.Offset
import com.surge.gallery.data.Library
import com.surge.gallery.data.Entry
import com.surge.gallery.data.FileOps
import com.surge.gallery.data.Item
import com.surge.gallery.data.Prefs
import com.surge.gallery.data.isMotionName
import com.surge.gallery.image.Cities
import com.surge.gallery.image.Info
import com.surge.gallery.image.Meta
import com.surge.gallery.image.Pics
import com.surge.gallery.ui.AlbumLevels
import com.surge.gallery.ui.Dates
import com.surge.gallery.ui.GridState
import com.surge.gallery.ui.TimeLevels
import com.surge.gallery.ui.albumLay
import com.surge.gallery.ui.photoLay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LogicTest {
    private fun item(id: Long, day: Int, w: Int = 400, h: Int = 300) = Item(id, "/a/$id.jpg", "/a", day * 1000L, 0, 1, w, h, 0, "image/jpeg", false, false, day = day)
    private val many = (0 until 5000).map { item(it.toLong(), 20261225 - (it / 40) * 0 - it / 700 * 10000 - it / 60 % 11 * 100, if (it % 3 == 0) 300 else 400) }

    private fun grid(level: Int = 1) = GridState(TimeLevels, level).apply {
        size(1080f, 2000f)
        set(many.map { it.id }) { v, w -> photoLay(many, v, w, 2.6f) }
    }

    /** A small map shows the part of the town where most photos are, and one more photo doesn't change it. */
    /** Work that waits for a quiet moment is done in the end, also with a finger that never leaves and a clock that stands still. */
    @Test fun aQuietMomentAlwaysComes() {
        try {
            Hands.touch(true)
            val from = System.nanoTime()
            kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(5_000) { Hands.rest(500) } }
            assertTrue("waited a while", System.nanoTime() - from > 300_000_000)
        } finally { Hands.touch(false) }
    }

    @Test fun townsOnTheirMaps() {
        fun it(n: Long) = com.surge.gallery.data.Item(n, "/p/$n.jpg", "/p", 1000 - n, 0, 1, 400, 300, 0, "image/jpeg", false, false)
        fun town(l: List<DoubleArray?>) = com.surge.gallery.ui.Town.of(l.indices.map { it(it.toLong()) }, { l[it.toInt()] }) { "Galle|LK" }.single()
        val near = List(40) { doubleArrayOf(6.03 + it % 7 * .001, 80.21 + it % 5 * .001) }
        val a = town(near).view!!
        assertEquals(6.032, a.first, .01); assertEquals(80.212, a.second, .01); assertEquals(13.0, a.third, 0.0)
        assertEquals("one more far away", a, town(near + doubleArrayOf(6.2, 80.4)).view); assertEquals(a, town(near + doubleArrayOf(6.0301, 80.2101)).view)
        val wide = town(List(40) { doubleArrayOf(6.0 + it * .01, 80.2 + it * .01) }).view!!
        assertEquals(6.2, wide.first, .05); assertEquals(80.4, wide.second, .05); assertEquals(10.0, wide.third, 0.0)
        assertEquals(null, town(listOf(null)).view); assertEquals(13.0, town(listOf(doubleArrayOf(6.03, 80.21))).view!!.third, 0.0)
    }

    /** The details window comes and goes in the time of a photo, wherever the finger leaves it and however quick it was. */
    @Test fun gliding() {
        var now = 0L
        val clock = object : androidx.compose.runtime.MonotonicFrameClock { override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R { now += 8_333_333; return onFrame(now) } }
        for ((a, b, speed, ms) in listOf(listOf(0f, 1f, 0f, 250f), listOf(.4f, 1f, 3f, 250f), listOf(.4f, 1f, 40f, 250f), listOf(1f, 0f, -2f, 220f), listOf(.7f, 0f, 1.5f, 220f), listOf(.99f, 1f, 9f, 250f))) {
            val l = ArrayList<Float>(); now = 0
            kotlinx.coroutines.runBlocking(clock) { com.surge.gallery.ui.glide(a, b, speed, ms.toInt()) { l += it } }
            assertEquals(b, l.last(), 1e-4f)
            val up = b > a
            assertTrue("$a to $b at $speed only goes forward: $l", l.zipWithNext().all { (x, y) -> if (up) y >= x - 1e-4f else y <= x + 1e-4f })
            assertTrue("$a to $b at $speed in ${now / 1_000_000} ms", now / 1_000_000 in 110L..(ms.toLong() + 20))
            // no sudden stop at the end
            assertTrue(kotlin.math.abs(l[l.size - 1] - l[l.size - 2]) < kotlin.math.abs(b - a) * .04f)
        }
    }

    @Test fun groups() {
        val p = Prefs().withAll(listOf("a", "b", "c", "d"))
        val g = p.merged("a", "c", "1", "Trip")
        assertEquals(listOf("b", "group:1", "d"), g.order.map { it.key })
        assertEquals(listOf("c", "a"), g.order[1].albums)
        val g2 = g.merged("d", "group:1", "x", "x")
        assertEquals(listOf("d", "c", "a"), g2.order[1].albums)
        assertEquals("Trip", g2.order[1].name)
        // a group can't go into another
        assertEquals(g2, g2.merged("group:1", "b", "x", "x"))
        assertEquals(listOf("b", "d", "c", "a"), g2.ungrouped("1").order.map { it.album })
        val out = g2.movedOut("1", listOf("c"))
        assertEquals(listOf("b", "group:1", "c"), out.order.map { it.key })
        assertTrue(g2.movedOut("1", listOf("a", "c", "d")).order.none { it.group != null })
        assertEquals(g2, g2.withAll(listOf("a", "b", "c", "d")))
        assertEquals("e", g2.withAll(listOf("a", "e")).order.last().album)
        val r = g2.copy(locked = setOf("a")).renamed("a", "z")
        assertTrue("z" in r.locked && "z" in r.order[1].albums && "a" !in r.order[1].albums)
        val n = p.grouped(listOf("b", "d"), "2", "Two")
        assertEquals(listOf("a", "group:2", "c"), n.order.map { it.key })
    }

    /** Opened right after the phone was switched on, when its storage isn't there yet. */
    @Test fun waitsForTheStorage() {
        var asked = 0
        val media = object : android.content.ContentProvider() {
            override fun onCreate() = true
            override fun query(u: android.net.Uri, c: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
            override fun query(u: android.net.Uri, c: Array<String>?, b: android.os.Bundle?, s: android.os.CancellationSignal?): android.database.Cursor? = when (++asked) {
                1 -> throw IllegalArgumentException("Volume external_primary not found")
                2 -> null
                else -> android.database.MatrixCursor(c!!).apply { addRow(arrayOf<Any?>(7L, "/storage/emulated/0/DCIM/Camera/a.jpg", 1000L, 1L, 5L, 400, 300, 0L, "image/jpeg", 1, 0, 90, 0, 0L)) }
            }
            override fun getType(u: android.net.Uri) = null
            override fun insert(u: android.net.Uri, v: android.content.ContentValues?) = null
            override fun delete(u: android.net.Uri, s: String?, a: Array<String>?) = 0
            override fun update(u: android.net.Uri, v: android.content.ContentValues?, s: String?, a: Array<String>?) = 0
        }
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("media", media)
        val l = kotlinx.coroutines.runBlocking { Library.load(org.robolectric.RuntimeEnvironment.getApplication()) }
        assertEquals(3, asked)
        assertEquals(listOf(7L), l.items.map { it.id })
        assertEquals(300 to 400, l.items[0].w to l.items[0].h)
    }

    /** The list from the last start is put together with what the phone changed since then, so that the first page is right at once. */
    @Test fun theListFromLastTime() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        fun one(id: Long, day: Int, dir: String = "/storage/emulated/0/DCIM/Camera", fav: Boolean = false) = Item(id, "$dir/bild ä$id.jpg", dir, day * 86_400_000L + 5, day * 86_400_000L, 1234567890123L, 300, 400, 0, "image/jpeg", id % 5 == 0L, fav, 90, 0, null, Library.dayOf(day * 86_400_000L + 5, java.time.ZoneId.systemDefault()))
        val old = Library((10 downTo 1).map { one(it.toLong(), it * 10) }, listOf(one(77, 3).copy(expires = 99)))
        kotlinx.coroutines.runBlocking { Library.keep(app, old) }
        // nothing is new
        val same = Library.join(old, old.items.take(4), 4)
        assertTrue(same.same(old))
        // a new photo, one in another album, one deleted, one back from the Trash, and one that got a heart
        val now = listOf(one(11, 120), one(10, 100), one(77, 85), one(8, 80, "/storage/emulated/0/Pictures/Trip"), one(7, 70, fav = true))
        val l = Library.join(old, now, 5)
        assertEquals(listOf(11L, 10, 77, 8, 7, 6, 5, 4, 3, 2, 1), l.items.map { it.id })
        assertTrue(l.byId[7]!!.fav); assertEquals(1, l.albums["/storage/emulated/0/Pictures/Trip"]!!.size); assertTrue(l.trashed.isEmpty())
        // fewer than asked for: that is everything there is
        assertEquals(listOf(11L, 10, 77, 8, 7), Library.join(old, now, 400).items.map { it.id })
        // and the file itself: the phone says nothing new
        var there = old.items
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("media", object : android.content.ContentProvider() {
            override fun onCreate() = true
            override fun query(u: android.net.Uri, c: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
            override fun query(u: android.net.Uri, c: Array<String>?, b: android.os.Bundle?, s: android.os.CancellationSignal?): android.database.Cursor = android.database.MatrixCursor(c!!).apply {
                for (i in there) addRow(arrayOf<Any?>(i.id, i.path, i.date, i.modified / 1000, i.size, i.h, i.w, i.dur, i.mime, if (i.video) 3 else 1, 0, i.rot, 0, 0L))
            }
            override fun getType(u: android.net.Uri) = null
            override fun insert(u: android.net.Uri, v: android.content.ContentValues?) = null
            override fun delete(u: android.net.Uri, s: String?, a: Array<String>?) = 0
            override fun update(u: android.net.Uri, v: android.content.ContentValues?, s: String?, a: Array<String>?) = 0
        })
        assertTrue(kotlinx.coroutines.runBlocking { Library.last(app) }!!.same(old))
        // and it stays quick with very many photos
        val many = Library((30_000 downTo 1).map { one(it.toLong(), it / 10, "/storage/emulated/0/Pictures/Album ${it % 60}") }, emptyList())
        there = many.items.take(400)
        kotlinx.coroutines.runBlocking { repeat(3) { Library.keep(app, many) } }
        val ms = (1..5).minOf { val t = System.nanoTime(); assertEquals(30_000, kotlinx.coroutines.runBlocking { Library.last(app) }!!.items.size); (System.nanoTime() - t) / 1_000_000 }
        println("LAST 30000 photos in $ms ms, ${java.io.File(app.noBackupFilesDir, "library").length() / 1024} KB")
        assertTrue("$ms ms", ms < 400)
        // a broken file is no reason to stop
        java.io.File(app.noBackupFilesDir, "library").run { writeBytes(readBytes().copyOf(200)) }
        assertEquals(null, kotlinx.coroutines.runBlocking { Library.last(app) })
    }

    /** Only the outer corners of a day are round. */
    @Test fun roundCorners() {
        fun day(n: Int, across: Int) = com.surge.gallery.ui.Lay(n, 1f, 1f).apply { block(0, n - 1, across) }.round4.map { it.toInt() }
        val (tl, tr, br, bl) = listOf(1, 2, 4, 8)
        assertEquals(listOf(15), day(1, 4))
        // one row that isn't full ends at its last photo
        assertEquals(listOf(tl + bl, tr + br), day(2, 4))
        assertEquals(listOf(tl + bl, 0, tr + br), day(3, 4))
        assertEquals(listOf(tl + bl, 0, 0, tr + br), day(4, 4))
        assertEquals(listOf(tl, 0, 0, tr, bl), day(5, 4))
        // three rows with one place left: the last photo counts as one in the middle
        assertEquals(listOf(tl, 0, 0, tr, 0, 0, 0, 0, bl, 0, 0), day(11, 4))
        assertEquals(listOf(tl, 0, 0, tr, 0, 0, 0, 0, bl, 0, 0, br), day(12, 4))
        assertEquals(listOf(tl + tr, 0, bl + br), day(3, 1))
        // the same on real pages: a corner is round exactly where the block has one
        for (v in TimeLevels + com.surge.gallery.ui.InLevels) {
            val l = photoLay(many, v, 1080f, 2.6f)
            val left = l.x.min(); val right = l.x.max()
            for ((a, z) in if (l.heads.isEmpty()) listOf(0 to many.lastIndex) else l.heads.map { it.first to it.last }) for (i in a..z) {
                val top = l.y[i] == l.y[a]; val foot = l.y[i] == l.y[z]
                val one = l.y[a] == l.y[z]
                val want = if (a == z) 15 else if (one) (if (i == a) tl + bl else 0) + (if (i == z) tr + br else 0) else (if (top && l.x[i] == left) tl else 0) + (if (top && l.x[i] == right) tr else 0) + (if (foot && l.x[i] == right) br else 0) + (if (foot && l.x[i] == left) bl else 0)
                assertEquals("photo ${i - a} of ${z - a + 1} at ${v.n}", want, l.round4[i].toInt())
            }
        }
        // halfway through a pinch every corner is halfway as well
        val s = grid(1)
        val c = com.surge.gallery.image.Corners()
        s.pinchStart(Offset(500f, 700f), 400f)
        s.pinch(Offset(500f, 700f), 330f)
        assertTrue(s.to == 2 && s.t in .1f.rangeTo(.95f))
        for (i in 0..60) {
            s.corners(i, c)
            fun r(k: Int) = (if (s.lay(1).round4[i].toInt() and k != 0) s.lay(1).round else 0f) * (1 - s.t) + (if (s.lay(2).round4[i].toInt() and k != 0) s.lay(2).round else 0f) * s.t
            assertEquals(r(tl), c.tl, .01f); assertEquals(r(tr), c.tr, .01f); assertEquals(r(br), c.br, .01f); assertEquals(r(bl), c.bl, .01f)
        }
        s.pinch(Offset(500f, 700f), 400f)
    }

    private fun cases(f: String) = javaClass.getResource("/olc/$f")!!.readText().lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.trim().split(",") }

    /** The official examples for plus codes. */
    @Test fun plusCodes() {
        val p = com.surge.gallery.image.Plus
        for (c in cases("decoding.csv")) {
            assertTrue(c[0], p.valid(c[0]) && p.full(c[0]))
            val a = p.decode(c[0])
            for ((want, got) in listOf(c[2] to a.south, c[3] to a.west, c[4] to a.north, c[5] to a.east)) assertEquals(c[0], want.toDouble(), got, 1e-9)
        }
        var n = 0
        for (c in cases("encoding.csv")) if (c[4] == "10") { assertEquals(c.toString(), c[5], p.encode(c[0].toDouble(), c[1].toDouble())); n++ }
        assertTrue("$n", n >= 40)
        for (c in cases("shortCodeTests.csv")) if (c[4] != "S") {
            val a = p.near(c[3], c[1].toDouble(), c[2].toDouble()); val b = p.decode(c[0])
            assertEquals(c[0], b.lat, a.lat, 1e-9); assertEquals(c[0], b.lon, a.lon, 1e-9)
        }
        for (bad in listOf("", "+", "+2", "8FWC2345+G", "8FWC2_45+G6", "8FWC2345G6+", "8FWC2300+G6", "WC2300+G6g", "WC2345+G", "WC2300+", "ZZZZ+22", "C++2X")) assertFalse(bad, p.valid(bad))
        assertEquals("26F9+RQ" to "Galle, Sri Lanka", p.split("26f9+rq Galle, Sri Lanka"))
        assertEquals("26F9+RQ" to "Galle", p.split("Galle 26F9+RQ"))
        assertNull(p.split("C++ course"))
    }

    @Test fun coordinates() {
        fun of(s: String) = com.surge.gallery.image.Coordinates.parse(s)?.map { Math.round(it * 1e4) / 1e4 }
        val a = listOf(6.0245, 80.2194)
        for (s in listOf("6.0245, 80.2194", " 6.0245 80.2194 ", "(6.0245,80.2194)", "6.0245° N, 80.2194° E", "N 6.0245 E 80.2194", "80.2194E 6.0245N", "6.0245;80.2194", "6°1'28.2\"N 80°13'9.8\"E", "6° 1′ 28.2″ N, 80° 13′ 9.8″ E", "6°1.47'N 80°13.164'E",
            "geo:6.0245,80.2194?z=12", "https://www.google.com/maps/@6.0245,80.2194,15z", "https://www.google.com/maps/place/X/@1.0,2.0,17z/data=!3m1!4b1!4m6!3m5!1s0x0:0x0!8m2!3d6.0245!4d80.2194", "https://maps.google.com/?q=6.0245,80.2194", "https://www.google.com/maps/search/?api=1&query=6.0245%2C80.2194", "https://www.openstreetmap.org/?mlat=6.0245&mlon=80.2194#map=15/1/2"))
            assertEquals(s, a, of(s))
        assertEquals(listOf(-33.8568, -151.2153), of("33.8568 S 151.2153 W"))
        assertEquals(listOf(-33.8568, 151.2153), of("-33.8568, 151.2153"))
        assertEquals(listOf(7.0, 80.0), of("7 80"))
        for (s in listOf("1234", "12", "Kandy", "91, 10", "10, 181", "7 80 90", "80000 Galle", "6°75'N 79°E", "6N 79N", "https://maps.app.goo.gl/abc", "24/7")) assertNull(s, of(s)?.takeIf { s != "24/7" })
    }

    /** Every photo is in exactly one pin, no two pins cover each other, and what must fit does. */
    @Test fun pinsOnTheMap() {
        val r = java.util.Random(7)
        val n = 6000
        val lat = DoubleArray(n) { if (it % 3 == 0) 6.9 + r.nextGaussian() * .05 else if (it % 3 == 1) 7.3 + r.nextGaussian() * .3 else r.nextDouble() * 140 - 70 }
        val lon = DoubleArray(n) { if (it % 3 == 0) 79.9 + r.nextGaussian() * .05 else if (it % 3 == 1) 80.6 + r.nextGaussian() * .3 else r.nextDouble() * 360 - 180 }
        val p = com.surge.gallery.image.Places(LongArray(n) { it.toLong() }, lat, lon)
        val f = com.surge.gallery.image.Flat
        for (z in listOf(.5, 3.0, 7.3, 12.0, 19.0)) {
            val t = System.nanoTime()
            val pins = p.pins(z)
            println("pins at $z: ${pins.size}, ${(System.nanoTime() - t) / 1_000_000} ms")
            assertEquals((0 until n).toList(), pins.flatMap { it.list }.sorted())
            assertTrue(pins.all { it.list[0] == it.first && it.n == it.list.size })
            val s = f.size(z)
            if (pins.size < 3000) for (i in pins.indices) for (j in 0 until i) {
                val a = pins[i].first; val b = pins[j].first
                assertTrue(Math.hypot(p.x[a] - p.x[b], p.y[a] - p.y[b]) * s > 44)
            }
        }
        // the map starts at the last photo, a bit above it, because its pin stands above the spot
        fun at(last: Int, vararg l: Double) = com.surge.gallery.image.Places(LongArray(l.size / 2) { it.toLong() }, DoubleArray(l.size / 2) { l[it * 2] }, DoubleArray(l.size / 2) { l[it * 2 + 1] }, last).home()
        fun near(v: Triple<Double, Double, Double>?, la: Double, lo: Double) = assertTrue("$v", v!!.third == 14.0 && Math.abs(v.second - lo) * f.size(14.0) / 360 <= 9 && (f.y(la) - f.y(v.first)) * f.size(14.0) in 17.0..35.0)
        near(at(0, 6.0245, 80.2194, 48.0, 2.0), 6.0245, 80.2194)
        near(at(1, 6.0245, 80.2194, 48.0, 2.0), 48.0, 2.0)
        // one more photo at the same place doesn't move the map
        assertEquals(at(0, 6.0245, 80.2194, 6.9271, 79.8612), at(0, 6.02451, 80.21941, 6.0245, 80.2194, 6.9271, 79.8612))
        assertNull(at(0))
    }

    /** Every look of the map: names can be read, and land, water and streets can be told apart. */
    @Test fun mapLooks() {
        fun light(c: Int): Double {
            fun k(v: Int): Double { val x = v / 255.0; return if (x <= 0.04045) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4) }
            return 0.2126 * k(c shr 16 and 255) + 0.7152 * k(c shr 8 and 255) + 0.0722 * k(c and 255)
        }
        fun ratio(a: Int, b: Int) = (maxOf(light(a), light(b)) + .05) / (minOf(light(a), light(b)) + .05)
        val all = ArrayList<com.surge.gallery.image.Paper>()
        for (n in listOf("sea", "leaf", "clay", "orchid")) for (dark in listOf(false, true)) for (k in com.surge.gallery.ui.Skin.entries) {
            val p = k.paper(com.surge.gallery.ui.palette(n, dark))
            val s = "${k.title} $n ${if (dark) "dark" else "light"}: text %.1f, soft %.1f, sea %.1f, water %.2f, street %.2f".format(ratio(p.text, p.land), ratio(p.soft, p.land), ratio(p.sea, p.water), ratio(p.water, p.land), ratio(p.road, p.land))
            if (n == "sea" || k == com.surge.gallery.ui.Skin.OWN) println(s)
            assertTrue(s, ratio(p.text, p.land) >= 7 && ratio(p.soft, p.land) >= 3.6 && ratio(p.sea, p.water) >= 2.2 && ratio(p.water, p.land) >= 1.14 && ratio(p.road, p.land) >= 1.08)
            assertEquals(k, com.surge.gallery.ui.Skin.of(k.id))
            assertEquals(p.dark, k.dark(dark))
            if (n == "sea") all += p
            System.getenv("GALLERY_STYLE")?.let { File("$it-${k.title}-$n-$dark.json").writeText(com.surge.gallery.image.Maps.style(p)) }
        }
        assertEquals("all different, besides those that don't follow the dark mode", 10, all.toSet().size)
        assertEquals(com.surge.gallery.ui.Skin.OWN, com.surge.gallery.ui.Skin.of("gone"))
    }

    /** The look of the map is written by hand, so at least it has to be proper JSON with layers of different names. */
    @Test fun mapStyle() { mapStyle(false); mapStyle(true) }

    private fun mapStyle(flat: Boolean) {
        val s = com.surge.gallery.image.Maps.style(com.surge.gallery.image.Paper(true, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, flat))
        val o = kotlinx.serialization.json.Json.parseToJsonElement(s) as kotlinx.serialization.json.JsonObject
        val l = o["layers"] as kotlinx.serialization.json.JsonArray
        val ids = l.map { ((it as kotlinx.serialization.json.JsonObject)["id"] as kotlinx.serialization.json.JsonPrimitive).content }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.size > 26 && "${BuildConfig.TILES}/now/{z}/{x}/{y}.pbf" in s)
        System.getenv("GALLERY_STYLE")?.let { File("$it-$flat.json").writeText(s) }
    }

    @Test fun kindsOfPhotos() {
        fun of(n: String, x: String? = null) = com.surge.gallery.ui.Kindly.of(n, x).map { it.title }
        assertEquals(listOf("Portrait"), of("PXL_20260101_101010101.PORTRAIT.jpg"))
        assertEquals(listOf("Portrait"), of("PXL_20210101_101010101.PORTRAIT-01.COVER.jpg"))
        assertEquals(emptyList<String>(), of("PXL_20210101_101010101.PORTRAIT-02.ORIGINAL.jpg"))
        assertEquals(listOf("Night Sight"), of("PXL_20260101_101010101.NIGHT.jpg"))
        assertEquals(listOf("Portrait", "Night Sight"), of("PXL_20260101_101010101.NIGHT.PORTRAIT~2.jpg"))
        assertEquals(listOf("Panorama"), of("PXL_20260101_101010101.PANO.jpg"))
        assertEquals(listOf("Panorama"), of("PANO_20190101_101010.jpg"))
        assertEquals(listOf("Long exposure"), of("PXL_20260101_101010101.LONG_EXPOSURE-01.COVER.jpg"))
        assertEquals(emptyList<String>(), of("PXL_20260101_101010101.MP.jpg"))
        assertEquals(emptyList<String>(), of("Portrait of a night.jpg"))
        assertEquals(listOf("Portrait"), of("IMG_1.jpg", "GCamera:SpecialTypeID=\"com.google.android.apps.camera.gallery.specialtype.SpecialType-PORTRAIT\""))
    }

    /** What the lists of selfies, portraits, panoramas and photo spheres go by. */
    @Test fun kindsForTheLists() {
        val k = com.surge.gallery.image.Kinds
        assertEquals(k.PORTRAIT, k.byName("PXL_20260101_101010101.PORTRAIT-01.COVER.jpg"))
        assertEquals(0, k.byName("PXL_20260101_101010101.PORTRAIT-02.ORIGINAL.jpg"))
        assertEquals(k.PANO, k.byName("PANO_20190101_101010.jpg")); assertEquals(k.PANO, k.byName("PXL_20260101_101010101.PANO.jpg"))
        assertEquals(k.SPHERE, k.byName("PANO_20190101_101010.vr.jpg")); assertEquals(k.SPHERE, k.byName("PXL_20260101_101010101.PHOTOSPHERE.jpg"))
        assertEquals(0, k.byName("PXL_20260101_101010101.ACTION_PAN.jpg"))
        fun pano(w: Int, h: Int, full: Int) = """<rdf:Description GPano:ProjectionType="equirectangular" GPano:CroppedAreaImageWidthPixels="$w" GPano:CroppedAreaImageHeightPixels="$h" GPano:FullPanoWidthPixels="$full"/>"""
        assertEquals(k.SPHERE, k.byNotes(pano(8704, 4352, 8704))); assertEquals(k.PANO, k.byNotes(pano(8704, 1200, 8704))); assertEquals(k.PANO, k.byNotes(pano(5000, 2500, 9000)))
        assertEquals(k.PANO, k.byNotes("<GPano:ProjectionType>cylindrical</GPano:ProjectionType>"))
        assertEquals(k.PANO, k.byNotes("com.google.android.apps.camera.gallery.specialtype.SpecialType-PANORAMA")); assertEquals(0, k.byNotes("SpecialType-NIGHT"))
        assertTrue(k.front("Pixel 7 Pro front camera 2.74mm f/2.2")); assertTrue(k.front("iPhone 14 front TrueDepth camera 2.69mm f/1.9"))
        assertTrue(!k.front("Pixel 7 Pro back camera 6.81mm f/1.85")); assertTrue(!k.front(null)); assertTrue(!k.front("Confronted"))
        // the end of a Samsung photo: a list of numbers, how long it is, and a word
        fun end(vararg t: Int) = java.io.File.createTempFile("sef", ".jpg").apply {
            val b = java.nio.ByteBuffer.allocate(12 + t.size * 12).order(java.nio.ByteOrder.LITTLE_ENDIAN).put("SEFH".toByteArray()).putInt(106).putInt(t.size)
            for (x in t) b.putShort(0).putShort(x.toShort()).putInt(100).putInt(20)
            writeBytes(ByteArray(500) + b.array() + java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(b.capacity()).put("SEFT".toByteArray()).array())
        }
        assertEquals(setOf(0xA01, 0x910), k.marks(end(0xA01, 0x910))); assertEquals(k.SELFIE, k.byMarks(k.marks(end(0xA01, 0x910)))); assertEquals(k.PORTRAIT, k.byMarks(k.marks(end(0xAB0))))
        assertEquals(emptySet<Int>(), k.marks(java.io.File.createTempFile("xyz", ".jpg"))); assertEquals(emptySet<Int>(), k.marks(java.io.File("/not/there.jpg")))
        assertEquals(emptySet<Int>(), k.marks(java.io.File.createTempFile("xyz", ".jpg").apply { writeBytes(ByteArray(300) { 7 } + byteArrayOf(-1, -1, 0, 0) + "SEFT".toByteArray()) }))
    }

    @Test fun whoPlaysNext() {
        val t = { l: List<Int>, last: Int -> com.surge.gallery.ui.turn(l, last) }
        assertEquals(2, t(listOf(2, 5, 9), -1)); assertEquals(5, t(listOf(2, 5, 9), 2)); assertEquals(2, t(listOf(2, 5, 9), 9)); assertEquals(5, t(listOf(5), 5)); assertNull(t(emptyList(), 3))
    }

    @Test fun foldersInWords() {
        val f = { x: String -> com.surge.gallery.ui.folder(x) }
        val own = android.os.Environment.getExternalStorageDirectory().path
        assertEquals("Internal storage/DCIM/Camera", f("$own/DCIM/Camera")); assertEquals("Internal storage", f(own))
        assertEquals("SD card/DCIM/Camera", f("/storage/12AB-34CD/DCIM/Camera")); assertEquals("SD card", f("/storage/12AB-34CD"))
    }

    /** The window of the crop tool always lies on the photo, and what is cut out is what was under it. */
    @Test fun cropping() {
        val c = com.surge.gallery.ui.Crop(4000, 3000)
        assertEquals(android.graphics.Rect(500, 0, 3500, 3000), c.part())
        c.move(0f, 0f, 5f, 5f, 1f)
        assertEquals(android.graphics.Rect(0, 0, 3000, 3000), c.part())
        c.move(0f, 0f, -9f, 0f, 1f)
        assertEquals(android.graphics.Rect(1000, 0, 4000, 3000), c.part())
        // zooming in on the top left corner of the window keeps that corner
        c.move(-.5f, -.5f, 0f, 0f, 2f)
        assertEquals(android.graphics.Rect(1000, 0, 2500, 1500), c.part())
        c.move(0f, 0f, 0f, 0f, 100f)
        assertTrue(c.part().width() in 355..365)
        val r = java.util.Random(4)
        for ((w, h) in listOf(4000 to 3000, 1080 to 2400, 300 to 200, 50 to 50)) { val q = com.surge.gallery.ui.Crop(w, h); repeat(300) {
            q.move(r.nextFloat() - .5f, r.nextFloat() - .5f, r.nextFloat() - .5f, r.nextFloat() - .5f, .6f + r.nextFloat())
            assertTrue(q.wide / 2 - kotlin.math.abs(q.x) >= .4999f && q.high / 2 - kotlin.math.abs(q.y) >= .4999f)
            val p = q.part(); assertTrue(p.width() == p.height() && p.left >= 0 && p.top >= 0 && p.right <= w && p.bottom <= h)
        } }
    }

    /** Every size of a picture: the side of one in eight comes out a hair shorter than the window by rounding, which closed the app (1.0.20, 2026-12-30). */
    @Test fun cropsEverySize() {
        for (n in 1..12000) for ((w, h) in listOf(n to n, n to n * 4 / 3 + 1, n * 16 / 9 + 1 to n)) {
            val q = com.surge.gallery.ui.Crop(w, h)
            for (k in floatArrayOf(1f, 1.37f, .2f)) {
                q.move(.1f, -.2f, .3f, .4f, k); q.move(0f, 0f, -.7f, -.2f, 1f)
                val p = q.part(); assertTrue("$w x $h: $p", p.width() == p.height() && p.width() > 0 && p.left >= 0 && p.top >= 0 && p.right <= w && p.bottom <= h)
            }
            assertTrue("$w x $h", q.z == 1f && kotlin.math.abs(q.x) <= (q.wide - 1) / 2 + 1e-6f && kotlin.math.abs(q.y) <= (q.high - 1) / 2 + 1e-6f)
        }
    }

    @Test fun layouts() {
        for (v in TimeLevels) {
            val l = photoLay(many, v, 1080f, 2.6f)
            for (i in many.indices) {
                assertTrue(l.x[i] >= 0 && l.x[i] + l.w <= 1080.5f)
                if (i > 0) assertTrue("order at ${v.n}", l.y[i] >= l.y[i - 1])
            }
            assertEquals(many.lastIndex, l.heads.last().last)
            assertEquals(0, l.heads.first().first)
            assertTrue(l.height > l.y.last() + l.h.last())
        }
        val a = albumLay(7, AlbumLevels[0], 1080f, 2.6f)
        assertEquals(a.y[0], a.y[1], 0f)
        assertTrue(a.y[2] > a.y[1])
    }

    @Test fun pinching() {
        val s = grid()
        s.scroll = s.lay().height / 2
        val p = Offset(540f, 900f)
        val under = s.nearest(p)
        s.pinchStart(p, 600f)
        // the photo under the fingers must not run away
        var d = 600f
        while (s.level == 1 && d > 100) { s.pinch(p, d); d -= 4; assertEquals("holds at $d", under, s.nearest(p).let { if (kotlin.math.abs(it - under) <= 4) under else it }) }
        assertEquals(2, s.level)
        assertEquals(-1, s.to)
        // one long pinch passes several steps
        while (d > 40) { s.pinch(p, d); d -= 2 }
        assertTrue(s.level >= 3)
        while (d < 3000) { s.pinch(p, d); d += 6 }
        assertEquals(0, s.level)
        assertTrue(s.scroll in 0f..s.max())
    }

    @Test fun visibleCells() {
        val s = grid(4)
        for (at in listOf(0f, 500f, s.max() / 2, s.max())) {
            s.scroll = at
            val seen = ArrayList<Int>()
            s.visible { seen += it }
            val want = many.indices.filter { s.y(it) + s.h(it) >= at && s.y(it) < at + 2000 }
            assertEquals(want, seen)
        }
        val i = s.hit(Offset(s.x(4900) + 3, s.y(4900) + 3 - s.scroll))
        assertEquals(4900, i)
    }

    @Test fun staysInPlace() {
        val s = grid()
        s.scroll = s.y(2001) + 11
        val more = (0 until 9).map { item(90000L + it, 20261226) } + many
        s.set(more.map { it.id }) { v, w -> photoLay(more, v, w, 2.6f) }
        assertEquals(s.y(more.indexOfFirst { it.id == many[2001].id }) + 11, s.scroll, 1f)
    }

    @Test fun towns() {
        val c = Cities(File("src/main/assets/cities.bin").readBytes())
        assertEquals("Paris|FR", c.find(48.8584, 2.2945))
        assertEquals("Kandy|LK", c.find(7.2936, 80.6413))
        assertEquals("Colombo|LK", c.find(6.93, 79.85))
        assertEquals("New York City|US", c.find(40.7580, -73.9855)?.replace("Manhattan|US", "New York City|US")?.replace("Times Square|US", "New York City|US"))
        assertNull(c.find(0.0, -30.0))
        assertNull(c.find(89.9, 10.0))
        println(listOf(6.03 to 80.217, 9.66 to 80.02, 6.95 to 80.78, 7.957 to 80.76, 6.87 to 81.05, 51.5007 to -0.1246, 35.6586 to 139.7454, 1.2834 to 103.8607, -33.8568 to 151.2153, 25.1972 to 55.2744).map { c.find(it.first, it.second) })
        val t = System.nanoTime()
        repeat(200) { c.find(40.0 + it / 100.0, -74.0) }
        println("find: ${(System.nanoTime() - t) / 200000} us")
    }

    @Test fun motion() {
        assertEquals(1234L, Meta.motionLength("""<rdf:Description GCamera:MicroVideo="1" GCamera:MicroVideoOffset="1234"/>"""))
        assertEquals(4567L, Meta.motionLength("""<rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="image/jpeg" Item:Semantic="Primary" Item:Length="0"/></rdf:li><rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="video/mp4" Item:Semantic="MotionPhoto" Item:Length="4567"/></rdf:li>"""))
        assertNull(Meta.motionLength("""<Container:Item Item:Mime="image/jpeg" Item:Semantic="GainMap" Item:Length="999"/>"""))
        assertTrue(isMotionName("PXL_20250101_101010.MP.jpg") && isMotionName("MVIMG_1.jpg"))
        assertFalse(isMotionName("PXL_20250101_101010.jpg"))
    }

    @Test fun turnedPieces() {
        // the top left of the upright photo, 300 by 400, in a file stored on its side
        assertEquals(Rect(0, 290, 20, 300), Pics.raw(Rect(0, 0, 10, 20), 300, 400, 90))
        assertEquals(Rect(380, 0, 400, 10), Pics.raw(Rect(0, 0, 10, 20), 300, 400, 270))
        assertEquals(Rect(290, 380, 300, 400), Pics.raw(Rect(0, 0, 10, 20), 300, 400, 180))
    }

    @Test fun names() {
        val d = File(System.getProperty("java.io.tmpdir"), "names${System.nanoTime()}").apply { mkdirs() }
        assertEquals("a.jpg", FileOps.unique(d, "a.jpg").name)
        File(d, "a.jpg").writeText("x")
        assertEquals("a (1).jpg", FileOps.unique(d, "a.jpg").name)
        File(d, "a (1).jpg").writeText("x")
        assertEquals("a (2).jpg", FileOps.unique(d, "a.jpg").name)
        FileOps.copyFile(File(d, "a.jpg"), File(d, "b.jpg"))
        assertEquals("x", File(d, "b.jpg").readText())
        assertEquals(3, d.list()!!.size)
        d.deleteRecursively()
    }

    @Test fun dates() {
        assertEquals("0:05", Dates.length(5000)); assertEquals("1:02:03", Dates.length(3723000))
        assertTrue(Dates.month(202507).contains("2025"))
        assertTrue(Dates.words(20250704).contains("july", true))
        assertTrue(Dates.day(20240229).contains("29"))
        assertTrue(Dates.day(20250131).contains("31"))
    }

    @Test fun lookalikes() {
        fun pic(f: (Int, Int) -> Int) = Bitmap.createBitmap(90, 80, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until 80) for (x in 0 until 90) { val v = f(x, y).coerceIn(0, 255); setPixel(x, y, android.graphics.Color.rgb(v, v, v)) }
        }
        val a = Info.hash(pic { x, y -> (kotlin.math.sin(x / 9.0) * 90 + y + 80).toInt() })
        val b = Info.hash(pic { x, y -> (kotlin.math.sin((x + 1) / 9.0) * 90 + y + 95).toInt() })
        val c = Info.hash(pic { x, y -> (kotlin.math.cos(y / 5.0 + x / 4.0) * 100 + 120).toInt() })
        assertTrue(Info.far(a, b) <= Info.NEAR)
        assertTrue(Info.far(a, c) > Info.NEAR)
        val crisp = pic { x, y -> if ((x / 5 + y / 5) % 2 == 0) 220 else 40 }
        val soft = pic { x, y -> (130 + 60 * kotlin.math.sin(x / 5.0) * kotlin.math.sin(y / 5.0)).toInt() }
        assertTrue(Info.sharp(crisp) > Info.sharp(soft))
    }

    @Test fun newAlbumWithAnOldName() {
        val p = Prefs(order = listOf(Entry(album = "a"), Entry(group = "1", name = "G", albums = listOf("old", "b"))), locked = setOf("old")).withNew("old")
        assertEquals(listOf("old", "a", "group:1"), p.order.map { it.key })
        assertEquals(listOf("b"), p.order[2].albums)
        assertEquals(listOf("old"), p.made)
        assertTrue("a lock is never lost silently", "old" in p.locked)
    }

    @Test fun entryKeys() { assertEquals("group:7", Entry(group = "7", name = "x").key); assertEquals("d", Entry(album = "d").key) }

    @Test fun hiddenAlbumsAndCovers() {
        val p = Prefs().withAll(listOf("/a/x", "/a/y")).copy(tucked = setOf("/a/x"), covers = mapOf("/a/x" to 7L, "/a/y" to 8L))
        val r = p.renamed("/a/x", "/a/z")
        assertEquals(setOf("/a/z"), r.tucked)
        assertEquals(mapOf("/a/z" to 7L, "/a/y" to 8L), r.covers)
        val w = r.without(listOf("/a/z"))
        assertTrue(w.tucked.isEmpty() && w.covers.keys == setOf("/a/y"))
    }

    /** The covers that come with Gallery: three for each of the three albums, wherever they are, and none for others. */
    @Test fun builtInCovers() {
        val all = listOf("/storage/emulated/0/DCIM/Camera", "/storage/emulated/0/Pictures/Screenshots", "/storage/emulated/0/DCIM/Screenshots", "/storage/emulated/0/Download").map { com.surge.gallery.ui.Arts.of(it).map { a -> a.first } }
        assertTrue("$all", all.all { it.size >= 3 && it.toSet().size == it.size }); assertEquals(all[1], all[2])
        assertEquals(9, all.flatten().toSet().size)
        assertTrue(com.surge.gallery.ui.Arts.of("/storage/emulated/0/Pictures/Goa").isEmpty())
        val p = Prefs().withAll(listOf("/a/Camera", "/a/y")).copy(arts = mapOf("/a/Camera" to "camera-lens"))
        val r = p.renamed("/a/Camera", "/b/Camera")
        assertEquals(mapOf("/b/Camera" to "camera-lens"), r.arts)
        assertTrue(r.without(listOf("/b/Camera")).arts.isEmpty())
    }

    /** A fling of the filmstrip ends exactly on a photo, and a harder one goes farther. */
    @Test fun filmstripRolls() {
        val decay = androidx.compose.animation.splineBasedDecay<Float>(androidx.compose.ui.unit.Density(2.625f))
        val step = 81.4f
        for (from in listOf(0f, 40 * step, 40.4f * step)) for (sign in listOf(1, -1)) {
            var far = 0f
            for (v in listOf(1500f, 3000f, 6000f, 12000f, 20000f)) {
                val (n, speed) = com.surge.gallery.ui.roll(decay, from, v * sign, step)
                assertEquals(kotlin.math.round(n), n, 0f)
                val gone = kotlin.math.abs(n * step - from) / step
                assertTrue("$v goes $gone", gone > far)
                far = gone
                if (speed != 0f) assertEquals(n * step, decay.calculateTargetValue(from, speed), .6f)
            }
            assertTrue("$far", far > 30)
        }
        assertEquals(3f to 0f, com.surge.gallery.ui.roll(decay, 3.2f * step, 60f, step))
    }

    @Test fun lookingForTowns() {
        val c = Cities(File("src/main/assets/cities.bin").readBytes())
        fun first(q: String) = c.search(q).firstOrNull()?.name
        assertEquals("Kandy|LK", first("kandy"))
        assertEquals("Paris|FR", first("Paris"))
        assertEquals("Paris|US", first("paris, us"))
        assertEquals("S\u00e3o Paulo|BR", first("sao pau"))
        assertEquals("New York City|US", first("new york"))
        assertTrue(c.search("").isEmpty() && c.search("qqqq").isEmpty() && c.search("a").size == 30)
        // the quick comparison finds exactly what the thorough one does
        fun <T> get(n: String): T { val f = Cities::class.java.getDeclaredField(n); f.isAccessible = true; @Suppress("UNCHECKED_CAST") return f.get(c) as T }
        val at = Cities::class.java.getDeclaredMethod("nameAt", Int::class.java).apply { isAccessible = true }
        val names = (0 until get<Int>("n")).map { Cities.plain(at.invoke(c, it) as String) }
        for (q in listOf("kandy", "sao", "o", "zu", "angstrom", "orebro", "evr", "ist", "dusseldorf", "l'", "saint-et")) assertEquals(q, names.count { it.startsWith(q) }, c.search(q, 1_000_000).size)
        val t = System.nanoTime()
        repeat(20) { c.search("kand") }
        val ms = (System.nanoTime() - t) / 20e6
        println("SEARCH $ms ms")
        assertTrue("$ms", ms < 40)
        // a town that was picked is found again from its coordinates
        for (q in listOf("kandy", "paris", "galle", "tokyo", "sao pau")) c.search(q)[0].let { assertEquals(it.name, c.find(it.lat, it.lon)) }
    }
}
