package com.surge.gallery

import android.graphics.Bitmap
import android.graphics.Rect
import com.surge.gallery.data.Cloud
import com.surge.gallery.data.Item
import com.surge.gallery.data.Sealed
import com.surge.gallery.data.Snag
import com.surge.gallery.data.Strange
import com.surge.gallery.data.Trouble
import com.surge.gallery.data.Vault
import com.surge.gallery.data.WrongWord
import com.surge.gallery.image.Copy
import com.surge.gallery.image.Eyes
import com.surge.gallery.image.Found
import com.surge.gallery.image.People
import com.surge.gallery.image.Snap
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class BackupTest {
    private val WORD = "one for the tests"
    private val ctx get() = org.robolectric.RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private fun wait(on: () -> Boolean) { val end = System.currentTimeMillis() + 30_000; while (!on()) { check(System.currentTimeMillis() < end) { "took too long" }; ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS); Thread.sleep(2) } }
    private fun <T> act(f: suspend () -> T): T { var r: Result<T>? = null; scope.launch { r = runCatching { f() } }; wait { r != null }; return r!!.getOrThrow() }

    /** A photo that is the same on every phone: its [n] says what is in it, [id] is the number the phone gave it. */
    private fun item(id: Long, n: Int, dir: String = "DCIM/Camera", name: String = "PXL_$n.jpg", size: Long = 1000L + n, date: Long = 1_700_000_000_000 + n * 60_000L, w: Int = 400, h: Int = 300) = Item(id, "/storage/emulated/0/$dir/$name", "/storage/emulated/0/$dir", date, id + 7, size, w, h, 0, "image/jpeg", false, false, day = 20260101)
    private val within = HashMap<Int, List<Found>>()
    private lateinit var eyes: Known
    private fun n(it: Item) = ((it.date - 1_700_000_000_000) / 60_000).toInt()
    private fun people(): People { eyes = Known { within[n(it)].orEmpty() }; Eyes.make = { _, _ -> eyes }; return People(ctx, Vault(ctx) { error("not needed") }) }
    private fun People.see(l: List<Item>) { learn(scope, l, l); val j = People::class.java.getDeclaredField("job").apply { isAccessible = true }.get(this) as kotlinx.coroutines.Job; wait { j.isCompleted } }
    private fun People.list(l: List<Item>) = l.sortedByDescending { it.date }.withIndex().associate { it.value.id to it.index }.let { o -> crowd.mapNotNull { c -> c.shown(o) { false } }.sortedByDescending { it.ids.size } }
    private fun People.who(l: List<Item>) = list(l).associate { p -> p.name to p.ids.map { id -> n(l.first { it.id == id }) }.sorted() }

    @Before fun fresh() { wipe(); File(ctx.filesDir, "cloud.json").delete() }
    /** Like a new phone. */
    private fun wipe() { ctx.deleteDatabase("people.db"); File(ctx.filesDir, "faces").deleteRecursively() }

    /** Ana in 1..10, Ben in 11..18, somebody without a name in 19..23, and a stranger in 24. */
    private fun family(): People {
        for (i in 1..10) within[i] = listOf(Known.face("ana", i.toLong()))
        for (i in 11..18) within[i] = listOf(Known.face("ben", i.toLong()), Known.face("ana", i + 100L, l = .65f, r = .95f).takeIf { i == 11 }).filterNotNull()
        for (i in 19..23) within[i] = listOf(Known.face("nobody", i.toLong()))
        within[24] = listOf(Known.face("stranger", 24))
        val p = people(); p.see(old)
        val (a, b) = p.list(old)
        act { p.name(a.id, "Ana", "Silva", "c/1") }
        act { p.name(b.id, "Ben", "") }
        return p
    }
    private val old = (1..30).map { item(it.toLong(), it) }
    /** The same photos on another phone have other numbers. */
    private val new = (1..30).map { item(1000L - it * 3, it) }

    @Test fun onlyThePasswordOpensIt() {
        val data = ByteArray(5000) { (it * 7).toByte() }
        val k = Sealed.key(WORD)
        val f = Sealed.close(data, k)
        assertArrayEquals(data, Sealed.open(f, WORD).first)
        assertThrows(WrongWord::class.java) { Sealed.open(f, "9905") }
        assertThrows(WrongWord::class.java) { Sealed.open(f, "") }
        assertThrows("nothing in it can be changed", WrongWord::class.java) { Sealed.open(f.clone().also { it[it.size - 40] = (it[it.size - 40] + 1).toByte() }, WORD) }
        assertThrows(WrongWord::class.java) { Sealed.open(f.clone().also { it[20] = (it[20] + 1).toByte() }, WORD) }
        assertThrows(Strange::class.java) { Sealed.open("something else entirely, and long enough for it".toByteArray(), WORD) }
        assertThrows(Strange::class.java) { Sealed.open(ByteArray(3), WORD) }
        assertFalse("never the same twice", f.contentEquals(Sealed.close(data, k)))
        assertArrayEquals("é is written in two ways", data, Sealed.open(Sealed.close(data, Sealed.key("caf\u00e9")), "cafe\u0301").first)
        assertTrue(Sealed.ROUNDS >= 600_000)
    }

    @Test fun photosAreFoundAgain() {
        fun find(a: Item, vararg l: Item) = Snap.find(listOf(Snap.of(a)), l.toList())[a.id]?.id
        val a = item(1, 5)
        assertEquals("DCIM/Camera/PXL_5.jpg", Snap.of(a).path)
        assertEquals("on a card", "DCIM/a.jpg", Snap.of(a.copy(path = "/storage/1A2B-3C4D/DCIM/a.jpg")).path)
        assertEquals(9L, find(a, item(8, 6), item(9, 5)))
        assertEquals("the file has another date now", 9L, find(a, item(9, 5, date = 5)))
        assertEquals("other folder", 9L, find(a, item(9, 5, dir = "Pictures/Old phone", date = 5)))
        assertEquals("smaller", 9L, find(a, item(9, 5, dir = "Download", size = 300, w = 200, h = 150)))
        assertEquals("renamed", 9L, find(a, item(9, 5, name = "Beach.jpg")))
        assertNull("cropped", find(a, item(9, 5, size = 700, w = 300, h = 300)))
        assertNull("only the name is the same", find(a, item(9, 5, dir = "Download", size = 1, date = 1)))
        // two copies of one photo each find their own
        val b = item(2, 5, dir = "Pictures/Best")
        val at = Snap.find(listOf(Snap.of(a), Snap.of(b)), listOf(item(20, 5, dir = "Pictures/Best"), item(21, 5)))
        assertEquals(21L to 20L, at[1L]!!.id to at[2L]!!.id)
    }

    @Test fun toANewPhone() {
        var p = family()
        val a = p.list(old).first { it.first == "Ana" }
        // a cover of its own, somebody taken out of the list, and a face that isn't Ana's
        assertTrue(act { p.cover(a.id, 4, Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888), Rect(10, 10, 210, 210)) })
        act { p.off(listOf(p.list(old).first { it.name.isEmpty() }.id), true) }
        act { p.other(listOf(3L), a.id) }
        val was = p.who(old)
        assertEquals(setOf("Ana Silva", "Ben", ""), was.keys)
        val c = act { p.copy(old) }
        assertEquals(2, c.named)
        val bytes = c.write()
        assertArrayEquals("the same content is always the same", bytes, act { p.copy(old) }.write())
        val text = Copy.read(bytes)
        assertArrayEquals(bytes, text.write())
        p.close(); wipe()

        // only 26 of them are there at first
        p = people()
        val some = new.filter { n(it) <= 26 && n(it) != 5 }
        assertEquals(25, act { p.put(text, some) })
        p.see(some)
        assertTrue("nothing is looked at again: ${eyes.asked}", eyes.asked.isEmpty())
        assertEquals(was["Ana Silva"]!! - 5, p.who(some)["Ana Silva"])
        assertEquals(was["Ben"], p.who(some)["Ben"])
        val ana = p.list(some).first { it.first == "Ana" }
        assertEquals("c/1", ana.link)
        assertTrue("the one who was taken out still is", p.list(some).single { it.name.isEmpty() }.off)
        assertEquals("the cover knows its photo", new.first { n(it) == 4 }.id, People.source(ana.cut!!))
        assertNotNull(act { p.picture(ana, null) })
        // a new photo finds its person by what came out of the backup
        within[40] = listOf(Known.face("ben", 40)); within[41] = listOf(Known.face("nobody", 41))
        val more = some + item(5000, 40) + item(5001, 41)
        p.see(more)
        assertEquals(listOf(5000L, 5001L), eyes.asked.sorted())
        assertEquals(was["Ben"]!! + 40, p.who(more)["Ben"])
        // the others come later, in another folder; they need no look either, also after a restart
        p.close(); p = people()
        val all = more + new.filter { n(it) > 26 || n(it) == 5 }.map { item(it.id, n(it), dir = "Pictures/Moved") }
        p.see(all)
        assertTrue("${eyes.asked}", eyes.asked.isEmpty())
        assertEquals(was["Ana Silva"], p.who(all)["Ana Silva"])
        // photo 3 is still not Ana
        assertFalse(3 in p.who(all)["Ana Silva"]!!)
        assertEquals("nothing is lost on the way back", 32, act { p.copy(all) }.photos.size)
    }

    @Test fun waitingPhotosStayInTheBackup() {
        var p = family()
        val c = act { p.copy(old) }
        p.close(); wipe()
        p = people()
        assertEquals(10, act { p.put(c, new.take(10)) })
        val again = Copy.read(act { p.copy(new.take(10)) }.write())
        assertEquals(30 to c.faces.size, again.photos.size to again.faces.size)
        p.close(); wipe()
        p = people()
        assertEquals(30, act { p.put(again, new) })
        assertEquals(family().who(old), p.who(new))
    }

    @Test fun whoGotANameHereKeepsIt() {
        var p = family()
        val c = act { p.copy(old) }
        p.close(); wipe()
        // on the new phone there are photos of Cleo too, and Ben goes by another name; the one without a name has one now
        for (i in 50..56) within[i] = listOf(Known.face("cleo", i.toLong()))
        for (i in 60..64) within[i] = listOf(Known.face("ben", i.toLong()))
        val here = new + (50..64).map { item(2000L + it, it) }
        p = people(); p.see(here)
        fun id(n: Int) = p.list(here).first { q -> here.first { n(it) == n }.id in q.ids }.id
        act { p.name(id(50), "Cleo", "") }; act { p.name(id(60), "Benjamin", "") }; act { p.name(id(19), "Dora", "") }
        act { p.put(c, here) }
        val who = p.who(here)
        assertEquals(setOf("Ana Silva", "Ben", "Cleo", "Dora"), who.keys)
        assertEquals("the photos of both phones are together", (11..18) + (60..64), who["Ben"])
        assertEquals((50..56).toList(), who["Cleo"]); assertEquals((19..23).toList(), who["Dora"])
        p.close(); p = people(); p.see(here)
        assertTrue(eyes.asked.isEmpty())
        assertEquals("it is all in the file", who, p.who(here))
    }

    @Test fun thereAndBack() {
        val p = family()
        val c = act { p.copy(old) }
        // then somebody makes a mess of it
        val (a, b) = p.list(old)
        act { p.same(b.id, a.id) }; act { p.name(a.id, "Oops", "") }
        val mess = p.who(old)
        val before = act { p.copy(old) }
        act { p.put(c, old) }
        assertEquals(setOf("Ana Silva", "Ben", ""), p.who(old).keys)
        act { p.put(before, old, true) }
        assertEquals(mess, p.who(old))
        // what goes wrong in between changes nothing
        assertThrows(Exception::class.java) { act { p.put(Copy(c.photos, c.faces + c.faces[0], c.people), old) } }
        assertEquals(mess, p.who(old))
        p.see(old); assertEquals(mess, p.who(old))
    }

    @Test fun inTheTrash() {
        val p = family()
        act { p.copy(old) }
        // photos in the Trash are still in the backup, those in Private aren't
        val left = old.filter { it.id !in 1..2 }
        p.see(left)
        act { p.forget(listOf(7L)) }
        val c = act { p.copy(left.filter { it.id != 7L }) }
        assertTrue(c.photos.any { it.id == 1L } && c.photos.none { it.id == 7L } && c.faces.none { it.photo == 7L })
        assertFalse("not even its name", "PXL_7.jpg" in c.photos.map { it.name })
    }

    @Test fun intoTheDrive() {
        val d = FakeDrive().use()
        var p = family()
        var c = Cloud(ctx, p) { old }
        fun save(over: Boolean = false) = act { c.save(over) }
        assertTrue(act { c.connect { error("no window needed") } })
        assertEquals("somebody@example.com", c.safe.mail)
        assertEquals("nothing goes there without a password", Snag.WORD, assertThrows(Trouble::class.java) { save() }.why); assertTrue(d.backups.isEmpty() && c.safe.snag.isNotEmpty())
        act { c.word(WORD) }; assertEquals("", c.safe.snag)
        assertNotNull("every day from now on", ctx.getSystemService(android.app.job.JobScheduler::class.java).getPendingJob(com.surge.gallery.data.Daily.ID)!!.also { assertTrue(it.isPeriodic && it.isPersisted && it.intervalMillis == 86_400_000L) })
        assertEquals(Cloud.Done.SAVED, save())
        assertEquals(listOf("Backups", "Gallery backup"), d.folders)
        val f = d.backups.single()
        val (top, sub) = d.all.values.filter { it !== f }
        assertEquals(top.id, sub.about.getJSONArray("parents").getString(0)); assertEquals(sub.id, f.about.getJSONArray("parents").getString(0))
        assertEquals("2 24", f.about.getJSONObject("appProperties").run { getString("people") + " " + getString("photos") })
        assertFalse("nothing can be read in it", listOf("Ana", "Silva", "PXL").any { String(f.data, Charsets.ISO_8859_1).contains(it) })
        assertEquals("Ana", Copy.read(Sealed.open(f.data, WORD).first).people.first { it.named }.first)
        // nothing new: nothing is sent
        d.asked.clear()
        assertEquals(Cloud.Done.SAME, save()); assertEquals(listOf("GET /drive/v3/files"), d.asked)
        // a new name goes into the same file
        act { p.name(p.list(old).first { it.name.isEmpty() }.id, "Dora", "") }
        assertEquals(Cloud.Done.SAVED, save()); assertEquals(1, d.backups.size); assertEquals(3, c.safe.people)
        // the key ran out: another one is asked for
        d.good = "key2"
        assertEquals(Cloud.Done.SAME, save())
        // thrown away by the user: it is made again, in the same folder
        f.trashed = true
        assertEquals(Cloud.Done.SAVED, save()); assertEquals(1, d.backups.size); assertEquals(2, d.folders.size)
        // another password
        act { c.word("a longer one") }
        assertEquals(Cloud.Done.SAVED, save())
        assertThrows(WrongWord::class.java) { Sealed.open(d.backups.single().data, WORD) }
        // it is remembered over a restart, but not in a readable form
        val t = File(ctx.filesDir, "cloud.json").readText()
        assertFalse("a longer one" in t || WORD in t)
        c = Cloud(ctx, p) { old }
        assertEquals(Cloud.Done.SAME, save())

        // a new phone with the same account sees it, and leaves it alone
        p.close(); wipe(); File(ctx.filesDir, "cloud.json").delete(); android.provider.Settings.Secure.putString(ctx.contentResolver, android.provider.Settings.Secure.ANDROID_ID, "the second phone")
        p = people(); c = Cloud(ctx, p) { new }
        act { c.connect { null } }
        assertEquals("nobody here yet", Cloud.Done.NOBODY, save()); assertEquals(1, d.backups.size); assertFalse(c.ready)
        val first = d.backups.single(); val was = first.data
        val kept = act { c.kept() }.single(); assertEquals(false to 3, kept.own to kept.label.people)
        assertFalse(act { c.quietly() })
        val found = act { c.find(kept) }
        assertThrows(WrongWord::class.java) { act { c.restore(found, WORD) } }
        assertEquals("", c.safe.snag)
        val back = act { c.restore(found, "a longer one") }
        assertEquals(listOf(3, 30, 30), listOf(back.people, back.here, back.photos)); assertTrue(back.links)
        assertEquals(setOf("Ana Silva", "Ben", "Dora"), p.who(new).keys)
        // this phone has no password yet, so nothing is saved by itself; then it gets one of its own, and a file of its own
        assertFalse(c.ready); assertFalse(act { c.quietly() }); assertEquals(1, d.backups.size); assertEquals("", c.safe.snag)
        assertEquals(Snag.WORD, assertThrows(Trouble::class.java) { save() }.why)
        act { c.word("the new phone") }; assertEquals(Cloud.Done.SAVED, save()); assertEquals(2, d.backups.size)
        assertArrayEquals("the old phone's is as it was", was, first.data)
        val mine = d.backups.single { it !== first }
        assertEquals("Ana", Copy.read(Sealed.open(mine.data, "the new phone").first).people.first { it.named }.first)
        assertThrows(WrongWord::class.java) { Sealed.open(mine.data, "a longer one") }
        assertEquals(listOf(true, false), act { c.kept() }.map { it.own })
        act { p.name(p.list(new).first { it.first == "Ben" }.id, "Benjamin", "") }
        assertEquals(Cloud.Done.SAVED, save()); assertEquals(2, d.backups.size); assertArrayEquals(was, first.data)
        // taking back a restore from the old phone leaves the password that was chosen in the meantime alone
        val key = c.safe.key; act { c.restore(c.find(c.kept().first { !it.own }), "a longer one").back() }; assertEquals(key, c.safe.key); assertTrue(c.ready)
        // its own backup comes back with its own password, and goes on with it
        act { c.restore(c.find(c.kept().first { it.own }), "the new phone") }; assertEquals(Cloud.Done.SAVED, save()); assertEquals(2, d.backups.size)

        // most names are gone all at once: that isn't saved without asking
        for (q in p.list(new)) act { p.name(q.id, "", "") }
        assertEquals(Cloud.Done.ASK, save())
        assertEquals(Cloud.Done.SAVED, save(true)); assertEquals(0, c.safe.people)
        act { c.leave() }
        assertFalse(c.on); assertNull(ctx.getSystemService(android.app.job.JobScheduler::class.java).getPendingJob(com.surge.gallery.data.Daily.ID))
    }

    @Test fun whatGoesWrong() {
        val d = FakeDrive().use()
        val p = family()
        val c = Cloud(ctx, p) { old }
        fun trouble(f: suspend () -> Unit) = assertThrows(Trouble::class.java) { act { f() } }.why
        d.fails = 403 to "accessNotConfigured"
        assertEquals(Snag.API, trouble { c.connect { null } }); assertFalse(c.on); assertTrue(c.safe.snag.isNotEmpty())
        d.fails = null
        d.allowed = false
        assertEquals(Snag.ODD, trouble { c.connect { null } })
        d.allowed = true
        act { c.connect { null }; c.word(WORD) }; assertEquals("", c.safe.snag)
        assertTrue(act { c.kept() }.isEmpty())
        for ((e, s) in listOf(403 to "storageQuotaExceeded" to Snag.FULL, 403 to "insufficientPermissions" to Snag.BOX, 0 to "net" to Snag.NET, 418 to "teapot" to Snag.ODD)) { d.fails = e; assertEquals(s, trouble { c.save() }); assertNull(c.busy) }
        d.fails = 0 to "net"
        assertTrue("worth another try", act { c.quietly() })
        assertTrue(c.safe.since > 0)
        d.fails = null
        d.allowed = false; d.good = "key3"
        assertEquals("Google wants the user", Snag.ASK, trouble { c.save() }); assertFalse(act { c.quietly() })
        d.allowed = true
        assertEquals(Cloud.Done.SAVED, act { c.save() }); assertEquals("" to 0L, c.safe.run { snag to since })
        // a phone that wasn't online for long catches up, but only once in a while
        val now = System.currentTimeMillis()
        val net = ctx.getSystemService(android.net.ConnectivityManager::class.java)
        val may = net.activeNetwork != null && !net.isActiveNetworkMetered
        c.set { it.copy(wifi = false) }
        assertFalse(c.late(now)); assertEquals(net.activeNetwork != null, c.late(now + 40 * 3_600_000L)); assertFalse(c.late(now + 41 * 3_600_000L))
        c.set { it.copy(wifi = true) }
        assertEquals(may, c.late(now + 50 * 3_600_000L))
        c.set { it.copy(daily = false) }
        assertNull(ctx.getSystemService(android.app.job.JobScheduler::class.java).getPendingJob(com.surge.gallery.data.Daily.ID))
        c.set { it.copy(daily = true, wifi = false) }
        assertEquals(android.app.job.JobInfo.NETWORK_TYPE_ANY, @Suppress("DEPRECATION") ctx.getSystemService(android.app.job.JobScheduler::class.java).getPendingJob(com.surge.gallery.data.Daily.ID)!!.networkType)
    }
}
