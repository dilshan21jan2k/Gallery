package com.surge.gallery

import android.os.Environment
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.surge.gallery.data.Item
import com.surge.gallery.image.Meta
import com.surge.gallery.image.Thumbs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Every action that touches files, on a real Android with its real photo list. Needs the test photos on the phone. */
@RunWith(AndroidJUnit4::class)
class PhoneTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val app = ins.targetContext.applicationContext as App
    private val m get() = app.model
    private val root = Environment.getExternalStorageDirectory().path
    private val food = "$root/Pictures/Food"
    private val winter = "$root/Pictures/Winter"

    private fun <T> ui(f: () -> T): T { if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return f(); var r: T? = null; ins.runOnMainSync { r = f() }; @Suppress("UNCHECKED_CAST") return r as T }
    private fun until(what: String, f: () -> Boolean) {
        val end = System.currentTimeMillis() + 60_000
        while (!ui(f)) { check(System.currentTimeMillis() < end) { "waited too long: $what" }; Thread.sleep(100) }
    }
    /** Runs a job, waits for its message and for the list to be fresh, and answers with the message. */
    private fun job(f: () -> Unit): Note {
        val old = ui { m.note }
        ui(f)
        until("message") { m.note !== old && m.note != null }
        until("rest") { !(Model::class.java.getDeclaredField("busy").apply { isAccessible = true }.getBoolean(m)) }
        fresh()
        return ui { m.note!! }.also { Log.i("PhoneTest", it.text) }
    }
    private fun fresh() = ins.runOnMainSync { }.also { val j = m.scope; runBlocking { kotlinx.coroutines.withContext(j.coroutineContext) { m.reload() } } }
    private fun undo(n: Note) { runBlocking { kotlinx.coroutines.withContext(m.scope.coroutineContext) { n.undo!!() } }; fresh() }
    private fun at(path: String): Item? = ui { m.lib!!.items.firstOrNull { it.path == path } }
    private fun first(dir: String, f: (Item) -> Boolean = { !it.video }) = ui { m.album(dir).first(f) }

    @Test fun everything() {
        ui { m.start() }
        until("library") { m.lib != null && m.album(food).size > 5 && m.album(winter).size > 2 }

        fresh()
        ui { m.lib!!.trashed }.let { t -> if (t.isNotEmpty()) job { m.restore(t) } }

        // hearts, then moving there and back
        var a = first(food)
        val bytes = File(a.path).readBytes()
        ui { m.favorite(listOf(a), true, true) }
        until("heart") { m.lib!!.byId[a.id]?.fav == true }
        Thread.sleep(1500); fresh()
        a = at(a.path)!!
        assertTrue("heart is stored", a.fav)
        var n = job { m.moveTo(listOf(a), winter) }
        assertFalse(File(a.path).exists())
        val there = at("$winter/${a.name}")!!
        assertTrue("heart moves along", there.fav)
        assertEquals(a.date, there.date)
        undo(n)
        assertArrayEquals(bytes, File(a.path).readBytes())
        assertTrue(at(a.path)!!.fav)
        assertNull(at("$winter/${a.name}"))
        Log.i("PhoneTest", "move ok")

        // copying, twice, and taking the second one back
        job { m.copyTo(listOf(a), winter) }
        n = job { m.copyTo(listOf(a), winter) }
        val second = "$winter/${a.name.substringBeforeLast('.')} (1).jpg"
        assertArrayEquals(bytes, File(second).readBytes())
        assertEquals("date of a copy", a.date, at("$winter/${a.name}")!!.date)
        undo(n)
        assertFalse(File(second).exists()); assertNull(at(second))
        assertTrue(File(a.path).exists() && File("$winter/${a.name}").exists())
        Log.i("PhoneTest", "copy ok")

        // trash and back, then gone for good
        val c = at("$winter/${a.name}")!!
        n = job { m.trash(listOf(c)) }
        assertNull(at(c.path))
        assertTrue(ui { m.lib!!.trashed.any { it.id == c.id && it.expires > System.currentTimeMillis() + 29 * 86400000L } })
        undo(n)
        assertNotNull(at(c.path))
        job { m.trash(listOf(c)) }
        job { m.restore(ui { m.lib!!.trashed.filter { it.id == c.id } }) }
        assertNotNull(at(c.path))
        job { m.trash(listOf(c)) }
        job { m.deleteForever(ui { m.lib!!.trashed.filter { it.id == c.id } }) }
        assertFalse(File(c.path).exists()); assertTrue(ui { m.lib!!.trashed.none { it.id == c.id } })
        Log.i("PhoneTest", "trash ok")

        // a new album, a photo into it, a new name, locked, and all undone
        val dir = ui { m.newAlbum("Test album") }!!
        assertTrue(ui { m.entries.any { it.album == dir } })
        val moved = job { m.moveTo(listOf(a), dir) }
        ui { m.lock(listOf(dir), true) }
        assertTrue(ui { m.shown.none { it.dir == dir } && m.lib!!.items.any { it.dir == dir } })
        n = job { m.rename(com.surge.gallery.data.Entry(album = dir), "Better name") }
        val now = "$root/Pictures/Better name"
        assertEquals(1, ui { m.album(now).size })
        assertTrue("still locked under its new name", ui { now in m.prefs.locked && m.shown.none { it.dir == now } })
        assertTrue("heart after renaming the album", ui { m.album(now)[0].fav })
        undo(n)
        assertTrue(ui { dir in m.prefs.locked && m.album(dir).size == 1 })
        undo(moved)
        assertNotNull(at(a.path))
        ui { m.lock(listOf(dir), false) }
        Log.i("PhoneTest", "albums ok")

        // a file's own name
        job { m.edit(a, "Dinner in Porto") }
        val r = at("$food/Dinner in Porto.jpg")!!
        assertTrue(r.fav)
        assertEquals(a.date, r.date)
        job { m.edit(r, a.name.substringBeforeLast('.')) }
        a = at(a.path)!!

        // sharing without the place, and with it
        val s = first("$root/DCIM/Camera") { it.motion }
        assertNotNull(ExifInterface(File(s.path)).latLong)
        fun place(noPlace: Boolean) = app.contentResolver.openInputStream(m.shareUri(s, noPlace))!!.use { ExifInterface(it).latLong }
        assertNull(place(true)); assertNotNull(ExifInterface(File(s.path)).latLong)
        val v = ui { m.lib!!.items.first { it.video && it.dir != winter } }
        assertTrue(app.contentResolver.openInputStream(m.shareUri(v, true))!!.use { it.readBytes().size } > 1000)

        // taking the place out of the photo itself; the moving part must live on
        until("its place") { m.info.place(s.id) != null }
        ui { m.favorite(listOf(s), true, true) }
        Thread.sleep(1500)
        val clip = Meta.clip(s, m.vault)!!.length
        val copy = File(app.cacheDir, "before").apply { writeBytes(File(s.path).readBytes()) }
        job { m.edit(s, noPlace = true) }
        assertNull(ExifInterface(File(s.path)).latLong)
        assertNull("town name is gone too", m.info.place(s.id))
        val t = at(s.path)!!
        assertEquals(s.id, t.id); assertTrue(t.fav); assertEquals(s.date, t.date)
        assertTrue(Meta.sameImage(copy, File(s.path)))
        assertEquals(clip, Meta.clip(t, m.vault)!!.length)
        Log.i("PhoneTest", "place ok")

        // another day and town, written into the photo, and the phone's own list knows it
        val day = java.time.LocalDateTime.of(2019, 3, 4, 5, 6, 7).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        job { m.edit(t, date = day, place = doubleArrayOf(7.2906, 80.6337)) }
        val u = at(s.path)!!
        assertEquals(s.id, u.id); assertTrue(u.fav); assertEquals(day, u.date); assertEquals(20190304, u.day)
        assertEquals("Kandy|LK", m.info.place(s.id))
        assertTrue(Meta.sameImage(copy, File(s.path)))
        assertEquals(clip, Meta.clip(u, m.vault)!!.length)
        job { m.edit(u, date = s.date) }
        assertEquals(s.date / 1000, at(s.path)!!.date / 1000)
        assertEquals(7.2906, ExifInterface(File(s.path)).latLong!![0], .001)
        Log.i("PhoneTest", "details ok")

        // the same for a video, which must still be one afterwards
        job { m.copyTo(listOf(v), winter) }
        val w = at("$winter/${v.name}")!!
        job { m.edit(w, "Snow", day, doubleArrayOf(7.2906, 80.6337)) }
        val x = at("$winter/Snow.mp4")!!
        assertEquals(w.id, x.id); assertEquals(day, x.date); assertEquals(v.dur, x.dur)
        assertEquals(7.2906, Meta.told(x).at!![0], .001)
        assertEquals("Kandy|LK", m.info.place(x.id))
        fun samples(p: String) = android.media.MediaExtractor().run { setDataSource(p); selectTrack(0); var n = 0; var sum = 0L; do { n++; sum = sum * 31 + sampleTime + sampleSize } while (advance()); release(); n to sum }
        assertEquals(samples(v.path), samples(x.path))
        job { m.edit(x, noPlace = true) }
        assertNull(Meta.told(at(x.path)!!).at); assertNull(m.info.place(x.id)); assertEquals(day, at(x.path)!!.date)
        job { m.trash(listOf(at(x.path)!!)) }
        job { m.deleteForever(ui { m.lib!!.trashed.filter { it.id == x.id } }) }
        Log.i("PhoneTest", "video ok")

        // into Private and out, heart included
        until("private") { m.vaultOpen }
        val old = File(a.path).readBytes()
        job { m.hide(listOf(a)) }
        assertFalse(File(a.path).exists()); assertNull(at(a.path))
        val h = ui { m.hidden.single { it.path == a.path } }
        assertNotNull(m.thumbs.soft(h))
        assertTrue(app.contentResolver.openInputStream(m.shareUri(h, false))!!.use { it.readBytes() }.contentEquals(old))
        job { m.unhide(listOf(h)) }
        assertArrayEquals(old, File(a.path).readBytes())
        assertTrue("heart comes back out", at(a.path)!!.fav)
        assertTrue(ui { m.hidden.none { it.path == a.path } })

        // what the background work found
        until("places") { m.info.similar != null }
        assertEquals("Kandy|LK", m.info.place(ui { m.lib!!.items.first { it.name.contains("093000999") } }.id))
        assertTrue(ui { m.info.similar!!.extra } > 3)
        for (tier in listOf(Thumbs.S, Thumbs.M, Thumbs.L)) { ui { m.thumbs.want(a, tier) }; until("small picture $tier") { m.thumbs.peek(a, tier) != null } }
        ui { m.favorite(listOf(a, t), false, true) }
        Log.i("PhoneTest", "all ok")
    }
}
