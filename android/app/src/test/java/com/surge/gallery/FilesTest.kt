package com.surge.gallery

import android.app.Application
import androidx.exifinterface.media.ExifInterface
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.StreamingAead
import com.google.crypto.tink.streamingaead.StreamingAeadConfig
import com.surge.gallery.data.Item
import com.surge.gallery.data.Vault
import com.surge.gallery.image.Meta
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import kotlin.random.Random

/** Everything that could lose or damage a photo. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FilesTest {
    private val ctx get() = org.robolectric.RuntimeEnvironment.getApplication()
    private lateinit var dir: File
    private val key: StreamingAead by lazy {
        StreamingAeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM_HKDF_1MB")).getPrimitive(RegistryConfiguration.get(), StreamingAead::class.java)
    }
    private fun vault(k: () -> StreamingAead = { key }) = Vault(ctx) { k() }
    private fun photo(name: String, size: Int) = File(dir, name).apply { writeBytes(Random(size).nextBytes(size)); setLastModified(1_700_000_000_000) }
    // the size here is wrong on purpose: the phone's list can be out of date
    private fun item(f: File, id: Long = 5) = Item(id, f.path, f.parent!!, 1000, f.lastModified(), 7, 40, 30, 0, "image/jpeg", false, true, day = 20250101)
    private val rm: (Item) -> Unit = { check(File(it.path).delete()) }
    private val home get() = File(ctx.filesDir, "private").listFiles()!!.filter { it.isFile && it.name != "index" && it.name != "notes" }

    @Before fun make() { dir = File(ctx.cacheDir, "album").apply { deleteRecursively(); mkdirs() } }

    @Test fun inAndOut() = runBlocking {
        // more than one encrypted segment of 1 MB
        val f = photo("a.jpg", 2_600_123)
        val want = f.readBytes()
        val v = vault()
        v.load()
        v.add(item(f), byteArrayOf(1, 2, 3), rm)
        assertFalse(f.exists())
        // a new start of the app
        val w = vault()
        val it = w.load().single()
        assertTrue(it.fav && it.id < 0 && it.size == want.size.toLong())
        assertArrayEquals(byteArrayOf(1, 2, 3), w.thumb(it))
        assertFalse("nothing readable on disk", String(home.single().readBytes(), Charsets.ISO_8859_1).contains(String(want.copyOf(16), Charsets.ISO_8859_1)))
        // jumping around, as the video player does
        val b = ByteBuffer.allocate(100)
        w.channel(it).use { c -> c.position(1_500_000); while (b.hasRemaining()) c.read(b) }
        assertArrayEquals(want.copyOfRange(1_500_000, 1_500_100), b.array())
        photo("a.jpg", 50) // something else took the old name meanwhile
        val back = w.takeOut(it)
        assertEquals("a (1).jpg", File(back).name)
        assertArrayEquals(want, File(back).readBytes())
        assertEquals(1_700_000_000_000, File(back).lastModified())
        assertTrue(w.items().isEmpty() && home.isEmpty() && vault().load().isEmpty())
        assertEquals(50, File(dir, "a.jpg").length())
    }

    /** Albums inside Private: moving, copying, renaming and changing photos there, and what Private remembers about them. */
    @Test fun albumsInPrivate() = runBlocking {
        val f = photo("a.jpg", 1_200_000); val g = photo("b.jpg", 4000)
        val a = f.readBytes(); val b = g.readBytes()
        val v = vault(); v.load()
        val pics = File(ctx.cacheDir, "Pictures").path
        v.add(item(f), byteArrayOf(1), rm)
        v.add(item(g, 6), byteArrayOf(2), "$pics/New one", rm)
        fun one(n: String, w: Vault = v) = w.items().single { it.name == n }
        assertEquals("$pics/New one", one("b.jpg").dir)
        v.move(listOf(one("a.jpg")), "$pics/New one")
        v.rename(one("a.jpg"), "c.jpg")
        v.favorite(listOf(one("c.jpg")), false)
        v.copy(one("c.jpg"), "$pics/Second")
        // everything is still there after a new start
        val w = vault(); w.load()
        assertEquals(3, w.items().size); assertEquals(3, home.size)
        assertEquals(3, w.items().map { it.id }.toSet().size)
        for (c in w.items().filter { it.name == "c.jpg" }) { assertTrue(!c.fav); assertArrayEquals(a, w.open(c).use { it.readBytes() }); assertArrayEquals(byteArrayOf(1), w.thumb(c)) }
        // the copy lives on without the first one
        w.delete(w.items().single { it.name == "c.jpg" && it.dir.endsWith("New one") })
        assertArrayEquals(a, w.open(one("c.jpg", w)).use { it.readBytes() })
        // the same photo with other notes in it
        val now = photo("changed.jpg", 5000); val c = now.readBytes()
        w.replace(one("b.jpg", w), now, 1_600_000_000_000, 20200913)
        val r = one("b.jpg", w)
        assertTrue(r.date == 1_600_000_000_000 && r.day == 20200913 && r.size == 5000L && r.dir == "$pics/New one")
        assertArrayEquals(c, w.open(r).use { it.readBytes() }); assertArrayEquals(byteArrayOf(2), w.thumb(r))
        assertEquals(2, home.size)
        // an album that was made in Private becomes a folder in Pictures
        assertEquals("$pics/New one/b.jpg", w.takeOut(r)); assertArrayEquals(c, File("$pics/New one/b.jpg").readBytes())
        assertFalse(b.contentEquals(c))
        // the notes and the covers
        assertNull(w.readNotes())
        val n = com.surge.gallery.data.Secret(com.surge.gallery.data.Prefs().withNew("$pics/Secret trip"), com.surge.gallery.data.Pin.of("2580"), finger = false)
        w.writeNotes(n.text())
        val s = com.surge.gallery.data.Secret.of(vault().readNotes()!!)
        assertEquals(n, s); assertTrue(s.pin!!.fits("2580"))
        assertFalse(String(File(ctx.filesDir, "private/notes").readBytes(), Charsets.ISO_8859_1).contains("Secret"))
        val one = w.addCover(byteArrayOf(7, 7)); val two = w.addCover(byteArrayOf(8))
        w.sweepCovers(setOf(two))
        assertTrue(!w.hasCover(one) && w.hasCover(two))
        File(ctx.cacheDir, "Pictures").deleteRecursively(); Unit
    }

    @Test fun pinAndPauses() {
        val p = com.surge.gallery.data.Pin.of("0071")
        assertTrue(p.fits("0071") && !p.fits("0072") && !p.fits("71") && !p.fits("") && !p.fits("00710") && p.length == 4)
        assertFalse("0071" in p.toString()); assertFalse(p == com.surge.gallery.data.Pin.of("0071"))
        var s = com.surge.gallery.data.Secret(pin = p); var t = 1_000_000L
        repeat(4) { s = s.missed(t); assertEquals(0, s.waits(t)) }
        val pauses = (1..8).map { s = s.missed(t); s.waits(t).also { w -> assertEquals(1, s.waits(t + w * 1000L - 1)); t += w * 1000L; assertEquals(0, s.waits(t)) } }
        assertEquals(listOf(30, 60, 120, 240, 480, 960, 960, 960), pauses)
        // the clock turned back by a day doesn't lock anybody out for a day
        assertEquals(0, s.missed(t).waits(t - 86_400_000))
    }

    /** The world comes with the app, the rest from the newest edition of the map, also when an old one is gone. */
    @Test fun mapPieces() {
        val asked = ArrayList<String>()
        var newest = "a1"
        val base = BuildConfig.TILES
        val web = okhttp3.Interceptor { c ->
            val u = c.request().url.toString().removePrefix(base)
            synchronized(asked) { asked += u }
            val ok = u == "/planet" || u.startsWith("/planet/$newest/") || u.startsWith("/fonts/")
            okhttp3.Response.Builder().request(c.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(if (ok) 200 else 404).message("").header("Expires", "never")
                .body(okhttp3.ResponseBody.create(null, if (u == "/planet") "{\"tiles\":[\"$base/planet/$newest/{z}/{x}/{y}.pbf\"]}" else u)).build()
        }
        val line = okhttp3.OkHttpClient.Builder().addInterceptor(web).build()
        fun map() = okhttp3.OkHttpClient.Builder().addInterceptor(com.surge.gallery.image.Atlas(ctx, line)).addInterceptor(web).build()
        fun okhttp3.OkHttpClient.get(u: String) = newCall(okhttp3.Request.Builder().url("$base/$u").build()).execute()
        File(ctx.noBackupFilesDir, "edition").delete()
        var m = map()
        // from the app itself: every piece of the first zooms, and the usual letters
        for (z in 0..4) for (x in 0 until (1 shl z)) for (y in 0 until (1 shl z)) m.get("now/$z/$x/$y.pbf").use { r -> val b = r.body!!.bytes(); assertTrue("$z/$x/$y", r.code == 200 && (b.isEmpty() || b[0].toInt() == 0x1a)) }
        assertTrue(m.get("now/0/0/0.pbf").body!!.string().let { "water" in it && "Pacific" in it })
        assertTrue(m.get("fonts/Noto%20Sans%20Regular/0-255.pbf").body!!.bytes().size > 50_000)
        assertEquals(emptyList<String>(), asked)
        assertEquals("/fonts/Noto%20Sans%20Regular/1024-1279.pbf", m.get("fonts/Noto%20Sans%20Regular/1024-1279.pbf").body!!.string())
        asked.clear()
        assertEquals("/planet/a1/12/2957/1970.pbf", m.get("now/12/2957/1970.pbf").also { assertEquals("max-age=5184000", it.header("Cache-Control")); assertNull(it.header("Expires")) }.body!!.string())
        m.get("now/12/2958/1970.pbf").close()
        // the edition that came with the app is tried first; here it is long gone
        val old = asked.filter { it.startsWith("/planet/20") }
        assertTrue("$asked", old.isNotEmpty() && old.size <= 1 && asked.count { it == "/planet" } in 1..2)
        assertEquals(listOf("/planet/a1/12/2957/1970.pbf", "/planet/a1/12/2958/1970.pbf"), asked.filter { "/a1/" in it })
        // the next start doesn't ask again, and a new edition is found when the old one is gone
        Thread.sleep(300)
        m = map(); newest = "b2"; asked.clear()
        assertEquals("/planet/b2/9/1/1.pbf", m.get("now/9/1/1.pbf").body!!.string())
        assertEquals(listOf("/planet/a1/9/1/1.pbf", "/planet", "/planet/b2/9/1/1.pbf"), asked)
        // a piece that really is missing doesn't lead to a lookup every time
        newest = "c3"; asked.clear()
        repeat(3) { m.get("now/9/1/1.pbf").use { r -> assertEquals(404, r.code) } }
        assertEquals(0, asked.count { it == "/planet" })
    }

    @Test fun nothingIsWrittenBeforeTheListIsRead() = runBlocking {
        val v = vault(); v.load()
        v.add(item(photo("a.jpg", 5000)), null, rm)
        val b = photo("b.jpg", 6000)
        val early = vault() // the app has just started and hasn't read the list yet
        assertTrue(runCatching { early.add(item(b), null, rm) }.isFailure)
        assertTrue(runCatching { early.delete(v.items().single()) }.isFailure)
        assertTrue(b.exists())
        assertEquals(1, home.size)
        assertEquals("a.jpg", vault().load().single().name)
    }

    @Test fun originalStaysWhenItCantBeRemoved() = runBlocking {
        val f = photo("b.jpg", 9000)
        val v = vault(); v.load()
        assertNotNull(runCatching { v.add(item(f), null) { error("no") } }.exceptionOrNull())
        assertTrue(f.exists() && v.items().isEmpty() && home.isEmpty())
        // it was removed and only then something failed: the encrypted copy is the only one now
        v.add(item(f), null) { f.delete(); error("late") }
        assertEquals(1, v.items().size)
        assertEquals(9000, File(v.takeOut(v.items()[0])).length())
    }

    /** The camera gives an action pan a new name a moment after it was taken: whoever still asks for the old one gets nothing, and nothing breaks. */
    @Test fun photoThatIsGone() {
        val gone = item(File(dir, "PXL_20260101_101010101.ACTION_PAN.jpg"))
        val t = com.surge.gallery.image.Thumbs(ctx, vault())
        assertNull(t.soft(gone)); assertNull(t.soft(gone.copy(video = true, mime = "video/mp4"))); assertNull(t.forVault(gone))
        com.surge.gallery.image.Meta.told(gone).let { assertNull(it.at); assertEquals(0, it.kind) }
        assertNull(com.surge.gallery.image.Meta.notes(gone, vault())); assertNull(com.surge.gallery.image.Meta.clip(gone, vault()))
    }

    @Test fun wrongKeyKeepsEverything() = runBlocking {
        val v = vault(); v.load()
        v.add(item(photo("c.jpg", 5000)), null, rm)
        val other = KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM_HKDF_1MB")).getPrimitive(RegistryConfiguration.get(), StreamingAead::class.java)
        assertNotNull(runCatching { vault { other }.load() }.exceptionOrNull())
        assertEquals(1, home.size)
        assertEquals(1, vault().load().size)
        // a lost index must not take the files with it
        File(ctx.filesDir, "private/index").delete()
        assertTrue(vault().load().isEmpty())
        assertEquals(1, home.size)
    }

    /** The update from 1.0.0: its small pictures of Private could have wrong colors. */
    @Test fun oldSmallPicturesAreReplaced() = runBlocking {
        val v = vault(); v.load()
        for (n in listOf("a.jpg", "b.jpg", "c.jpg")) v.add(item(photo(n, 5000)), byteArrayOf(1), rm)
        val new = File(ctx.filesDir, "private/small"); val old = File(ctx.filesDir, "private/thumbs").apply { mkdirs() }
        new.listFiles()!!.filter { it.name != "clear" }.forEach { it.renameTo(File(old, it.name)) }
        val w = vault(); val (a, b, c) = w.load().sortedBy { it.name }
        assertArrayEquals(byteArrayOf(2), w.thumb(a) { byteArrayOf(2) })
        assertArrayEquals("made only once", byteArrayOf(2), w.thumb(a) { error("again") })
        // a photo that can't be read keeps its old small picture
        assertArrayEquals(byteArrayOf(1), w.thumb(b) { error("broken") })
        assertArrayEquals(byteArrayOf(1), w.thumb(b))
        assertEquals(listOf(c.vault), old.list()!!.toList())
        w.delete(c)
        assertTrue(old.list()!!.isEmpty())
        assertEquals("and a note that the see-through ones are new, too", setOf(a.vault, b.vault, "clear"), new.list()!!.toSet())
    }

    @Test fun placeGoesPictureStays() {
        val a = File(dir, "m.jpg").apply { writeBytes(FilesTest::class.java.getResourceAsStream("/motion.jpg")!!.readBytes()) }
        val b = File(dir, "n.jpg").apply { writeBytes(a.readBytes()) }
        assertNotNull(ExifInterface(a).latLong)
        val clip = Meta.clip(item(a), vault())!!
        Meta.strip(b)
        val e = ExifInterface(b)
        assertNull(e.latLong)
        assertEquals(ExifInterface(a).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL), e.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertEquals("Pixel 8", e.getAttribute(ExifInterface.TAG_MODEL))
        assertTrue(Meta.sameImage(a, b))
        // the moving part is still found and still whole
        val c = Meta.clip(item(b), vault())!!
        assertEquals(clip.length, c.length)
        assertArrayEquals(a.readBytes().takeLast(clip.length.toInt()).toByteArray(), b.readBytes().takeLast(c.length.toInt()).toByteArray())
        assertFalse(Meta.sameImage(a, File(dir, "x.jpg").apply { writeBytes(a.readBytes().also { it[it.size / 2]++ }) }))
    }

    @Test fun placeInEditorNotes() {
        val x = """<rdf:Description tiff:Make="Google" exif:GPSLatitude="7,17.5N" exif:GPSLongitude="80,38E" a:b="1"><exif:GPSAltitude>12/1</exif:GPSAltitude></rdf:Description>"""
        assertEquals("""<rdf:Description tiff:Make="Google" a:b="1"></rdf:Description>""", Meta.noPlace(x))
    }

    @Test fun preferencesSurvive() {
        val s = com.surge.gallery.data.Store(ctx)
        val p = com.surge.gallery.data.Prefs().withAll(listOf("a", "b")).merged("a", "b", "1", "G").copy(locked = setOf("a"), appLock = true)
        s.save(p)
        Thread.sleep(300)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(p, com.surge.gallery.data.Store(ctx).load())
    }

    /** Changing the date and the place of a photo leaves the picture and its moving part alone. */
    @Test fun detailsOfAPhoto() {
        val a = File(dir, "m.jpg").apply { writeBytes(FilesTest::class.java.getResourceAsStream("/motion.jpg")!!.readBytes()) }
        val b = File(dir, "n.jpg").apply { writeBytes(a.readBytes()) }
        val clip = Meta.clip(item(a), vault())!!
        val at = java.time.LocalDateTime.of(2019, 3, 4, 5, 6, 7).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        fun check(place: DoubleArray?, date: String) {
            val e = ExifInterface(b)
            if (place == null) assertNull(e.latLong) else { assertEquals(place[0], e.latLong!![0], .0005); assertEquals(place[1], e.latLong!![1], .0005) }
            assertEquals(date, e.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
            assertEquals("Pixel 8", e.getAttribute(ExifInterface.TAG_MODEL))
            assertTrue(Meta.sameImage(a, b))
            assertEquals(clip.length, Meta.clip(item(b), vault())!!.length)
            assertArrayEquals(a.readBytes().takeLast(clip.length.toInt()).toByteArray(), b.readBytes().takeLast(clip.length.toInt()).toByteArray())
        }
        val was = ExifInterface(a).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)!!
        Meta.edit(b, null, doubleArrayOf(-33.87, 151.21), false); check(doubleArrayOf(-33.87, 151.21), was)
        Meta.edit(b, at, null, false); check(doubleArrayOf(-33.87, 151.21), "2019:03:04 05:06:07")
        Meta.edit(b, null, null, true); check(null, "2019:03:04 05:06:07")
        Meta.edit(b, at, doubleArrayOf(7.29, 80.63), false); check(doubleArrayOf(7.29, 80.63), "2019:03:04 05:06:07")
        assertNull(ExifInterface(b).getAttribute(ExifInterface.TAG_SUBSEC_TIME_ORIGINAL))
    }

    @Test @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE) fun detailsOfOtherPictures() {
        val pic = android.graphics.Bitmap.createBitmap(60, 40, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF336699.toInt()); setPixel(3, 4, -1) }
        for ((name, f) in listOf("p.png" to android.graphics.Bitmap.CompressFormat.PNG, "l.webp" to android.graphics.Bitmap.CompressFormat.WEBP_LOSSLESS, "w.webp" to android.graphics.Bitmap.CompressFormat.WEBP_LOSSY)) {
            val a = File(dir, name).apply { outputStream().use { pic.compress(f, 90, it) } }
            val b = File(dir, "b-$name").apply { writeBytes(a.readBytes()) }
            Meta.edit(b, 1_600_000_000_000, doubleArrayOf(48.86, 2.35), false)
            assertTrue(name, Meta.sameImage(a, b))
            assertEquals(48.86, ExifInterface(b).latLong!![0], .001)
            assertNotNull(ExifInterface(b).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
            Meta.edit(b, null, null, true)
            assertTrue(name, Meta.sameImage(a, b)); assertNull(ExifInterface(b).latLong)
            assertNotNull(ExifInterface(b).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        }
        assertFalse(Meta.sameImage(File(dir, "p.png"), File(dir, "l.webp")))
    }

    /** Videos: only the table of contents changes. The copies go to build/mp4, where they can be played. */
    @Test fun detailsOfAVideo() {
        val src = FilesTest::class.java.getResourceAsStream("/clip.mp4")!!.readBytes()
        val out = File("build/mp4").apply { mkdirs() }
        val f = File(out, "a.mp4").apply { writeBytes(src) }
        fun box(b: ByteArray, name: String): ByteArray { val i = String(b, Charsets.ISO_8859_1).indexOf(name); return b.copyOfRange(i - 4, i - 4 + ByteBuffer.wrap(b).getInt(i - 4)) }
        val sound = box(src, "mdat")
        val edit = { d: Long?, p: DoubleArray?, no: Boolean -> com.surge.gallery.image.Mp4.edit(f, d, p, no); assertArrayEquals(sound, box(f.readBytes(), "mdat")) }
        edit(1_500_000_000_000, null, false)
        assertEquals("only the dates changed", src.size.toLong(), f.length())
        f.copyTo(File(out, "date.mp4"), true)
        edit(null, doubleArrayOf(7.2906, 80.6337), false)
        val placed = f.length()
        assertTrue(placed > src.size)
        val text = { String(f.readBytes(), Charsets.ISO_8859_1) }
        assertTrue("+07.2906+080.6337/" in text())
        f.copyTo(File(out, "place.mp4"), true)
        edit(1_600_000_000_000, doubleArrayOf(-33.8688, 151.2093), false)
        assertEquals("the second place fits where the first was", placed, f.length())
        assertTrue("-33.8688+151.2093/" in text())
        f.copyTo(File(out, "both.mp4"), true)
        edit(null, null, true)
        assertEquals(placed, f.length())
        assertFalse("-33.8688+151" in text())
        f.copyTo(File(out, "none.mp4"), true)
        // something that isn't a video stays as it is
        val x = File(dir, "x.mp4").apply { writeBytes(src.copyOf(300)) }
        assertTrue(runCatching { com.surge.gallery.image.Mp4.edit(x, 1L, null, false) }.isFailure)
        assertArrayEquals(src.copyOf(300), x.readBytes())
    }
}
