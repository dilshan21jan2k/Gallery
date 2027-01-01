package com.surge.gallery

import com.surge.gallery.data.Item
import com.surge.gallery.data.Vault
import com.surge.gallery.image.Eyes
import com.surge.gallery.image.Found
import com.surge.gallery.image.People
import com.surge.gallery.image.PhoneEyes
import com.surge.gallery.ui.StripState
import com.surge.gallery.ui.Widths
import com.surge.gallery.ui.some
import java.io.File
import java.util.Random
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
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
import org.robolectric.shadows.ShadowLooper

/** Knows who is in a photo instead of looking: [who] tells it by the photo's id. */
class Known(val who: (Item) -> List<Found>) : Eyes {
    val asked = ArrayList<Long>()
    override fun look(item: Item): List<Found> { synchronized(asked) { asked += item.id }; return who(item) }
    override fun rest() = Unit

    companion object {
        /** A face of somebody: photos of the same person are [alike] this much, of others not at all. [kin] looks a bit like somebody else. */
        fun face(name: String, photo: Long, l: Float = .3f, t: Float = .2f, r: Float = .6f, b: Float = .5f, alike: Float = .65f, weak: Boolean = false, fit: Float = .5f, kin: Pair<String, Float>? = null): Found {
            fun some(seed: Long) = FloatArray(512).also { a -> val x = Random(seed); for (i in a.indices) a[i] = x.nextGaussian().toFloat(); val n = sqrt(a.sumOf { (it * it).toDouble() }).toFloat(); for (i in a.indices) a[i] /= n }
            val a = some(name.hashCode() * 7919L).let { me -> if (kin == null) me else some(kin.first.hashCode() * 7919L).let { o -> FloatArray(512) { o[it] * kin.second + me[it] * sqrt(1 - kin.second * kin.second) } } }
            val e = some(photo * 31 + name.hashCode())
            val k = sqrt(alike)
            val v = FloatArray(512) { a[it] * k + e[it] * sqrt(1 - alike) }
            val n = sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
            return Found(l, t, r, b, fit, weak, ByteArray(512) { (v[it] / n * PhoneEyes.STEP).roundToInt().coerceIn(-127, 127).toByte() })
        }

        /** The drawn people of the sample pictures. In the [odd] ones, [who] looks different. */
        fun drawn(dir: File, who: String = "", odd: (String) -> Boolean = { false }): Known {
            val all = HashMap<String, List<Found>>()
            val f = File(dir, "faces.json")
            if (f.exists()) org.json.JSONObject(f.readText()).run {
                keys().forEach { k -> val l = getJSONArray(k); all[k] = List(l.length()) { i -> l.getJSONArray(i).run { val me = getString(0); val o = me == who && odd(k); face(if (o) "$me before" else me, k.hashCode().toLong(), getDouble(1).toFloat(), getDouble(2).toFloat(), getDouble(3).toFloat(), getDouble(4).toFloat(), fit = (getDouble(4) - getDouble(2)).toFloat(), kin = if (o) me to .48f else null) } } }
            }
            return Known { all[it.name].orEmpty() }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PeopleTest {
    private val ctx get() = org.robolectric.RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private fun item(id: Long, mod: Long = 1, video: Boolean = false) = Item(id, "/a/$id.jpg", "/a", id * 1000, mod, 1, 400, 300, 0, "image/jpeg", video, false, day = 20260101)
    private fun wait(on: () -> Boolean) { val end = System.currentTimeMillis() + 20_000; while (!on()) { check(System.currentTimeMillis() < end) { "took too long" }; ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS); Thread.sleep(2) } }
    private fun act(f: suspend () -> Unit) { val j = scope.launch { f() }; wait { j.isCompleted } }
    /** Who is in which photo; can be changed during a test. */
    private val here = HashMap<Long, List<Found>>()
    private lateinit var eyes: Known
    private fun people(): People { eyes = Known { here[it.id].orEmpty() }; Eyes.make = { _, _ -> eyes }; return People(ctx, Vault(ctx) { error("not needed") }) }
    private fun People.see(l: List<Item>, shown: List<Item> = l) { learn(scope, l, shown); val j = People::class.java.getDeclaredField("job").apply { isAccessible = true }.get(this) as kotlinx.coroutines.Job; wait { j.isCompleted } }
    private fun People.list(l: List<Item>) = l.sortedByDescending { it.id }.withIndex().associate { it.value.id to it.index }.let { o -> crowd.mapNotNull { c -> c.shown(o) { false } }.sortedByDescending { it.ids.size } }

    @Before fun clean() { ctx.deleteDatabase("people.db"); File(ctx.filesDir, "faces").deleteRecursively() }

    @Test fun samePeopleComeTogether() {
        val l = (1L..40).map { item(it) } + item(99, video = true)
        for (i in 1L..40) here[i] = listOfNotNull(if (i % 2 == 0L) Known.face("ana", i) else null, if (i % 3 == 0L) Known.face("ben", i, l = .6f, r = .9f) else null, if (i % 19 == 0L) Known.face("cleo", i, l = 0f, r = .2f) else null)
        val p = people()
        p.see(l)
        val got = p.list(l)
        assertEquals("the one in most photos first, and nobody with only two", listOf(20, 13), got.map { it.ids.size })
        assertEquals((1L..40).filter { it % 2 == 0L }.reversed(), got[0].ids)
        assertEquals("newest first, no videos", (1L..40).toList().reversed().toSet(), eyes.asked.toSet())
        assertNull(p.todo); assertTrue(p.asked)
        // everything is still known after a restart, and nothing is looked at twice
        val q = people()
        q.see(l)
        assertTrue(eyes.asked.isEmpty())
        assertEquals(got.map { it.id to it.ids }, q.list(l).map { it.id to it.ids })
        // photos in a locked album don't count
        assertEquals(listOf(10, 6), q.list(l.filter { it.id <= 20 }).map { it.ids.size })
    }

    @Test fun namesAndMistakes() {
        val l = (1L..30).map { item(it) }
        // ana looks different with glasses: she is taken for two people
        for (i in 1L..10) here[i] = listOf(Known.face("ana", i))
        for (i in 11L..18) here[i] = listOf(Known.face("ana with glasses", i))
        for (i in 19L..30) here[i] = listOf(Known.face("ben", i))
        var p = people()
        p.see(l)
        assertEquals(listOf(12, 10, 8), p.list(l).map { it.ids.size })
        val (_, ana, glasses) = p.list(l)
        act { p.name(ana.id, "Ana", "Silva") }
        act { p.same(glasses.id, ana.id) }
        assertEquals(listOf(18, 12), p.list(l).map { it.ids.size })
        assertEquals("Ana Silva", p.list(l)[0].name)
        p = people(); p.see(l)
        assertEquals("Ana" to "Silva", p.list(l)[0].run { first to last })
        // these are somebody else, and stay that way even when they are looked at again
        act { p.other(listOf(3L, 4L, 5L), ana.id) }
        assertEquals(15, p.list(l).first { it.name == "Ana Silva" }.ids.size)
        val m = l.map { if (it.id in 3..5) item(it.id, 2) else it }
        p.see(m)
        assertEquals(listOf(3L, 4L, 5L), eyes.asked.sorted())
        val now = p.list(m)
        assertEquals(15, now.first { it.name == "Ana Silva" }.ids.size)
        assertEquals("they are somebody of their own", listOf(5L, 4L, 3L), now.first { 3L in it.ids }.ids)
        act { p.name(ana.id, "", "") }
        assertTrue(p.list(m).none { it.name.isNotEmpty() })
    }

    /** Somebody with a beard and without one: put together once, both are found in new photos. */
    @Test fun bothLooksAreRemembered() {
        for (i in 1L..10) here[i] = listOf(Known.face("ben", i))
        for (i in 11L..20) here[i] = listOf(Known.face("ben with a beard", i))
        val l = (1L..20).map { item(it) }
        var p = people()
        p.see(l)
        val (a, b) = p.list(l)
        act { p.name(a.id, "Ben", "") }
        act { p.same(b.id, a.id) }
        for (i in 21L..24) here[i] = listOf(Known.face("ben", i))
        for (i in 25L..28) here[i] = listOf(Known.face("ben with a beard", i))
        val m = l + (21L..26).map { item(it) }
        p.see(m)
        assertEquals("new photos of both", 26, p.list(m).single().ids.size)
        // and after a restart, too
        p = people()
        val all = l + (21L..28).map { item(it) }
        p.see(all)
        assertEquals(listOf(27L, 28L), eyes.asked.sorted())
        assertEquals(28, p.list(all).single().ids.size)
    }

    /** An answer must not take longer the more photos there are: everybody was compared with everybody each time, and the phone was busy for half a minute. */
    @Test fun answersAreQuick() {
        for (i in 1L..60) here[i] = listOf(Known.face("ana", i))
        for (i in 101L..104) here[i] = listOf(Known.face("ana as a child", i, kin = "ana" to .56f))
        here[105] = listOf(Known.face("ana as a child", 105, kin = "ana" to .56f, weak = true, alike = .75f))
        for (i in 1000L..2800) here[i] = listOf(Known.face("s$i", i), Known.face("w$i", i, weak = true, l = .7f, r = .9f))
        val l = here.keys.sorted().map { item(it) }
        val p = people(); p.see(l)
        val ana = p.list(l)[0]; act { p.name(ana.id, "Ana", "") }
        var ask = emptyList<com.surge.gallery.image.Crowd>(); act { ask = p.maybe(ana.id) }
        val t = System.nanoTime()
        lateinit var r: com.surge.gallery.image.Reply; act { r = p.answer(ana.id, ask.first { 101L in it.photos }.id, true) }
        val ms = (System.nanoTime() - t) / 1_000_000
        assertEquals("the blurry one follows by itself", (101L..105).toSet(), r.new.toSet()); assertEquals(65, p.list(l).first { it.first == "Ana" }.ids.size)
        assertTrue("$ms ms", ms < 250)
    }

    /** "No" says that there are two of them; those of the other one that got among Ana's photos leave. */
    @Test fun noTakesTheWrongOnesOut() {
        // on 13 and 14 the cousin looks a lot like Ana, and nobody knew about a cousin then
        for (i in 1L..12) here[i] = listOf(Known.face("ana", i))
        for (i in 13L..14) here[i] = listOf(Known.face("cousin", i, kin = "ana" to .75f))
        for (i in 15L..19) here[i] = listOf(Known.face("cousin", i, kin = "ana" to .46f))
        val l = (1L..19).map { item(it) }
        val p = people(); p.see(l.take(14))
        val ana = p.list(l).single(); assertEquals(14, ana.ids.size); act { p.name(ana.id, "Ana", "") }
        p.see(l); assertEquals(listOf(14, 5), p.list(l).map { it.ids.size })
        var ask = emptyList<com.surge.gallery.image.Crowd>(); act { ask = p.maybe(ana.id) }
        lateinit var r: com.surge.gallery.image.Reply; act { r = p.answer(ana.id, ask.single().id, false) }
        assertEquals(2, r.out); assertTrue(r.new.isEmpty())
        assertEquals((1L..12).toSet(), p.list(l).first { it.first == "Ana" }.ids.toSet()); assertEquals((13L..19).toSet(), p.list(l).first { it.first == "" }.ids.toSet())
        act { ask = p.maybe(ana.id) }; assertTrue(ask.isEmpty())
    }

    /** Ana as a child is a bit like Ana, and a cousin is, too. Gallery asks, and is told once. */
    @Test fun learnsFromAnswers() {
        for (i in 1L..12) here[i] = listOf(Known.face("ana", i))
        for (i in 13L..16) here[i] = listOf(Known.face("ana as a child", i, kin = "ana" to .56f))
        for (i in 17L..20) here[i] = listOf(Known.face("cousin", i, kin = "ana" to .52f))
        for (i in 21L..24) here[i] = listOf(Known.face("stranger", i))
        here[25] = listOf(Known.face("ana", 25, alike = .38f, weak = true))
        val l = (1L..25).map { item(it) }
        var p = people()
        p.see(l)
        assertEquals(listOf(12, 4, 4, 4), p.list(l).map { it.ids.size })
        val ana = p.list(l)[0]
        act { p.name(ana.id, "Ana", "") }
        assertEquals("nobody is put together without asking", 4, p.list(l).size)
        var ask = emptyList<com.surge.gallery.image.Crowd>()
        act { ask = p.maybe(ana.id) }
        assertEquals("a stranger isn't worth a question", setOf(setOf(13L, 14, 15, 16), setOf(17L, 18, 19, 20), setOf(25L)), ask.map { it.photos.toSet() }.toSet())
        val child = ask.first { 13L in it.photos }.id
        val cousin = ask.first { 17L in it.photos }.id
        act { p.answer(ana.id, child, true) }
        act { p.answer(ana.id, cousin, false) }
        act { p.answer(ana.id, ask.first { 25L in it.photos }.id, true) }
        assertEquals((1L..16).toSet() + 25L, p.list(l).first { it.first == "Ana" }.ids.toSet())
        act { ask = p.maybe(ana.id) }
        assertTrue("asked only once", ask.isEmpty())
        // new photos: the child is recognized now, the cousin stays somebody else
        p = people()
        here[31] = listOf(Known.face("ana as a child", 31, kin = "ana" to .56f)); here[32] = listOf(Known.face("cousin", 32, kin = "ana" to .52f)); here[33] = listOf(Known.face("ana", 33))
        val m = l + (31L..33).map { item(it) }
        p.see(m)
        val now = p.list(m)
        assertEquals(setOf(31L, 33L), now.first { it.first == "Ana" }.ids.toSet() - (1L..16).toSet() - 25L)
        assertEquals(setOf(17L, 18, 19, 20, 32), now.first { 17L in it.ids }.ids.toSet())
        act { ask = p.maybe(ana.id) }
        assertTrue(ask.isEmpty())
    }

    /** A sister got among Ana's photos. Taking out two of her photos is enough. */
    @Test fun oneCorrectionFindsTheOthers() {
        for (i in 1L..20) here[i] = listOf(if (i % 2 == 0L) Known.face("ana", i) else Known.face("sister", i, kin = "ana" to .82f))
        val l = (1L..20).map { item(it) }
        val p = people()
        p.see(l)
        val ana = p.list(l).single()
        assertEquals(20, ana.ids.size)
        act { p.name(ana.id, "Ana", "") }
        var more = 0; act { more = p.other(listOf(1L, 3L), ana.id) }; assertEquals(8, more)
        assertEquals(mapOf("Ana" to (2L..20 step 2).toSet(), "" to (1L..19 step 2).toSet()), p.list(l).associate { it.first to it.ids.toSet() })
        for (i in 21L..24) here[i] = listOf(if (i % 2 == 0L) Known.face("ana", i) else Known.face("sister", i, kin = "ana" to .82f))
        val m = (1L..24).map { item(it) }
        p.see(m)
        assertEquals(mapOf("Ana" to (2L..24 step 2).toSet(), "" to (1L..23 step 2).toSet()), p.list(m).associate { it.first to it.ids.toSet() })
    }

    /** The photo somebody was found with is taken out: everybody else in it stays who they are. */
    @Test fun theFirstPhotoIsTakenOut() {
        for (i in 1L..6) here[i] = listOf(Known.face("ana", i))
        val l = (1L..8).map { item(it) }
        var p = people()
        p.see(l.take(6))
        val ana = p.list(l).single()
        act { p.name(ana.id, "Ana", "") }
        for (i in 1L..6) if (i == ana.id || i == 2L) act { p.other(listOf(i), ana.id) }
        fun now() = p.list(l).single { it.first == "Ana" }.ids.toSet()
        val left = (1L..6).toSet() - ana.id - 2L
        assertEquals(left, now())
        p = people(); here[7] = listOf(Known.face("ben", 7)); here[8] = listOf(Known.face("cleo", 8))
        p.see(l)
        assertEquals(left, now())
        act { p.other(left, ana.id) }
        assertTrue(p.list(l).none { it.first == "Ana" })
    }

    /** Nobody is in a photo twice: who stands beside Ana isn't Ana, however alike they are. */
    @Test fun noQuestionAboutWhoIsBesideThem() {
        for (i in 1L..8) here[i] = listOf(Known.face("ana", i), Known.face("twin", i + 100, kin = "ana" to .56f, l = .65f, r = .9f))
        val l = (1L..8).map { item(it) }
        val p = people()
        p.see(l)
        val ana = p.list(l).first { p.spot(it.id, 1L)!!.left < .5f }
        act { p.name(ana.id, "Ana", "") }
        act { assertTrue(p.maybe(ana.id).isEmpty()) }
    }

    @Test fun removedOnesStayAway() {
        for (i in 1L..12) here[i] = listOf(Known.face("ana", i), Known.face("stranger", i + 500, l = .65f, r = .9f))
        val l = (1L..30).map { item(it) }
        var p = people()
        p.see(l.take(12))
        val who = p.list(l).first { it.spot.left > .6f }
        act { p.off(listOf(who.id), true) }
        fun off() = p.list(l).filter { it.off }.map { it.ids.size }
        fun on() = p.list(l).filter { !it.off }.map { it.ids.size }
        assertEquals(listOf(12) to listOf(12), on() to off())
        // new photos of them don't bring them back, not after a restart either
        for (i in 13L..20) here[i] = listOf(Known.face("stranger", i + 500))
        p = people(); p.see(l)
        assertEquals(listOf(12) to listOf(20), on() to off())
        assertTrue(p.crowd.size == 2)
        var f = emptyList<com.surge.gallery.image.Seen>()
        act { f = p.faces(5) }
        assertEquals(listOf(false, true), f.sortedBy { it.spot.left }.map { it.off })
        act { p.off(listOf(who.id), false) }
        assertEquals(listOf(20, 12), on())
        // a contact goes with the name, and nothing is left of somebody without photos
        act { p.name(who.id, "Cleo", "", "c/7") }
        p = people(); p.see(l)
        assertEquals("c/7", p.list(l).first { it.name == "Cleo" }.link)
        act { p.name(who.id, "", "") }
        assertNull(p.list(l).first { it.id == who.id }.link)
        act { p.off(listOf(who.id), true) }
        act { p.forget((1L..20).toList()) }
        p.readableDatabase.rawQuery("SELECT count(*) FROM person", null).use { it.moveToNext(); assertEquals(0, it.getInt(0)) }
    }

    /** What 1.0.8 and 1.0.9 have learned is still there after the update. */
    @Test fun olderFile() {
        for (i in 1L..6) here[i] = listOf(Known.face("ana", i))
        val l = (1L..6).map { item(it) }
        var p = people(); p.see(l)
        act { p.name(p.crowd[0].id, "Ana", "Silva") }
        p.writableDatabase.run {
            execSQL("CREATE TABLE old(id INTEGER PRIMARY KEY, first TEXT, last TEXT, cut TEXT)"); execSQL("INSERT INTO old SELECT id,first,last,cut FROM person")
            execSQL("DROP TABLE person"); execSQL("ALTER TABLE old RENAME TO person"); execSQL("DROP TABLE shot"); version = 1
        }
        p.close()
        p = people(); p.see(l)
        assertTrue("nothing is looked at again", eyes.asked.isEmpty())
        assertEquals("Ana Silva" to 6, p.list(l).single().run { name to ids.size })
        act { p.link(p.crowd[0].id, "c/1") }
        assertEquals("c/1", p.list(l).single().link)
        // from 1.0.10
        p.writableDatabase.run { execSQL("DROP TABLE shot"); version = 2 }
        p.close()
        p = people(); p.see(l)
        assertEquals("Ana Silva" to "c/1", p.list(l).single().run { name to link })
        assertEquals(6, com.surge.gallery.image.Copy.read(run { var b = ByteArray(0); act { b = p.copy(l).write() }; b }).photos.size)
    }

    @Test fun contactsThatFit() {
        fun c(first: String, last: String = "") = com.surge.gallery.data.Contact("$first/$last", first, last)
        val all = listOf(c("Dilini", "Perera"), c("Anil", "Perera"), c("Anna Maria", "de Silva"), c("Dr. Ana", "Fernando"), c("Hannah"), c("José", "Núñez"), c("Priyantha", "Silva"), c("O’Neil", "Ann"))
        fun like(a: String, b: String = "") = com.surge.gallery.data.Contacts.match(all, a, b).map { it.name }
        assertEquals(listOf("Anil Perera", "Anna Maria de Silva", "Dr. Ana Fernando", "O’Neil Ann"), like("an"))
        assertEquals("the whole word first", "Dr. Ana Fernando", like("ana")[0])
        assertTrue("in the middle comes last", like("ann").last() == "Hannah")
        assertEquals(listOf("José Núñez"), like("jose nun"))
        assertEquals("family name first", listOf("Anna Maria de Silva"), like("silva", "anna"))
        assertEquals("a slip of the finger", listOf("Priyantha Silva"), like("Priyanhta"))
        assertEquals(listOf("Dilini Perera"), like("dillini"))
        assertEquals(listOf("Dilini Perera"), like("di", "per"))
        assertTrue(like("").isEmpty() && like("xyz").isEmpty())
        com.surge.gallery.data.Contacts.run {
            assertEquals("Anna Maria" to "de Silva", split("Anna Maria de Silva", "de Silva"))
            assertEquals("Amma" to "", split("Amma", null)); assertEquals("山田太郎" to "", split("山田太郎", "山田"))
        }
        com.surge.gallery.data.Birthday.run {
            assertEquals(com.surge.gallery.data.Birthday(1990, 5, 14), of("1990-05-14")); assertEquals(of("1990-05-14"), of("19900514")); assertEquals(of("1990-05-14"), of("1990-05-14T00:00:00Z"))
            assertEquals(com.surge.gallery.data.Birthday(null, 2, 29), of("--02-29")); assertNull(of("soon")); assertNull(of("1990-13-40")); assertNull(of(null))
            assertTrue(of("--02-29")!!.on(java.time.LocalDate.of(2027, 2, 28)) && !of("--02-29")!!.on(java.time.LocalDate.of(2028, 2, 28)))
            assertEquals(37, of("1990-05-14")!!.age(java.time.LocalDate.of(2027, 5, 14)))
        }
    }

    /** The names at faces that stand close together. */
    @Test fun namesDontCoverEachOther() {
        val r = Random(3)
        val room = androidx.compose.ui.geometry.Rect(8f, 100f, 404f, 760f)
        for (n in 1..8) repeat(40) {
            // people in one or two rows, as in a group photo
            val faces = List(n) { i -> val w = 40f + r.nextInt(16); val x = 30f + (i % 4) * 88 + r.nextInt(20); val y = 330f + (i / 4) * 130 + r.nextInt(24); androidx.compose.ui.geometry.Rect(x, y, x + w, y + w * 1.25f) }
            val sizes = List(n) { androidx.compose.ui.geometry.Size(50f + r.nextInt(70), 34f) }
            val at = com.surge.gallery.ui.aside(faces, sizes, room, 9f).mapIndexed { i, a ->
                val x = (faces[i].center.x + a.dx - sizes[i].width / 2).coerceIn(room.left, room.right - sizes[i].width)
                androidx.compose.ui.geometry.Rect(androidx.compose.ui.geometry.Offset(x, if (a.below) faces[i].bottom + 9 + a.dy else faces[i].top - 9 - 34 - a.dy), sizes[i])
            }
            for (i in at.indices) for (k in 0 until i) at[i].intersect(at[k]).let { o -> assertTrue("$n: $i covers $k", o.width <= 1 || o.height <= 1 || o.width * o.height < 200) }
            assertTrue(at.all { it.top >= room.top && it.bottom <= room.bottom })
            if (n == 1) assertTrue(at[0].top > faces[0].bottom)
        }
        // at the lower edge of the photo there is only room above
        assertFalse(com.surge.gallery.ui.aside(listOf(androidx.compose.ui.geometry.Rect(100f, 690f, 150f, 750f)), listOf(androidx.compose.ui.geometry.Size(80f, 34f)), room, 9f)[0].below)
    }

    @Test fun onlyOncePerPhotoAndNoBlurryFounders() {
        // twins side by side are never one person; blurry faces belong to somebody only when it is quite sure
        for (i in 1L..12) here[i] = listOf(Known.face("twin", i), Known.face("twin", i + 500, l = .65f, r = .9f))
        for (i in 13L..20) here[i] = listOf(Known.face("fog", i, weak = true, alike = .9f))
        here[21] = listOf(Known.face("twin", 21, weak = true, alike = .8f))
        val l = (1L..21).map { item(it) }
        val p = people()
        p.see(l)
        val got = p.list(l)
        assertEquals(2, got.size)
        assertTrue(got.all { it.ids.size >= 12 } && got.sumOf { it.ids.size } == 25)
        assertTrue(got.none { 13L in it.ids })
        assertNotNull(p.spot(got[0].id, 5))
    }

    @Test fun forgetting() {
        for (i in 1L..12) here[i] = listOf(Known.face("ana", i, fit = i / 20f))
        val l = (1L..12).map { item(it) }
        val p = people()
        p.see(l)
        val ana = p.list(l).single()
        assertEquals("the best view of the face", 12L, ana.photo)
        assertEquals(6L, p.list(l.take(6)).single().photo)
        // in the Trash: still remembered, so that everything is as before when it comes back
        p.see(l.take(8)); assertEquals(8, p.list(l.take(8)).single().ids.size)
        p.see(l); assertTrue(eyes.asked.size == 12); assertEquals(12, p.list(l).single().ids.size)
        // a cover of their own, cut from photo 9
        val b = android.graphics.Bitmap.createBitmap(400, 300, android.graphics.Bitmap.Config.ARGB_8888)
        act { assertTrue(p.cover(ana.id, 9, b, android.graphics.Rect(0, 0, 200, 200))) }
        val f = File(ctx.filesDir, "faces").listFiles()!!.single()
        assertEquals(f.name, p.list(l).single().cut)
        assertNull("not from a photo that may not be shown", p.crowd.single().shown(mapOf(1L to 0, 2L to 1, 3L to 2)) { it == 9L }!!.cut)
        // into Private: nothing about the photo is left, not even the cover
        act { p.forget(listOf(9L, 10L)) }
        assertFalse(f.exists())
        p.readableDatabase.rawQuery("SELECT (SELECT count(*) FROM face WHERE photo IN (9,10)), (SELECT count(*) FROM seen WHERE photo IN (9,10)), (SELECT count(*) FROM person)", null).use { it.moveToNext(); assertEquals("0 0 0", "${it.getInt(0)} ${it.getInt(1)} ${it.getInt(2)}") }
        assertEquals(10, p.list(l).single().ids.size)
        // away for longer than the Trash keeps things
        p.see(l.filter { it.id !in 9L..10L && it.id != 1L })
        p.writableDatabase.execSQL("UPDATE seen SET gone=gone-32*86400000 WHERE gone>0")
        p.see(l.filter { it.id !in 9L..10L && it.id != 1L })
        p.readableDatabase.rawQuery("SELECT count(*) FROM face WHERE photo=1", null).use { it.moveToNext(); assertEquals(0, it.getInt(0)) }
    }

    /** Thousands of photos: the grouping has to stay quick, and strangers have to stay apart. */
    @Test fun crowds() {
        val names = (0 until 60).map { "person $it" }
        val r = Random(5)
        val l = (1L..3000).map { item(it) }
        val truth = HashMap<Long, List<String>>()
        for (i in 1L..3000) { val n = names.shuffled(r).take(r.nextInt(3)); truth[i] = n; here[i] = n.mapIndexed { k, w -> Known.face(w, i, l = k * .3f, r = k * .3f + .2f, alike = .5f + r.nextFloat() * .3f) } }
        val p = people()
        val t = System.nanoTime()
        p.see(l)
        val ms = (System.nanoTime() - t) / 1_000_000
        val got = p.list(l)
        println("3000 photos in $ms ms, ${got.size} people")
        assertEquals(60, got.size)
        for (g in got) { val who = truth[g.ids[0]]!!.first { n -> g.ids.all { n in truth[it]!! } }; assertEquals(truth.count { who in it.value }, g.ids.size) }
    }

    /* ---------- the strip on Home ---------- */

    @Test fun stripNeverJumps() {
        for (wide in listOf(332f, 384f, 700f, 1300f)) {
            val w = Widths(wide, 8f, 216f, 40f)
            assertTrue(w.large in 150f..330f)
            var before = emptyList<Pair<Float, Float>>()
            for (k in 0..1000) {
                val now = ArrayList<Pair<Float, Float>>()
                var end = 0f
                w.each(k / 1000f * .9999f) { _, x, s -> now += x to s; end = x + s }
                assertEquals("always as wide as the screen", wide, end, 1.2f)
                // from one moment to the next nothing moves more than a finger would
                if (before.isNotEmpty() && before.size == now.size) for (i in now.indices) assertTrue("$k $i", abs(now[i].first - before[i].first) < 1.5f && abs(now[i].second - before[i].second) < 1.5f)
                before = now
            }
            // after a full step everything stands where it stood, one photo further
            val a = ArrayList<Float>(); val b = ArrayList<Float>()
            w.each(0f) { _, x, _ -> a += x }
            w.each(.99999f) { j, x, _ -> if (j > 0) b += x }
            a.zip(b).forEach { (x, y) -> assertEquals(x, y, .5f) }
        }
    }

    @Test fun stripGlidesToAPhoto() {
        val s = StripState(28f)
        s.widths = Widths(384f, 8f, 216f, 40f)
        val l = (1L..60).map { item(it) }
        s.set(l)
        fun glide(): Int { var n = 0; while (s.moving) { s.step(1 / 60f); check(++n < 600) }; return n }
        repeat(600) { s.step(1 / 60f) }
        assertEquals("nothing moves without a finger", 0.0, s.pos, 0.0); assertFalse(s.moving)
        // a flick to the left goes on in the same direction, never back, and stops with a whole photo at the edge
        for (v in listOf(60f, 400f, 900f, 2400f, 6000f)) for (at in listOf(0.0, .1, .45, .55, .95)) for (way in listOf(-1f, 1f)) {
            s.pos = 5 + at; s.let(v * way)
            var last = s.pos; var fast = abs(s.speed)
            var n = 0
            while (s.moving) {
                s.step(1 / 60f); check(++n < 240) { "$v $at $way takes too long" }
                if (v > 200) assertTrue("$v $at $way turned back", (s.pos - last) * -way > -.003)
                assertTrue("$v $at $way is pushed", v < 900 || abs(s.speed) <= fast * 1.01f + .02f); fast = abs(s.speed); last = s.pos
            }
            assertEquals("whole", kotlin.math.round(s.pos), s.pos, 0.0)
            if (v < 200) assertEquals("the nearest", kotlin.math.round(5 + at), s.pos, 0.0)
        }
        fun far(v: Float): Double { s.pos = 5.0; s.let(v); glide(); return s.pos - 5 }
        assertEquals(1.0, far(-500f), 0.0); assertTrue(far(-2400f) > 3 && far(-6000f) > far(-2400f) + 3)
        // to the right it goes back, past the first photo to the last ones
        assertTrue(far(9000f) < -8 && s.index(0) in 50..59)
        assertEquals(s.items[s.index(0)].id, s.hit(5f)!!.id)
        // the way doesn't depend on how many pictures a second there are
        val a = StripState(28f).apply { widths = s.widths; set(l); let(-3000f) }
        val b = StripState(28f).apply { widths = s.widths; set(l); let(-3000f) }
        repeat(30) { a.step(1 / 60f) }; repeat(60) { b.step(1 / 120f) }
        assertEquals(a.pos, b.pos, .001); assertTrue(a.moving)
        // new photos while it glides: it still stops with a whole one
        a.set(l.drop(1)); while (a.moving) a.step(1 / 60f); assertEquals(kotlin.math.round(a.pos), a.pos, 0.0)
    }

    @Test fun randomPhotos() {
        val l = (1L..500).map { item(it) } + (900L..950).map { item(it, video = true) }
        val a = some(l, emptyList(), 7, 60)
        assertEquals(60, a.map { it.id }.toSet().size)
        assertTrue(a.none { it.video })
        assertEquals(a, some(l, emptyList(), 7, 60))
        assertTrue("others the next time", some(l, emptyList(), 8, 60).count { it in a } < 25)
        assertTrue("from everywhere", a.count { it.id < 250 } in 15..45)
        // the ones on screen stay when others are added or one is deleted
        val on = a.subList(10, 14).map { it.id }
        val b = some(l + item(1000), on, 7, 60)
        assertEquals(on, b.take(4).map { it.id }); assertEquals(60, b.toSet().size)
        assertEquals(on - on[1], some(l.filter { it.id != on[1] }, on, 7, 60).take(3).map { it.id })
        assertEquals(3, some(l.take(3), emptyList(), 7, 60).size)
        // and the strip doesn't move when it gets the new ones
        val s = StripState(28f)
        s.widths = Widths(384f, 8f, 216f, 40f)
        s.set(a); s.pos = 10.4
        val was = s.seen()
        s.set(some(l + item(1000), was, 7, 60))
        assertEquals(was, s.seen()); assertEquals(.4, s.pos - kotlin.math.floor(s.pos), 1e-6)
    }
}
