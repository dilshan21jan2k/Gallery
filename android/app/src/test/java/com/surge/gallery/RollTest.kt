package com.surge.gallery

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.os.Environment
import com.surge.gallery.data.Cloud
import com.surge.gallery.data.Every
import com.surge.gallery.data.FileOps
import com.surge.gallery.data.Item
import com.surge.gallery.data.Roll
import com.surge.gallery.data.Rolls
import com.surge.gallery.image.People
import com.surge.gallery.data.Vault
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Photos of chosen albums into the Drive, and back into the folders they came from. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RollTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val root get() = Environment.getExternalStorageDirectory()
    private lateinit var d: FakeDrive
    private lateinit var cloud: Cloud
    private lateinit var roll: Roll
    private val hearts = HashSet<String>()
    private val locked = HashSet<String>()
    private var said = ""
    private var secret = emptyList<Item>()

    /** The phone's list of photos, read from the folders; whole seconds, like the real one. */
    private fun list() = root.walkTopDown().filter { it.isFile && !it.name.startsWith(".") && it.extension in setOf("jpg", "mp4") }.sortedByDescending { it.lastModified() }.mapIndexed { i, f ->
        Item(i + 1L, f.path, f.parent!!, f.lastModified(), f.lastModified() / 1000 * 1000, f.length(), 40, 30, 0, if (f.extension == "mp4") "video/mp4" else "image/jpeg", f.extension == "mp4", f.path in hearts)
    }.toList()

    private fun put(path: String, size: Int = 1000, at: Long = 1_700_000_000_123, seed: Int = path.hashCode()): File =
        File(root, path).apply { parentFile!!.mkdirs(); writeBytes(Random(seed).nextBytes(size)); setLastModified(at) }

    private fun dirs(vararg p: String) = p.map { "${root.path}/$it" }.toSet()

    private fun id(s: String) = android.provider.Settings.Secure.putString(app.contentResolver, android.provider.Settings.Secure.ANDROID_ID, s)
    /** This phone after Gallery was installed anew, or after [id] another one. */
    private fun phone(vararg albums: String) = runBlocking {
        app.filesDir.resolve("cloud.json").delete()
        app.getSharedPreferences("roll", 0).edit().clear().commit()
        cloud = Cloud(app, People(app, Vault(app))) { list() }
        roll = Roll(app, cloud, FileOps(app), { it in locked }, { secret }) { list() }.also { it.told = { t -> said = t } }
        cloud.connect { null }
        cloud.set { it.copy(albums = dirs(*albums)) }
    }

    private fun save() = runBlocking { roll.save() }
    private fun up() = d.photos.map(d::phone).sorted()

    @Before fun start() {
        // no finger of an earlier test is left on the glass: the backup would wait for it before each file, as the clock stands still here
        Hands.touch(false); org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(2)); assertFalse(Hands.busy)
        FileOps.patience = 50; d = FakeDrive().use(); root.listFiles()?.forEach { it.deleteRecursively() }; hearts.clear(); locked.clear(); secret = emptyList(); id("the first phone")
    }

    /** Two phones with the same account: each only changes what it sent itself, and what is restored belongs to the phone it was restored to. */
    @Test fun twoPhones() = runBlocking {
        val a = put("DCIM/Camera/IMG_1.jpg", 1000, 1_700_000_001_000); put("DCIM/Camera/IMG_2.jpg", 2000, 1_700_000_002_000); put("Pictures/Trip/3.jpg", 3000, 1_700_000_003_000)
        phone("DCIM/Camera", "Pictures/Trip"); roll.save(); assertEquals(3, d.photos.size); val one = cloud.safe.me
        fun by(name: String) = d.photos.filter { it.name == name }.map { it.about.getJSONObject("appProperties").getString("by") }
        // Gallery installed anew is still this phone
        phone("DCIM/Camera", "Pictures/Trip"); assertEquals(one, cloud.safe.me); a.writeBytes(ByteArray(1111)); roll.save(); assertEquals(3, d.photos.size); assertEquals(listOf(1111), d.photos.filter { it.name == "IMG_1.jpg" }.map { it.data.size })
        // the new phone: another photo of the same name, and one that is in another album there
        val old = list().associate { it.path to File(it.path).readBytes() }; root.listFiles()!!.forEach { it.deleteRecursively() }
        id("the second phone"); put("DCIM/Camera/IMG_1.jpg", 5000, 1_710_000_000_000); put("DCIM/Camera/3.jpg", 3000, 1_700_000_003_000, "${root.path}/x".hashCode()).writeBytes(old["${root.path}/Pictures/Trip/3.jpg"]!!); File(root, "DCIM/Camera/3.jpg").setLastModified(1_700_000_003_000)
        phone("DCIM/Camera"); assertNotEquals(one, cloud.safe.me)
        roll.save(); roll.save()
        assertEquals("nothing of the first phone was replaced or moved", listOf("DCIM/Camera/3.jpg", "DCIM/Camera/IMG_1.jpg", "DCIM/Camera/IMG_1.jpg", "DCIM/Camera/IMG_2.jpg", "Pictures/Trip/3.jpg"), up())
        assertEquals(setOf(one, cloud.safe.me), by("IMG_1.jpg").toSet()); assertEquals(setOf(1111, 5000), d.photos.filter { it.name == "IMG_1.jpg" }.map { it.data.size }.toSet())
        // what was never here doesn't count as deleted here
        fun gone() = runBlocking { roll.gone() }.map { it.ours to it.files.single().name }.toSet()
        assertEquals(setOf(false to "IMG_2.jpg", false to "3.jpg"), gone())
        // everything comes back beside what is there, once
        cloud.set { it.copy(bring = dirs("DCIM/Camera")) }; roll.restore(); assertEquals("2 files restored", said); assertEquals(4, list().size); assertEquals(5000L, File(root, "DCIM/Camera/IMG_1.jpg").length())
        assertTrue(roll.look().single { it.dir.endsWith("Camera") }.missing.isEmpty()); assertEquals(listOf(cloud.safe.me), by("IMG_2.jpg"))
        // and from then on it is a photo of this phone
        File(root, "DCIM/Camera/IMG_2.jpg").delete(); assertEquals(setOf(true to "IMG_2.jpg", false to "3.jpg"), gone())
    }

    /** Before 1.0.22 a photo didn't say who sent it: they belong to a phone that had its backup already, and to no new one. */
    @Test fun photosFromBefore() = runBlocking {
        put("DCIM/Camera/1.jpg"); put("DCIM/Camera/2.jpg"); phone("DCIM/Camera"); roll.save()
        d.photos.forEach { it.about.getJSONObject("appProperties").remove("by") }; File(root, "DCIM/Camera/2.jpg").delete()
        assertFalse(roll.gone().single().ours); cloud.set { it.copy(late = false) }; assertTrue(roll.gone().single().ours)
    }

    @Test fun thereAndBackAgain() = runBlocking {
        val deep = "Pictures/Ana's \\ trip/" + "Sri Lanka ".repeat(6).trim() + "/A long name of a folder with many words in it, and some more of them"
        val files = listOf("DCIM/Camera/1.jpg", "DCIM/Camera/2.mp4", "DCIM/Camera/it's.jpg", "$deep/3.jpg", "4.jpg", "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/5.jpg").mapIndexed { i, p -> put(p, 1000 + i * 77_777, 1_600_000_000_000 + i * 86_400_123L) }
        put("DCIM/Not chosen/9.jpg")
        hearts += files[1].path
        d.page = 2
        phone("DCIM/Camera", deep, "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images"); cloud.set { it.copy(albums = it.albums + root.path) }
        assertFalse(roll.save())
        assertEquals(files.map { it.path.removePrefix(root.path + "/") }.sorted(), up())
        assertEquals("6 files backed up", said); assertEquals(6 to 0, cloud.safe.roll.run { count to left }); assertTrue(cloud.safe.roll.time > 0)
        // the same files, byte for byte
        for (f in files) assertArrayEquals(f.path, f.readBytes(), d.photos.single { it.name == f.name }.data)
        assertEquals("2020-09-13T12:26:40Z", d.photos.single { it.name == "1.jpg" }.about.getString("modifiedTime"))
        // nothing to do the second time
        val before = d.received; roll.save(); assertEquals(before, d.received); assertEquals("Your photos are backed up", said)

        // a new phone
        val was = files.associate { it.path to it.readBytes() }; val dates = files.associate { it.path to it.lastModified() }
        root.listFiles()!!.forEach { it.deleteRecursively() }; hearts.clear()
        phone()
        val l = roll.look()
        assertEquals(was.keys.map { it.substringBeforeLast('/') }.toSet(), l.map { it.dir }.toSet()); assertTrue(l.all { it.missing.size == it.all.size })
        assertEquals(3, l[0].all.size)
        d.cut = 50_000
        cloud.set { it.copy(bring = l.map { b -> b.dir }.toSet()) }
        assertFalse(roll.restore())
        assertEquals("6 files restored", said)
        assertEquals(was.keys, list().map { it.path }.toSet())
        for ((p, b) in was) { assertArrayEquals(p, b, File(p).readBytes()); assertEquals(p, dates[p], File(p).lastModified()) }
        assertTrue("nothing half finished", root.walkTopDown().none { it.name.endsWith(".part") })
        assertTrue(cloud.safe.bring.isEmpty()); assertEquals("the backup goes on with these albums", l.map { it.dir }.toSet(), cloud.safe.albums)
        val now = d.received; roll.save(); assertEquals("and they are known", now, d.received)
        assertTrue(roll.look().all { it.missing.isEmpty() })
    }

    /** What is written to a file in the Drive may only be short, and letters outside of English take more room. */
    @Test fun noFolderTwice() = runBlocking {
        phone(); val g = cloud.drive
        List(6) { n -> async(Dispatchers.IO) { if (n % 2 == 0) g.album("DCIM/Camera", "") else g.album("DCIM/Trip", "") } }.awaitAll()
        assertEquals(setOf("Backups", "Gallery backup", "Camera", "Trip"), d.folders.toSet()); assertEquals(4, d.folders.size)
    }

    /** The Drive has one folder for each album, with its name; what belongs where is noted. */
    @Test fun foldersHaveTheAlbumsNames() = runBlocking {
        val l = listOf("DCIM/Camera/1.jpg", "Pictures/Camera/2.jpg", "Pictures/Trips/Sri Lanka/3.jpg", "4.jpg", "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/5.jpg", "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Sent/6.jpg", "Pictures/Sent/7.jpg", "Movies/x/Sent/8.jpg", "Pictures/x/Sent/9.jpg").map { put(it) }
        phone(*l.map { it.parentFile!!.path.removePrefix(root.path).trim('/') }.filter { it.isNotEmpty() }.toTypedArray()); cloud.set { it.copy(albums = it.albums + root.path) }
        roll.save()
        val dirs = d.photos.associate { it.name to d.path(it).removePrefix("Backups/Gallery backup/").substringBefore("/${it.name}") }
        assertEquals("Sri Lanka", dirs["3.jpg"]); assertEquals("Internal storage", dirs["4.jpg"]); assertEquals("each has its own", 9, dirs.values.map { it.lowercase() }.toSet().size)
        assertEquals(setOf("1.jpg", "2.jpg"), dirs.filterValues { it.startsWith("Camera") }.keys); assertTrue("$dirs", dirs.values.none { '/' in it }); assertTrue("$dirs", "Sent (WhatsApp Images)" in dirs.values || "Sent" in dirs.values)
        assertEquals("only albums, and the two around them", 11, d.folders.size)
        // the list is there to read, and it is enough to find the folders again
        val list = d.all.values.single { it.what == "folders" }; assertEquals("Backups/Gallery backup/Album folders.json", d.path(list))
        val text = org.json.JSONObject(String(list.data)).getJSONArray("albums"); assertEquals(9, text.length())
        assertTrue((0 until 9).map { text.getJSONObject(it) }.any { it.getString("folder") == "Sri Lanka" && it.getString("on the phone") == "Pictures/Trips/Sri Lanka" })
        val at = list.at; roll.save(); assertEquals("not written again", at, d.all.values.single { it.what == "folders" }.at)
        for (f in d.all.values.filter { it.what == "album" }.take(4)) f.about.remove("appProperties")
        val was = l.map { it.path }.toSet(); root.listFiles()!!.forEach { it.deleteRecursively() }
        phone(); val back = roll.look().map { b -> b.dir }.toSet(); cloud.set { it.copy(bring = back) }; roll.restore()
        assertEquals("all are back where they were", was, list().map { it.path }.toSet())
    }

    /** A backup of 1.0.12 and earlier, with the folders of the phone. */
    @Test fun oldFoldersBecomeAlbums() = runBlocking {
        val files = listOf("DCIM/1.jpg", "DCIM/Camera/2.jpg", "DCIM/Deep/In/3.jpg", "Pictures/Camera/4.jpg").map { put(it) }
        phone("DCIM", "DCIM/Camera", "DCIM/Deep/In", "Pictures/Camera"); roll.save()
        // back to how it was
        val home = d.all.values.single { it.name == "Gallery backup" }.id
        fun make(name: String, inside: String) = FakeDrive.One("old$name", org.json.JSONObject().put("name", name).put("mimeType", "application/vnd.google-apps.folder").put("parents", org.json.JSONArray().put(inside))).also { d.all[it.id] = it }.id
        fun old(path: String, inside: String) = d.all.values.single { o -> o.what == "album" && o.about.getJSONObject("appProperties").let { it.getString("p0") == path } }.let { it.about.put("name", path.substringAfterLast('/')); it.about.put("parents", org.json.JSONArray().put(inside)); it.about.getJSONObject("appProperties").remove("flat"); it.id }
        val photos = make("Photos", home); val dcim = old("DCIM", photos); old("DCIM/Camera", dcim); old("DCIM/Deep/In", make("Deep", dcim)); old("Pictures/Camera", make("Pictures", photos))
        d.all.values.removeIf { it.what == "folders" }; cloud.set { it.copy(flat = false) }
        assertEquals("Backups/Gallery backup/Photos/DCIM/Deep/In/3.jpg", d.path(d.photos.single { it.name == "3.jpg" }))
        val ids = d.photos.map { it.id }.toSet(); val got = d.received; d.asked.clear()
        // it is interrupted in the middle, and goes on the next time
        var left = 3; val real = com.surge.gallery.data.Drive.http
        com.surge.gallery.data.Drive.http = okhttp3.OkHttpClient.Builder().addInterceptor { c -> if (c.request().method == "PATCH" && left-- <= 0) throw java.io.IOException("gone"); d.intercept(c) }.build()
        assertTrue(roll.save()); assertFalse(cloud.safe.flat); com.surge.gallery.data.Drive.http = real
        assertFalse(roll.save()); assertTrue(cloud.safe.flat)
        val now = d.photos.map { d.path(it).removePrefix("Backups/Gallery backup/") }.sorted()
        assertEquals(listOf("Camera (Pictures)/4.jpg", "Camera/2.jpg", "DCIM/1.jpg", "In/3.jpg"), now)
        assertEquals("no photo was sent again", ids, d.photos.map { it.id }.toSet()); assertEquals(got, d.received)
        assertTrue("nothing was deleted", d.asked.none { it.startsWith("DELETE") } && d.all.values.none { it.trashed })
        // the empty ones are together, outside of the albums
        assertEquals(listOf("Backups/Gallery backup/Old folders (empty, can be deleted)", "Backups/Gallery backup/Old folders (empty, can be deleted)/Deep", "Backups/Gallery backup/Old folders (empty, can be deleted)/Pictures"), d.all.values.filter { it.id.startsWith("old") }.map { d.path(it) }.sorted())
        assertEquals(files.map { it.path.removePrefix(root.path + "/") }.sorted(), up())
        d.asked.clear(); roll.save(); assertTrue("${d.asked}", d.asked.all { it.startsWith("GET") })
    }

    @Test fun longNamesInOtherLetters() = runBlocking {
        phone()
        val path = "Pictures/" + "ශ්‍රී ලංකාව 2024 \uD83C\uDF34 ".repeat(9).trim()
        cloud.drive.album(path, ""); cloud.drive.album(path, "")
        assertEquals(path, cloud.drive.albums().single().path)
        val p = d.all.values.single { it.what == "album" }.about.getJSONObject("appProperties")
        p.keys().forEach { assertTrue(it.toByteArray().size + p.getString(it).toByteArray().size <= 124) }
    }

    @Test fun changesOnThePhone() = runBlocking {
        val a = put("DCIM/Camera/a.jpg"); val b = put("DCIM/Camera/b.jpg"); val c = put("DCIM/Camera/c.jpg"); put("Pictures/Trip/t.jpg")
        phone("DCIM/Camera", "Pictures/Trip"); roll.save()
        val id = d.photos.associate { it.name to it.id }
        // edited, moved, deleted, and one with a heart
        a.writeBytes(ByteArray(500) { 7 }); a.setLastModified(1_710_000_000_000)
        val to = File(root, "Pictures/Trip/b.jpg"); b.renameTo(to)
        c.delete(); hearts += "${root.path}/Pictures/Trip/t.jpg"
        val got = d.received; d.asked.clear()
        roll.save()
        assertEquals("only the edited one was sent", got + 500, d.received)
        assertEquals("what was deleted here stays there", listOf("DCIM/Camera/a.jpg", "DCIM/Camera/c.jpg", "Pictures/Trip/b.jpg", "Pictures/Trip/t.jpg"), up())
        assertEquals("nothing is there twice", id, d.photos.associate { it.name to it.id })
        assertArrayEquals(a.readBytes(), d.photos.single { it.name == "a.jpg" }.data)
        assertEquals("1", d.photos.single { it.name == "t.jpg" }.about.getJSONObject("appProperties").getString("fav"))
        // only the date is different: that isn't sent again
        a.setLastModified(1_720_000_000_000); val same = d.received; roll.save(); assertEquals(same, d.received)
        d.asked.clear(); roll.save(); assertTrue("now it is known: ${d.asked}", d.asked.all { it.startsWith("GET") })
        // the one that is deleted can be brought back; the moved one isn't missing
        val l = roll.look().associateBy { it.dir }
        assertEquals(listOf("c.jpg"), l["${root.path}/DCIM/Camera"]!!.missing.map { it.name }); assertTrue(l["${root.path}/Pictures/Trip"]!!.missing.isEmpty())
        // another photo has the name meanwhile: nothing is overwritten
        c.writeBytes(ByteArray(10)); cloud.set { it.copy(bring = dirs("DCIM/Camera")) }; roll.restore()
        assertEquals(10L, c.length()); assertEquals(1000L, File(root, "DCIM/Camera/c (1).jpg").length())
    }

    @Test fun aLargeVideoGoesOnWhereItStopped() = runBlocking {
        val v = put("DCIM/Camera/v.mp4", 7_000_000); phone("DCIM/Camera")
        d.cut = 3_000_000
        assertFalse(roll.save())
        assertEquals("not a byte twice", 7_000_000L, d.received); assertArrayEquals(v.readBytes(), d.photos.single().data)
        // the network goes away for good in the middle, and Gallery is closed
        val w = put("DCIM/Camera/w.mp4", 8_000_000, 1_750_000_000_000)
        d.cut = 2_000_000; val real = com.surge.gallery.data.Drive.http
        com.surge.gallery.data.Drive.http = okhttp3.OkHttpClient.Builder().addInterceptor { c -> if (d.received >= 9_000_000L) throw java.io.IOException("gone"); d.intercept(c) }.build()
        assertTrue("try again soon", roll.save()); assertEquals(1, cloud.safe.roll.left); assertTrue(cloud.safe.roll.soon && cloud.safe.roll.snag.isNotEmpty())
        com.surge.gallery.data.Drive.http = real
        roll = Roll(app, cloud, FileOps(app), { false }) { list() }
        assertFalse(roll.save())
        assertEquals("not a byte twice", 15_000_000L, d.received); assertArrayEquals(w.readBytes(), d.photos.single { it.name == "w.mp4" }.data)
        assertEquals("" to 0, cloud.safe.roll.run { snag to left })
    }

    @Test fun troubles() = runBlocking {
        for (i in 1..5) put("DCIM/Camera/$i.jpg", 1000, 1_700_000_000_000 + i * 100_000)
        // room for three: the newest ones
        d.limit = 3500; phone("DCIM/Camera")
        assertFalse(roll.save()); assertEquals("Your Google Drive is full", cloud.safe.roll.snag); assertEquals(2, cloud.safe.roll.left)
        assertEquals(listOf("3.jpg", "4.jpg", "5.jpg"), d.photos.map { it.name }.sorted())
        assertEquals(3500L, cloud.safe.limit); assertEquals(3000L + d.all.values.single { it.what == "folders" }.data.size, cloud.safe.used)
        // one arrives damaged: it isn't kept, and it counts
        d.limit = 0; d.spoil = "2.jpg"
        assertFalse(roll.save()); assertEquals("" to 1, cloud.safe.roll.run { snag to bad }); assertEquals("1 file backed up, 1 couldn’t be saved", said)
        assertEquals(listOf("1.jpg", "3.jpg", "4.jpg", "5.jpg"), d.photos.map { it.name }.sorted())
        d.spoil = ""; roll.save(); assertEquals(5 to 0, d.photos.size to cloud.safe.roll.bad)
        // no connection at all
        d.fails = 0 to "net"; assertTrue(roll.save()); assertEquals("No connection to Google Drive", cloud.safe.roll.snag); assertEquals("what was known stays", 5, cloud.safe.roll.count)
        d.fails = null; d.allowed = true
        // a key that isn't good any more is replaced
        d.good = "key2"; assertFalse(roll.save()); assertEquals("", cloud.safe.roll.snag)
        // the folder was deleted in Google Drive: everything goes there again
        d.all.clear(); assertFalse(roll.save()); assertEquals(5, d.photos.size)
        // folders that make no sense are left alone
        assertNull(roll.dir("DCIM/../../data", "")); assertNull(roll.dir("Android/data/x", "")); assertEquals("${root.path}/DCIM/A", roll.dir("/DCIM//A", "1234-ABCD"))
    }

    @Test fun newAlbums() {
        put("DCIM/Camera/1.jpg"); put("Pictures/Old/1.jpg"); phone("DCIM/Camera")
        cloud.set { it.copy(fresh = true, known = dirs("DCIM/Camera", "Pictures/Old")) }
        put("Pictures/New/1.jpg"); put("Pictures/Secret/1.jpg"); locked += dirs("Pictures/Secret")
        save(); assertEquals(listOf("DCIM/Camera/1.jpg", "Pictures/New/1.jpg"), up())
        locked.clear(); save(); assertEquals("it was known already", 2, d.photos.size)
    }

    @Test fun theTimeComes() {
        val jobs = app.getSystemService(JobScheduler::class.java)
        fun job() = jobs.getPendingJob(Rolls.ID)
        put("DCIM/Camera/1.jpg"); phone(); assertNull("nothing is chosen", job())
        cloud.set { it.copy(albums = dirs("DCIM/Camera")) }
        val zone = java.time.ZoneId.systemDefault()
        fun due() = java.time.Instant.ofEpochMilli(Rolls.due(cloud.safe)!!).atZone(zone)
        val now = java.time.ZonedDateTime.now(zone)
        // tonight or tomorrow at two, unless the user chooses something else
        job()!!.run { assertEquals(JobInfo.NETWORK_TYPE_UNMETERED, networkType); assertFalse(isRequireCharging); assertTrue(isPersisted) }
        assertEquals(java.time.LocalTime.of(2, 0), due().toLocalTime()); assertTrue(due().isAfter(now) && due().isBefore(now.plusHours(26)))
        save(); val t = cloud.safe.roll.start
        val soon = now.plusHours(3).withSecond(0).withNano(0)
        for ((e, hours) in listOf(Every.SIX to 3, Every.DAY to 3, Every.WEEK to 3, Every.MONTH to 3)) {
            cloud.set { it.copy(every = e, at = soon.hour * 60 + soon.minute, weekday = soon.dayOfWeek.value, date = soon.dayOfMonth) }
            assertEquals("$e", soon.toInstant(), due().toInstant()); assertEquals(hours * 3_600_000.0, job()!!.minLatencyMillis.toDouble(), 120_000.0)
        }
        cloud.set { it.copy(power = true, wifi = false) }; job()!!.run { assertTrue(isRequireCharging); assertEquals(JobInfo.NETWORK_TYPE_ANY, networkType) }
        cloud.set { it.copy(every = Every.HAND) }; assertNull(job())
        // interrupted: it goes on in an hour, not in a month
        cloud.set { it.copy(every = Every.MONTH, roll = it.roll.copy(soon = true)) }; assertEquals(t + 3_600_000L, Rolls.due(cloud.safe))
        // one by hand takes its place, and when it is stopped, the planned one is back
        Rolls.now(app, false, true); assertNull(job()); Rolls.plan(app, cloud); assertNull(job()); assertEquals(false, Rolls.waiting(app))
        roll.halt(); assertNotNull(job()); assertNull(Rolls.waiting(app))
        Rolls.now(app, true, true); assertNotNull(job()); assertEquals(true, Rolls.waiting(app)); roll.halt()
        runBlocking { cloud.leave() }; assertNull(job())
    }

    /** The time, the day of the week and the day of the month. */
    @Test fun theChosenTime() {
        val zone = java.time.ZoneId.of("Asia/Colombo")
        fun ms(t: String) = java.time.LocalDateTime.parse(t).atZone(zone).toInstant().toEpochMilli()
        fun next(s: com.surge.gallery.data.Safe, from: String) = java.time.Instant.ofEpochMilli(Rolls.next(s, ms(from), zone)).atZone(zone).toLocalDateTime().toString()
        val s = com.surge.gallery.data.Safe(at = 21 * 60 + 30)
        assertEquals("2026-12-29T21:30", next(s, "2026-12-29T10:00")); assertEquals("2026-12-30T21:30", next(s, "2026-12-29T21:30")); assertEquals("2027-01-01T21:30", next(s, "2026-12-31T23:00"))
        // Sunday is the 3rd of January 2027
        val w = s.copy(every = Every.WEEK, weekday = 7)
        assertEquals("2027-01-03T21:30", next(w, "2026-12-29T10:00")); assertEquals("2027-01-03T21:30", next(w, "2027-01-03T21:29")); assertEquals("2027-01-10T21:30", next(w, "2027-01-03T21:35"))
        // the 31st is the last day where there is none
        val m = s.copy(every = Every.MONTH, date = 31)
        assertEquals("2027-01-31T21:30", next(m, "2027-01-01T00:00")); assertEquals("2027-02-28T21:30", next(m, "2027-01-31T21:40")); assertEquals("2027-03-31T21:30", next(m, "2027-02-28T21:40")); assertEquals("2028-02-29T21:30", next(m, "2028-02-01T00:00"))
        assertEquals("2027-01-05T21:30", next(m.copy(date = 5), "2026-12-29T10:00"))
        // every three days from the last one on, and the first one when it is time
        val t = s.copy(every = Every.THREE, set = ms("2026-12-29T10:00"))
        assertEquals("2026-12-29T21:30", next(t, "2026-12-29T10:00")); assertEquals("2027-01-01T21:30", next(t, "2026-12-29T21:35"))
        // several times a day, counted from the time
        assertEquals("2026-12-29T15:30", next(s.copy(every = Every.SIX), "2026-12-29T10:00")); assertEquals("2026-12-29T09:30", next(s.copy(every = Every.TWELVE), "2026-12-28T22:00")); assertEquals("2026-12-29T03:30", next(s.copy(every = Every.SIX), "2026-12-28T22:00"))
        // where the clock is changed at two, the time still exists
        val berlin = java.time.ZoneId.of("Europe/Berlin")
        assertEquals("2027-03-28T03:15+02:00[Europe/Berlin]", java.time.Instant.ofEpochMilli(Rolls.next(s.copy(at = 135), java.time.LocalDateTime.parse("2027-03-28T01:00").atZone(berlin).toInstant().toEpochMilli(), berlin)).atZone(berlin).toString())
    }

    /** What was deleted here leaves the backup only by the button, and only that. */
    @Test fun syncDeletions() = runBlocking {
        val a = (1..6).map { put("DCIM/Camera/$it.jpg", 1000 + it, 1_700_000_000_000 + it * 10_000) }
        put("Pictures/Trip/t.jpg", 500); put("Pictures/Old/o.jpg", 600); val twin = put("Pictures/Trip/1.jpg", 1001, 1_700_000_010_000, a[0].path.hashCode())
        phone("DCIM/Camera", "Pictures/Trip", "Pictures/Old"); roll.save(); assertEquals(9, d.photos.size)
        assertTrue("everything matches", roll.gone().isEmpty())
        // deleted, moved to an album that isn't backed up, renamed, into Private, edited, one of two copies deleted, a whole album deleted
        a[1].delete()
        a[2].let { val to = File(root, "Pictures/Else/3.jpg"); to.parentFile!!.mkdirs(); it.renameTo(to) }
        a[3].renameTo(File(root, "DCIM/Camera/new name.jpg"))
        secret = list().filter { it.name == "5.jpg" }; a[4].delete()
        a[5].writeBytes(ByteArray(77)); a[0].delete(); assertTrue(twin.exists())
        File(root, "Pictures/Old").deleteRecursively()
        val l = roll.gone().associateBy { it.dir.removePrefix(root.path + "/") }
        assertEquals(setOf("DCIM/Camera", "Pictures/Old"), l.keys)
        assertEquals(setOf("1.jpg", "2.jpg"), l["DCIM/Camera"]!!.files.map { it.name }.toSet()); assertTrue(l["DCIM/Camera"]!!.here); assertFalse("the whole album is gone", l["Pictures/Old"]!!.here)
        // backups never delete anything, however often they run
        val ids = d.photos.map { it.id }.toSet(); d.asked.clear()
        repeat(2) { roll.save() }; assertEquals(ids, d.photos.map { it.id }.toSet()); assertTrue(d.asked.none { it.startsWith("DELETE") }); assertTrue(d.all.values.none { it.trashed })
        // one came back before the user said yes
        val before = cloud.safe.roll; put("DCIM/Camera/2.jpg", 1002, 1_700_000_020_000)
        val pick = l.values.flatMap { it.files }.map { it.id }.toSet()
        assertTrue(roll.sync(pick)); assertEquals("2 files deleted from the backup", said)
        assertEquals(setOf("1.jpg", "o.jpg"), d.all.values.filter { it.trashed }.map { it.name }.toSet()); assertTrue("into the Trash, not away", d.asked.none { it.startsWith("DELETE") })
        assertTrue("Pictures/Trip/1.jpg" in up() && "DCIM/Camera/2.jpg" in up()); assertEquals(before.count - 2, cloud.safe.roll.count)
        assertTrue(roll.gone().isEmpty()); assertNull(roll.going)
        // something else that isn't gone can't be deleted this way
        assertTrue(roll.sync(d.photos.map { it.id }.toSet())); assertEquals(7, d.photos.size)
        // without a net nothing happens, and a phone that seems empty isn't taken at its word
        File(root, "Pictures/Trip/t.jpg").delete(); val one = roll.gone().single().files.map { it.id }.toSet()
        d.fails = 0 to "net"; assertFalse(roll.sync(one)); d.fails = null; assertEquals(7, d.photos.size)
        root.listFiles()!!.forEach { it.deleteRecursively() }
        assertFalse(roll.sync(d.photos.map { it.id }.toSet())); assertEquals("No photos were found on this phone, so nothing was compared", said); assertEquals(7, d.photos.size)
    }

    /** A memory card that isn't in the phone says nothing about its photos. */
    @Test fun cardAway() = runBlocking {
        put("DCIM/Camera/1.jpg"); phone("DCIM/Camera"); roll.save()
        val none = object : com.surge.gallery.data.Drive.Marks { override fun get(): String? = null; override fun set(url: String?) = Unit }
        val f = File(app.cacheDir, "9.jpg").apply { writeBytes(ByteArray(9)) }
        cloud.drive.put(f, "image/jpeg", 1_600_000_000_000, false, cloud.drive.album("DCIM/Card", "1234-ABCD").id, null, none) {}
        assertEquals(2, d.photos.size); assertTrue(roll.gone().isEmpty())
    }

    @Test fun manyPhotos() = runBlocking {
        for (i in 1..150) put("DCIM/${i % 3}/$i.jpg", 200 + i, 1_700_000_000_000 + i * 1000)
        d.page = 40; phone("DCIM/0", "DCIM/1", "DCIM/2")
        roll.save(); assertEquals(150, d.photos.size); assertEquals("each folder once", 5, d.folders.size)
        root.listFiles()!!.forEach { it.deleteRecursively() }
        cloud.set { it.copy(bring = dirs("DCIM/0", "DCIM/1")) }; roll.restore(); assertEquals(100, list().size); assertEquals(150, d.photos.size)
    }
}
