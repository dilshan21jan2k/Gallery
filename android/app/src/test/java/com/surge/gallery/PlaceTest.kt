package com.surge.gallery

import android.app.Application
import android.graphics.Bitmap
import android.location.Address
import android.location.Geocoder
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import com.surge.gallery.data.Item
import com.surge.gallery.data.Vault
import com.surge.gallery.image.Info
import com.surge.gallery.image.Thumbs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.IOException
import java.util.Locale

/** Stands in for the phone's map service. */
@Implements(Geocoder::class)
class FakeGeocoder {
    companion object {
        val asked = ArrayList<Pair<Double, Double>>()
        var down = false
        @JvmStatic @Implementation fun isPresent() = true
        fun address(town: String?, lat: Double, lon: Double, line: String? = null) = Address(Locale.US).apply { locality = town; countryCode = "LK"; latitude = lat; longitude = lon; if (line != null) setAddressLine(0, line) }
    }
    @Implementation fun getFromLocation(lat: Double, lon: Double, n: Int): List<Address> {
        synchronized(asked) { asked += lat to lon }
        if (down) throw IOException("no connection")
        return if (lat > 7.5) emptyList() else listOf(address("Unawatuna", lat, lon, "12 Lake Rd, Unawatuna, Sri Lanka"))
    }
    @Implementation fun getFromLocationName(q: String, n: Int): List<Address> {
        if (down) throw IOException("no connection")
        return if ("lake" in q.lowercase()) listOf(address("Unawatuna", 6.0375, 80.2180, "12 Lake Rd, Unawatuna, Sri Lanka")) else if (q == "Kandy") listOf(address("Kandy", 7.29, 80.63, "Kandy, Sri Lanka")) else emptyList()
    }
}

/** Where photos were taken: read from files, named by the phone's map service or by the built-in list. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, shadows = [FakeGeocoder::class])
class PlaceTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dir = File(app.cacheDir, "p").apply { mkdirs() }

    @Before fun fresh() { FakeGeocoder.asked.clear(); FakeGeocoder.down = false; Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(java.nio.IntBuffer.allocate(1)) }

    private fun photo(id: Long, lat: Double?, lon: Double = 0.0): Item {
        val f = File(dir, "$id.jpg")
        f.outputStream().use { Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 80, it) }
        if (lat != null) ExifInterface(f).apply { setLatLong(lat, lon); saveAttributes() }
        return Item(id, f.path, dir.path, 1_000_000L - id * 100_000, 5, f.length(), 40, 30, 0, "image/jpeg", false, false)
    }
    private fun info() = Info(app, Thumbs(app, Vault(app)))
    private fun until(what: String, f: () -> Boolean) { val end = System.currentTimeMillis() + 15_000; while (!f()) { check(System.currentTimeMillis() < end) { what }; ShadowLooper.idleMainLooper(); Thread.sleep(20) } }

    @Test fun townsFromThePhone() {
        val all = listOf(photo(1, 6.0351, 80.2101), photo(2, 6.0353, 80.2103), photo(3, 7.2906, 80.6337), photo(4, null), photo(5, 8.3114, 80.4037))
        val i = info()
        i.learn(scope, all, all.take(4))
        until("names") { i.place(3) == "Unawatuna|LK" && i.place(1) == "Unawatuna|LK" && i.place(2) == "Unawatuna|LK" }
        assertNull(i.place(4)); assertNull(i.at(4)); assertTrue(i.knows(4) && !i.knows(9))
        assertArrayEquals(doubleArrayOf(6.0351, 80.2101), i.at(1)!!, 1e-4)
        // two photos of the same spot are one question, and photos that aren't shown (locked ones) are none
        assertEquals(listOf(6.035 to 80.21, 7.291 to 80.634), FakeGeocoder.asked.toList())
        assertEquals("Anuradhapura|LK", i.place(5))
        // known the next time without asking again
        FakeGeocoder.asked.clear()
        i.close()
        val j = info()
        j.learn(scope, all, all)
        until("again") { j.place(2) == "Unawatuna|LK" && FakeGeocoder.asked.size == 1 }
        Thread.sleep(400); ShadowLooper.idleMainLooper()
        assertEquals("the service knows nothing there, so the built-in name stays", "Anuradhapura|LK", j.place(5))
        assertEquals(1, FakeGeocoder.asked.size)
        // a new place, and none
        val job = scope.launch { j.setPlace(4, doubleArrayOf(48.8584, 2.2945)); j.setPlace(1, null) }
        until("changes") { job.isCompleted }
        assertEquals("Paris|FR", j.place(4)); assertNull(j.at(1)); assertNull(j.place(1))
    }

    @Test fun withoutConnectionOrPermission() {
        val all = listOf(photo(1, 6.0351, 80.2101), photo(3, 7.2906, 80.6337))
        FakeGeocoder.down = true
        val i = info()
        i.learn(scope, all, all)
        until("built-in names") { i.place(3) == "Kandy|LK" && i.place(1) != null && FakeGeocoder.asked.size == 1 }
        Thread.sleep(300)
        assertEquals("one failure is enough for now", 1, FakeGeocoder.asked.size)
        FakeGeocoder.asked.clear(); FakeGeocoder.down = false
        app.deleteDatabase("info.db")
        val j = info()
        j.online = { false }
        j.learn(scope, all, all)
        until("built-in names") { j.place(3) == "Kandy|LK" }
        runBlocking { assertEquals("Kandy|LK", j.address(7.2906, 80.6337).name); assertEquals(1, j.find("Kandy", null).count { it.name == "Kandy|LK" }) }
        assertEquals("switched off means nobody is asked", 0, FakeGeocoder.asked.size)
    }

    @Test fun searching() = runBlocking {
        val i = info()
        fun at(l: List<com.surge.gallery.image.Spot>) = l[0].let { "%.3f %.3f".format(Locale.US, it.lat, it.lon) }
        assertEquals("6.025 80.219", at(i.find("6.0245, 80.2194", null)))
        // a full plus code, a short one with a town, and a short one near the middle of the map
        val code = com.surge.gallery.image.Plus.encode(6.0245, 80.2194)
        assertEquals("6.025 80.219", at(i.find(code, null)))
        assertEquals("6.025 80.219", at(i.find(code.drop(4) + " Galle", null)))
        assertEquals("6.025 80.219", at(i.find(code.drop(4).lowercase(), doubleArrayOf(6.1, 80.3))))
        assertTrue(i.find(code.drop(4), null).isEmpty())
        // streets come from the service, a town both know is there once
        assertEquals("12 Lake Rd, Unawatuna, Sri Lanka", i.find("12 lake road", null).last().line)
        assertEquals(1, i.find("Kandy", null).count { it.name == "Kandy|LK" })
        val a = i.address(6.0375, 80.218)
        assertEquals("Unawatuna|LK" to "12 Lake Rd, Unawatuna, Sri Lanka", a.name to a.line)
    }

    /** The list that 1.0.3 left behind: its names stay, and the photos are read once more for the exact spots. */
    @Test fun updateFromBefore() {
        val all = listOf(photo(1, 6.0351, 80.2101), photo(4, null))
        val f = app.getDatabasePath("info.db").apply { parentFile!!.mkdirs(); delete() }
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(f, null).use { d ->
            d.execSQL("CREATE TABLE place(id INTEGER PRIMARY KEY, mod INTEGER, name TEXT)")
            d.execSQL("CREATE TABLE look(id INTEGER PRIMARY KEY, mod INTEGER, hash INTEGER, sharp REAL)")
            d.execSQL("INSERT INTO place VALUES(1,5,'Galle|LK'),(4,5,NULL)")
            d.execSQL("INSERT INTO look VALUES(1,5,77,1.5)")
            d.version = 2
        }
        FakeGeocoder.down = true
        val i = info()
        i.learn(scope, all, all)
        until("name") { i.place(1) != null }
        until("spot") { i.at(1) != null }
        assertArrayEquals(doubleArrayOf(6.0351, 80.2101), i.at(1)!!, 1e-4)
        assertNull(i.at(4))
        i.readableDatabase.rawQuery("SELECT hash FROM look WHERE id=1", null).use { assertTrue(it.moveToNext()); assertEquals(77, it.getInt(0)) }
    }

    /** The list of 1.0.6: names and spots stay, and the photos are read once more for what kind they are. */
    @Test fun updateForTheKinds() {
        val a = photo(1, 6.0351, 80.2101)
        val b = photo(4, null)
        androidx.exifinterface.media.ExifInterface(File(b.path)).apply { setAttribute(androidx.exifinterface.media.ExifInterface.TAG_LENS_MODEL, "Pixel 7 Pro front camera 2.74mm f/2.2"); saveAttributes() }
        val all = listOf(a, b)
        app.getDatabasePath("info.db").apply { parentFile!!.mkdirs(); delete() }.let { android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(it, null) }.use { d ->
            d.execSQL("CREATE TABLE place(id INTEGER PRIMARY KEY, mod INTEGER, name TEXT, lat REAL, lon REAL)")
            d.execSQL("CREATE TABLE cell(k INTEGER PRIMARY KEY, name TEXT)")
            d.execSQL("CREATE TABLE look(id INTEGER PRIMARY KEY, mod INTEGER, hash INTEGER, sharp REAL)")
            d.execSQL("INSERT INTO place VALUES(1,5,'Galle|LK',6.0351,80.2101),(4,5,NULL,NULL,NULL)")
            d.version = 3
        }
        FakeGeocoder.down = true
        val kinds = com.surge.gallery.image.Kinds
        val i = info()
        i.learn(scope, all, all)
        until("kind") { i.kinds(b) == kinds.SELFIE }
        assertEquals(0, i.kinds(a)); assertNotNull(i.place(1)); assertNotNull(i.at(1)); assertNull(i.at(4))
        // and the next time it is known at once
        val j = info()
        j.learn(scope, all, all)
        until("again") { j.kinds(b) == kinds.SELFIE }
        // the camera's own word counts before the file was read
        assertEquals(kinds.PORTRAIT, info().kinds(a.copy(path = dir.path + "/PXL_1.PORTRAIT.jpg")))
    }
}
