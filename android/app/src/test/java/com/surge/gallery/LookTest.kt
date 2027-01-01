package com.surge.gallery

import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.surge.gallery.data.Item
import com.surge.gallery.data.Library
import com.surge.gallery.data.isMotionName
import com.surge.gallery.ui.GalleryTheme
import com.surge.gallery.ui.Screen
import java.io.File
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.launch
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The pictures take long, so three classes share them and run at the same time. */
class LookTest : Looks()
class LookTestB : Looks()
class LookTestC : Looks()

/** Stands in for the player of the videos in a grid: remembers what it was asked for, and plays nothing. */
class Dud(private val works: Boolean = false) : com.surge.gallery.image.Film {
    val said = ArrayList<String>()
    override var shown by androidx.compose.runtime.mutableStateOf(false)
    override var failed by androidx.compose.runtime.mutableStateOf(false)
    override val aspect = 0f
    override fun start(item: Item) { said += "start ${item.id}"; shown = works; failed = !works }
    override fun stop() { said += "stop"; shown = false }
    override fun surface(s: android.view.Surface?) = Unit
    override fun release() { said += "release" }
}

// the slowest first, so that everybody gets one of them
private val slow = listOf("updatesLight", "updatesDark", "updatesLarge", "backupLight", "backupLarge", "townsLight", "townsDark", "none", "placesLight", "placesDark", "inPrivate", "people", "home", "messageOverPhoto", "friendsLarge", "friendsWide", "settings", "albums", "blocks", "others", "covers")

class Shared(c: Class<*>) : RobolectricTestRunner(c) {
    override fun computeTestMethods(): MutableList<org.junit.runners.model.FrameworkMethod> = super.computeTestMethods().filter { t ->
        (slow.indexOf(t.name).takeIf { it >= 0 } ?: (t.name.hashCode() and 0xFFFF)) % 3 == "tBC".indexOf(testClass.name.last())
    }.toMutableList()
}

/** Draws the real screens with test photos into build/look, to look at them. Only runs when the photos are there. */
@RunWith(Shared::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w412dp-h915dp-xhdpi")
abstract class Looks {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = File("build/look").apply { mkdirs() }
    private val src = File(System.getenv("GALLERY_PHOTOS") ?: "/none")

    /** The drawing library sets itself up on first use, and stops everything if a background job gets there first. */
    @org.junit.Before fun warmUp() { Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(java.nio.IntBuffer.allocate(1)); com.surge.gallery.image.Film.make = { _, _ -> Dud() }; com.surge.gallery.image.Eyes.make = { _, _ -> Known.drawn(File(src.parentFile, "crowd")) }; rule.activity.deleteDatabase("people.db") }

    /** The drawn people instead of the test photos of the camera. */
    private var crowd = false
    /** The drawn landscapes, newer than everything else. */
    private var trip = false
    private fun items(): List<Item> {
        var id = 100L
        val drawn = (if (trip) File(src.parentFile, "scenes").listFiles().orEmpty().sorted() else emptyList()) + File(src.parentFile, "crowd").listFiles().orEmpty().filter { crowd && it.extension == "jpg" }.sorted()
        return (src.walkTopDown().filter { it.isFile && !(crowd && it.parentFile!!.name == "Camera") } + drawn).map { f ->
            val video = f.extension == "mp4"
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            if (!video) android.graphics.BitmapFactory.decodeFile(f.path, o)
            val t = if (f in drawn) 1_790_000_000_000 - drawn.indexOf(f) * 60_000_000L else f.lastModified()
            Item(id++, f.path, "/storage/emulated/0/" + if (f in drawn) "DCIM/Camera" else f.parentFile!!.relativeTo(src).path, t, t, f.length(), if (video) 640 else o.outWidth, if (video) 360 else o.outHeight, if (video) 8000 else 0,
                if (video) "video/mp4" else if (f.extension == "gif") "image/gif" else if (f.extension == "png") "image/png" else "image/jpeg", video, id % 9 == 0L, day = Library.dayOf(t, ZoneId.of("UTC")))
        }.sortedByDescending { it.date }.toList()
    }

    private fun settle(n: Int = 14) { repeat(n) { Thread.sleep(50); org.robolectric.shadows.ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS); rule.mainClock.advanceTimeBy(50); rule.waitForIdle() } }

    private fun shot(name: String, wait: Int = 14) {
        // nothing is drawn, and so no picture is asked for, before the first look
        repeat(2) { settle(wait / 2); rule.onAllNodes(androidx.compose.ui.test.isRoot()).let { r -> repeat(r.fetchSemanticsNodes().size) { i -> r[i].captureToImage() } } }
        settle(4)
        // dialogs and sheets are windows of their own, so the whole screen is taken
        val roots = rule.onAllNodes(androidx.compose.ui.test.isRoot())
        val n = roots.fetchSemanticsNodes().size
        val all = (0 until n).map { roots[it].captureToImage().asAndroidBitmap() }
        val b = Bitmap.createBitmap(all[0].width, all[0].height, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b)
        all.forEachIndexed { i, x ->
            if (i > 0) c.drawColor(0x66000000)
            c.drawBitmap(x, (b.width - x.width) / 2f, if (x.height < b.height * .55f && i > 0) (b.height - x.height) / 2f else (b.height - x.height).toFloat(), null)
        }
        File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private lateinit var m: Model
    private fun ui(f: () -> Unit) = rule.runOnUiThread(f)

    private fun start(theme: String = "light", colors: String = "sea", more: () -> Unit = {}) {
        m = Model(rule.activity.application)
        val l = Library(items(), items().take(4).map { it.copy(id = it.id + 5000, expires = System.currentTimeMillis() + it.id % 9 * 86400000) })
        ui {
            Model::class.java.getDeclaredMethod("setLib", Library::class.java).apply { isAccessible = true }.invoke(m, l)
            m.change { it.withAll(l.albums.keys.toList()).copy(tips = setOf("pinch", "drag"), theme = theme, colors = colors, autoPlay = false) }
            more()
            m.info.learn(m.scope, l.items, l.items)
            rule.activity.enableEdgeToEdge()
            rule.activity.setContent { androidx.compose.runtime.key(m) { GalleryTheme(m.prefs) { Screen(m) } } }
        }
    }
    private fun album(end: String) = m.lib!!.albums.keys.first { it.endsWith(end) }

    /** Pages for the four tabs; [level] is the step of the pinch. */
    private fun tab(i: Int, theme: String, colors: String, f: () -> Unit = {}) { start(theme, colors, f); ui { m.tab = i } }
    private fun dots(label: String) { rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(label))[0].performClick() }

    /** Looks for the drawn people until everybody is found. */
    private fun meet() {
        ui { m.people.free = { true }; m.learn() }
        val end = System.currentTimeMillis() + 40_000
        while (!m.people.asked || m.persons.isEmpty()) { check(System.currentTimeMillis() < end) { "nobody found" }; settle(1) }
    }

    @Test fun home() {
        if (!src.exists()) return
        crowd = true
        start()
        // nobody was looked for yet
        shot("h0", 40)
        meet()
        val (a, b, c) = m.persons
        ui { m.call(a, "Ana", "Silva"); m.call(b, "Ben", ""); m.call(c, "Cleo", "Wickramasinghe") }
        shot("h1", 60)
        ui { m.change { it.copy(homeFrom = "*") } }
        settle(20)
        ui { m.change { it.copy(theme = "dark", colors = "leaf") } }
        rule.activity.let { x -> ui { x.setContent { GalleryTheme(m.prefs) { Screen(m) } } } }
        shot("h2", 60)
    }

    /** A few made-up contacts. */
    private fun contacts() {
        val now = java.time.LocalDate.now()
        com.surge.gallery.data.Contacts.allowed = { true }
        com.surge.gallery.data.Contacts.all = { listOf(
            com.surge.gallery.data.Contact("c/1", "Ana", "Silva", "077 123 4567"), com.surge.gallery.data.Contact("c/2", "Anil", "Perera", "071 555 0101"), com.surge.gallery.data.Contact("c/3", "Dr. Anaya", "Fernando", "+94 11 555 0199"),
            com.surge.gallery.data.Contact("c/4", "Ben", "", "070 555 0123"), com.surge.gallery.data.Contact("c/5", "Hannah", "Jayasuriya", null)
        ) }
        com.surge.gallery.data.Contacts.card = { _, c ->
            com.surge.gallery.data.Card(c, listOf(com.surge.gallery.data.Card.Number("077 123 4567", "Mobile"), com.surge.gallery.data.Card.Number("011 555 0142", "Home")).take(if (c == "c/1") 2 else 1), if (c == "c/4") com.surge.gallery.data.Birthday(1994, now.monthValue, now.dayOfMonth) else com.surge.gallery.data.Birthday(1996, 5, 14))
        }
    }

    /** The phone's own list of photos, as far as Gallery asks for it. */
    private fun phone(all: List<Item>) {
        val media = object : android.content.ContentProvider() {
            override fun onCreate() = true
            override fun query(u: android.net.Uri, c: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
            override fun query(u: android.net.Uri, c: Array<String>?, b: android.os.Bundle?, s: android.os.CancellationSignal?): android.database.Cursor? {
                if (c == null || "datetaken" !in c) return null
                val n = b!!.getInt(android.content.ContentResolver.QUERY_ARG_LIMIT, 0)
                // a real phone takes its time for the whole list
                if (n == 0) Thread.sleep(400)
                return android.database.MatrixCursor(c).apply { all.sortedByDescending { it.modified }.take(if (n > 0) n else all.size).forEach { addRow(arrayOf<Any?>(it.id, it.dir + "/" + it.path.substringAfterLast('/'), it.date, it.modified / 1000, it.size, it.w, it.h, it.dur, it.mime, if (it.video) 3 else 1, if (it.fav) 1 else 0, 0, 0, 0L)) } }
            }
            override fun getType(u: android.net.Uri) = null
            override fun insert(u: android.net.Uri, v: android.content.ContentValues?) = null
            override fun delete(u: android.net.Uri, s: String?, a: Array<String>?) = 0
            override fun update(u: android.net.Uri, v: android.content.ContentValues?, s: String?, a: Array<String>?) = 0
        }
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("media", media)
    }

    private fun opens(tab: Int) {
        if (!src.exists()) return
        crowd = true; trip = true
        // the maps are kept in files, and the next start finds them there
        val maps = java.util.Collections.synchronizedSet(HashSet<com.surge.gallery.image.Shot>())
        com.surge.gallery.image.Maps.fake = { s -> maps += s; Bitmap.createBitmap((s.w * s.density).toInt(), (s.h * s.density).toInt(), Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF88AACC.toInt()) } }
        try {
            // the first time: everything is looked at. The files are read at their places here, so the albums are the folders where they really are
            start()
            val all = m.lib!!.items.map { it.copy(modified = it.modified / 1000 * 1000, dir = File(it.path).parent!!) }.sortedWith(compareByDescending<Item> { it.date }.thenByDescending { it.id })
            ui {
                Model::class.java.getDeclaredMethod("setLib", Library::class.java).apply { isAccessible = true }.invoke(m, Library(all, emptyList()))
                m.change { it.withAll(all.map { it.dir }.distinct()).copy(start = tab, homeFrom = "*") }
            }
            meet(); ui { m.call(m.persons[0], "Ana", "Silva") }
            all.filterIndexed { i, _ -> i % 7 == 0 }.let { l -> var n = 0; ui { m.scope.launch { for (i in l) { m.info.setPlace(i.id, if (n++ % 3 == 0) doubleArrayOf(6.9271, 79.8612) else doubleArrayOf(48.8566, 2.3522)) } } } }
            settle(40)
            kotlinx.coroutines.runBlocking { Library.keep(rule.activity, Library(all, emptyList())) }
            phone(all)
            // the tab was looked at, so its maps are there
            ui { m.tab = tab }
            var turns = 0
            while (tab == 3 && maps.none { it.words } || tab == 0 && maps.none { !it.words }) { check(turns++ < 60) { "no map was made" }; settle(4) }
            settle(20)
            ui { rule.activity.setContent { } }; settle(4)
            for (s in maps.toList()) com.surge.gallery.image.Maps.run { val b = fake!!(s)!!; file(rule.activity, s).apply { parentFile!!.mkdirs() }.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            // the card on the More tab would load the real maps after a while, which can't run here; the cards on Home are maps only with this turned on
            ui { m.change { it.copy(online = tab == 0) } }; settle(2)
            com.surge.gallery.image.Maps.fake = null
            // and the next time, one picture after the other
            rule.mainClock.autoAdvance = false
            val n = Model(rule.activity.application)
            rule.activity.runOnUiThread { n.allowed = true; n.curtain = true; n.start(); rule.activity.setContent { GalleryTheme(n.prefs) { Screen(n) } } }
            fun look() = rule.onRoot().captureToImage().asAndroidBitmap()
            val bad = listOf("Nothing yet", "Nobody yet", "No pictures yet", "Faces are found")
            fun check(at: String) = bad.forEach { b -> assertTrue("$b $at", rule.onAllNodes(androidx.compose.ui.test.hasText(b, substring = true)).fetchSemanticsNodes().isEmpty()) }
            fun frame() { org.robolectric.shadows.ShadowLooper.idleMainLooper(16, java.util.concurrent.TimeUnit.MILLISECONDS); rule.mainClock.advanceTimeByFrame(); Thread.sleep(12) }
            val t = System.currentTimeMillis()
            var i = 0
            while (!n.settled) {
                check(i++ < 400) { "never complete: lib ${n.lib != null}, towns ${n.towns?.size}, met ${n.met}, ${n.persons.size} people, strip ${n.picked?.size}" }
                frame(); check("at $i"); look()
                assertTrue("with a list that isn't complete", n.lib.let { it == null || it.items.size == all.size })
            }
            val ms = System.currentTimeMillis() - t
            repeat(2) { frame() }
            val first = look()
            first.compress(Bitmap.CompressFormat.PNG, 100, File(out, "op$tab.png").outputStream())
            repeat(3) { repeat(50) { frame() }; look(); check("later") }
            val last = look()
            last.compress(Bitmap.CompressFormat.PNG, 100, File(out, "op${tab}z.png").outputStream())
            if (tab == 0 || tab == 3) { var blue = 0; for (y in 0 until first.height step 3) for (x in 0 until first.width step 3) if (first.getPixel(x, y) == 0xFF88AACC.toInt()) blue++; assertTrue("no maps", blue * 9f / (first.width * first.height) > .03f) }
            var off = 0; for (y in 0 until first.height step 3) for (x in 0 until first.width step 3) { val a = first.getPixel(x, y); val b = last.getPixel(x, y); if (listOf(0, 8, 16).any { kotlin.math.abs((a shr it and 255) - (b shr it and 255)) > 12 }) off++ }
            val part = off * 9f / (first.width * first.height)
            println("OPENS $tab after $i looks and $ms ms, ${all.size} photos, ${n.persons.size} people, ${n.towns?.size} towns, changed later: $part")
            assertTrue("$part of the page changed after it was shown", part < .002f)
        } finally { com.surge.gallery.image.Maps.fake = null; rule.mainClock.autoAdvance = true }
    }
    @Test fun opensHome() = opens(0)
    @Test fun opensPhotos() = opens(1)
    @Test fun opensAlbums() = opens(2)
    @Test fun opensMore() = opens(3)

    /** The question on somebody's page. */
    @Test fun maybe() {
        if (!src.exists()) return
        crowd = true
        val dir = File(src.parentFile, "crowd")
        val all = org.json.JSONObject(File(dir, "faces.json").readText())
        val who = HashMap<String, Int>().also { n -> all.keys().forEach { k -> val l = all.getJSONArray(k); for (i in 0 until l.length()) n.merge(l.getJSONArray(i).getString(0), 1, Int::plus) } }.maxBy { it.value }.key
        val its = all.keys().asSequence().filter { k -> val l = all.getJSONArray(k); (0 until l.length()).any { l.getJSONArray(it).getString(0) == who } }.sorted().toList()
        com.surge.gallery.image.Eyes.make = { _, _ -> Known.drawn(dir, who) { it in its.takeLast(4) } }
        start()
        ui { m.tab = 0 }
        meet()
        val a = m.persons[1]
        ui { m.call(a, "Ana", "Silva") }; settle(30)
        ask(); ui { m.open(com.surge.gallery.ui.Page.Someone(m, a.id)) }; settle(30); Thread.sleep(300)
        shot("e5", 50)
        ui { m.change { it.copy(theme = "dark") } }
        shot("e5d", 50)
        rule.onNodeWithText("Yes").performClick(); settle(20); Thread.sleep(400); shot("e5y", 40)
    }

    @Test fun people() {
        if (!src.exists()) return
        crowd = true
        contacts()
        start()
        ui { m.tab = 0 }
        meet()
        val (a, b, c) = m.persons
        ui { m.call(b, "Ben", "", "c/4"); m.call(c, "Cleo", "Wickramasinghe") }
        settle(20)
        shot("e0", 50)
        rule.onNodeWithContentDescription("Cleo Wickramasinghe").performTouchInput { down(center); advanceEventTime(700); move(); up() }
        shot("e01", 16)
        ui { m.menu = null; m.open(com.surge.gallery.ui.Page.Everybody()) }
        shot("e1", 50)
        ui { (m.pages.last() as com.surge.gallery.ui.Page.Everybody).picked = m.persons.drop(3).take(2).map { it.id }.toSet() }
        shot("e11", 30)
        rule.onNodeWithText("Remove").performClick(); settle(20)
        assertTrue(m.removed.size == 2 && !m.canGoBack.not())
        ui { m.open(com.surge.gallery.ui.Page.Removed()) }
        shot("e12", 30)
        ui { m.pages.clear(); m.note = null; m.open(com.surge.gallery.ui.Page.Someone(m, a.id)) }
        shot("e2", 50)
        // a blinking cursor never lets a test without a phone come to rest
        rule.mainClock.autoAdvance = false
        fun frames(n: Int) = repeat(n) { Thread.sleep(20); org.robolectric.shadows.ShadowLooper.idleMainLooper(); rule.mainClock.advanceTimeBy(50) }
        rule.onNodeWithText("Add name").performClick(); frames(20)
        rule.onNodeWithText("First name").performTextInput("an"); frames(30)
        rule.onRoot().captureToImage().asAndroidBitmap().let { x -> File(out, "e3.png").outputStream().use { x.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        rule.onNodeWithText("Ana Silva").performClick(); frames(20)
        rule.mainClock.autoAdvance = true
        settle(20)
        assertTrue(m.person(a.id)!!.run { name == "Ana Silva" && link == "c/1" } && m.cards[a.id]!!.numbers.size == 2)
        shot("e21", 40)
        dots("More options"); shot("e22", 16)
        ui { m.menu = null }
        rule.onNodeWithContentDescription("Call").performClick(); shot("e23", 16)
        ui { m.menu = null; m.pages.clear(); m.note = null; m.open(com.surge.gallery.ui.Page.Someone(m, b.id)) }
        shot("e24", 40)
        ui { m.pages.clear(); m.open(com.surge.gallery.ui.Page.Someone(m, c.id)) }
        shot("e25", 40)
        ui { m.pages.clear(); m.call(m.person(b.id)!!, "Ana", "Silva") }
        shot("e4", 16)
        ui { m.sheet = null; m.open(com.surge.gallery.ui.Page.Someone(m, a.id)); val p = m.pages.last() as com.surge.gallery.ui.Page.Someone; m.sel = com.surge.gallery.ui.Selection(com.surge.gallery.ui.Kind.PHOTO, p.grid, setOf(m.person(a.id)!!.ids[1])) }
        settle(10)
        rule.onNodeWithText("More").performClick()
        shot("e5", 16)
        ui { m.menu = null; m.sel = null; m.open(com.surge.gallery.ui.Page.FaceFrom(m, a.id)) }
        shot("e6", 40)
        val group = m.person(a.id)!!.ids.first { id -> m.people.crowd.count { id in it.photos } > 2 }
        ui { m.open(com.surge.gallery.ui.Page.Crop("", m.lib!!.byId[group]!!, person = a.id, spot = m.people.spot(a.id, group))) }
        shot("e7", 40)
        rule.onNodeWithText("Set cover").performClick()
        settle(40)
        assertTrue(m.person(a.id)!!.cut != null)
        shot("e8", 30)
        // the names at the faces of open photos; the two who were removed are back
        ui { m.removed.forEach { m.bringBack(it) } }
        settle(10)
        ui { m.pages.clear(); m.tab = 1; m.change { it.copy(theme = "dark") }; m.viewer = com.surge.gallery.ui.ViewerState(m, { m.photos }, group, null) }
        settle(40)
        shot("n0", 20)
        rule.onNodeWithContentDescription("Show names").performClick()
        shot("n1", 30)
        ui { m.viewer!!.run { zoom = 2.2f; chrome = false } }
        shot("n2", 20)
        ui { m.viewer!!.run { zoom = 1f; chrome = true }; }
        val alone = m.person(a.id)!!.ids.first { id -> m.people.crowd.count { id in it.photos } == 1 }
        ui { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.photos }, alone, null).apply { names = true } }
        settle(40); shot("n3", 30)
        ui { m.viewer = null; m.pages.clear(); m.open(com.surge.gallery.ui.Page.From()) }
        shot("e9", 30)
    }

    /** Somebody's page on a small phone with large text, on its side, and in the dark; and the names in a photo full of people. */
    private fun friends(n: String, theme: String) {
        if (!src.exists()) return
        crowd = true
        contacts()
        start(theme)
        ui { m.tab = 0 }
        meet()
        val (a, b, c) = m.persons
        ui { m.call(a, "Ana", "Silva", "c/1"); m.call(b, "Ben", ""); m.call(c, "Anna Maria", "de Silva Wickramasinghe", "c/4") }
        settle(20)
        shot(n + "0", 30)
        for ((i, p) in listOf(a, b, c, m.persons[4]).withIndex()) { ui { m.pages.clear(); m.note = null; m.open(com.surge.gallery.ui.Page.Someone(m, p.id)) }; shot(n + (i + 1), 30) }
        // the photo with the most people, the first two of them without a name
        val full = m.photos.maxBy { i -> m.people.crowd.count { i.id in it.photos } }.id
        ui { m.pages.clear(); m.tab = 1; m.viewer = com.surge.gallery.ui.ViewerState(m, { m.photos }, full, null).apply { names = true } }
        settle(40)
        shot(n + "5", 30)
        val some = m.photos.last { i -> m.people.crowd.count { i.id in it.photos } == 3 && m.persons[4].id in m.people.crowd.filter { x -> i.id in x.photos }.map { it.id } }.id
        ui { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.photos }, some, null).apply { names = true } }
        settle(40)
        shot(n + "6", 30)
    }
    @Test @Config(qualifiers = "w360dp-h740dp-xhdpi", fontScale = 1.3f) fun friendsLarge() = friends("p", "light")
    @Test @Config(qualifiers = "w800dp-h412dp-land-xhdpi") fun friendsWide() = friends("r", "dark")

    @Test fun pictures() {
        if (!src.exists()) return
        tab(1, "light", "sea")
        shot("p1", 60)
        ui { m.viewer = null; m.change { it.copy(photoLevel = 2) } }
        rule.onRoot().performTouchInput { down(Offset(200f, 700f)); advanceEventTime(600); move(); up() }
        shot("p2", 30)
        ui { m.change { it.copy(photoLevel = 1) } }
        // the arrows in the corner of a photo show it large; there it can be picked too
        rule.onRoot().performTouchInput { down(Offset(510f, 625f)); advanceEventTime(30); up() }
        shot("p3", 40)
        ui { m.viewer = null; m.sel = null }
        dots("Sort photos"); shot("p4", 16)
        ui { m.menu = null }
        rule.onRoot().performTouchInput { down(Offset(400f, 1300f)); for (i in 1..10) moveBy(Offset(0f, -60f), 16); advanceEventTime(300); up() }
        shot("p5", 30)
        ui { m.change { it.copy(photoSort = "name") } }
        shot("p6", 30)
    }

    /** Something like a map, so that the windows around it can be looked at without the internet. */
    private fun fakeMap() {
        com.surge.gallery.image.Maps.fake = { s ->
            val d = s.density
            Bitmap.createBitmap((s.w * d).toInt(), (s.h * d).toInt(), Bitmap.Config.ARGB_8888).also { b ->
                val c = android.graphics.Canvas(b); val p = android.graphics.Paint(1); val w = b.width.toFloat(); val h = b.height.toFloat()
                c.drawColor(s.paper.land)
                p.color = s.paper.green; c.drawCircle(w * .8f, h * .2f, h * .22f, p)
                p.color = s.paper.water; c.drawPath(android.graphics.Path().apply { moveTo(0f, 0f); lineTo(w * .3f, 0f); quadTo(w * .12f, h * .5f, w * .28f, h); lineTo(0f, h); close() }, p)
                p.style = android.graphics.Paint.Style.STROKE; p.strokeCap = android.graphics.Paint.Cap.ROUND
                fun road(k: Int, e: Int, t: Float, x0: Float, y0: Float, x1: Float, y1: Float) { p.strokeWidth = (t + 2) * d; p.color = e; c.drawLine(x0 * w, y0 * h, x1 * w, y1 * h, p); p.strokeWidth = t * d; p.color = k; c.drawLine(x0 * w, y0 * h, x1 * w, y1 * h, p) }
                for (i in 0..6) road(s.paper.road, s.paper.edge, 2f, .3f, i / 6f, 1.1f, i / 6f - .1f)
                for (i in 0..5) road(s.paper.road, s.paper.edge, 2f, .4f + i * .12f, -.1f, .35f + i * .13f, 1.1f)
                road(s.paper.main, s.paper.edge, 5f, .36f, -.1f, .5f, 1.1f)
                p.style = android.graphics.Paint.Style.FILL; p.color = s.paper.text; p.textSize = 14 * d; c.drawText("Galle", w * .55f, h * .42f, p)
                p.color = s.paper.soft; p.textSize = 11 * d; c.drawText("Unawatuna", w * .62f, h * .7f, p)
            }
        }
    }

    /** Details with their map, editing, choosing a place, and the photos on the map. */
    private fun places(theme: String, colors: String, n: String) {
        fakeMap()
        try {
            tab(1, theme, colors) { m.change { it.copy(photoLevel = 1) } }
            settle(40)
            val it = m.shown.first { i -> m.info.at(i.id) != null }
            ui { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.photos }, it.id, null) }
            settle(20)
            ui { m.viewer!!.ask = true }
            shot("m1$n", 40)
            rule.onNodeWithText("Edit").performClick()
            shot("m2$n", 30)
            ui { m.open(com.surge.gallery.ui.Page.Where(it.id, m.info.at(it.id))) }
            shot("m3$n", 40)
            if (n == "") {
                rule.onNodeWithText("Place, coordinates or plus code").performClick()
                shot("m31", 30)
                rule.onNode(androidx.compose.ui.test.hasSetTextAction() and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.isRoot()) and androidx.compose.ui.test.isFocused()).performTextInput("26F9+RQ Galle")
                shot("m32", 60)
            }
            ui { m.pages.clear(); m.viewer!!.edit = false }
            val none = m.shown.first { i -> m.info.at(i.id) == null && com.surge.gallery.image.Meta.can(i) }
            ui { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.photos }, none.id, null) }
            settle(20)
            ui { m.viewer!!.ask = true }
            shot("m4$n", 40)
            ui { m.viewer!!.edit = true }
            shot("m5$n", 20)
            // from a camera, but without a place
            val lost = m.shown.first { i -> i.path.contains("/IMG_") && m.info.knows(i.id) && m.info.at(i.id) == null }
            ui { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.photos }, lost.id, null) }
            settle(20)
            ui { m.viewer!!.ask = true }
            shot("m10$n", 40)
            val gif = m.shown.first { i -> i.gif }
            ui { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.photos }, gif.id, null) }
            settle(20)
            ui { m.viewer!!.ask = true }
            shot("m6$n", 40)
            ui { m.viewer!!.edit = true }
            shot("m7$n", 20)
            ui { m.viewer = null; m.tab = 3 }
            shot("m8$n", 60)
            ui { m.open(com.surge.gallery.ui.Page.Map()) }
            shot("m9$n", 60)
        } finally { com.surge.gallery.image.Maps.fake = null }
    }
    @Test fun placesLight() { if (src.exists()) places("light", "", "") }
    @Test fun placesDark() { if (src.exists()) places("dark", "sea", "d") }

    /** Choosing a cover: an album, a photo, and its part. */
    @Test fun covers() {
        if (!src.exists()) return
        tab(2, "light", "") { m.change { it.grouped(listOf(album("Paris"), album("Cities")), "g", "Trips").copy(albumLevel = 1) } }
        val dir = album("India")
        ui { m.open(com.surge.gallery.ui.Page.Cover(dir)) }
        shot("k1", 40)
        ui { m.open(com.surge.gallery.ui.Page.CoverFrom(m, dir, album("Paris"))) }
        shot("k2", 40)
        val it = m.album(album("Paris"))[1]
        ui { m.open(com.surge.gallery.ui.Page.Crop(dir, it)) }
        shot("k3", 40)
        rule.onRoot().performTouchInput { down(0, Offset(300f, 800f)); down(1, Offset(500f, 900f)); for (i in 1..8) { updatePointerBy(0, Offset(-12f, -12f)); updatePointerBy(1, Offset(12f, 12f)); move() } }
        shot("k4", 10)
        rule.onRoot().performTouchInput { up(0); up(1) }
        settle(4)
        rule.onNodeWithText("Set album cover").performClick()
        shot("k5", 60)
        assertTrue(m.pages.isEmpty() && m.prefs.covers[dir] == it.id && m.cover(dir)!!.path.endsWith(m.prefs.cuts[dir]!!))
        // two albums next to each other are picked
        rule.onRoot().performTouchInput { down(Offset(120f, 300f)); advanceEventTime(700); move(); up() }
        settle(10)
        rule.onRoot().performTouchInput { down(Offset(400f, 300f)); advanceEventTime(30); up() }
        shot("k6", 24)
    }

    /** The blocks of a day with their round corners, at every step of the pinch. */
    @Test fun blocks() {
        if (!src.exists()) return
        for (l in 0..4) { tab(1, if (l % 2 == 0) "light" else "dark", "sea") { m.change { it.copy(photoLevel = l) } }; shot("g$l", 50) }
        start("light", "sea"); ui { m.open(com.surge.gallery.ui.Page.Album(m, m.lib!!.albums.keys.first { it.endsWith("India") || it.endsWith("Trip to Ella") })) }
        shot("g5", 40)
        rule.onAllNodes(androidx.compose.ui.test.hasContentDescription("Sort photos")).let { it[it.fetchSemanticsNodes().lastIndex].performClick() }; shot("g6", 16)
        ui { m.menu = null; (m.pages.last() as com.surge.gallery.ui.Page.Album).sort("name") }; shot("g7", 40)
    }

    @Test fun albums() {
        if (!src.exists()) return
        tab(2, "light", "orchid") {
            m.change { it.grouped(listOf(album("Paris"), album("India"), album("Cities"), album("Recipes")), "g", "Trips").copy(locked = setOf(album("Recipes"), album("Paris"))) }
            m.change { p -> val rest = p.order.mapNotNull { it.album }.filter { !it.endsWith("Camera") }.take(4); p.grouped(rest, "h", "Ishie").let { it.copy(locked = it.locked + rest) } }
        }
        shot("a1", 50)
        dots("More options"); shot("a2", 16)
        ui { m.menu = null }
        dots("Sort albums"); shot("a21", 16)
        ui { m.back(); m.change { it.copy(theme = "dark") } }
        ui { rule.activity.setContent { GalleryTheme(m.prefs) { Screen(m) } } }
        shot("a3", 40)
        rule.onRoot().performTouchInput { down(Offset(150f, 300f)); advanceEventTime(700); move(); up() }
        shot("a4", 24)
        rule.onNodeWithText("More").performClick(); shot("a5", 16)
        ui { m.menu = null; m.sel = null; m.open(com.surge.gallery.ui.Page.Group(m, "g")) }
        shot("a6", 24)
        ui { m.back(); m.open(com.surge.gallery.ui.Page.Album(m, album("India"))) }
        shot("a7", 30)
        dots("Album options"); shot("a8", 16)
        ui { m.menu = null; m.open(com.surge.gallery.ui.Page.Hide()) }
        shot("a9", 30)
    }

    @Test fun albumList() {
        if (!src.exists()) return
        tab(2, "light", "") { m.change { it.grouped(listOf(album("Paris"), album("India"), album("Cities")), "g", "Trips").copy(albumLevel = 0) } }
        shot("b1", 50)
        ui { m.tab = 3 }
        shot("b2", 30)
    }

    /** A sticker and a drawing with nothing behind them. */
    private fun clear(): List<com.surge.gallery.data.Item> {
        val png = File(out, "sticker.png")
        val b = Bitmap.createBitmap(900, 1100, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(b).apply {
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            p.color = 0xFFF2A33A.toInt(); drawCircle(450f, 470f, 330f, p)
            p.color = 0xFF2B2B30.toInt(); drawCircle(340f, 400f, 42f, p); drawCircle(560f, 400f, 42f, p)
            p.style = android.graphics.Paint.Style.STROKE; p.strokeWidth = 34f; p.strokeCap = android.graphics.Paint.Cap.ROUND; drawArc(290f, 380f, 610f, 660f, 25f, 130f, false, p)
            p.style = android.graphics.Paint.Style.FILL; p.color = 0x8033A0C0.toInt(); drawRoundRect(150f, 860f, 750f, 1010f, 75f, 75f, p)
        }
        png.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val svg = File(out, "house.svg")
        svg.writeText("""<?xml version="1.0"?><!DOCTYPE svg [<!ENTITY blue "#2A7FD4">]><svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 120 90"><defs><linearGradient id="g" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="&blue;"/><stop offset="1" stop-color="#7CC4F5"/></linearGradient></defs>
            <circle cx="98" cy="18" r="10" fill="#F6B93B"/><path d="M20 45 L60 12 L100 45 Z" fill="#D9483B"/><rect x="28" y="45" width="64" height="38" rx="3" fill="url(#g)"/><rect x="54" y="58" width="14" height="25" fill="#fff"/><g stroke="#333" stroke-width="2" fill="none"><path d="M8 84 H112"/></g></svg>""")
        val now = System.currentTimeMillis()
        return listOf(
            Item(9001, png.path, "/storage/emulated/0/Download", now, png.lastModified(), png.length(), 900, 1100, 0, "image/png", false, false, day = Library.dayOf(now, ZoneId.of("UTC"))),
            Item(9002, svg.path, "/storage/emulated/0/Download", now - 1000, svg.lastModified(), svg.length(), 0, 0, 0, "image/svg+xml", false, false, day = Library.dayOf(now, ZoneId.of("UTC")))
        )
    }

    /** Pictures without a background have the color of Gallery behind them everywhere, and the grid while they are dragged away. */
    @Test fun seeThrough() {
        if (!src.exists()) return
        start()
        val all = clear() + m.lib!!.items
        ui { Model::class.java.getDeclaredMethod("setLib", Library::class.java).apply { isAccessible = true }.invoke(m, Library(all, emptyList())); m.tab = 1 }
        for ((k, th) in listOf("light", "dark").withIndex()) {
            ui { m.change { it.copy(theme = th) } }
            shot("w${k}g", 40)
            for ((n, id) in listOf("p" to 9001L, "s" to 9002L)) {
                rule.onRoot().let { }; ui { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.shown }, id, null) }; settle(40)
                shot("w$k$n", 20)
                ui { m.viewer!!.chrome = false }; shot("w$k${n}b", 16)
                // black behind what is see-through as well
                rule.onRoot().captureToImage().asAndroidBitmap().let { b -> assertTrue(b.getPixel(6, 120) == android.graphics.Color.BLACK && b.getPixel(6, 460) == android.graphics.Color.BLACK) }
                ui { m.viewer!!.chrome = true }; settle(10)
                rule.onRoot().performTouchInput { down(0, Offset(300f, 700f)); for (i in 1..8) { moveBy(0, Offset(4f, 30f)) }; down(1, Offset(120f, 700f)); for (i in 1..12) { updatePointerBy(0, Offset(-5f, 10f)); updatePointerBy(1, Offset(8f, -3f)); move() } }
                shot("w$k${n}d", 16)
                rule.onRoot().performTouchInput { up(1); up(0) }; settle(40)
                assertTrue(m.viewer == null)
            }
        }
    }

    /** The next visit to somebody's page comes with a question. */
    private fun ask() = rule.activity.getSharedPreferences("quiz", 0).edit().clear().putInt("left", 0).commit()

    /** A photo hangs loose above the grid, turned by two fingers. */
    @Test fun turned() {
        if (!src.exists()) return
        start()
        ui { m.tab = 1 }
        for ((k, th) in listOf("light", "dark").withIndex()) {
            ui { m.change { it.copy(theme = th) } }; settle(30)
            rule.onRoot().performTouchInput { down(Offset(330f, 600f)); advanceEventTime(30); up() }; settle(50)
            rule.onRoot().performTouchInput { down(0, Offset(310f, 444f)); for (i in 1..8) { moveBy(0, Offset(0f, 12f)) }; down(1, Offset(110f, 480f)) }
            shot("u${k}a", 10)
            // around their middle by some forty degrees, and closer together
            rule.onRoot().performTouchInput { for (i in 1..16) {
                val t = i / 16f; val a = Math.toRadians(16.7 - 38 * t); val far = 104 - 30 * t; val c = Offset(210f + 6 * t, 510f - 40 * t); val o = Offset(far * kotlin.math.cos(a).toFloat(), far * kotlin.math.sin(a).toFloat())
                updatePointerTo(0, c + o); updatePointerTo(1, c - o); move()
            } }
            shot("u${k}b", 10)
            rule.onRoot().performTouchInput { up(1); up(0) }; settle(40)
            assertTrue(m.viewer == null)
        }
    }

    /** The covers that Gallery brings along, large and small, and where they are chosen. */
    @Test fun arts() {
        if (!src.exists()) return
        val names = listOf("DCIM/Camera", "Pictures/Screenshots", "Download").flatMap { d -> com.surge.gallery.ui.Arts.of(d).map { it.first } }
        assertTrue(names.size == 9)
        start()
        for ((k, look) in listOf("light" to "", "dark" to "", "light" to "leaf", "dark" to "sea").withIndex()) {
            ui { m.change { it.copy(theme = look.first, colors = look.second) }; rule.activity.setContent { GalleryTheme(m.prefs) { androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.fillMaxSize().padding(16.dp), androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
                for (r in names.chunked(3)) androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) { for (n in r) com.surge.gallery.ui.Art(n, 24.dp, androidx.compose.ui.Modifier.size(120.dp)) }
                androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(5.dp)) { for (n in names) com.surge.gallery.ui.Art(n, 9.dp, androidx.compose.ui.Modifier.size(37.dp)) }
            } } } }
            shot("ar$k", 8)
        }
        val shots = album("Paris").replace("Paris", "Screenshots")
        val l = m.lib!!
        ui {
            Model::class.java.getDeclaredMethod("setLib", Library::class.java).apply { isAccessible = true }.invoke(m, Library(l.items.map { if (it.dir == album("Paris")) it.copy(dir = shots) else it }, emptyList()))
            m.change { it.withAll(m.lib!!.albums.keys.toList()).copy(theme = "light", colors = "", albumLevel = 1) }; m.tab = 2
            rule.activity.setContent { GalleryTheme(m.prefs) { Screen(m) } }
            m.open(com.surge.gallery.ui.Page.Cover(shots))
        }
        shot("ar5", 40)
        rule.onNodeWithContentDescription("Stack of screens").performClick(); settle(30)
        assertTrue(m.pages.isEmpty() && m.shelf.art(shots) == "shot-cards")
        shot("ar6", 30)
        ui { m.note = null; m.change { it.copy(theme = "dark") }; m.open(com.surge.gallery.ui.Page.Cover(shots)) }
        shot("ar7", 40)
        rule.onNodeWithText("Remove").performClick(); settle(30)
        assertTrue(m.shelf.art(shots) == null && m.prefs.arts.isEmpty())
        // all three of them among the other albums
        ui {
            m.note = null; m.pages.clear()
            m.change { it.copy(arts = mapOf(album("Camera") to "camera-lens", shots to "shot-cards", album("Download") to "down-folder")) }
        }
        shot("ar8", 30)
    }

    /** What plays a video floats above a footer that is as high as for a photo. */
    @Test fun overAVideo() {
        if (!src.exists()) return
        start()
        val list = m.shown.filter { !it.video && it.w > 0 }
        val tall = list.minBy { kotlin.math.abs(it.w.toFloat() / it.h - .5625f) }; val wide = list.maxBy { it.w.toFloat() / it.h }
        // photos that are called videos once they are on screen, as there is nothing here that could show a real one
        val plain = m.lib!!
        fun films(on: Boolean) = Model::class.java.getDeclaredMethod("setLib", com.surge.gallery.data.Library::class.java).apply { isAccessible = true }
            .invoke(m, if (!on) plain else com.surge.gallery.data.Library(plain.items.map { if (it.id == tall.id || it.id == wide.id) it.copy(video = true, mime = "video/mp4", dur = 84_000) else it }, emptyList()))
        ui { m.change { it.copy(autoPlay = false) } }
        for ((k, th) in listOf("light", "dark").withIndex()) {
            ui { m.change { it.copy(theme = th) } }
            for ((n, it) in listOf("t" to tall, "w" to wide)) {
                ui { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.shown }, it.id, null) }; settle(60)
                ui { films(true) }; settle(20)
                ui { val v = m.viewer!!; v.play = com.surge.gallery.image.Play(rule.activity, v.item!!, m.vault, null, true) { }.also { p -> p.toggle() } }; shot("y$k$n", 30); ui { m.viewer = null; films(false) }; settle(20)
            }
        }
    }

    /** Tall and wide photos between the header and the footer, in both themes: straight lines, and one color around them. */
    @Test fun aroundThePhoto() {
        if (!src.exists()) return
        start()
        val list = m.shown.filter { !it.video && it.w > 0 }
        val tall = list.minBy { kotlin.math.abs(it.w.toFloat() / it.h - .5625f) }; val wide = list.maxBy { it.w.toFloat() / it.h }
        for ((k, th) in listOf("light", "dark").withIndex()) {
            ui { m.change { it.copy(theme = th) } }
            for ((n, it) in listOf("t" to tall, "w" to wide)) { ui { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.shown }, it.id, null) }; shot("x$k$n", 50); ui { m.viewer = null }; settle(20) }
        }
    }

    @Test fun viewer() {
        if (!src.exists()) return
        start()
        val list = m.lib!!.items
        ui { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.shown }, list[3].id, null) }
        shot("v1", 50)
        dots("More options"); shot("v2", 16)
        fakeMap()
        try {
            ui { m.scope.launch { m.info.setPlace(list[3].id, doubleArrayOf(6.0300, 80.2200)) } }
            ui { m.menu = null; m.viewer!!.ask = true }
            shot("v3", 40)
        } finally { com.surge.gallery.image.Maps.fake = null }
        ui { m.viewer!!.edit = true }
        shot("v4", 24)
        ui { m.viewer!!.edit = false }
        shot("v5", 30)
        list.firstOrNull { it.video }?.let { ui { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.shown }, it.id, null) }; shot("v6", 40) }
        // the details lie over a photo of every shape
        for ((i, r) in listOf(.5f, .75f, 1.33f, 1.78f).withIndex()) {
            val it = list.filter { !it.video && it.w > 0 }.minBy { x -> kotlin.math.abs(x.w.toFloat() / x.h - r) }
            ui { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.shown }, it.id, null) }; settle(40); ui { m.viewer!!.ask = true }; shot("v7$i", 50)
        }
        // with the tools and without them, a photo that reaches under the bars and one that doesn't
        for ((i, r) in listOf(.46f, 1.6f).withIndex()) {
            val it = list.filter { !it.video && it.w > 0 }.minBy { x -> kotlin.math.abs(x.w.toFloat() / x.h - r) }
            ui { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.shown }, it.id, null) }; shot("v9$i", 50); ui { m.viewer!!.chrome = false }; shot("v9${i}b", 30)
        }
        ui { m.change { it.copy(theme = "dark") } }; ui { m.viewer!!.chrome = true }; shot("v9d", 40)
        val tall = list.filter { !it.video && it.w > 0 }.minBy { x -> kotlin.math.abs(x.w.toFloat() / x.h - .46f) }
        ui { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.shown }, tall.id, null) }; shot("v9e", 50)
        // half way to the next one
        ui { m.viewer!!.pos += .5f; m.viewer!!.still = false }; shot("v9f", 10)
    }

    @Test fun others() {
        if (!src.exists()) return
        start()
        ui { m.open(com.surge.gallery.ui.Page.Search()) }
        shot("o2", 30)
        ui { (m.pages.last() as com.surge.gallery.ui.Page.Search).text = "kandy" }
        shot("o3", 40)
        ui { m.back(); m.open(com.surge.gallery.ui.Page.Clean()) }
        shot("o4", 50)
        ui { m.back(); m.open(com.surge.gallery.ui.Page.Photos(m, "trash")) }
        shot("o5", 30)
        ui { m.back(); m.open(com.surge.gallery.ui.Page.Private(m)) }
        shot("o6", 24)
        ui { m.back(); m.sheet = com.surge.gallery.ui.Sheet.Move(m.lib!!.items.take(3), false) }
        shot("o7", 24)
        ui { m.sheet = null; m.tab = 1; m.say("3 items moved to Paris") { } }
        shot("o8", 24)
    }

    /** The icons of the bar on their way. */
    @Test fun moving() {
        for ((n, p) in listOf(com.surge.gallery.data.Prefs(theme = "light", colors = "sea"), com.surge.gallery.data.Prefs(theme = "dark", colors = "leaf")).withIndex()) {
            ui { rule.activity.setContent { GalleryTheme(p) { androidx.compose.material3.Surface(androidx.compose.ui.Modifier.fillMaxSize()) {
                androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(16.dp), androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    for (i in 0..3) androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                        com.surge.gallery.ui.TabStill(i, 1f, false)
                        for (t in 0..10) com.surge.gallery.ui.TabStill(i, t / 10f, true)
                    }
                }
            } } } }
            shot("z$n", 10)
        }
    }

    /** Private with albums of its own, and its PIN. */
    @Test fun inPrivate() {
        if (!src.exists()) return
        start()
        val l = m.lib!!.items.filter { x -> listOf("Paris", "India", "Cities", "Beaches", "Food").any { x.dir.endsWith(it) } }.map { it.copy(id = -it.id) }
        val dirs = l.map { it.dir }.distinct()
        ui {
            fun set(n: String, v: Any) = Model::class.java.declaredMethods.first { it.name.startsWith("set$n") }.apply { isAccessible = true }.invoke(m, v)
            set("VaultOpen", true); set("Hidden", l)
            m.safe.change { it.withAll(dirs).grouped(dirs.take(3), "g", "Holidays") }
            m.open(com.surge.gallery.ui.Page.Private(m))
        }
        shot("q1", 40)
        rule.onRoot().performTouchInput { down(Offset(150f, 300f)); advanceEventTime(700); move(); up() }
        shot("q2", 24)
        ui { m.sel = null; m.open(com.surge.gallery.ui.Page.Album(m, dirs[4], true)) }
        shot("q3", 30)
        rule.onRoot().performTouchInput { down(Offset(150f, 300f)); advanceEventTime(700); move(); up() }
        shot("q31", 24)
        ui { m.sel = null }
        dots("Album options"); shot("q32", 16)
        ui { m.menu = null; m.open(com.surge.gallery.ui.Page.Safe()) }
        shot("q4", 30)
        ui { m.keep { it.copy(pin = com.surge.gallery.data.Pin.of("12345")) } }
        shot("q5", 20)
        ui { m.open(com.surge.gallery.ui.Page.Cover(dirs[4], true)); m.safe.setCover(dirs[4], l.first { it.dir == dirs[3] }.id) }
        shot("q6", 30)
        ui { m.open(com.surge.gallery.ui.Page.Lock(com.surge.gallery.ui.Page.Lock.OPEN)) }
        settle(20)
        rule.onNodeWithText("1").performClick(); rule.onNodeWithText("2").performClick()
        shot("q7", 20)
        ui { m.open(com.surge.gallery.ui.Page.Lock(com.surge.gallery.ui.Page.Lock.SET)) }
        shot("q8", 20)
        ui { m.open(com.surge.gallery.ui.Page.Add(m, dirs[4])) }
        shot("q9", 40)
        val day = m.photos.groupBy { it.day }.entries.first()
        rule.onRoot().performTouchInput { down(Offset(60f, 230f)); advanceEventTime(30); up() }
        shot("q91", 20)
        assertTrue(m.sel!!.ids == day.value.map { it.id }.toSet())
        ui { while (m.pages.isNotEmpty()) m.pages.removeAt(0); m.sel = null; m.open(com.surge.gallery.ui.Page.Album(m, "/storage/emulated/0/Pictures/New one", true)); m.safe.change { it.withNew("/storage/emulated/0/Pictures/New one") } }
        shot("q92", 20)
    }

    /** The More tab on a small phone, with large text, and on its side: nothing scrolls and nothing is cut off. */
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun moreSmall() = more("w1")
    @Test @Config(qualifiers = "w360dp-h740dp-xhdpi", fontScale = 1.3f) fun moreLarge() = more("w2")
    @Test @Config(qualifiers = "w800dp-h412dp-land-xhdpi") fun moreWide() = more("w3")
    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi") fun moreUsual() = more("w4")
    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi") fun moreDark() = more("w5", "dark")
    private fun more(n: String, theme: String = "light") {
        if (!src.exists()) return
        fakeMap()
        try { start(theme); ui { m.tab = 3 }; shot(n, 60) } finally { com.surge.gallery.image.Maps.fake = null }
    }

    /** What an empty page says stands in the middle: as far from what can be seen above it as from what can be seen below it. Measured in the picture. */
    @Test fun emptyDark() = empty("em", "dark")
    @Test @Config(qualifiers = "w360dp-h740dp-xhdpi", fontScale = 1.3f) fun emptyLarge() = empty("el", "light")
    private fun empty(n: String, theme: String) {
        if (!src.exists()) return
        start(theme)
        var keys = 0
        // the phone's own bars, and the keyboard
        fun bars(high: Int) {
            keys = high
            ui {
                val on = android.graphics.Insets.of(0, 48, 0, 0); val low = android.graphics.Insets.of(0, 0, 0, 48)
                val b = android.view.WindowInsets.Builder()
                    .setInsetsIgnoringVisibility(android.view.WindowInsets.Type.statusBars(), on).setInsetsIgnoringVisibility(android.view.WindowInsets.Type.navigationBars(), low)
                    .setInsets(android.view.WindowInsets.Type.statusBars(), on).setInsets(android.view.WindowInsets.Type.navigationBars(), low)
                    .setInsets(android.view.WindowInsets.Type.ime(), android.graphics.Insets.of(0, 0, 0, high)).setVisible(android.view.WindowInsets.Type.ime(), high > 0)
                rule.activity.window.decorView.dispatchApplyWindowInsets(b.build())
            }
            settle(6)
        }
        bars(0)
        val off = ArrayList<String>()
        /** [last] is the text of the button, or the end of the words; [bar] says that the floating bar is below. */
        fun check(name: String, title: String, last: String, bar: Boolean = false) {
            ui { m.note = null }; shot("$n-$name", 24)
            val b = android.graphics.BitmapFactory.decodeFile(File(out, "$n-$name.png").path)
            val px = IntArray(b.width); val back = b.getPixel(4, b.height / 2)
            fun ink(y: Int): Boolean { b.getPixels(px, 0, b.width, 0, y, b.width, 1); return px.any { c -> listOf(16, 8, 0).sumOf { Math.abs((c shr it and 255) - (back shr it and 255)) } > 24 } }
            val top = rule.onNodeWithText(title).fetchSemanticsNode().boundsInRoot.top.toInt()
            val end = rule.onAllNodes(androidx.compose.ui.test.hasText(last, substring = true)).fetchSemanticsNodes().maxOf { it.boundsInRoot.bottom }.toInt()
            // the icon is 56 high, and the title begins 14 below it
            val from = (top - 140 until top).first(::ink); val to = (end - 1 downTo top).first(::ink)
            val above = (from - 1 downTo 0).first(::ink)
            val below = if (bar) (to + 1 until b.height).first(::ink) else if (keys > 0) b.height - keys else b.height - 28
            val d = (from - above) - (below - to)
            // icons and letters are of different heights, so it can't be the same to the dot
            println("MIDDLE $n-$name: ${from - above} above, ${below - to} below")
            if (Math.abs(d) > if (n == "em") 12 else 28) off += "$n-$name: ${from - above} above, ${below - to} below"
        }
        fun at(p: com.surge.gallery.ui.Page) { ui { m.pages.clear(); m.open(p) } }
        val search = com.surge.gallery.ui.Page.Search()
        // the row with the suggestions comes a moment later than the page, and nothing may move then
        rule.mainClock.autoAdvance = false; at(search)
        val spots = ArrayList<Float>()
        repeat(40) { rule.mainClock.advanceTimeByFrame(); rule.onAllNodes(androidx.compose.ui.test.hasText("Search your photos")).fetchSemanticsNodes().firstOrNull()?.let { x -> spots += x.boundsInRoot.top }; Thread.sleep(5) }
        rule.mainClock.autoAdvance = true; settle(10)
        assertTrue("it stands still: $spots", spots.isNotEmpty() && (spots + rule.onNodeWithText("Search your photos").fetchSemanticsNode().boundsInRoot.top).distinct().size == 1)
        check("search", "Search your photos", "It all runs")
        bars(560); check("keys", "Search your photos", "It all runs"); ui { search.text = "qqqq" }; check("nothing", "No matches", "Try a name"); bars(0)
        ui { m.change { it.copy(made = it.made + "/storage/emulated/0/Pictures/New") } }
        at(com.surge.gallery.ui.Page.Album(m, "/storage/emulated/0/Pictures/New")); check("album", "Empty album", "Select photos anywhere")
        at(com.surge.gallery.ui.Page.Photos(m, "sphere")); settle(20); check("kind", "No photo spheres", "Photos that show everything")
        at(com.surge.gallery.ui.Page.Removed()); check("removed", "Nobody here", "People you remove")
        at(com.surge.gallery.ui.Page.Everybody()); check("people", "Nobody here", "People show up")
        ui { m.change { it.copy(online = false) } }; at(com.surge.gallery.ui.Page.Map()); check("map", "Maps are off", "Turn on maps")
        ui {
            fun set(n: String, v: Any) = Model::class.java.declaredMethods.first { it.name.startsWith("set$n") }.apply { isAccessible = true }.invoke(m, v)
            set("VaultOpen", true)
        }
        at(com.surge.gallery.ui.Page.Private(m)); check("private", "Nothing private yet", "New album")
        at(com.surge.gallery.ui.Page.Album(m, "New", true)); ui { m.safe.change { it.copy(made = it.made + "New") } }; at(com.surge.gallery.ui.Page.Album(m, "New", true)); check("fill", "Empty album", "Add photos")
        at(com.surge.gallery.ui.Page.Covers()); check("covers", "No albums yet", "Albums with photos")
        val back = com.surge.gallery.ui.Page.Restore(); at(back); settle(20)
        ui { back.trouble = "There is no internet right now." }; check("trouble", "That didn’t work", "Try again")
        ui { back.trouble = ""; back.people = emptyList(); back.boxes = emptyList() }; check("restore", "No backup yet", "What you back up")
        val gone = com.surge.gallery.ui.Page.Gone(); at(gone); settle(20)
        ui { gone.trouble = ""; gone.boxes = emptyList() }; check("gone", "Everything matches", "Nothing in the backup")
        at(com.surge.gallery.ui.Page.Settings()); settle(10)
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("qqqq"); check("settings", "No results", "Try another word")
        bars(560); check("settingskeys", "No results", "Try another word"); bars(0)
        // the tabs of a phone without photos
        ui { m.pages.clear(); m.tab = 1; Model::class.java.getDeclaredMethod("setLib", Library::class.java).apply { isAccessible = true }.invoke(m, Library(emptyList(), emptyList())) }
        settle(30); check("photos", "No pictures yet", "Photos and videos", true)
        at(com.surge.gallery.ui.Page.Towns()); check("towns", "No places yet", "Photos show up")
        assertTrue(off.joinToString("\n"), off.isEmpty())
    }
    /** The settings, which look like those of Surge. */
    @Test fun settings() {
        if (!src.exists()) return
        start()
        val page = com.surge.gallery.ui.Setting.entries
        ui { m.tab = 3; m.open(com.surge.gallery.ui.Page.Settings()) }
        shot("s1", 30)
        page.forEachIndexed { i, p -> ui { m.open(com.surge.gallery.ui.Page.Setting(p)) }; shot("s${i + 2}", 30); if (p.name != "ABOUT") ui { m.back() } }
        for ((n, w) in listOf("s8p" to "Privacy", "s8l" to "Licenses")) { rule.onNodeWithText(w).performClick(); shot(n, 30); rule.onNodeWithText("OK").performClick(); settle(10) }
        rule.onNodeWithText("Creator of Gallery").performClick(); shot("s8c", 40)
        ui { m.back(); m.change { it.copy(theme = "dark", black = true, colors = "leaf", font = "google") }; m.open(com.surge.gallery.ui.Page.Setting(page[0])) }
        shot("s9", 30)
        ui { m.back(); m.change { it.copy(font = "") }; m.open(com.surge.gallery.ui.Page.Setting(com.surge.gallery.ui.Setting.ABOUT)) }
        shot("s11", 30)
        ui { m.back(); m.change { it.copy(theme = "light", start = 2, skin = "night") }; m.open(com.surge.gallery.ui.Page.Start()) }
        shot("s14", 30)
        ui { m.back(); m.open(com.surge.gallery.ui.Page.Skins()) }
        shot("s15", 30)
    }

    /** The About page has the sizes of Surge, larger than the other settings, and still all of it fits. */
    /** Settings with the row "Updates", its page in every state, the key page, and the line on Home. */
    @Test fun updatesLight() = updates("up", "light")
    @Test fun updatesDark() = updates("ud", "dark")
    @Test @Config(fontScale = 1.3f) fun updatesLarge() = updates("ul", "light")
    private fun updates(n: String, theme: String) {
        if (!src.exists()) return
        start(theme)
        val u = m.updates
        val news = com.surge.gallery.data.News("1.0.30", 23_055_383, "0".repeat(64), listOf("A first new thing that takes a little more room than one line has.", "Something else works better now."))
        fun state(s: com.surge.gallery.data.Updates.State, part: Float = 0f) = ui { u.pretend(s, com.surge.gallery.data.Renewal(), part) }
        ui { m.tab = 3; m.open(com.surge.gallery.ui.Page.Settings()) }; settle(20)
        state(com.surge.gallery.data.Updates.State.Ready(news))
        rule.onAllNodes(androidx.compose.ui.test.hasScrollAction()).let { l -> l[l.fetchSemanticsNodes().size - 1].performScrollToNode(androidx.compose.ui.test.hasText("About").and(androidx.compose.ui.test.hasClickAction())) }
        rule.onNodeWithText("Gallery 1.0.30 is ready to install").assertExists()
        shot("${n}1", 20)
        ui { m.open(com.surge.gallery.ui.Page.Setting(com.surge.gallery.ui.Setting.UPDATES)) }
        shot("${n}2", 30)
        rule.onNodeWithText("Update").performClick(); settle(10)
        assertTrue(m.sheet is com.surge.gallery.ui.Sheet.Renew); shot("${n}3", 20); ui { m.sheet = null }
        state(com.surge.gallery.data.Updates.State.Loading(news), part = .42f); rule.onNodeWithText("Downloading Gallery 1.0.30… 42%").assertExists(); shot("${n}4", 20)
        state(com.surge.gallery.data.Updates.State.None); rule.onNodeWithText("Check").assertExists(); assertTrue(rule.onAllNodes(androidx.compose.ui.test.hasText("key", substring = true, ignoreCase = true)).fetchSemanticsNodes().isEmpty()); shot("${n}0", 20)
        // the page isn't public: said right there, after a touch on Check
        val s = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0).apply { createContext("/") { x -> x.sendResponseHeaders(404, -1); x.close() }; start() }
        com.surge.gallery.data.Updates.page = "http://127.0.0.1:${s.address.port}/x"
        try { rule.onNodeWithText("Check").performClick(); repeat(60) { if (rule.onAllNodes(androidx.compose.ui.test.hasText("isn’t public yet", substring = true)).fetchSemanticsNodes().isEmpty()) settle(2) }; rule.onNodeWithText("Gallery’s page on GitHub isn’t public yet.").assertExists(); shot("${n}5", 20) }
        finally { s.stop(0); com.surge.gallery.data.Updates.page = "https://github.com/" + com.surge.gallery.data.Updates.REPO }
        state(com.surge.gallery.data.Updates.State.Ready(news)); ui { while (m.pages.isNotEmpty()) m.pages.removeAt(0); m.nextHint(); m.tab = 0 }; settle(20)
        shot("${n}8", 30)
        rule.onNodeWithText(m.hint).performClick(); settle(10)
        org.junit.Assert.assertEquals(com.surge.gallery.ui.Setting.UPDATES, (m.pages.last() as com.surge.gallery.ui.Page.Setting).what)
    }

    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi") fun aboutUsual() = about("ab1")
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun aboutSmall() = about("ab2")
    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi", fontScale = 1.3f) fun aboutLarge() = about("ab3")
    private fun about(n: String) {
        if (!src.exists()) return
        start("dark")
        ui { m.tab = 3; m.open(com.surge.gallery.ui.Page.Setting(com.surge.gallery.ui.Setting.ABOUT)) }
        shot(n, 30)
        val all = rule.onRoot().fetchSemanticsNode().boundsInRoot
        for (t in listOf("Gallery", "Photos and albums", BuildConfig.VERSION_NAME, "GitHub", "Privacy", "Licenses", "Creator", "Creator of Gallery")) {
            val b = rule.onNodeWithText(t).fetchSemanticsNode().boundsInRoot
            assertTrue("$t: $b", b.height > 20 && b.top > 0 && b.bottom < all.bottom && b.left >= 0 && b.right <= all.right)
        }
        // the page of Gallery itself, not the one of its creator
        rule.onNodeWithText("GitHub").performClick()
        org.junit.Assert.assertEquals("https://github.com/dilshan21jan2k/Gallery", org.robolectric.Shadows.shadowOf(rule.activity).nextStartedActivity.dataString)
        // nothing to scroll, but on a small phone
        if (n == "ab1") rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)).fetchSemanticsNodes()
            .last().config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange].let { org.junit.Assert.assertEquals(0f, it.maxValue()) }
    }

    /** The Backup page from the first look to the way back, with a Google Drive in memory. */
    private fun backup(n: String, theme: String) {
        if (!src.exists()) return
        crowd = true
        val d = FakeDrive().use()
        start(theme)
        meet()
        val (a, b, c) = m.persons
        ui { m.call(a, "Ana", "Silva"); m.call(b, "Ben", ""); m.call(c, "Cleo", "Wickramasinghe"); m.note = null; m.tab = 3; m.open(com.surge.gallery.ui.Page.Settings()) }
        settle(10); ui { m.note = null }
        shot(n + "0", 20)
        ui { m.open(com.surge.gallery.ui.Page.Setting(com.surge.gallery.ui.Setting.BACKUP)) }
        shot(n + "1", 30)
        // what turns while Gallery is busy never comes to rest, so the clock is moved by hand
        fun done(what: () -> Boolean) {
            val end = System.currentTimeMillis() + 30_000
            while (!what() || m.cloud.busy != null) { check(System.currentTimeMillis() < end) { "took too long" }; Thread.sleep(20); org.robolectric.shadows.ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS); rule.mainClock.advanceTimeBy(20) }
            rule.mainClock.advanceTimeBy(100); rule.mainClock.autoAdvance = true
        }
        org.robolectric.shadows.ShadowBuild.setModel("Pixel 7 Pro")
        // the photos the Drive has, and the ones that are here
        val items = m.lib!!.items
        val roll = com.surge.gallery.data.Roll(rule.activity.application, m.cloud, m.ops, m::isLocked) {
            val r = android.os.Environment.getExternalStorageDirectory()
            items + r.walkTopDown().filter { it.isFile && it.extension == "jpg" }.mapIndexed { i, f -> com.surge.gallery.data.Item(900_000L + i, f.path, f.parent!!, 0, f.lastModified(), f.length(), 40, 30, 0, "image/jpeg", false, false) }
        }
        Model::class.java.getDeclaredField("roll").apply { isAccessible = true }.set(m, roll)
        rule.mainClock.autoAdvance = false
        ui { m.connect() }
        done { m.sheet is com.surge.gallery.ui.Sheet.Word }
        ui { val w = m.sheet as com.surge.gallery.ui.Sheet.Word; m.scope.launch { w.ok("one for the tests") } }
        rule.mainClock.autoAdvance = false; done { (m.pages.last() as? com.surge.gallery.ui.Page.Chosen)?.begin == true }; settle(20); ui { m.note = null }; shot(n + "2", 30)
        rule.mainClock.autoAdvance = false; ui { m.back() }; repeat(30) { rule.mainClock.advanceTimeBy(30) }
        done { m.cloud.safe.time > 0 }
        ui { m.cloud.set { it.copy(mail = "you@gmail.com", used = 9_200_000_000, limit = 16_106_127_360) }; m.back(); m.open(com.surge.gallery.ui.Page.Setting(com.surge.gallery.ui.Setting.BACKUP)); m.note = null }
        shot(n + "4", 20)
        val root = android.os.Environment.getExternalStorageDirectory().path
        // the albums of these tests are in a phone of their own
        val dirs = m.lib!!.albums.keys.sortedByDescending { m.lib!!.albums[it]!!.size }
        ui { m.open(com.surge.gallery.ui.Page.Chosen(dirs.take(2).toSet())) }; shot(n + "5", 40)
        ui { m.back() }; settle(20); ui { m.note = null }
        ui { m.cloud.set { it.copy(roll = it.roll.copy(start = System.currentTimeMillis() - 7_200_000, time = System.currentTimeMillis() - 7_000_000, count = 1204, size = 4_310_000_000)) } }
        shot(n + "6", 30)
        rule.onAllNodes(androidx.compose.ui.test.isRoot())[0].performTouchInput { down(center); for (i in 1..12) moveBy(Offset(0f, -60f), 16); advanceEventTime(300); up() }; shot(n + "7", 20)
        ui { m.open(com.surge.gallery.ui.Page.Often()) }; shot(n + "8", 20)
        ui { m.cloud.set { it.copy(every = com.surge.gallery.data.Every.WEEK, at = 21 * 60 + 30) } }; shot(n + "8w", 30)
        ui { m.cloud.set { it.copy(every = com.surge.gallery.data.Every.MONTH, date = 15) } }; shot(n + "8m", 30)
        // with large text on a small phone these are further down
        fun to(text: String) { rule.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction()).let { it[it.fetchSemanticsNodes().lastIndex] }.performScrollToNode(androidx.compose.ui.test.hasText(text, substring = true)); settle(5) }
        to("On the 15th"); rule.onNodeWithText("On the 15th").performClick(); shot(n + "8d", 30); rule.onNodeWithText("Cancel").performClick(); settle(10)
        to("At "); rule.onNodeWithText("At ", substring = true).performClick(); shot(n + "8t", 30); rule.onNodeWithText("Cancel").performClick(); settle(10)
        ui { m.cloud.set { it.copy(every = com.surge.gallery.data.Every.DAY) }; m.back() }
        fun going(g: com.surge.gallery.data.Roll.Going?) = ui { com.surge.gallery.data.Roll::class.java.getDeclaredMethod("setGoing", com.surge.gallery.data.Roll.Going::class.java).apply { isAccessible = true }.invoke(m.roll, g) }
        ui { m.back(); m.open(com.surge.gallery.ui.Page.Setting(com.surge.gallery.ui.Setting.BACKUP)) }; settle(20)
        // what turns never comes to rest
        rule.mainClock.autoAdvance = false
        going(com.surge.gallery.data.Roll.Going(false, "Backing up", 33, 1310, 1_300_000_000, 4_310_000_000)); still(n + "9")
        going(null); settle(20)
        // what is in the Drive: one album that isn't here, one that is thinner here, and one that is complete
        var put = false
        ui { m.scope.launch {
            val none = object : com.surge.gallery.data.Drive.Marks { override fun get(): String? = null; override fun set(url: String?) = Unit }
            val t = File(rule.activity.cacheDir, "t").apply { mkdirs() }
            suspend fun give(path: String, l: List<Pair<String, Int>>) { val a = m.cloud.drive.album(path, ""); for ((name, size) in l) m.cloud.drive.put(File(t, name).apply { writeBytes(ByteArray(size)) }, "image/jpeg", 1_700_000_000_000, false, a.id, null, none) {} }
            give("DCIM/Camera", List(24) { "PXL_$it.jpg" to 90_000 + it }); give("Pictures/Trip to Ella", List(9) { "$it.jpg" to 70_000 }); give("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images", List(5) { "IMG$it.jpg" to 30_000 })
            for (i in 0 until 5) File(root, "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/IMG$i.jpg").apply { parentFile!!.mkdirs() }.writeBytes(ByteArray(30_000))
            for (i in 0 until 20) File(root, "DCIM/Camera/PXL_$i.jpg").apply { parentFile!!.mkdirs() }.writeBytes(ByteArray(90_000 + i))
            put = true
        } }
        done { put }
        val page = com.surge.gallery.ui.Page.Restore()
        ui { m.open(page) }; done { page.boxes != null }; settle(20); ui { m.note = null }
        shot(n + "10", 20)
        ui { m.back() }; settle(10); rule.mainClock.autoAdvance = false
        // the same right after connecting, with the people of an older phone
        d.backups.single().let { o -> val a = org.json.JSONObject(o.about.toString()); a.getJSONObject("appProperties").put("me", "old").put("phone", "Pixel 7 Pro").put("people", "14").put("time", "${System.currentTimeMillis() - 86_400_000}"); d.all["old"] = FakeDrive.One("old", a, o.data, false, 1); d.all -= o.id }
        val found = com.surge.gallery.ui.Page.Restore(true)
        ui { m.open(found) }; done { found.boxes != null }; settle(20); ui { m.note = null }; shot(n + "3", 20)
        ui { found.picked = emptySet() }; settle(20); shot(n + "3a", 20)
        ui { m.back() }; settle(10); rule.mainClock.autoAdvance = false
        val away = com.surge.gallery.ui.Page.Gone()
        ui { m.open(away) }; done { away.boxes != null }; settle(20); ui { m.note = null }
        shot(n + "13", 20); rule.onNodeWithText("Delete ", substring = true).performClick(); shot(n + "14", 20); rule.onNodeWithText("Cancel").performClick()
        ui { m.back() }; settle(10)
        ui { m.cloud.set { it.copy(roll = it.roll.copy(snag = "Your Google Drive is full", left = 312)) } }; shot(n + "11", 20)
        ui { m.cloud.set { it.copy(roll = it.roll.copy(snag = ""), other = com.surge.gallery.data.Label("Pixel 7 Pro", System.currentTimeMillis() - 86_400_000 * 3, 14, 1203)) } }
        settle(30); ui { m.note = null }; shot(n + "12", 20)
    }

    /** A picture while something moves: the clock goes on by hand. */
    private fun still(name: String) {
        repeat(20) { Thread.sleep(20); org.robolectric.shadows.ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS); rule.mainClock.advanceTimeBy(50) }
        val v = rule.activity.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        ui { v.draw(android.graphics.Canvas(b)) }
        File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test fun backupLight() = backup("bk", "light")
    @Test @Config(qualifiers = "w360dp-h740dp-xhdpi", fontScale = 1.3f) fun backupLarge() = backup("bl", "dark")

    private fun towns(n: String, theme: String) {
        if (!File(src.parentFile, "scenes").exists()) return
        crowd = true; trip = true
        fakeMap()
        try { places(n, theme) } finally { com.surge.gallery.image.Maps.fake = null }
    }
    private fun places(n: String, theme: String) {
        start(theme)
        ui { m.tab = 0 }
        meet()
        val (a, b, c) = m.persons
        ui { m.call(a, "Ana", "Silva"); m.call(b, "Ben", ""); m.call(c, "Cleo", "Wickramasinghe") }
        // in the order of the pictures: beach, city, dusk, forest, lake, stupa, tea, tower
        val at = listOf(6.0329 to 80.2168, 6.9271 to 79.8612, 5.9483 to 80.4716, 6.8667 to 81.0466, 46.6863 to 7.8632, 7.2906 to 80.6337, 6.9497 to 80.7891, 48.8566 to 2.3522)
        val end = System.currentTimeMillis() + 30_000
        while (!m.shown.all { m.info.knows(it.id) }) { check(System.currentTimeMillis() < end) { "not read" }; settle(1) }
        val l = m.shown.filter { it.dir.endsWith("DCIM/Camera") }
        var set = false
        ui { m.scope.launch { for ((i, it) in l.withIndex()) if (i < 8 || i % 3 != 0) at[if (i < 8) i else (i * i / 7) % 8].let { (x, y) -> m.info.setPlace(it.id, doubleArrayOf(x, y)) }; set = true } }
        while (!set) { check(System.currentTimeMillis() < end) { "not set" }; settle(1) }
        settle(40); ui { m.note = null }
        shot(n + "0", 40)
        if (n.length > 2) return
        rule.onNodeWithText("Places").performClick(); shot(n + "2", 40)
        rule.onNodeWithText("Colombo").performClick(); shot(n + "3", 40)
    }
    /* ---------- moving pictures, for the page on GitHub ---------- */

    private val film = System.getenv("GALLERY_FILM") != null
    /** Films the app while fingers move over it: one picture every [step] of the app's own clock. Each finger is a soft dot. */
    private inner class Reel(name: String, private val step: Long = 60) {
        private val dir = File(out, "film-$name").apply { deleteRecursively(); mkdirs() }
        private val at = java.util.TreeMap<Int, Offset>()
        private var n = 0
        init { rule.mainClock.autoAdvance = false }
        private fun draw() {
            repeat(4) { Thread.sleep(5); org.robolectric.shadows.ShadowLooper.idleMainLooper() }
            val v = rule.activity.window.decorView
            val b = Bitmap.createBitmap(v.width / 2, v.height / 2, Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(b).apply { scale(.5f, .5f) }
            ui { v.draw(c) }
            val p = android.graphics.Paint(1)
            for (o in at.values) { p.color = 0x55000000; c.drawCircle(o.x, o.y, 42f, p); p.color = 0xCCFFFFFF.toInt(); c.drawCircle(o.x, o.y, 37f, p) }
            File(dir, "%03d.png".format(n++)).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        fun rest(ms: Long) = repeat((ms / step).toInt()) {
            if (at.isEmpty()) rule.mainClock.advanceTimeBy(step) else rule.onAllNodes(androidx.compose.ui.test.isRoot())[0].performTouchInput { move(step) }
            org.robolectric.shadows.ShadowLooper.idleMainLooper(step, java.util.concurrent.TimeUnit.MILLISECONDS); draw()
        }
        /** A finger that lies still: nothing is said about it, only time goes by. */
        fun hold(ms: Long) = repeat((ms / step).toInt()) { rule.mainClock.advanceTimeBy(step); org.robolectric.shadows.ShadowLooper.idleMainLooper(step, java.util.concurrent.TimeUnit.MILLISECONDS); draw() }
        fun down(i: Int, o: Offset) { at[i] = o; rule.onAllNodes(androidx.compose.ui.test.isRoot())[0].performTouchInput { down(i, o) } }
        fun up(vararg i: Int) { for (k in i) { at -= k; rule.onAllNodes(androidx.compose.ui.test.isRoot())[0].performTouchInput { up(k) } } }
        /** All fingers at once: [where] says for each how far along its way it is, from 0 to 1, softly at both ends. */
        fun go(ms: Long, where: (Int, Float) -> Offset) {
            val all = (ms / step).toInt()
            for (k in 1..all) {
                val x = k / all.toFloat(); val t = x * x * (3 - 2 * x)
                for (i in at.keys.toList()) at[i] = where(i, t)
                rule.onAllNodes(androidx.compose.ui.test.isRoot())[0].performTouchInput { for ((i, o) in at) updatePointerTo(i, o); move(step) }
                org.robolectric.shadows.ShadowLooper.idleMainLooper(step, java.util.concurrent.TimeUnit.MILLISECONDS); draw()
            }
        }
    }
    private fun Offset.to(o: Offset, t: Float) = Offset(x + (o.x - x) * t, y + (o.y - y) * t)

    /** One album onto another: they become a group. */
    @Test fun filmGroup() {
        if (!film) return
        start(); ui { m.tab = 2 }; shot("f-group", 40)
        val r = Reel("group"); r.rest(900)
        // in the middle of the screen: near its edges the page would scroll
        val a = Offset(610f, 1240f); val b = Offset(610f, 790f)
        r.down(0, a); r.hold(780); r.go(900) { _, t -> a.to(b, t) }; r.rest(600); r.up(0)
        ui { (m.sheet as? com.surge.gallery.ui.Sheet.Name)?.let { m.sheet = null; it.ok("Trips") } }
        r.rest(1500)
        val c = Offset(205f, 1240f)
        r.down(0, c); r.hold(780); r.go(800) { _, t -> c.to(b, t) }; r.rest(500); r.up(0); r.rest(1800)
        assertTrue("${m.entries}", m.entries.any { it.group != null && it.albums.size == 3 })
    }

    /** Two fingers together and apart: smaller and larger photos. */
    @Test fun filmPinch() {
        if (!film) return
        start(); ui { m.tab = 1 }; shot("f-pinch", 40)
        val r = Reel("pinch"); r.rest(700)
        val m0 = Offset(412f, 900f)
        fun pinch(from: Float, to: Float, ms: Long) {
            fun at(i: Int, d: Float) = m0 + Offset(d * .55f, -d * .84f) * (if (i == 0) 1f else -1f)
            r.down(0, at(0, from)); r.down(1, at(1, from)); r.rest(120); r.go(ms) { i, t -> at(i, from + (to - from) * t) }; r.rest(120); r.up(0, 1); r.rest(800)
        }
        pinch(430f, 260f, 800); pinch(430f, 150f, 800); pinch(90f, 480f, 1100); pinch(430f, 290f, 700)
        r.rest(400)
    }

    /** A photo is opened, taken off with two fingers, turned, made smaller, and flies back. */
    @Test fun filmTurn() {
        if (!film) return
        start(); ui { m.tab = 1 }; shot("f-turn", 40)
        // once without the camera, so that the large picture is known already
        rule.onRoot().performTouchInput { down(Offset(680f, 600f)); advanceEventTime(30); up() }; settle(40); ui { m.viewer?.let { m.viewer = null } }; settle(20)
        val r = Reel("turn"); r.rest(700)
        r.down(0, Offset(680f, 600f)); r.rest(60); r.up(0); r.rest(1100)
        val a = Offset(600f, 800f); val b = Offset(230f, 980f); val a1 = a + Offset(0f, 110f)
        r.down(0, a); r.go(300) { _, t -> a.to(a1, t) }; r.down(1, b)
        val mid = (a1 + b) / 2f; val d = (a1 - b) / 2f
        fun turn(i: Int, deg: Double, k: Float, by: Offset): Offset { val w = Math.toRadians(deg); val x = d * (if (i == 0) k else -k); return mid + by + Offset((x.x * kotlin.math.cos(w) - x.y * kotlin.math.sin(w)).toFloat(), (x.x * kotlin.math.sin(w) + x.y * kotlin.math.cos(w)).toFloat()) }
        r.go(1100) { i, t -> turn(i, -38.0 * t, 1f - .25f * t, Offset(-30f * t, -130f * t)) }
        r.go(1100) { i, t -> turn(i, -38.0 + 66 * t, .75f + .2f * t, Offset(-30f + 70f * t, -130f + 230f * t)) }
        r.rest(200); r.up(1, 0); r.rest(1400)
    }

    /** Private with albums of its own: a still one. */
    @Test fun filmPrivate() {
        if (!film) return
        start("dark")
        val names = listOf("Trip to Ella", "Beach days", "Birthday", "Family", "City walks")
        val l = m.lib!!.items.filter { x -> names.any { x.dir.endsWith(it) } }.map { it.copy(id = -it.id) }
        val dirs = names.map { n -> l.first { it.dir.endsWith(n) }.dir }
        ui {
            fun set(n: String, v: Any) = Model::class.java.declaredMethods.first { it.name.startsWith("set$n") }.apply { isAccessible = true }.invoke(m, v)
            set("VaultOpen", true); set("Hidden", l)
            m.safe.change { it.withAll(dirs).grouped(dirs.take(2), "g", "Holidays") }
            m.open(com.surge.gallery.ui.Page.Private(m))
        }
        shot("f-private", 40)
    }

    /** Home in all colors, light and dark. */
    @Test fun filmColors() {
        if (!film) return
        crowd = true; trip = true; fakeMap()
        try {
            places("f-", "light"); ui { m.pages.clear(); m.tab = 0; m.note = null }; settle(40)
            val looks = listOf("light" to "sea", "light" to "leaf", "light" to "clay", "light" to "orchid", "dark" to "sea", "dark" to "leaf", "dark" to "clay", "dark" to "orchid")
            // each once without the camera: every look has maps of its own
            for ((t, c) in looks) { ui { m.change { it.copy(theme = t, colors = c) } }; settle(14); shot("f-$t-$c", 20) }
            ui { m.change { it.copy(theme = "light", colors = "sea") } }; settle(20)
            val r = Reel("colors")
            for ((t, c) in looks) { ui { m.change { it.copy(theme = t, colors = c) } }; r.rest(840) }
        } finally { com.surge.gallery.image.Maps.fake = null }
    }

    @Test fun townsLight() = towns("tl", "light")
    @Test @Config(qualifiers = "w360dp-h740dp-xhdpi", fontScale = 1.3f) fun townsDark() = towns("td", "dark")
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun townsSmall() = towns("tls", "light")
    @Test @Config(qualifiers = "w800dp-h412dp-land-xhdpi") fun townsWide() = towns("tlw", "light")

    /** A short message is seen on pages as well. */
    @Test fun messageOnPages() {
        if (!src.exists()) return
        start()
        ui { m.tab = 3; m.open(com.surge.gallery.ui.Page.Settings()); m.open(com.surge.gallery.ui.Page.Setting(com.surge.gallery.ui.Setting.STORAGE)) }
        shot("s12", 30)
        rule.onNodeWithText("Clear").performClick()
        shot("s13", 10)
        rule.onNodeWithText("Cleared", substring = true).assertExists()
    }

    /** And over an open photo, with its Undo. */
    @Test fun messageOverPhoto() {
        if (!src.exists()) return
        start()
        val it = m.lib!!.items[3]
        ui { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.shown }, it.id, null) }
        shot("v7", 40)
        dots("More options"); settle(16)
        rule.onNodeWithText("Set as album cover").performClick()
        shot("v71", 40)
        rule.onNodeWithText("Set album cover").performClick()
        shot("v8", 40)
        assertTrue(m.prefs.covers.containsValue(it.id))
        rule.onNodeWithText("Cover changed").assertExists()
        rule.onNodeWithText("Undo").performClick(); settle(10)
        assertTrue(m.prefs.covers.isEmpty())
    }

    /** The creator window by itself; sheets aren't drawn in these tests. */
    @Test fun creator() {
        for ((i, p) in listOf(com.surge.gallery.data.Prefs(theme = "light", colors = "sea"), com.surge.gallery.data.Prefs(theme = "dark", colors = "leaf")).withIndex()) {
            ui { rule.activity.setContent { GalleryTheme(p) { androidx.compose.material3.Surface { com.surge.gallery.ui.CreatorSheet() } } } }
            shot("c$i", 10)
        }
        // the forms on GitHub open in the browser, and only the version and the phone are filled in
        fun went(name: String): android.net.Uri { rule.onNodeWithText(name).performClick(); return org.robolectric.Shadows.shadowOf(rule.activity).nextStartedActivity.data!! }
        went("Report a problem").let {
            org.junit.Assert.assertEquals("/dilshan21jan2k/Gallery/issues/new", it.path); org.junit.Assert.assertEquals(setOf("template", "system"), it.queryParameterNames)
            org.junit.Assert.assertEquals("problem.yml", it.getQueryParameter("template")); assertTrue(it.getQueryParameter("system")!!.startsWith("Gallery ${BuildConfig.VERSION_NAME} on Android "))
        }
        org.junit.Assert.assertEquals("https://github.com/dilshan21jan2k/Gallery/issues/new?template=idea.yml", went("Suggest an idea").toString())
        rule.onNodeWithText("Open GitHub profile").performClick()
        org.junit.Assert.assertEquals("https://github.com/dilshan21jan2k", org.robolectric.Shadows.shadowOf(rule.activity).nextStartedActivity.dataString)
    }
}
