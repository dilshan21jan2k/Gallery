package com.surge.gallery

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import com.surge.gallery.data.Item
import com.surge.gallery.data.Library
import com.surge.gallery.ui.GalleryTheme
import com.surge.gallery.ui.Page
import com.surge.gallery.ui.Screen
import com.surge.gallery.ui.Sheet
import kotlinx.coroutines.launch
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** Real finger movements on the real screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w412dp-h915dp-mdpi")
class TouchTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var m: Model
    private val dirs = listOf("Camera", "Paris", "Food", "Winter", "Goa").map { "/p/$it" }

    @Before fun start() {
        com.surge.gallery.image.Film.make = { _, _ -> Dud() }
        com.surge.gallery.image.Eyes.make = { _, _ -> Known { emptyList() } }
        m = Model(rule.activity.application)
        val items = (0 until 400).map { i -> Item(1000L - i, "${dirs[i % 5]}/$i.jpg", dirs[i % 5], 10_000L - i, 0, 1, 400, 300, 0, "image/jpeg", false, false, day = 20251228 - i / 20) }
        rule.runOnUiThread {
            Model::class.java.getDeclaredMethod("setLib", Library::class.java).apply { isAccessible = true }.invoke(m, Library(items, emptyList()))
            m.change { it.withAll(dirs).copy(tips = setOf("pinch", "drag")) }
            m.tab = 1
            m.scope.launch { m.info.wake(); m.people.wake() }
            rule.activity.setContent { GalleryTheme(com.surge.gallery.data.Prefs(theme = "light", colors = "sea")) { Screen(m) } }
        }
        wait { m.settled && m.towns != null && m.met }
        idle()
    }

    private fun idle() { repeat(4) { rule.waitForIdle(); ShadowLooper.idleMainLooper(); rule.mainClock.advanceTimeBy(400) }; rule.waitForIdle() }

    private fun drag(from: Offset, to: Offset, hold: Long = 600, rest: Long = 60, steps: Int = 12) {
        rule.onRoot().performTouchInput {
            down(from); advanceEventTime(hold)
            for (i in 1..steps) moveTo(from + (to - from) * (i / steps.toFloat()), 16)
            advanceEventTime(rest); move(); up()
        }
        idle()
    }

    /** The cover window with a picture whose side is rounded down: moved with one finger, pinched with two, one of them let go, and cut out. */
    @Test fun cropMoves() {
        val f = java.io.File.createTempFile("crop", ".jpg")
        android.graphics.Bitmap.createBitmap(1512, 2016, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF336699.toInt()) }.let { b -> f.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it) } }
        rule.runOnUiThread { m.open(Page.Crop(dirs[0], m.photos[0].copy(path = f.path, w = 1512, h = 2016))) }
        val button = rule.onNodeWithText("Set album cover")
        wait { runCatching { button.assertIsEnabled() }.isSuccess }
        rule.onRoot().performTouchInput { down(0, Offset(200f, 400f)); for (i in 1..10) { moveBy(0, Offset(9f, if (i < 6) 14f else -30f)) } }
        rule.onRoot().performTouchInput { down(1, Offset(120f, 500f)); for (i in 1..8) { updatePointerBy(0, Offset(8f, 0f)); updatePointerBy(1, Offset(-6f, 5f)); move() } }
        rule.onRoot().performTouchInput { for (i in 1..12) { updatePointerBy(0, Offset(-14f, 0f)); updatePointerBy(1, Offset(12f, -4f)); move() }; up(0); moveBy(1, Offset(20f, 20f)); up(1) }
        idle()
        button.assertIsEnabled().performClick()
        wait { m.prefs.cuts[dirs[0]] != null }
        assertEquals(m.photos[0].id, m.prefs.covers[dirs[0]])
        f.delete()
    }

    @Test fun tapOpensAndSwipesTurnPages() {
        rule.onRoot().performTouchInput { click(Offset(60f, 180f)) }
        idle()
        assertEquals(1000L, m.viewer!!.id)
        rule.onRoot().performTouchInput { turn() }
        idle()
        assertEquals(999L, m.viewer!!.id)
        // deleting it shows the next one, and swiping still goes to the right place
        rule.runOnUiThread {
            val l = m.lib!!
            Model::class.java.getDeclaredMethod("setLib", Library::class.java).apply { isAccessible = true }.invoke(m, Library(l.items.filter { it.id != 999L }, emptyList()))
        }
        idle()
        assertEquals(998L, m.viewer!!.id)
        rule.onRoot().performTouchInput { turn() }
        idle()
        assertEquals(997L, m.viewer!!.id)
        rule.onRoot().performTouchInput { doubleClick(Offset(200f, 450f)) }
        idle()
        assertTrue(m.viewer!!.zoom > 2)
        rule.onRoot().performTouchInput { doubleClick(Offset(200f, 450f)) }
        idle()
        assertEquals(1f, m.viewer!!.zoom, .01f)
        rule.onRoot().performTouchInput { swipeDown(300f, 700f, 200) }
        idle()
        assertNull(m.viewer)
    }

    private fun androidx.compose.ui.test.TouchInjectionScope.turn() { down(Offset(300f, 450f)); for (i in 1..8) moveTo(Offset(300f - i * 27, 450f), 14); up() }
    private fun androidx.compose.ui.test.TouchInjectionScope.click(at: Offset) { down(at); advanceEventTime(40); up() }
    private fun androidx.compose.ui.test.TouchInjectionScope.doubleClick(at: Offset) { click(at); advanceEventTime(80); click(at) }

    @Test fun pinchChangesTheLayout() {
        assertEquals(1, m.prefs.photoLevel)
        fun squeeze(from: Float, to: Float) {
            rule.onRoot().performTouchInput { pinch(Offset(200f, 450f - from), Offset(200f, 450f - to), Offset(200f, 450f + from), Offset(200f, 450f + to), 300) }
            idle()
        }
        squeeze(180f, 125f)
        assertEquals(2, m.prefs.photoLevel)
        squeeze(180f, 40f)
        assertTrue("${m.prefs.photoLevel}", m.prefs.photoLevel >= 3)
        squeeze(20f, 380f)
        assertTrue("${m.prefs.photoLevel}", m.prefs.photoLevel <= 1)
        assertNull(m.viewer); assertNull(m.sel)
    }

    @Test fun holdAndSlideSelects() {
        drag(Offset(60f, 180f), Offset(330f, 180f))
        assertEquals(setOf<Any>(1000L, 999L, 998L), m.sel!!.ids)
        rule.onRoot().performTouchInput { click(Offset(60f, 180f)) }
        idle()
        assertEquals(setOf<Any>(999L, 998L), m.sel!!.ids)
        rule.onNodeWithContentDescription("Close selection").performClick()
        idle()
        assertNull(m.sel)
    }

    /** While choosing, the button to see a photo large is at its bottom right; the rest of the photo picks it. */
    @Test fun largeFromTheLowerCorner() {
        drag(Offset(60f, 180f), Offset(60f, 180f))
        assertEquals(setOf<Any>(1000L), m.sel!!.ids)
        val s = m.sel!!.grid
        val i = 4
        fun at(right: Float, low: Float) = s.origin + Offset(s.x(i) + s.w() - right, s.y(i) - s.scroll + s.h(i) - low)
        tap(at(12f, s.h(i) - 12f)); assertNull(m.viewer); assertEquals(setOf<Any>(1000L, 996L), m.sel!!.ids)
        tap(at(12f, 12f)); assertEquals(996L, m.viewer!!.id); assertEquals(setOf<Any>(1000L, 996L), m.sel!!.ids)
    }

    /** Every video on screen gets seven seconds, then it is the next one's turn; nothing plays while something else goes on. */
    @Test fun videosTakeTurns() {
        val film = Dud(true)
        com.surge.gallery.image.Film.make = { _, _ -> film }
        val l = m.lib!!
        fun show(vararg ids: Long) = rule.runOnUiThread { Model::class.java.getDeclaredMethod("setLib", Library::class.java).apply { isAccessible = true }.invoke(m, Library(l.items.map { if (it.id in ids) it.copy(video = true, mime = "video/mp4", dur = 60_000) else it }, emptyList())) }
        fun wait(ms: Long) { var t = 0L; while (t < ms) { rule.mainClock.advanceTimeBy(100); ShadowLooper.idleMainLooper(); t += 100 } }
        fun said() = film.said.filter { it != "stop" }.also { film.said.clear() }
        rule.mainClock.autoAdvance = false
        show(999L, 995L, 700L)
        wait(1500); assertEquals(listOf("start 999"), said())
        wait(5000); assertEquals(emptyList<String>(), said())
        wait(2500); assertEquals(listOf("start 995"), said())
        // the one further down isn't on screen, so it starts over
        wait(7800); assertEquals(listOf("start 999"), said())
        // stops under an open photo and while choosing
        rule.runOnUiThread { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.shown }, 800L, null) }
        wait(300); assertEquals("stop", film.said.last()); said()
        wait(9000); assertEquals(emptyList<String>(), said())
        rule.runOnUiThread { m.viewer = null }
        wait(1500); assertEquals(listOf("start 995"), said())
        rule.runOnUiThread { m.open(com.surge.gallery.ui.Page.Settings()) }
        wait(300); assertEquals("stop", film.said.last()); said()
        wait(9000); assertEquals(emptyList<String>(), said())
        rule.runOnUiThread { m.pages.clear(); m.change { it.copy(gridPlay = false) } }
        wait(9000); assertEquals(emptyList<String>(), said())
        // alone on screen, a video just goes on
        show(999L); rule.runOnUiThread { m.change { it.copy(gridPlay = true) } }
        wait(1500); assertEquals(listOf("start 999"), said())
        wait(16_000); assertEquals(emptyList<String>(), film.said)
        rule.mainClock.autoAdvance = true
    }

    // the small screen here is on purpose: on larger ones Robolectric never comes to rest while any dialog is open
    @Test @Config(qualifiers = "w320dp-h470dp-mdpi") fun albumsGroupAndSort() {
        rule.runOnUiThread { m.tab = 2 }
        idle()
        // Paris onto Camera
        drag(Offset(235f, 160f), Offset(85f, 160f), rest = 60)
        val g = m.entries.first()
        assertEquals("${m.entries}", listOf("/p/Camera", "/p/Paris"), g.albums)
        val ask = m.sheet as Sheet.Name
        rule.runOnUiThread { m.sheet = null; ask.ok("Trips") }
        idle()
        assertEquals("Trips", m.entries.first().name)
        // the last album to the front of the row: into the gap between two, then wait
        val before = m.entries.map { it.key }
        drag(Offset(85f, 340f), Offset(300f, 160f), rest = 500)
        assertTrue("$before ${m.entries.map { it.key }}", m.entries.map { it.key } != before)
        assertEquals(before.toSet(), m.entries.map { it.key }.toSet())
        // let go right away between two: moves as well
        val then = m.entries.map { it.key }
        drag(Offset(85f, 160f), Offset(172f, 160f), rest = 20)
        assertEquals(listOf(then[1], then[0]) + then.drop(2), m.entries.map { it.key })
        // taken away by Android while it lies on another one: no group comes of it
        val groups = m.entries.count { it.group != null }
        rule.onRoot().performTouchInput { down(Offset(235f, 160f)); advanceEventTime(600); for (i in 1..12) moveTo(Offset(235f - 12.5f * i, 160f), 16); advanceEventTime(60); move(); cancel() }; idle()
        assertNull(m.sheet); assertEquals(groups, m.entries.count { it.group != null }); assertNull(m.sel)
        // very slowly (4 seconds) onto the neighbour: it must not run away
        val a = m.entries.indexOfFirst { it.group == null }
        val alone = m.entries[a].album
        assertTrue(a < 2)
        fun at(i: Int) = Offset(if (i == 0) 85f else 235f, 160f)
        drag(at(a), at(1 - a), steps = 250)
        assertTrue("${m.entries}", m.entries.any { it.group != null && alone in it.albums })
        rule.runOnUiThread { m.sheet = null }
        idle()
        // a plain hold selects
        rule.onRoot().performTouchInput { down(Offset(85f, 160f)); advanceEventTime(700); move(); up() }
        idle()
        assertNotNull(m.sel)
    }

    /** The button next to a date, and the one for everything. */
    @Test fun datesAndAll() {
        // without a selection a date is only a text
        tap(Offset(27f, 86f)); assertNull(m.sel)
        drag(Offset(60f, 180f), Offset(62f, 180f))
        assertEquals(setOf<Any>(1000L), m.sel!!.ids)
        rule.onRoot().captureToImage()
        val day = (981L..1000L).toSet<Any>()
        tap(Offset(27f, 86f)); assertEquals(day, m.sel!!.ids)
        // far to the right of the words nothing happens
        tap(Offset(380f, 86f)); assertEquals(day, m.sel!!.ids)
        tap(Offset(60f, 86f)); assertEquals(emptySet<Any>(), m.sel!!.ids)
        rule.onNodeWithText("Select all").performClick(); idle(); assertEquals(400, m.sel!!.ids.size)
        tap(Offset(27f, 86f)); assertEquals(380, m.sel!!.ids.size)
        rule.onNodeWithText("Select all").performClick(); idle(); assertEquals(400, m.sel!!.ids.size)
        rule.onNodeWithText("Select all").performClick(); idle(); assertEquals(0, m.sel!!.ids.size)
        back(); assertNull(m.sel)
    }

    private fun tap(at: Offset) { rule.onRoot().performTouchInput { click(at) }; idle() }

    /** Fills Private without its encryption, which needs a real phone. */
    private fun fillPrivate() {
        val l = (0 until 60).map { i -> Item(-1L - i, "/p/${listOf("One", "Two", "Three")[i % 3]}/$i.jpg", "/p/${listOf("One", "Two", "Three")[i % 3]}", 10_000L - i, 0, 1, 400, 300, 0, "image/jpeg", false, false, vault = "$i", day = 20251228 - i / 20) }
        rule.runOnUiThread {
            fun set(n: String, v: Any) = Model::class.java.declaredMethods.first { it.name.startsWith("set$n") }.apply { isAccessible = true }.invoke(m, v)
            set("VaultOpen", true); set("Hidden", l)
        }
        idle()
    }

    @Test @Config(qualifiers = "w320dp-h470dp-mdpi") fun privateAlbumsGroupToo() {
        fillPrivate()
        rule.runOnUiThread { m.open(Page.Private(m)) }; idle()
        assertEquals(listOf("/p/One", "/p/Three", "/p/Two"), m.safe.entries.map { it.album })
        val out = m.entries.map { it.key }
        drag(Offset(235f, 160f), Offset(85f, 160f), rest = 60)
        assertEquals("${m.safe.entries}", listOf("/p/One", "/p/Three"), m.safe.entries.first().albums)
        val ask = m.sheet as Sheet.Name
        rule.runOnUiThread { m.sheet = null; ask.ok("Trips") }; idle()
        assertEquals("Trips", m.safe.entries.first().name)
        // nothing of that is seen outside
        assertEquals(out, m.entries.map { it.key });
        // the cover, and the button that takes it away again
        rule.runOnUiThread { m.open(Page.Cover("/p/Two", true)) }; idle()
        assertTrue(rule.onAllNodesWithText("Remove").fetchSemanticsNodes().isEmpty())
        rule.runOnUiThread { m.safe.setCover("/p/Two", -5L) }; idle()
        assertEquals(-5L, m.safe.cover("/p/Two")?.id)
        rule.onNodeWithText("Remove").performClick(); idle()
        assertTrue("/p/Two" !in m.safe.prefs.covers && m.pages.none { it is Page.Cover && !it.going })
        assertEquals(m.safe.album("/p/Two")[0].id, m.safe.cover("/p/Two")?.id)
    }

    @Test fun removeACover() {
        rule.runOnUiThread { m.setCover("/p/Paris", m.album("/p/Paris")[5].id); m.open(Page.Cover("/p/Paris")) }; idle()
        rule.onNodeWithText("Remove").performClick(); idle()
        assertEquals(m.album("/p/Paris")[0].id, m.cover("/p/Paris")?.id)
        assertTrue(m.prefs.covers.isEmpty() && m.pages.all { it.going } )
    }

    @Test fun pinOpensPrivate() {
        fillPrivate()
        rule.runOnUiThread { m.keep { it.copy(pin = com.surge.gallery.data.Pin.of("2580"), finger = false) }; m.enter() }; idle()
        assertTrue(m.pages.last() is Page.Lock)
        fun type(s: String) { for (c in s) { rule.onNodeWithText("$c").performClick(); idle() }; Thread.sleep(400); idle() }
        type("1111")
        assertEquals(1, m.secret.wrong); assertTrue(m.pages.none { it is Page.Private })
        type("2580")
        assertTrue("${m.pages}", m.pages.last { !it.going } is Page.Private)
        assertEquals(0, m.secret.wrong)
        // after a few wrong ones it makes people wait, also with the right one
        rule.runOnUiThread { m.pages.toList().forEach { it.leave() } }; idle()
        rule.runOnUiThread { m.enter() }; idle()
        repeat(5) { type("1234") }
        assertEquals(5, m.secret.wrong)
        type("2580")
        assertTrue(m.pages.none { it is Page.Private && !it.going })
    }

    /** The sort button inside an album: only this album changes, the open photo follows its order, and it stays that way. */
    @Test fun ordersInsideAnAlbum() {
        val p = Page.Album(m, "/p/Paris"); val q = Page.Album(m, "/p/Goa")
        rule.runOnUiThread { m.tab = 2; m.open(p) }; idle()
        val new = p.list.map { it.id }; assertEquals(new.sortedDescending(), new)
        fun choose(text: String) { rule.onAllNodesWithContentDescription("Sort photos").onLast().performClick(); idle(); rule.onNodeWithText(text).performClick(); idle() }
        choose("Oldest first")
        assertEquals(new.reversed(), p.list.map { it.id }); assertEquals(m.album("/p/Goa"), q.list)
        assertEquals("the Photos tab keeps its own", "", m.prefs.photoSort)
        tap(Offset(60f, 180f)); assertEquals(new.last(), m.viewer!!.id)
        rule.onRoot().performTouchInput { turn() }; idle(); assertEquals(new[new.size - 2], m.viewer!!.id); back()
        choose("Name"); assertEquals(p.list.map { it.name }.sortedWith(String.CASE_INSENSITIVE_ORDER), p.list.map { it.name })
        assertEquals("remembered", p.list, Page.Album(m, "/p/Paris").list)
        // under another name it is still sorted, and once it is gone nothing is left of it
        assertEquals(mapOf("/p/Rome" to "name"), m.prefs.renamed("/p/Paris", "/p/Rome").sorts); assertTrue(m.prefs.without(listOf("/p/Paris")).sorts.isEmpty())
        assertEquals("the cover stays the newest photo", new[0], m.cover("/p/Paris")!!.id)
        choose("Newest first"); assertEquals(new, p.list.map { it.id }); assertTrue(m.prefs.sorts.isEmpty())
        back(); assertTrue(m.pages.isEmpty())
    }

    /** Every hint on Home has two lines, in both fonts. */
    @Test fun hintsHaveTwoLines() {
        for (font in listOf("", "google")) {
            val n = HashMap<String, Int>()
            rule.runOnUiThread { rule.activity.setContent { GalleryTheme(com.surge.gallery.data.Prefs(theme = "light", font = font)) { androidx.compose.foundation.layout.Column { com.surge.gallery.ui.Hints.forEach { t -> com.surge.gallery.ui.Below(t) { n[t] = it } } } } } }
            idle()
            assertEquals(com.surge.gallery.ui.Hints.size, n.size); assertEquals("$font", emptyMap<String, Int>(), n.filter { it.value != 2 })
        }
    }

    /** What Gallery sees of a swipe back from the edge: a finger comes down, moves a little, and Android takes it away. */
    private fun lose(from: Offset, way: Offset, hold: Long = 0) { rule.onRoot().performTouchInput { down(from); advanceEventTime(hold); for (i in 1..4) moveTo(from + way * (i / 4f), 8); cancel() }; idle() }

    /** A swipe back from the edge never opens, picks or turns what lies under the finger. */
    @Test fun backSwipesAreNoTaps() {
        // on the photos at the left and at the right, with a finger that has hardly moved and with one that has
        for (x in listOf(12f, 400f)) for (way in listOf(0f, 5f, 40f)) { lose(Offset(x, 180f), Offset(if (x < 200) way else -way, 1f)); assertNull("$x $way", m.viewer); assertNull(m.sel) }
        tap(Offset(12f, 180f)); assertEquals("a real tap still opens", 1000L, m.viewer!!.id)
        val v = m.viewer!!
        rule.onRoot().performTouchInput { turn() }; idle(); assertEquals(999L, v.id)
        // in the full view: the same photo, the same tools
        val tools = v.chrome
        for (x in listOf(3f, 408f)) for (way in listOf(0f, 5f, 40f, 260f)) {
            lose(Offset(x, 450f), Offset(if (x < 200) way else -way, 1f))
            assertEquals("$x $way", 999L, v.id); assertEquals(1f, v.pos, 0f); assertEquals(tools, v.chrome); assertTrue(v.still && v.zoom == 1f)
        }
        // pulled down far, but not let go
        lose(Offset(200f, 300f), Offset(0f, 300f)); assertNotNull(m.viewer); assertEquals(Offset.Zero, v.away)
        // the row of small photos
        val film = rule.onNodeWithContentDescription("Filmstrip").fetchSemanticsNode().boundsInRoot.center.y
        for (x in listOf(3f, 408f)) { lose(Offset(x, film), Offset.Zero); assertEquals(999L, v.id); lose(Offset(x, film), Offset(if (x < 200) 14f else -14f, 0f)); assertEquals(999L, v.id); assertNull(v.film) }
        // with the details open, on the photo and on a small one
        rule.onRoot().performTouchInput { down(Offset(200f, 600f)); for (i in 1..10) moveTo(Offset(200f, 600f - 30 * i), 16); up() }; idle(); assertEquals(1f, v.info, .001f)
        for (way in listOf(0f, 40f)) { lose(Offset(3f, 200f), Offset(way, 1f)); assertEquals(1f, v.info, .001f); assertEquals(999L, v.id) }
        back(); back(); assertNull(m.viewer)
        // while choosing
        drag(Offset(60f, 180f), Offset(60f, 180f)); assertEquals(setOf<Any>(1000L), m.sel!!.ids)
        lose(Offset(400f, 180f), Offset(-30f, 0f)); lose(Offset(400f, 180f), Offset.Zero); assertEquals(setOf<Any>(1000L), m.sel!!.ids)
        back(); assertNull(m.sel)
        // albums: nothing opens
        rule.runOnUiThread { m.tab = 2 }; idle()
        for (way in listOf(0f, 40f)) { lose(Offset(24f, 200f), Offset(way, 0f)); lose(Offset(60f, 200f), Offset(way, 0f)); assertTrue(m.pages.isEmpty()) }
        // the strip on Home
        rule.runOnUiThread { m.change { it.copy(homeFrom = "/p/Camera") }; m.tab = 0 }; idle()
        val y = rule.onNodeWithContentDescription("Random photos").fetchSemanticsNode().boundsInRoot.center.y
        for (way in listOf(0f, 5f, 60f)) { lose(Offset(20f, y), Offset(way, 0f)); assertNull(m.viewer) }
        assertEquals(0, m.tab)
    }

    @Test fun backClosesOneThingAtATime() {
        rule.runOnUiThread { m.tab = 2; m.open(Page.Album(m, "/p/Paris")) }
        idle()
        rule.onRoot().performTouchInput { click(Offset(60f, 180f)) }
        idle()
        assertEquals("/p/Paris", m.viewer!!.item!!.dir)
        fun back() { rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; idle() }
        back(); assertNull(m.viewer); assertEquals(1, m.pages.size)
        back(); assertEquals(0, m.pages.size); assertEquals(2, m.tab)
        back(); assertEquals(0, m.tab)
        assertTrue(!m.canGoBack && !rule.activity.isFinishing)
    }

    private fun swipe(x0: Float, x1: Float, y: Float, ms: Long = 14) { rule.onRoot().performTouchInput { down(Offset(x0, y)); moveTo(Offset(x0 + (x1 - x0) / 9, y), 0); for (i in 2..9) moveTo(Offset(x0 + (x1 - x0) * i / 9, y), ms); up() }; idle(); assertNull(m.sel) }
    private fun back() { rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; idle() }

    @Test fun swipesAndTapsChangeTabs() {
        swipe(330f, 60f, 500f); assertEquals(2, m.tab)
        swipe(330f, 60f, 500f); assertEquals(3, m.tab)
        swipe(330f, 60f, 500f); assertEquals(3, m.tab)
        for (t in listOf(2, 1, 0)) { swipe(60f, 330f, 500f); assertEquals(t, m.tab) }
        assertEquals(0, m.prefs.last)
        for ((name, t) in listOf("Albums" to 2, "More" to 3, "Photos" to 1, "Home" to 0)) {
            // the bar is the last thing drawn
            rule.onAllNodes(hasContentDescription(name)).let { it[it.fetchSemanticsNodes().size - 1] }.performClick(); idle()
            assertEquals(t, m.tab)
        }
        // while photos are being selected, and when it is turned off, the pages stay
        rule.runOnUiThread { m.tab = 1; m.change { it.copy(swipeTabs = false) } }; idle()
        swipe(330f, 60f, 500f); assertEquals(1, m.tab)
        assertNull(m.viewer)
    }

    /** A phone that is busy hands over a whole swipe in one or two steps. It has to count all the same. */
    @Test fun swipesOnABusyPhone() {
        rule.runOnUiThread { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.shown }, 800L, null) }
        idle()
        val v = m.viewer!!
        val strip = rule.onNodeWithContentDescription("Filmstrip").fetchSemanticsNode().boundsInRoot.center.y
        fun jump(a: Offset, b: Offset, ms: Long, steps: Int = 1) { rule.onRoot().performTouchInput { down(a); for (i in 1..steps) moveTo(a + (b - a) * (i / steps.toFloat()), ms / steps); up() }; idle() }
        val i = v.index
        jump(Offset(330f, 450f), Offset(200f, 450f), 120); assertEquals(i + 1, v.index)
        jump(Offset(200f, 450f), Offset(330f, 450f), 120, 2); assertEquals(i, v.index)
        jump(Offset(200f, 600f), Offset(200f, 480f), 120); assertEquals(1f, v.info, .001f)
        jump(Offset(200f, 200f), Offset(200f, 320f), 120, 2); assertEquals(0f, v.info, .001f)
        jump(Offset(370f, strip), Offset(60f, strip), 120); assertTrue("${v.index - i}", v.index - i > 14)
        // a finger that rests before it lifts doesn't fling
        val k = v.index
        rule.onRoot().performTouchInput { down(Offset(300f, strip)); for (n in 1..8) moveTo(Offset(300f - n * 20, strip), 10); advanceEventTime(400); up() }; idle()
        assertTrue("${v.index - k}", v.index - k in 4..5)
        assertTrue(v.still && v.film == null)
    }

    /** Quick flicks, the next one starting while the page still moves: none may get lost. */
    @Test fun flicksInQuickSuccession() {
        rule.runOnUiThread { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.shown }, 800L, null) }
        idle()
        fun flicks(n: Int, dx: Float, rest: Long) {
            rule.onRoot().performTouchInput { repeat(n) { down(Offset(206f - dx / 2, 450f)); for (i in 1..5) moveTo(Offset(206f - dx / 2 + dx * i / 5, 450f), 10); up(); advanceEventTime(rest) } }
            idle()
        }
        for (rest in listOf(110L, 170L, 260L, 400L)) {
            val a = m.viewer!!.index
            flicks(5, -110f, rest); assertEquals("$rest ms apart", a + 5, m.viewer!!.index)
            flicks(5, 110f, rest); assertEquals("$rest ms apart, back", a, m.viewer!!.index)
        }
        assertTrue(m.viewer!!.still && m.viewer!!.pos == m.viewer!!.index.toFloat())
    }

    @Test fun flingTheFilmstrip() {
        rule.runOnUiThread { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.shown }, 800L, null) }
        idle()
        val strip = rule.onNodeWithContentDescription("Filmstrip").fetchSemanticsNode().boundsInRoot.center.y
        fun gone(ms: Long): Int { val a = m.viewer!!.index; swipe(330f, 130f, strip, ms); idle(); return m.viewer!!.index - a }
        val slow = gone(60); val quick = gone(16); val hard = gone(6)
        assertTrue("$slow $quick $hard", slow in 5..12 && quick > slow + 3 && hard > quick + 5)
        assertTrue(m.viewer!!.still && m.viewer!!.film == null && m.viewer!!.pos == m.viewer!!.index.toFloat())
        // the other way, all the way to the first photo
        repeat(8) { swipe(100f, 380f, strip, 5) }
        assertEquals(0, m.viewer!!.index)
        // a tap goes to the photo under the finger
        rule.onRoot().performTouchInput { click(Offset(206f + 31 * 3, strip)) }; idle()
        assertEquals(3, m.viewer!!.index)
    }

    @Test fun detailsShareTheScreen() {
        rule.runOnUiThread { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.shown }, 800L, null) }
        idle()
        val v = m.viewer!!
        fun move(y0: Float, y1: Float) { rule.onRoot().performTouchInput { down(Offset(200f, y0)); for (i in 1..10) moveTo(Offset(200f, y0 + (y1 - y0) * i / 10), 16); up() }; idle() }
        move(600f, 300f); assertEquals(1f, v.info, .001f)
        rule.onNodeWithText("400 \u00d7 300", substring = true).assertExists()
        rule.onNodeWithText("No location").assertExists()
        // the four lines are equally high and lie right below each other
        val at = listOf(m.viewer!!.item!!.name, "Unknown camera", "Camera").map { t -> rule.onAllNodesWithText(t)[0].fetchSemanticsNode().boundsInRoot }
        assertEquals(at[1].top - at[0].top, at[2].top - at[1].top, 1f)
        assertTrue("one size of text", at.map { it.height }.distinct().size == 1)
        // the next photo, with the details open
        swipe(330f, 60f, 200f); assertEquals(799L, v.id); assertEquals(1f, v.info, .001f)
        rule.onNodeWithText("Edit").performClick(); idle()
        assertTrue(v.edit)
        rule.onNodeWithText("Save").assertExists()
        back(); assertTrue(!v.edit && v.info == 1f)
        back(); assertEquals(0f, v.info, .001f); assertNotNull(m.viewer)
        move(600f, 300f); assertEquals(1f, v.info, .001f)
        // pulled down on the photo, or on the window
        move(200f, 500f); assertEquals(0f, v.info, .001f); assertNotNull(m.viewer)
        move(600f, 300f); move(480f, 800f); assertEquals(0f, v.info, .001f); assertNotNull(m.viewer)
        back(); assertNull(m.viewer)
    }

    /** The strip on Home: a finger moves it and not the tabs, a tap opens a photo, and it goes back into the strip. */
    @Test fun stripOnHome() {
        rule.runOnUiThread { m.change { it.copy(homeFrom = "/p/Camera") }; m.tab = 0 }; idle()
        val strip = rule.onNodeWithContentDescription("Random photos")
        val at = strip.fetchSemanticsNode().boundsInRoot
        assertTrue("it takes what is left down to the bar: $at", at.height > 200 && at.bottom in 800f..835f)
        // nothing moves until a finger does it
        fun look() = strip.captureToImage().asAndroidBitmap().let { b -> IntArray(b.width) { x -> b.getPixel(x, b.height / 2) } }
        val before = look()
        rule.mainClock.advanceTimeBy(3_333); assertArrayEquals(before, look())
        rule.mainClock.advanceTimeBy(20_000); idle(); assertArrayEquals(before, look())
        fun first(): Long { rule.onRoot().performTouchInput { click(Offset(120f, at.center.y)) }; idle(); val id = m.viewer!!.id; back(); assertNull(m.viewer); return id }
        val one = first(); assertEquals("a tap doesn't move it", one, first())
        // a flick that is over before a move was reported is no tap, and neither is one downward
        rule.onRoot().performTouchInput { down(Offset(300f, at.center.y)); advanceEventTime(40); updatePointerTo(0, Offset(90f, at.center.y)); up() }
        idle()
        assertNull("the photo stays closed", m.viewer); assertTrue("it moved", one != first())
        rule.onRoot().performTouchInput { down(Offset(200f, at.center.y)); advanceEventTime(40); updatePointerTo(0, Offset(205f, at.center.y + 200)); up() }
        idle(); assertNull(m.viewer)
        rule.onRoot().performTouchInput { down(Offset(300f, at.center.y)); for (i in 1..10) moveTo(Offset(300f - i * 25, at.center.y), 16); up() }
        idle()
        assertEquals("the tab stays", 0, m.tab)
        rule.onRoot().performTouchInput { click(Offset(120f, at.center.y)) }
        idle()
        val v = m.viewer!!
        assertEquals("all from the camera", setOf("/p/Camera"), v.items.map { it.dir }.toSet())
        assertEquals(60, v.items.size)
        assertNotNull("it knows its place in the strip", v.grid!!.bounds(v.id))
        back(); assertNull(m.viewer)
        // above the strip a swipe turns to the next tab
        rule.onRoot().performTouchInput { down(Offset(330f, 80f)); for (i in 1..10) moveTo(Offset(330f - i * 28, 80f), 16); up() }
        idle()
        assertEquals(1, m.tab)
        // another album from the settings
        rule.runOnUiThread { m.change { it.copy(homeFrom = "/p/Goa") } }; assertEquals("/p/Goa", m.homeDir)
        rule.runOnUiThread { m.lock(listOf("/p/Goa"), true) }; assertTrue("a locked one doesn't show", m.homeDir != "/p/Goa")
        rule.runOnUiThread { m.change { it.copy(homeFrom = "*") } }; assertNull(m.homeDir)
    }

    @Test fun peopleGetNames() {
        com.surge.gallery.image.Eyes.make = { _, _ -> Known { i -> listOfNotNull(if (i.id % 4 == 0L) Known.face("ana", i.id) else null, if (i.id % 10 == 1L) Known.face("ben", i.id) else null) } }
        rule.activity.deleteDatabase("people.db")
        rule.runOnUiThread { m.tab = 0; m.people.free = { true }; m.learn() }
        val end = System.currentTimeMillis() + 30_000
        while (m.persons.size < 2 || !m.people.asked) { check(System.currentTimeMillis() < end); Thread.sleep(20); ShadowLooper.idleMainLooper(); rule.mainClock.advanceTimeBy(20) }
        idle()
        assertEquals(listOf(100, 40), m.persons.map { it.ids.size })
        rule.onNodeWithText("100 photos").performClick(); idle()
        val p = m.pages.last() as Page.Someone
        assertEquals(m.persons[0].id, p.id)
        // a blinking cursor in a window of its own never lets a test without a phone come to rest
        rule.mainClock.autoAdvance = false
        fun frames() = repeat(12) { ShadowLooper.idleMainLooper(); rule.mainClock.advanceTimeBy(50) }
        rule.onNodeWithText("Add name").performClick(); frames()
        assertTrue(m.pages.last() is Page.Naming)
        rule.onNodeWithText("First name").performTextInput("Ana"); rule.onNodeWithText("Last name").performTextInput("Silva"); frames()
        rule.onNodeWithText("Save").performClick(); frames()
        rule.mainClock.autoAdvance = true
        val end2 = System.currentTimeMillis() + 5_000
        while (m.persons[0].name != "Ana Silva") { check(System.currentTimeMillis() < end2); Thread.sleep(20); ShadowLooper.idleMainLooper(); rule.mainClock.advanceTimeBy(20) }
        idle()
        assertTrue(rule.onAllNodesWithText("Ana Silva").fetchSemanticsNodes().isNotEmpty() && m.pages.last() === p)
        // the same name for somebody else: asks whether it is the same person
        rule.runOnUiThread { m.call(m.persons[1], "ana", "silva") }; idle()
        rule.onNodeWithText("Same person").performClick()
        val end3 = System.currentTimeMillis() + 5_000
        while (m.persons.size != 1) { check(System.currentTimeMillis() < end3); Thread.sleep(20); ShadowLooper.idleMainLooper(); rule.mainClock.advanceTimeBy(20) }
        idle()
        assertEquals(140, m.persons[0].ids.size)
        assertTrue("the page is still open", m.pages.last() is Page.Someone)
        back(); assertTrue(m.pages.isEmpty())
    }

    /** Waits for something that is worked out in the background. */
    private fun wait(what: () -> Boolean) { val end = System.currentTimeMillis() + 30_000; while (!what()) { check(System.currentTimeMillis() < end) { "took too long" }; Thread.sleep(20); ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS); rule.mainClock.advanceTimeBy(20) }; idle() }

    /** Ana and Ben are in the photos, Ana often together with somebody who is in no other photo. */
    private fun meet() {
        com.surge.gallery.image.Eyes.make = { _, _ -> Known { i -> listOfNotNull(
            if (i.id % 4 == 0L) Known.face("ana", i.id, l = .1f, r = .3f) else null, if (i.id % 10 == 1L) Known.face("ben", i.id) else null, if (i.id == 1000L) Known.face("stranger", i.id, l = .6f, r = .8f) else null
        ) } }
        rule.activity.deleteDatabase("people.db")
        rule.runOnUiThread { m.tab = 0; m.people.free = { true }; m.learn() }
        wait { m.persons.size == 2 && m.people.asked }
    }

    @Test fun peopleGoAndComeBack() {
        meet()
        fun hold(text: String) { rule.onNodeWithText(text).performTouchInput { down(center); advanceEventTime(700); move(); up() }; idle() }
        hold("40 photos")
        assertTrue("a window at the picture, and the page stays closed", m.menu != null && m.pages.isEmpty())
        rule.onNodeWithText("Remove from People").performClick()
        wait { m.persons.size == 1 }
        assertEquals(40, m.removed.single().ids.size)
        assertEquals("their photos stay", 400, m.shown.size)
        rule.onNodeWithText("Undo").performClick()
        wait { m.persons.size == 2 }
        assertTrue(m.removed.isEmpty())
        // several at once, on the page with everybody
        hold("100 photos"); rule.onNodeWithText("Select more").performClick(); idle()
        val p = m.pages.last() as Page.Everybody
        assertEquals(setOf(m.persons[0].id), p.picked)
        rule.onNodeWithContentDescription("Person without a name, 40 photos").performClick(); idle()
        assertEquals(2, p.picked!!.size)
        back(); assertNull(p.picked); assertTrue("only the choosing ends", m.pages.last() === p)
        rule.onNodeWithContentDescription("More options").performClick(); idle()
        rule.onNodeWithText("Select people").performClick(); idle()
        rule.onNodeWithText("Select all").performClick(); idle()
        rule.onNodeWithText("Remove").performClick()
        wait { m.persons.isEmpty() && m.removed.size == 2 }
        // nobody is left: the way to the removed ones is in the menu, and as a button on the empty page
        rule.onNodeWithText("Nobody here").assertExists()
        rule.onNodeWithContentDescription("More options").performClick(); idle()
        assertEquals(2, rule.onAllNodesWithText("Removed people").fetchSemanticsNodes().size); back(); assertNull(m.menu)
        rule.onNodeWithText("Removed people").performClick(); idle(); assertTrue(m.pages.last() is Page.Removed)
        rule.onNodeWithContentDescription("Bring back this person, 100 photos").performClick()
        wait { m.persons.size == 1 }
        assertEquals(100, m.persons[0].ids.size)
        rule.onNodeWithContentDescription("Bring back this person, 40 photos").performClick()
        wait { m.persons.size == 2 }
        back(); back(); assertTrue(m.pages.isEmpty())
        // Home has only the first name; the page with everybody has the last name below it
        rule.runOnUiThread { m.call(m.persons[0], "Anna Maria", "Wickramasinghe"); m.call(m.persons[1], "", "Perera") }; wait { m.persons.all { it.name.isNotEmpty() } }; idle()
        rule.onNodeWithText("Anna Maria").assertExists(); rule.onNodeWithText("Perera").assertExists(); assertTrue(rule.onAllNodesWithText("Wickramasinghe", substring = true).fetchSemanticsNodes().isEmpty())
        // a hint below them, which stays as long as Gallery is open; all of them have their turn before one comes again
        val hint = m.hint; rule.onNodeWithText(hint).assertExists(); rule.mainClock.advanceTimeBy(300_000)
        rule.runOnUiThread { m.tab = 1 }; idle(); rule.runOnUiThread { m.tab = 0 }; idle(); assertEquals(hint, m.hint); rule.onNodeWithText(hint).assertExists()
        rule.runOnUiThread { m.nextHint() }; idle(); assertTrue(m.hint != hint); rule.onNodeWithText(m.hint).assertExists()
        assertEquals(com.surge.gallery.ui.Hints.toSet(), com.surge.gallery.ui.Hints.map { m.nextHint(); m.hint }.toSet())
        rule.runOnUiThread { m.open(Page.Everybody()) }; idle()
        fun at(t: String) = rule.onAllNodesWithText(t, useUnmergedTree = true).fetchSemanticsNodes().last().boundsInRoot
        assertEquals("one below the other", at("Anna Maria").bottom, at("Wickramasinghe").top, 1f); assertEquals(at("Anna Maria").center.x, at("Wickramasinghe").center.x, 1f)
        assertEquals("how many, below the name", at("Perera").bottom, at("40 photos").top, 1f)
        back(); assertTrue(m.pages.isEmpty())
        rule.runOnUiThread { m.persons.toList().forEach { m.call(it, "", "") } }; wait { m.persons.all { it.name.isEmpty() } }; idle()
        // two circles of the same person
        rule.runOnUiThread { m.together(m.persons.map { it.id }) {} }; idle()
        rule.onNodeWithText("Put together").performClick()
        wait { m.persons.size == 1 }
        assertEquals(140, m.persons[0].ids.size)
    }

    @Test fun contactsBecomeNames() {
        val was = com.surge.gallery.data.Contacts.run { Triple(allowed, all, card) }
        try {
            var may = false
            com.surge.gallery.data.Contacts.allowed = { may }
            com.surge.gallery.data.Contacts.all = { listOf(com.surge.gallery.data.Contact("c/1", "Anna Maria", "de Silva", "0771234567"), com.surge.gallery.data.Contact("c/2", "Ben", "", null)) }
            com.surge.gallery.data.Contacts.card = { _, c -> if (c == "c/1") com.surge.gallery.data.Card(c, listOf(com.surge.gallery.data.Card.Number("0771234567", "Mobile")), com.surge.gallery.data.Birthday(1996, 5, 14)) else null }
            meet()
            val id = m.persons[0].id
            var asked = 0
            m.wish = { _, then -> asked++; may = true; m.phonebook++; then(true) }
            rule.mainClock.autoAdvance = false
            fun frames() = repeat(20) { ShadowLooper.idleMainLooper(); Thread.sleep(5); rule.mainClock.advanceTimeBy(50) }
            rule.runOnUiThread { m.open(Page.Someone(m, id)) }; frames()
            rule.onNodeWithText("Add name").performClick(); frames()
            assertEquals("asked for the contacts by itself, once", 1, asked)
            rule.onNodeWithText("First name").performTextInput("silv"); frames(); frames()
            rule.onNodeWithText("Anna Maria de Silva").performClick(); frames(); frames()
            rule.mainClock.autoAdvance = true
            wait { m.person(id)?.link != null && m.cards.isNotEmpty() }
            assertEquals("Anna Maria" to "de Silva", m.person(id)!!.run { first to last })
            assertTrue(m.pages.last() is Page.Someone)
            rule.onNodeWithText("May 14, 1996", substring = true).assertExists()
            // the phone's own apps take over from here
            fun sent() = org.robolectric.Shadows.shadowOf(rule.activity).nextStartedActivity
            rule.onNodeWithContentDescription("Call").performClick(); idle()
            sent().let { assertEquals("android.intent.action.DIAL tel:0771234567", "${it.action} ${it.data}") }
            rule.onNodeWithContentDescription("Message").performClick(); idle()
            sent().let { assertEquals("android.intent.action.SENDTO smsto:0771234567", "${it.action} ${it.data}") }
            rule.onNodeWithContentDescription("Send photos").performClick(); idle()
            assertTrue(m.sel!!.ids.isEmpty() && m.sel!!.grid === (m.pages.last() as Page.Someone).grid)
            back(); assertNull(m.sel)
            // the same contact for somebody else: it is probably the same person
            rule.runOnUiThread { m.call(m.persons[1], "Anna", "", "c/1") }; idle()
            assertNotNull(m.sheet); rule.runOnUiThread { m.sheet = null }
            rule.onNodeWithContentDescription("More options").performClick(); idle()
            assertTrue("nothing to reset yet", rule.onAllNodesWithText("Reset cover").fetchSemanticsNodes().isEmpty())
            rule.onNodeWithText("Disconnect contact").performClick()
            wait { m.person(id)!!.link == null }
            assertEquals("the name stays", "Anna Maria de Silva", m.person(id)!!.name)
            rule.onNodeWithText("Connect contact").assertExists()
        } finally { com.surge.gallery.data.Contacts.run { allowed = was.first; all = was.second; card = was.third } }
    }

    @Test fun backupAndRestore() {
        val d = FakeDrive().use()
        val cloud = drive()
        meet()
        val id = m.persons[0].id; val sizes = m.persons.map { it.ids.size }
        // what turns while Gallery is busy never comes to rest, so the clock is moved by hand
        rule.mainClock.autoAdvance = false
        fun idle() = repeat(12) { ShadowLooper.idleMainLooper(); Thread.sleep(2); rule.mainClock.advanceTimeBy(50) }
        fun wait(what: () -> Boolean) { val end = System.currentTimeMillis() + 30_000; while (!what()) { check(System.currentTimeMillis() < end) { "took too long" }; Thread.sleep(10); ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS); rule.mainClock.advanceTimeBy(20) }; idle() }
        rule.runOnUiThread { m.call(m.persons[0], "Ana", "Silva") }; wait { m.person(id)!!.name == "Ana Silva" }
        rule.runOnUiThread { m.open(Page.Settings()); m.open(Page.Setting(com.surge.gallery.ui.Setting.BACKUP)) }; idle()
        rule.onNodeWithText("Connect Google Drive").performClick()
        // the first backup asks for a password and goes on by itself; there are no albums in this phone's storage, so it is only the people
        wait { m.sheet is com.surge.gallery.ui.Sheet.Word }; assertEquals("Choose a password", (m.sheet as com.surge.gallery.ui.Sheet.Word).title); assertTrue(d.backups.isEmpty())
        // a text field in a window of its own never comes to rest without a phone, so the window is only tried on one
        fun type(s: String): String? {
            val w = m.sheet as com.surge.gallery.ui.Sheet.Word; var said: String? = "?"
            rule.runOnUiThread { m.scope.launch { said = w.ok(s); if (said == null) m.sheet = null } }
            wait { said != "?" }; return said
        }
        assertEquals(null, type("one for the tests"))
        wait { cloud.safe.time > 0 && cloud.busy == null }
        assertEquals("somebody@example.com" to 1, cloud.safe.run { mail to people }); assertEquals(1, d.backups.size)
        rule.onNodeWithText("Backed up").assertExists()
        rule.runOnUiThread { m.call(m.person(id)!!, "Wrong", "Name") }; wait { m.person(id)!!.name == "Wrong Name" }
        rule.onNodeWithText("Restore now").performClick()
        wait { (m.pages.last() as? Page.Restore)?.boxes != null }; idle()
        rule.onNodeWithText("People from this phone").assertExists(); rule.onNodeWithText("1 name\n", substring = true).assertExists(); rule.onAllNodesWithText("Restore")[1].performClick()
        wait { m.sheet is com.surge.gallery.ui.Sheet.Word }
        assertEquals("That isn’t the password of this backup", type("1234"))
        assertEquals("nothing happened", "Wrong Name", m.person(id)!!.name)
        assertEquals(null, type("one for the tests")); wait { m.sheet == null && m.persons.any { it.name == "Ana Silva" } }
        assertEquals(sizes, m.persons.map { it.ids.size }); assertTrue(m.persons.none { it.name == "Wrong Name" })
        assertTrue(m.note!!.text, m.note!!.text.startsWith("1 person restored."))
        // and back again
        rule.onNodeWithText("Undo").performClick(); wait { m.persons.any { it.name == "Wrong Name" } }
        assertTrue(m.persons.none { it.name == "Ana Silva" })
        // another password: typed twice, and the backup is made anew with it
        val was = d.backups.single().data
        rule.runOnUiThread { m.backupWord() }; assertEquals(null, type("sunflower")); wait { m.sheet == null && d.backups.single().data !== was && cloud.busy == null }
        assertTrue(com.surge.gallery.data.Sealed.open(d.backups.single().data, "sunflower").first.isNotEmpty())
        // one with many more names isn't replaced without a question
        rule.runOnUiThread { m.back() }; idle(); idle()
        d.backups.single().about.getJSONObject("appProperties").put("people", "14")
        rule.onNodeWithText("Back up now").performClick(); wait { m.sheet is com.surge.gallery.ui.Sheet.Ask }
        rule.onNodeWithText("Cancel").performClick(); idle(); assertEquals(14, cloud.safe.other!!.people)
        rule.onNodeWithText("Back up now").performClick(); wait { m.sheet is com.surge.gallery.ui.Sheet.Ask }
        rule.onNodeWithText("Replace").performClick(); wait { cloud.safe.other == null && cloud.busy == null }
        assertEquals("1", d.backups.single().about.getJSONObject("appProperties").getString("people"))
        // another phone with the same account: what is there comes up right after connecting, and the people ask for the password of the phone they are from
        d.backups.single().about.getJSONObject("appProperties").put("me", "another").put("phone", "Pixel 7 Pro")
        rule.runOnUiThread { while (m.pages.isNotEmpty() && m.pages.last() !is Page.Setting) m.back(); cloud.set { com.surge.gallery.data.Safe(me = "new", late = true) } }; idle(); idle()
        rule.onNodeWithText("Connect Google Drive").performClick(); wait { (m.pages.last() as? Page.Restore)?.found == true }; idle(); idle()
        rule.onNodeWithText("Backups found").assertExists(); rule.onNodeWithText("People from your Pixel 7 Pro").assertExists(); assertNull(m.sheet)
        rule.onAllNodesWithText("Restore").onLast().performClick(); wait { m.sheet is com.surge.gallery.ui.Sheet.Word }
        assertEquals("People from your Pixel 7 Pro", (m.sheet as com.surge.gallery.ui.Sheet.Word).title)
        assertEquals("That isn’t the password of this backup", type("one for the tests")); assertEquals(null, type("sunflower")); wait { m.sheet == null && cloud.busy == null }
        assertFalse("its own password comes next", cloud.ready); rule.onNodeWithText("Continue").performClick(); idle()
        wait { m.sheet is com.surge.gallery.ui.Sheet.Word }; assertEquals("Choose a password", (m.sheet as com.surge.gallery.ui.Sheet.Word).title); assertEquals("Without people", (m.sheet as com.surge.gallery.ui.Sheet.Word).no!!.first)
        assertEquals(null, type("the new one")); wait { d.backups.size == 2 && cloud.busy == null }
        com.surge.gallery.data.Sealed.open(d.backups.first { it.about.getJSONObject("appProperties").getString("me") == "another" }.data, "sunflower"); com.surge.gallery.data.Sealed.open(d.backups.first { it.about.getJSONObject("appProperties").getString("me") == "new" }.data, "the new one")
    }

    /** The model takes what is there when it is made, so it gets the stand-in now. */
    private fun drive(): com.surge.gallery.data.Cloud {
        val cloud = com.surge.gallery.data.Cloud(rule.activity.application, m.people) { m.lib!!.items }
        Model::class.java.getDeclaredField("cloud").apply { isAccessible = true }.set(m, cloud)
        Model::class.java.getDeclaredField("roll").apply { isAccessible = true }.set(m, com.surge.gallery.data.Roll(rule.activity.application, cloud, m.ops, m::isLocked) { m.lib!!.items })
        return cloud
    }

    /** Choosing albums and how often, starting the backup, and choosing what comes back. */
    @Test fun albumsIntoTheDrive() {
        FakeDrive().use(); val cloud = drive(); val jobs = rule.activity.getSystemService(android.app.job.JobScheduler::class.java)
        // a folder has to be one of the phone
        val root = android.os.Environment.getExternalStorageDirectory().path; val here = listOf("DCIM/Camera", "Pictures/Trip").map { "$root/$it" }
        val items = m.lib!!.items.mapIndexed { i, it -> val d = here[if (i % 10 < 7) 0 else 1]; it.copy(dir = d, path = "$d/${it.name}", size = 1000) }
        rule.runOnUiThread { Model::class.java.getDeclaredMethod("setLib", Library::class.java).apply { isAccessible = true }.invoke(m, Library(items, emptyList())); m.open(Page.Setting(com.surge.gallery.ui.Setting.BACKUP)); m.connect() }
        // without the people there is no password either, and it goes on with the albums: Camera is chosen already
        // (a window with a text field never comes to rest without a phone)
        rule.mainClock.autoAdvance = false
        val end = System.currentTimeMillis() + 30_000; while (m.sheet == null) { check(System.currentTimeMillis() < end) { "no password asked for" }; Thread.sleep(10); ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS); rule.mainClock.advanceTimeBy(20) }
        rule.runOnUiThread { val w = m.sheet as com.surge.gallery.ui.Sheet.Word; m.sheet = null; w.no!!.second() }; rule.mainClock.autoAdvance = true; idle(); idle()
        rule.onNodeWithText("Back up now").assertExists()
        (m.pages.last() as Page.Chosen).let { assertTrue(it.begin && it.fresh); assertEquals(setOf(here[0]), it.picked) }; assertFalse(cloud.safe.daily)
        rule.runOnUiThread { m.back(); m.note = null }; idle(); idle(); assertTrue(cloud.safe.albums.isEmpty())
        rule.onNodeWithText("None chosen yet").performClick(); idle()
        rule.onNodeWithText("free in Google Drive", substring = true).assertDoesNotExist()
        rule.runOnUiThread { cloud.set { it.copy(used = 9_000_000_000, limit = 15_000_000_000) } }; idle(); rule.onNodeWithText("6.0 GB free in Google Drive").assertExists()
        rule.onNodeWithText("Trip").performClick(); idle(); assertNull("it counts when the page is left", jobs.getPendingJob(9))
        rule.runOnUiThread { m.back() }; idle(); idle()
        assertEquals(setOf(here[1]), cloud.safe.albums); assertNotNull(jobs.getPendingJob(9)); rule.onNodeWithText("1 album, 120 items", substring = true).assertExists()
        rule.onNodeWithText("Every day at 2:00", substring = true).performClick(); idle(); rule.onNodeWithText("Every week").performClick(); idle(); idle()
        assertEquals(com.surge.gallery.data.Every.WEEK, cloud.safe.every)
        // the day and the time
        rule.onNodeWithContentDescription("Wednesday").performClick(); idle(); assertEquals(3, cloud.safe.weekday)
        rule.onNodeWithText("At 2:00", substring = true).performClick(); idle(); rule.onNodeWithText("Time of the backup").assertExists(); rule.onNodeWithText("OK").performClick(); idle(); assertEquals(120, cloud.safe.at)
        rule.runOnUiThread { cloud.set { it.copy(at = 21 * 60 + 30) } }; idle(); rule.onNodeWithText("Next backup: ", substring = true).assertExists()
        rule.onNodeWithText("Every month").performClick(); idle(); idle(); rule.onNodeWithText("On the 1st").performClick(); idle(); rule.onNodeWithText("23").performClick(); idle(); assertEquals(23, cloud.safe.date); rule.onNodeWithText("On the 23rd").assertExists()
        rule.onNodeWithText("Every week").performClick(); idle(); rule.runOnUiThread { m.back() }; idle()
        rule.onNodeWithText("Every Wednesday at ", substring = true).assertExists()
        rule.onNodeWithText("Back up now").performClick(); wait { jobs.getPendingJob(10) != null || m.sheet != null }
        // this phone may have no Wi-Fi: then it asks first
        (m.sheet as? com.surge.gallery.ui.Sheet.Ask)?.let { rule.onNodeWithText("Wait for Wi‑Fi").performClick(); idle() }
        wait { jobs.getPendingJob(10) != null }; assertTrue(jobs.getPendingJob(10)!!.isUserInitiated); rule.onNodeWithText("Waiting for Wi‑Fi").assertExists()
        rule.onNodeWithText("Stop").performClick(); idle(); assertNull(jobs.getPendingJob(10)); rule.onNodeWithText("Back up now").assertExists()
        // an album of another phone is chosen from the start, one that is only thinner here isn't
        val none = object : com.surge.gallery.data.Drive.Marks { override fun get(): String? = null; override fun set(url: String?) = Unit }
        var put = false; val t = java.io.File(rule.activity.cacheDir, "x.jpg").apply { writeBytes(ByteArray(2000)) }
        rule.runOnUiThread { m.scope.launch { for (p in listOf("DCIM/Camera", "Movies/Old")) cloud.drive.put(t, "image/jpeg", 1_600_000_000_000, false, cloud.drive.album(p, "").id, null, none) {}
            cloud.drive.put(java.io.File(rule.activity.cacheDir, items[0].name).apply { writeBytes(ByteArray(1000)) }, "image/jpeg", 1_600_000_000_000, false, cloud.drive.album("DCIM/Camera", "").id, null, none) {}; put = true } }
        wait { put }
        rule.onNodeWithText("Restore now").performClick(); wait { (m.pages.last() as? Page.Restore)?.boxes != null }; idle()
        val p = m.pages.last() as Page.Restore; assertEquals(setOf("$root/Movies/Old"), p.picked)
        rule.onNodeWithText("1 of 2 are missing", substring = true).performClick(); idle(); assertEquals(2, p.picked.size)
        rule.onNodeWithText("Restore 2 items", substring = true).performClick(); idle()
        (m.sheet as? com.surge.gallery.ui.Sheet.Ask)?.let { rule.onNodeWithText("Wait for Wi‑Fi").performClick(); idle() }
        assertNotNull(jobs.getPendingJob(11)); assertEquals(setOf("$root/Movies/Old", here[0]), cloud.safe.bring); assertTrue(m.pages.none { it is Page.Restore && !it.going })
        rule.runOnUiThread { m.roll.halt() }; idle(); idle()
        // what isn't here any more, and nothing else, is deleted from the backup, after two taps by the user
        rule.onNodeWithText("Sync deletions").performClick(); wait { (m.pages.last() as? Page.Gone)?.boxes != null }; idle()
        val g = m.pages.last() as Page.Gone; assertEquals(setOf(here[0], "$root/Movies/Old"), g.boxes!!.map { it.dir }.toSet()); assertEquals("a whole album isn't ticked", setOf(here[0]), g.picked)
        rule.onNodeWithText("The whole album isn’t on this phone", substring = true).assertExists()
        rule.onNodeWithText("Delete 1 file from the backup").performClick(); idle(); val drive = FakeDrive.last!!; assertEquals(3, drive.photos.size)
        rule.onNodeWithText("Cancel").performClick(); idle(); assertEquals(3, drive.photos.size)
        rule.onNodeWithText("Delete 1 file from the backup").performClick(); idle(); rule.onNodeWithText("Delete").performClick(); wait { drive.photos.size == 2 && m.roll.going == null }; idle()
        assertTrue(m.pages.none { it is Page.Gone && !it.going })
        // a folder that gets another name stays chosen
        rule.runOnUiThread { Model::class.java.getDeclaredMethod("renamed", String::class.java, String::class.java).apply { isAccessible = true }.invoke(m, here[1], "$root/Pictures/Journey") }
        assertEquals(setOf("$root/Pictures/Journey"), cloud.safe.albums)
        // the first backup from beginning to end: the albums, and off it goes
        rule.runOnUiThread { while (m.pages.last() !is Page.Setting) m.back(); cloud.set { com.surge.gallery.data.Safe(mail = it.mail, me = it.me, daily = false) }; jobs.cancelAll() }; idle(); idle()
        rule.onNodeWithText("Back up now").performClick(); wait { (m.pages.last() as? Page.Chosen)?.begin == true }; idle()
        rule.onNodeWithText("Trip").performClick(); idle(); rule.onNodeWithText("Back up now").performClick(); wait { jobs.getPendingJob(10) != null || m.sheet != null }
        (m.sheet as? com.surge.gallery.ui.Sheet.Ask)?.let { rule.onNodeWithText("Wait for Wi‑Fi").performClick(); idle() }
        wait { jobs.getPendingJob(10) != null }; assertEquals(here.toSet(), cloud.safe.albums); assertTrue(m.pages.none { it is Page.Chosen && !it.going })
    }

    /** Every row of the settings is as high as the others. */
    @Test fun evenRows() {
        fun tall(vararg names: String) = names.map { n -> n to rule.onNode(androidx.compose.ui.test.hasText(n) and androidx.compose.ui.test.hasClickAction()).fetchSemanticsNode().size.height }
        rule.runOnUiThread { m.open(Page.Settings()) }; idle()
        val h = 77 * rule.density.density
        for ((n, x) in tall("General", "Appearance", "Viewing", "Privacy")) assertEquals(n, h, x.toFloat(), 1.5f)
        rule.runOnUiThread { m.open(Page.Setting(com.surge.gallery.ui.Setting.VIEW)) }; idle()
        for ((n, x) in tall("Extra brightness (HDR)", "Play motion photos", "Filmstrip", "Play in the grid")) assertEquals(n, h, x.toFloat(), 1.5f)
        rule.runOnUiThread { m.pages.clear() }; idle()
    }

    /** One touch on the photo shows or hides the tools, whatever happened right before. */
    @Test fun toolsComeAndGo() {
        rule.onRoot().performTouchInput { click(Offset(60f, 180f)) }; idle()
        val v = m.viewer!!
        val mid = Offset(206f, 450f)
        fun seen() = rule.onAllNodesWithText("Share").fetchSemanticsNodes().isNotEmpty()
        fun tap() { rule.onRoot().performTouchInput { click(mid) }; idle() }
        fun both(why: String) {
            val on = v.chrome
            tap(); assertEquals(why, !on, v.chrome); assertEquals(why, !on, seen())
            rule.mainClock.advanceTimeBy(400); tap(); assertEquals(why, on, v.chrome); assertEquals(why, on, seen())
            rule.mainClock.advanceTimeBy(400)
        }
        assertTrue(v.chrome && seen()); both("just opened")
        // dragged away to the left, and it went back
        rule.onRoot().performTouchInput { down(mid); for (i in 1..8) moveTo(Offset(206f - i * 2, 450f + i * 9), 20); for (i in 1..4) moveTo(Offset(190f - i * 3, 522f - i * 10), 30); advanceEventTime(120); move(); up() }; idle()
        assertTrue("back in its place: ${v.away}", v.placed); assertTrue("the tools are back", seen()); both("after dragging")
        // a new touch stops it half way back
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(mid); for (i in 1..8) moveTo(Offset(206f - i * 2, 450f + i * 9), 20); advanceEventTime(120); move(); up() }
        rule.mainClock.advanceTimeBy(80); assertTrue("still on its way", !v.placed)
        rule.onRoot().performTouchInput { click(mid) }
        rule.mainClock.autoAdvance = true; idle(); assertTrue("it arrives all the same: ${v.away}", v.placed)
        rule.mainClock.advanceTimeBy(400); if (!v.chrome) tap(); rule.mainClock.advanceTimeBy(400); assertTrue(v.chrome && seen())
        // a touch while the last bit of a turn is still under way
        for (on in listOf(false, true)) for (wait in listOf(200L, 300L, 400L, 500L)) {
            val id = v.id
            rule.mainClock.autoAdvance = false
            rule.onRoot().performTouchInput { turn() }
            rule.mainClock.advanceTimeBy(wait)
            rule.onRoot().performTouchInput { click(mid) }
            rule.mainClock.autoAdvance = true; idle()
            assertEquals("$wait", on, v.chrome); assertEquals("$wait", on, seen()); assertEquals("$wait", id - 1, v.id); assertEquals(v.index.toFloat(), v.pos, .001f); assertTrue(v.still && v.zoom == 1f)
            rule.mainClock.advanceTimeBy(400)
            if (wait != 500L) { tap(); rule.mainClock.advanceTimeBy(400); assertEquals(!on, v.chrome) }
        }
        // two touches zoom, and two more bring everything back as it was
        fun twice() { rule.onRoot().performTouchInput { doubleClick(mid) }; idle(); rule.mainClock.advanceTimeBy(400) }
        for (on in listOf(true, false)) {
            if (v.chrome != on) { tap(); rule.mainClock.advanceTimeBy(400) }
            twice(); assertTrue(v.zoom > 2 && !v.chrome); twice(); assertEquals(1f, v.zoom, .001f); assertEquals(on, v.chrome)
        }
        // a swipe right after a touch is a swipe, and the touch counts as well
        rule.mainClock.autoAdvance = false
        val id = v.id
        rule.onRoot().performTouchInput { click(mid) }; rule.mainClock.advanceTimeByFrame(); assertTrue("at once", v.chrome)
        rule.onRoot().performTouchInput { turn() }
        rule.mainClock.autoAdvance = true; idle(); assertTrue(v.chrome && seen()); assertEquals(id - 1, v.id)
        // they come and go in the same moment, and with them the color around the photo
        rule.mainClock.advanceTimeBy(400); rule.mainClock.autoAdvance = false
        fun look(x: Int, y: Int) = rule.onRoot().captureToImage().toPixelMap()[x, y]
        val bar = look(4, 4)
        repeat(3) {
            assertEquals("above the photo", bar, look(206, 200)); assertEquals("below it", bar, look(206, 700)); assertTrue(bar != androidx.compose.ui.graphics.Color.Black)
            rule.onRoot().performTouchInput { click(mid) }; rule.mainClock.advanceTimeByFrame()
            assertTrue("at once", !v.chrome)
            for ((x, y) in listOf(4 to 4, 206 to 200, 206 to 700, 206 to 890)) assertEquals("black at once: $x, $y", androidx.compose.ui.graphics.Color.Black, look(x, y))
            rule.mainClock.advanceTimeByFrame(); assertTrue("nothing to read out", !seen())
            rule.mainClock.advanceTimeBy(400)
            rule.onRoot().performTouchInput { click(mid) }; rule.mainClock.advanceTimeByFrame()
            assertTrue("back at once", v.chrome); assertEquals(bar, look(4, 4)); assertEquals(1f, v.upper.value, 0f)
            assertTrue("with the words on it", rule.onRoot().captureToImage().toPixelMap().let { p -> (60..200).any { x -> p[x, 20] != bar } })
            rule.mainClock.advanceTimeByFrame(); assertTrue(seen())
            rule.mainClock.advanceTimeBy(400)
        }
        rule.mainClock.autoAdvance = true; idle()
    }

    /** While photos change, one date and time is there at every moment, as clear as when nothing moves. */
    @Test fun datesDontBlink() {
        rule.onRoot().performTouchInput { click(Offset(60f, 180f)) }; idle()
        val v = m.viewer!!
        rule.mainClock.autoAdvance = false
        fun ink(): Float { val p = rule.onRoot().captureToImage().toPixelMap(); var n = 0f; for (y in 6 until 52) for (x in 58 until 240) n += p[4, 4].red - p[x, y].red; return n }
        val full = ink(); assertTrue("$full", full > 100)
        val all = ArrayList<Float>()
        repeat(4) { k ->
            rule.onRoot().performTouchInput { down(Offset(300f, 450f)) }
            for (i in 1..8) { rule.onRoot().performTouchInput { moveTo(Offset(300f - i * 27, 450f), 14); if (i == 8) up() }; rule.mainClock.advanceTimeByFrame(); all += ink() }
            // some follow at once, before the bars know which photo it is
            repeat(if (k % 2 == 0) 5 else 30) { rule.mainClock.advanceTimeByFrame(); all += ink() }
        }
        assertEquals(996L, v.id)
        assertTrue("$full, then $all", all.all { it > full * .75f && it < full * 1.3f })
        rule.mainClock.autoAdvance = true; idle()
    }

    /** The details come up wherever a pull begins, also on a button or the filmstrip, and nothing else happens then. */
    @Test fun pullFromAnywhere() {
        rule.onRoot().performTouchInput { click(Offset(60f, 180f)) }; idle()
        val v = m.viewer!!
        fun mid(n: androidx.compose.ui.test.SemanticsNodeInteraction) = n.fetchSemanticsNode().boundsInRoot.center
        val spots = listOf(mid(rule.onNodeWithText("Share")), mid(rule.onNodeWithText("Delete")), mid(rule.onNodeWithContentDescription("Filmstrip")) + Offset(60f, 0f), Offset(140f, 895f), Offset(206f, 450f), Offset(206f, 700f))
        for (at in spots) for (quick in listOf(false, true)) {
            val id = v.id
            rule.onRoot().performTouchInput { down(at); if (quick) { moveTo(at - Offset(4f, 60f), 20); moveTo(at - Offset(8f, 130f), 20) } else for (i in 1..14) moveTo(at - Offset(i * 1f, i * 24f), 16); up() }; idle()
            assertEquals("$at $quick", 1f, v.info, .001f); assertEquals(id, v.id); assertTrue(m.sheet == null && !v.edit && v.still)
            assertNull(org.robolectric.Shadows.shadowOf(rule.activity).nextStartedActivity)
            back(); assertEquals(0f, v.info, .001f); assertNotNull(m.viewer)
        }
        // a small one goes back, and one sideways on the filmstrip still turns photos
        val s = spots[2]
        rule.onRoot().performTouchInput { down(s); for (i in 1..10) moveTo(s - Offset(0f, i * 6f), 40); advanceEventTime(200); move(); up() }; idle()
        assertEquals(0f, v.info, .001f); assertEquals(1000L, v.id)
        rule.onRoot().performTouchInput { down(s); for (i in 1..10) moveTo(s - Offset(i * 12f, 0f), 30); advanceEventTime(200); move(); up() }; idle()
        assertEquals(0f, v.info, .001f); assertTrue(v.id < 1000L)
        // right after a swipe to the next photo, while that one still comes in
        for (wait in listOf(60L, 120L, 200L, 300L, 500L)) {
            val id = v.id
            rule.mainClock.autoAdvance = false
            rule.onRoot().performTouchInput { turn() }
            rule.mainClock.advanceTimeBy(wait)
            rule.onRoot().performTouchInput { down(Offset(206f, 600f)); for (i in 1..12) moveTo(Offset(206f + i, 600f - i * 24f), 16); up() }
            rule.mainClock.autoAdvance = true; idle()
            assertEquals("$wait", 1f, v.info, .001f); assertEquals("$wait", id - 1, v.id); assertEquals(v.index.toFloat(), v.pos, .001f); assertTrue(v.still)
            back(); assertEquals(0f, v.info, .001f)
        }
    }

    /** A video takes no touch for itself: over it everything works as over a photo. */
    @Test fun touchesOverAVideo() {
        val l = m.lib!!
        rule.runOnUiThread { Model::class.java.getDeclaredMethod("setLib", Library::class.java).apply { isAccessible = true }.invoke(m, Library(l.items.map { if (it.id == 999L) it.copy(video = true, mime = "video/mp4", dur = 60_000) else it }, emptyList())); m.change { it.copy(autoPlay = false) } }; idle()
        fun open(): com.surge.gallery.ui.ViewerState { rule.runOnUiThread { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.shown }, 999L, null) }; idle()
            // there is no such file, so it plays nothing, but it takes the place that it would have; paused, as the time that runs on never comes to rest
            val v = m.viewer!!; rule.runOnUiThread { v.play = com.surge.gallery.image.Play(rule.activity, v.item!!, m.vault, null, true) { }.also { it.toggle() } }; idle(); assertNotNull(v.play); return v
        }
        var v = open()
        rule.onRoot().performTouchInput { click(Offset(206f, 450f)) }; idle(); assertTrue(!v.chrome); assertNotNull(v.play)
        rule.onRoot().performTouchInput { advanceEventTime(900); click(Offset(206f, 450f)) }; idle(); assertTrue(v.chrome); assertNotNull(v.play)
        rule.onRoot().performTouchInput { down(Offset(206f, 600f)); for (i in 1..12) moveTo(Offset(206f + i, 600f - i * 24f), 16); up() }; idle(); assertEquals(1f, v.info, .001f); assertNotNull(v.play)
        back(); assertEquals(0f, v.info, .001f); assertNotNull(v.play)
        rule.onRoot().performTouchInput { turn() }; idle(); assertEquals("to the next one", 998L, v.id); assertNull(v.play)
        rule.runOnUiThread { m.viewer = null }; idle()
        v = open()
        rule.onRoot().performTouchInput { down(Offset(100f, 450f)); for (i in 1..8) moveTo(Offset(100f + i * 27, 450f), 14); up() }; idle(); assertEquals("and back to the one before", 1000L, v.id)
        rule.runOnUiThread { m.viewer = null }; idle()
        v = open()
        rule.onRoot().performTouchInput { doubleClick(Offset(200f, 450f)) }; idle(); assertTrue(v.zoom > 2)
        rule.onRoot().performTouchInput { advanceEventTime(900); doubleClick(Offset(200f, 450f)) }; idle(); assertEquals(1f, v.zoom, .01f)
        rule.onRoot().performTouchInput { swipeDown(300f, 700f, 200) }; idle(); assertNull(m.viewer)
    }

    /** The footer has the same height for a video as for a photo; what plays the video floats above it. */
    @Test fun oneFooterForAll() {
        fun top(n: androidx.compose.ui.test.SemanticsNodeInteraction) = n.fetchSemanticsNode().boundsInRoot
        fun feet() = listOf(top(rule.onNodeWithContentDescription("Filmstrip")), top(rule.onNodeWithText("Share")), top(rule.onNodeWithText("Delete")))
        rule.runOnUiThread { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.shown }, 999L, null) }; idle()
        val was = feet(); rule.onNodeWithText("Open video").assertDoesNotExist()
        rule.runOnUiThread { m.viewer = null; val l = m.lib!!; Model::class.java.getDeclaredMethod("setLib", Library::class.java).apply { isAccessible = true }.invoke(m, Library(l.items.map { if (it.id == 999L) it.copy(video = true, mime = "video/mp4", dur = 60_000) else it }, emptyList())); m.change { it.copy(autoPlay = false) } }; idle()
        run {
            rule.runOnUiThread { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.shown }, 999L, null) }; idle()
            val v = m.viewer!!
            assertEquals(was, feet())
            rule.runOnUiThread { v.play = com.surge.gallery.image.Play(rule.activity, v.item!!, m.vault, null, true) { }.also { it.toggle() } }; idle()
            assertEquals("nothing moves when it plays", was, feet())
            // from right to left: sound, from the start, and the video in a player of its own, right above the footer
            val sound = top(rule.onNodeWithContentDescription("Sound on")); val start = top(rule.onNodeWithContentDescription("Play from the start")); val open = top(rule.onNodeWithText("Open video"))
            assertTrue("$sound ${was[0]}", sound.bottom <= was[0].top && sound.bottom > was[0].top - 30 && sound.right > 380)
            assertEquals("in the middle", rule.onRoot().fetchSemanticsNode().boundsInRoot.center.x, open.center.x, 1f); assertEquals(sound.top, open.top, .5f)
            assertEquals("a circle, and a finger finds a bit more of it", sound.width - 8, sound.height - 14, .5f); assertEquals(sound.size, start.size); assertEquals(sound.top, start.top, .5f)
            assertTrue(start.right <= sound.left && open.right < start.left)
            // the time is a pill below the header, on the left
            val time = top(rule.onNodeWithText("1:00")); assertEquals("all equally high", time.height, open.height, .5f); assertEquals(time.height, sound.height, .5f)
            assertTrue("$time", time.left < 60 && time.top > 60 && time.top < 130)
            // they work, and a touch on them doesn't hide the tools
            rule.onNodeWithContentDescription("Sound on").performClick(); idle(); assertTrue(!v.play!!.muted); assertTrue(v.chrome)
            rule.onNodeWithContentDescription("Mute").performClick(); idle(); assertTrue(v.play!!.muted); assertTrue(v.chrome)
            // another app was on screen, and the player gets a new and empty place to draw on
            rule.runOnUiThread { val p = v.play!!; val old = android.view.Surface(android.graphics.SurfaceTexture(0)); p.show(old); p.onRenderedFirstFrame(); assertTrue(p.shown); p.hide(old); assertTrue("not black", !p.shown); p.onRenderedFirstFrame(); assertTrue(p.shown) }; idle()
            // a pull that begins on them brings up the details as well
            val at = start.center
            rule.onRoot().performTouchInput { down(at); for (i in 1..12) moveTo(at + Offset(i * 1f, -i * 24f), 16); up() }; idle(); assertEquals(1f, v.info, .001f); back(); assertEquals(0f, v.info, .001f)
            assertEquals(was, feet())
            // the next photo doesn't have them
            rule.onRoot().performTouchInput { turn() }; idle(); assertEquals(998L, v.id); rule.onNodeWithContentDescription("Sound on").assertDoesNotExist(); rule.onNodeWithText("Open video").assertDoesNotExist(); assertEquals(was, feet())
            rule.runOnUiThread { m.viewer = null }; idle()
        }
    }

    /** While a photo hangs on a finger a second one may come: it turns and grows with both, and only letting go decides. */
    @Test fun turnWhileDragging() {
        fun open(): com.surge.gallery.ui.ViewerState { rule.runOnUiThread { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.shown }, 999L, null) }; idle(); return m.viewer!! }
        var v = open()
        // one finger pulls it down, the second one joins
        rule.onRoot().performTouchInput {
            down(0, Offset(140f, 400f)); for (i in 1..8) { updatePointerTo(0, Offset(140f, 400f + i * 10)); move(16) }
            down(1, Offset(300f, 480f)); for (i in 1..4) { updatePointerBy(0, Offset(0f, 1f)); move(16) }
        }; rule.mainClock.advanceTimeBy(300)
        assertNotNull("a second finger doesn't send it back", m.viewer); assertTrue("${v.away}", v.away.getDistance() > 40); assertEquals("its place in the grid is empty", 999L, v.absent)
        // the right finger goes around the left one, and away from it
        rule.onRoot().performTouchInput { for (i in 1..12) { updatePointerTo(1, Offset(140f + 160 + i * 3, 480f + i * 11)); move(16) } }; rule.mainClock.advanceTimeBy(60)
        assertEquals(34f, v.turn, 4f); assertTrue("${v.grow}", v.grow > 1.2f); assertEquals("this is no zoom", 1f, v.zoom, .001f)
        // one of them leaves: it stays as it is and follows the other
        val turn = v.turn
        rule.onRoot().performTouchInput { up(1); for (i in 1..6) { updatePointerBy(0, Offset(8f, 0f)); move(16) } }; rule.mainClock.advanceTimeBy(60)
        assertNotNull(m.viewer); assertEquals(turn, v.turn, .5f)
        rule.onRoot().performTouchInput { up(0) }; idle(); assertNull("back to the others", m.viewer)

        // hardly moved: it goes back to its place
        v = open()
        rule.onRoot().performTouchInput { down(0, Offset(140f, 400f)); for (i in 1..5) { updatePointerTo(0, Offset(140f, 400f + i * 8)); move(16) }; down(1, Offset(300f, 440f)); for (i in 1..5) { updatePointerBy(0, Offset(0f, -7f)); updatePointerBy(1, Offset(0f, -7f)); move(16) }; up(1); advanceEventTime(200); up(0) }; idle()
        assertTrue(m.viewer === v); assertEquals(0f, v.turn, .01f); assertEquals(1f, v.grow, .001f); assertEquals(Offset.Zero, v.away); assertNull(v.absent)

        // two fingers that come together take it off its place; two that go apart still look closer
        rule.onRoot().performTouchInput { down(0, Offset(110f, 300f)); down(1, Offset(300f, 600f)); for (i in 1..10) { updatePointerBy(0, Offset(6f, 9f)); updatePointerBy(1, Offset(-6f, -9f)); move(16) } }; rule.mainClock.advanceTimeBy(60)
        assertTrue("${v.grow}", v.grow < .8f); assertEquals(999L, v.absent)
        rule.onRoot().performTouchInput { up(1); up(0) }; idle(); assertNull(m.viewer)
        v = open()
        rule.onRoot().performTouchInput { down(0, Offset(180f, 400f)); down(1, Offset(230f, 480f)); for (i in 1..10) { updatePointerBy(0, Offset(-5f, -9f)); updatePointerBy(1, Offset(5f, 9f)); move(16) }; up(1); up(0) }; idle()
        assertTrue(m.viewer === v); assertTrue("${v.zoom}", v.zoom > 1.6f); assertEquals(1f, v.grow, .001f); assertEquals(0f, v.turn, .001f); assertNull(v.absent)
        rule.runOnUiThread { m.viewer = null }; idle()

        // the system takes the touch away: it goes back
        v = open()
        rule.onRoot().performTouchInput { down(0, Offset(140f, 400f)); for (i in 1..8) { updatePointerTo(0, Offset(140f, 400f + i * 10)); move(16) }; down(1, Offset(300f, 480f)); for (i in 1..6) { updatePointerBy(1, Offset(0f, 20f)); move(16) }; cancel() }; idle()
        assertTrue("whole again or gone, nothing between", m.viewer == null || v.placed)
        rule.runOnUiThread { m.viewer = null }; idle()
    }

    /** The layer a video plays on moves out of the way when it is dragged; both fingers still have to arrive together. */
    @Test fun turnAVideo() {
        rule.runOnUiThread { val l = m.lib!!; Model::class.java.getDeclaredMethod("setLib", Library::class.java).apply { isAccessible = true }.invoke(m, Library(l.items.map { if (it.id == 999L) it.copy(video = true, mime = "video/mp4", dur = 60_000) else it }, emptyList())); m.change { it.copy(autoPlay = false) } }; idle()
        fun open(): com.surge.gallery.ui.ViewerState {
            rule.runOnUiThread { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.shown }, 999L, null) }; idle()
            val v = m.viewer!!
            rule.runOnUiThread { v.play = com.surge.gallery.image.Play(rule.activity, v.item!!, m.vault, null, true) { }.also { it.toggle(); it.onRenderedFirstFrame() } }; idle()
            return v
        }
        var v = open()
        rule.onRoot().performTouchInput { down(0, Offset(140f, 400f)); for (i in 1..8) { updatePointerTo(0, Offset(140f, 400f + i * 10)); move(16) } }; rule.mainClock.advanceTimeBy(300)
        // on a phone this is what the video shows right now; there is no such thing here
        rule.runOnUiThread { v.frame = com.surge.gallery.image.Thumb(android.graphics.Bitmap.createBitmap(90, 160, android.graphics.Bitmap.Config.ARGB_8888), com.surge.gallery.image.Thumbs.L, 0) }; rule.mainClock.advanceTimeBy(100)
        rule.onRoot().performTouchInput { down(1, Offset(300f, 480f)); for (i in 1..4) { updatePointerBy(0, Offset(0f, 1f)); move(16) } }; rule.mainClock.advanceTimeBy(300)
        rule.onRoot().performTouchInput { for (i in 1..12) { updatePointerTo(1, Offset(140f + 160 + i * 3, 480f + i * 11)); move(16) } }; rule.mainClock.advanceTimeBy(60)
        assertEquals(34f, v.turn, 4f); assertTrue("${v.grow}", v.grow > 1.2f)
        // one finger leaves, and it hangs on
        rule.onRoot().performTouchInput { up(1); for (i in 1..6) { updatePointerBy(0, Offset(8f, 0f)); move(16) } }; rule.mainClock.advanceTimeBy(60)
        assertNotNull(m.viewer); assertEquals(34f, v.turn, 4f)
        rule.onRoot().performTouchInput { up(0) }; idle(); assertNull("back to the others", m.viewer)
        // fingers that come together take it off its place as well, and hardly moved it goes back and plays on
        v = open()
        rule.onRoot().performTouchInput { down(0, Offset(110f, 300f)); down(1, Offset(300f, 600f)); for (i in 1..10) { updatePointerBy(0, Offset(6f, 9f)); updatePointerBy(1, Offset(-6f, -9f)); move(16) } }; rule.mainClock.advanceTimeBy(60)
        assertTrue("${v.grow}", v.grow < .8f)
        rule.onRoot().performTouchInput { for (i in 1..10) { updatePointerBy(0, Offset(-6f, -9f)); updatePointerBy(1, Offset(6f, 9f)); move(16) }; up(1); up(0) }; idle()
        assertTrue(m.viewer === v); assertTrue(v.placed); assertNull(v.frame); assertEquals(0f, v.turn, .01f)
        // a touch still hides the tools, and a pull still brings up the details
        rule.mainClock.advanceTimeBy(500)
        rule.onRoot().performTouchInput { down(Offset(200f, 400f)); up() }; idle(); assertTrue(!v.chrome)
        rule.mainClock.advanceTimeBy(500)
        rule.onRoot().performTouchInput { down(Offset(200f, 400f)); up() }; idle(); assertTrue(v.chrome)
        rule.onRoot().performTouchInput { down(Offset(200f, 500f)); for (i in 1..12) moveTo(Offset(200f, 500f - i * 24f), 16); up() }; idle(); assertEquals(1f, v.info, .001f)
    }

    /** Somebody with a name is asked about, where Gallery isn't sure: at some visits only, one face at a time, and each answer shows. */
    @Test fun isThisThemToo() {
        val who = m.shown.take(12).map { it.id }
        com.surge.gallery.image.Eyes.make = { _, _ -> Known { val i = who.indexOf(it.id); when { i in 0..5 -> listOf(Known.face("ana", it.id)); i in 6..8 -> listOf(Known.face("young ana", it.id, kin = "ana" to .56f)); i in 9..11 -> listOf(Known.face("cousin", it.id, kin = "ana" to .52f)); else -> emptyList() } } }
        rule.activity.deleteDatabase("people.db")
        val quiz = rule.activity.getSharedPreferences("quiz", 0); quiz.edit().clear().commit()
        fun next(n: Int) = quiz.edit().putInt("left", n).commit()
        fun there() = rule.onAllNodes(androidx.compose.ui.test.hasText("Is this Ana, too?")).fetchSemanticsNodes().size == 1
        rule.runOnUiThread { m.people.free = { true }; m.learn() }; wait { m.persons.size == 3 && m.people.asked }
        val ana = m.persons.first { it.ids.size == 6 }.id
        fun visit() { rule.runOnUiThread { m.open(Page.Someone(m, ana)) }; idle(); rule.mainClock.advanceTimeBy(600); idle(); Thread.sleep(150); idle(); rule.mainClock.advanceTimeBy(600); idle() }
        next(0); visit(); assertTrue("not about somebody without a name", !there()); assertEquals("and that doesn't count", 0, quiz.getInt("left", -1)); back()
        rule.runOnUiThread { m.call(m.person(ana)!!, "Ana", "Silva") }; wait { m.person(ana)?.first == "Ana" }
        // the quiet visits
        next(2); visit(); assertTrue(!there()); back(); visit(); assertTrue(!there()); back()
        visit(); wait { there() }
        assertTrue("then it is quiet for a while", quiz.getInt("left", -1) in 3..7)
        fun asked() = (m.pages.last() as Page.Someone).ask!!
        rule.onNodeWithContentDescription("Who is this?").performClick(); idle()
        val v = m.viewer!!; assertEquals(3, v.items.size); assertEquals(asked().ids.toSet(), v.items.map { it.id }.toSet()); back(); assertNull(m.viewer); assertTrue(there())
        // the X takes it away, nothing takes its place, and it is never asked again
        val shut = asked().ids.toSet()
        rule.onNodeWithContentDescription("Close").performClick(); idle(); rule.mainClock.advanceTimeBy(900); idle()
        assertTrue("closed is closed", !there()); assertNull((m.pages.last() as Page.Someone).ask); assertEquals(6, m.person(ana)!!.ids.size); back()
        repeat(4) { next(0); visit(); wait { there() }; assertTrue("not the closed one", asked().ids.toSet() != shut); (m.pages.last() as Page.Someone).ask = null; back() }
        // yes: the photos are there, and a message leads to them
        quiz.edit().clear().commit(); val young = who.slice(6..8).toSet()
        fun ask(ids: Set<Long>) { while (true) { next(0); visit(); wait { there() }; if (asked().ids.toSet() == ids) return; (m.pages.last() as Page.Someone).ask = null; back() } }
        ask(young); rule.onNodeWithText("Yes adds 3 photos").assertExists()
        rule.onNodeWithText("Yes").performClick(); wait { m.person(ana)!!.ids.size == 9 }; rule.mainClock.advanceTimeBy(600); idle()
        assertTrue(!there()); assertEquals("3 photos added to Ana", m.note!!.text)
        rule.onNodeWithText("Show").performClick(); idle(); assertEquals(young, m.viewer!!.items.map { it.id }.toSet()); back(); back()
        // no: a word about it, and never again
        ask(who.slice(9..11).toSet()); rule.onNodeWithText("No").performClick(); wait { m.note?.text?.startsWith("Okay, not Ana.") == true }
        assertEquals(who.slice(0..8).toSet(), m.person(ana)!!.ids.toSet()); assertEquals(2, m.persons.size); back()
        next(0); visit(); assertTrue("nothing left to ask", !there())
        back()
    }

    /** The title above the strip leads to a page with the photos that the strip has this time. */
    @Test fun momentsHaveAPage() {
        rule.runOnUiThread { m.change { it.copy(homeFrom = "/p/Camera") }; m.tab = 0 }; idle()
        fun open() { rule.onNodeWithText("Moments").performClick(); idle() }
        open()
        val p = m.pages.last() as Page.Photos
        assertEquals("moments", p.what); assertEquals(60, p.ids.toSet().size); assertTrue(p.ids.all { m.lib!!.byId[it]!!.dir == "/p/Camera" })
        rule.onNodeWithText("60 random photos").assertExists()
        rule.onRoot().performTouchInput { click(Offset(60f, 180f)) }; idle()
        val v = m.viewer!!
        assertEquals("the same ones in the same order", p.ids, v.items.map { it.id }); assertEquals(p.ids[0], v.id)
        back(); assertNull(m.viewer); back(); assertTrue(m.pages.isEmpty())
        // the strip opens the same photos, and they stay as long as Gallery is open
        open(); assertEquals(p.ids, (m.pages.last() as Page.Photos).ids); back()
        rule.onNodeWithContentDescription("Random photos").performTouchInput { click(Offset(100f, 60f)) }; idle()
        assertEquals(p.ids, m.viewer!!.items.map { it.id })
        back(); idle(); assertTrue(m.viewer == null && m.pages.isEmpty())
    }

    /** The phone's own bars go with the tools. Nothing behind the photo may notice: it would all be arranged anew with every step, and that was the stutter. */
    @Test fun barsMoveNothing() {
        val shots = ArrayList<com.surge.gallery.image.Shot>()
        com.surge.gallery.image.Maps.fake = { s -> shots += s; android.graphics.Bitmap.createBitmap(s.w, s.h, android.graphics.Bitmap.Config.ARGB_8888) }
        try {
            rule.runOnUiThread { androidx.core.view.WindowCompat.setDecorFitsSystemWindows(rule.activity.window, false) }
            fun bars(part: Float) {
                val on = android.graphics.Insets.of(0, 48, 0, 0); val low = android.graphics.Insets.of(0, 0, 0, 24)
                val b = android.view.WindowInsets.Builder()
                    .setInsetsIgnoringVisibility(android.view.WindowInsets.Type.statusBars(), on).setInsetsIgnoringVisibility(android.view.WindowInsets.Type.navigationBars(), low)
                    .setInsets(android.view.WindowInsets.Type.statusBars(), android.graphics.Insets.of(0, (48 * part).toInt(), 0, 0)).setInsets(android.view.WindowInsets.Type.navigationBars(), android.graphics.Insets.of(0, 0, 0, (24 * part).toInt()))
                    .setVisible(android.view.WindowInsets.Type.systemBars(), part > 0)
                rule.runOnUiThread { rule.activity.window.decorView.dispatchApplyWindowInsets(b.build()) }; idle()
            }
            rule.runOnUiThread { m.scope.launch { for (i in 0 until 5) m.info.setPlace(m.shown[i].id, doubleArrayOf(6.0329, 80.2168)) } }
            wait { m.towns!!.sumOf { it.list.size } == 5 }
            bars(1f)
            fun map() = rule.onNodeWithContentDescription("Map, 5 items").fetchSemanticsNode().let { n -> generateSequence(n) { it.parent }.map { it.boundsInRoot }.toList().toString() }
            for (t in listOf(3, 0, 1, 2)) {
                rule.runOnUiThread { m.tab = t }; idle()
                fun all(): String { val out = StringBuilder(); fun go(n: androidx.compose.ui.semantics.SemanticsNode) { out.append(n.boundsInRoot); n.children.forEach(::go) }; go(rule.onRoot(true).fetchSemanticsNode()); return out.toString() }
                val was = all(); val n = shots.size
                if (t == 3) assertTrue("there is a map: ${map()}", n > 0)
                for (p in listOf(.8f, .5f, .2f, 0f, .4f, 1f)) { bars(p); assertEquals("tab $t at $p", was, all()) }
                assertEquals("no other maps", n, shots.size)
            }
        } finally { com.surge.gallery.image.Maps.fake = null }
    }

    /** More: the cards in their order, and the words about the backup lead to its settings. */
    @Test fun moreInOrder() {
        rule.runOnUiThread { m.tab = 3 }; idle()
        fun y(t: String) = rule.onNodeWithText(t).fetchSemanticsNode().boundsInRoot.top
        val map = rule.onNodeWithContentDescription("Map").fetchSemanticsNode().boundsInRoot
        // its title stands above it; nothing is written on the map itself
        val title = rule.onNodeWithText("Map").fetchSemanticsNode().boundsInRoot
        assertEquals(8f, map.top - title.bottom, 1f)
        assertTrue("$map", map.bottom <= y("Backup is off") && map.height > 90)
        // ten pieces of the same size in two columns, with the same gap between all of them
        val cards = listOf("Favorites", "Private", "Videos", "Motion photos", "Selfies", "Portrait", "Panorama", "Photo sphere", "Clean up", "Trash").map { rule.onNodeWithText(it).fetchSemanticsNode().boundsInRoot }
        for ((i, c) in cards.withIndex()) {
            assertEquals(cards[0].width, c.width, 1f); assertEquals(cards[0].height, c.height, 1f)
            assertEquals(cards[i % 2].left, c.left, 1f)
            if (i % 2 == 1) { assertEquals(cards[i - 1].top, c.top, 1f); assertEquals(7f, c.left - cards[i - 1].right, 1f) }
            if (i > 1) assertEquals(7f, c.top - cards[i - 2].bottom, 1f)
        }
        assertTrue(cards.last().bottom < title.top && title.top < y("Backup is off"))
        for (t in listOf("Media types", "Tidy up")) assertTrue(rule.onAllNodesWithText(t).fetchSemanticsNodes().isEmpty())
        // the real map can't run here
        rule.runOnUiThread { m.change { it.copy(online = false) } }; idle()
        rule.onNodeWithContentDescription("Map").performClick(); idle()
        assertTrue(m.pages.last() is Page.Map); rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; idle(); assertTrue(m.pages.isEmpty())
        rule.onNodeWithText("Backup is off").performClick(); idle()
        assertTrue((m.pages.last() as Page.Setting).what == com.surge.gallery.ui.Setting.BACKUP)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; idle(); assertTrue(m.pages.isEmpty())
    }

    /** Home fits on the screen: the hint, the people, the places, the moments. Dragging it up moves nothing. */
    @Test fun homeStandsStill() {
        rule.runOnUiThread { m.tab = 0; m.scope.launch { for (i in 0 until 5) m.info.setPlace(m.shown[i].id, doubleArrayOf(6.0329, 80.2168)) } }
        wait { m.towns!!.sumOf { it.list.size } == 5 }; idle()
        fun l() = listOf(rule.onNodeWithText(m.hint), rule.onNodeWithText("People"), rule.onNodeWithText("Places"), rule.onNodeWithContentDescription("Galle, 5 photos"), rule.onNodeWithText("Moments"), rule.onNodeWithContentDescription("Random photos")).map { it.fetchSemanticsNode().boundsInRoot }
        val was = l()
        assertEquals(was.map { it.top }.sorted(), was.map { it.top }); assertTrue("$was", was.zipWithNext().all { (a, b) -> a.bottom <= b.top + 1 })
        rule.onRoot().performTouchInput { down(Offset(330f, 80f + 20)); for (i in 1..10) moveTo(Offset(330f, 700f - i * 40), 16); up() }; idle()
        rule.onRoot().performTouchInput { down(Offset(200f, was[1].center.y)); for (i in 1..10) moveTo(Offset(200f, was[1].center.y - i * 10), 16); up() }; idle()
        assertEquals(was, l())
    }

    /** The row with the towns on Home, the page with all of them, and the photos of one. */
    @Test fun towns() {
        assertTrue(m.towns!!.isEmpty())
        rule.runOnUiThread { m.tab = 0 }; idle()
        // the photos weren't looked at yet, so nobody can say that there are no places
        rule.onNodeWithText("Nothing yet. Photos show up here", substring = true).assertDoesNotExist()
        rule.runOnUiThread { m.info.learn(m.scope, m.shown, m.shown) }; wait { m.nowhere }; idle()
        rule.onNodeWithText("Nothing yet. Photos show up here", substring = true).assertExists()
        val galle = doubleArrayOf(6.0329, 80.2168); val paris = doubleArrayOf(48.8566, 2.3522)
        rule.runOnUiThread { m.scope.launch { for (i in 0 until 5) m.info.setPlace(m.shown[i].id, galle); for (i in 5 until 7) m.info.setPlace(m.shown[i].id, paris) } }
        wait { m.towns!!.sumOf { it.list.size } == 7 }; assertEquals(listOf("Galle" to 5, "Paris" to 2), m.towns!!.map { it.name to it.list.size }); idle()
        rule.onNodeWithContentDescription("Galle, 5 photos").assertExists()
        rule.onNodeWithText("Places").performClick(); idle()
        rule.onNodeWithText("2 places in 2 countries").assertExists(); rule.onNodeWithContentDescription("Galle, Sri Lanka, 5").assertExists()
        rule.onNodeWithContentDescription("Paris, France, 2").performClick(); idle()
        rule.onNodeWithText("2 items, France").assertExists()
        // another photo turns out to be from there
        rule.runOnUiThread { m.scope.launch { m.info.setPlace(m.shown[9].id, paris) } }; wait { rule.onAllNodesWithText("3 items, France").fetchSemanticsNodes().isNotEmpty() }
        // and when all of them went away the page closes
        val gone = listOf(5, 6, 9).map { m.shown[it].id }.toSet()
        rule.runOnUiThread { Model::class.java.getDeclaredMethod("setLib", Library::class.java).apply { isAccessible = true }.invoke(m, Library(m.lib!!.items.filter { it.id !in gone }, emptyList())) }
        wait { m.pages.none { it is Page.Photos } }; assertEquals(listOf("Galle"), m.towns!!.map { it.name })
        rule.onNodeWithText("1 place").assertExists()
    }

    @Test fun namesInThePhoto() {
        meet()
        val ana = m.persons[0].id
        rule.runOnUiThread { m.call(m.persons[0], "Ana", "") }
        wait { m.person(ana)?.name == "Ana" }
        rule.runOnUiThread { m.tab = 1; m.viewer = com.surge.gallery.ui.ViewerState(m, { m.photos }, 1000L, null) }
        wait { m.viewer!!.who?.second?.size == 2 }
        assertTrue("only when asked for", rule.onAllNodesWithText("Ana").fetchSemanticsNodes().isEmpty())
        rule.onNodeWithContentDescription("Show names").performClick(); idle()
        // it points at the face
        val at = rule.onNodeWithText("Ana").fetchSemanticsNode().boundsInRoot
        val w = m.viewer!!.size.width; val h = w * .75f; val top = (m.viewer!!.size.height - h) / 2
        assertEquals(.2f * w, at.center.x, 3f); assertTrue(at.top > top + .5f * h && at.top < top + .5f * h + 24)
        rule.onNodeWithText("Ana").performClick(); idle()
        assertEquals(ana, (m.pages.last() as Page.Someone).id)
        assertNotNull("the photo is still open below", m.viewer)
        // choosing photos there ends first, then the page, and the photo is there again
        rule.runOnUiThread { m.sel = com.surge.gallery.ui.Selection(com.surge.gallery.ui.Kind.PHOTO, (m.pages.last() as Page.Someone).grid, emptySet()) }; idle()
        back(); assertNull(m.sel); assertEquals(1, m.pages.size)
        back(); assertTrue(m.pages.isEmpty() && m.viewer?.id == 1000L)
        rule.onNodeWithText("Ana").performClick(); idle()
        rule.runOnUiThread { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.photos }, 1000L, null).apply { names = true } }; wait { m.viewer!!.who?.second?.size == 2 }
        rule.onNodeWithText("Ana").performClick(); idle()
        assertEquals(2, m.pages.size)
        rule.runOnUiThread { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.photos }, 1000L, null).apply { names = true } }; wait { m.viewer!!.who?.second?.size == 2 }
        assertEquals("their page only once", 1, m.pages.size)
        rule.runOnUiThread { m.pages.clear() }; idle()
        // somebody who is in no other photo can get a name right here
        rule.mainClock.autoAdvance = false
        fun frames() = repeat(20) { ShadowLooper.idleMainLooper(); Thread.sleep(5); rule.mainClock.advanceTimeBy(50) }
        rule.onNodeWithText("Add name").performClick(); frames()
        rule.onNodeWithText("First name").performTextInput("Cleo"); frames()
        rule.onNodeWithText("Save").performClick(); frames()
        rule.mainClock.autoAdvance = true
        wait { m.persons.any { it.name == "Cleo" } }
        rule.onNodeWithText("Cleo").assertExists()
        // a touch on the photo takes everything away, and the next photo without anybody has no button
        rule.onRoot().performTouchInput { click(Offset(200f, 760f)) }; idle(); idle()
        assertTrue(!m.viewer!!.chrome && rule.onAllNodesWithText("Cleo").fetchSemanticsNodes().isEmpty())
        rule.onRoot().performTouchInput { click(Offset(200f, 760f)) }; idle(); idle()
        rule.onRoot().performTouchInput { turn() }; idle()
        assertEquals(999L, m.viewer!!.id)
        assertTrue(rule.onAllNodesWithText("Ana").fetchSemanticsNodes().isEmpty() && rule.onAllNodes(androidx.compose.ui.test.hasContentDescription("Hide names")).fetchSemanticsNodes().isEmpty())
        // back at the first one they are still on
        rule.runOnUiThread { m.lock(listOf("/p/Camera"), true) }
        idle()
        rule.runOnUiThread { m.viewer = com.surge.gallery.ui.ViewerState(m, { m.lib!!.items }, 1000L, null) }; idle()
        assertTrue("behind a lock nobody is named", m.viewer!!.who!!.second.isEmpty())
    }

    @Test fun menusHidingAndCovers() {
        rule.runOnUiThread { m.tab = 2 }; idle()
        rule.onNodeWithContentDescription("More options").performClick(); idle()
        assertNotNull(m.menu)
        back(); assertNull(m.menu); assertEquals(2, m.tab)
        rule.onNodeWithContentDescription("More options").performClick(); idle()
        rule.onNodeWithText("Hide albums").performClick(); idle()
        assertTrue(m.pages.last() is Page.Hide)
        rule.onNodeWithText("Goa").performClick(); idle()
        assertEquals(setOf("/p/Goa"), m.prefs.tucked)
        assertTrue(m.shown.size == 320 && m.shown.none { it.dir == "/p/Goa" } && m.entries.none { it.album == "/p/Goa" })
        back()
        // any photo as the cover
        val pick = m.album("/p/Paris")[5]
        assertEquals(m.album("/p/Paris")[0].id, m.cover("/p/Paris")?.id)
        rule.runOnUiThread { m.setCover("/p/Paris", pick.id) }; idle()
        assertEquals(pick.id, m.cover("/p/Paris")?.id)
        rule.runOnUiThread { m.setCover("/p/Paris", 123456L) }; idle()
        assertEquals("a cover that is gone", m.album("/p/Paris")[0].id, m.cover("/p/Paris")?.id)
        rule.runOnUiThread { m.tuck(listOf("/p/Goa"), false, true) }; idle()
        assertEquals(400, m.shown.size)
    }

    @Test fun sameNamesAsOneAlbum() {
        val items = (0 until 30).map { i -> val d = listOf("/p/Camera", "/q/Camera", "/p/Food")[i % 3]; Item(100L - i, "$d/$i.jpg", d, 1000L - i, 0, 1, 400, 300, 0, "image/jpeg", false, false, day = 20251228) }
        rule.runOnUiThread {
            Model::class.java.getDeclaredMethod("setLib", Library::class.java).apply { isAccessible = true }.invoke(m, Library(items, emptyList()))
            m.change { it.withAll(listOf("/p/Camera", "/q/Camera", "/p/Food")) }
        }
        idle()
        fun cams() = m.entries.filter { it.album?.endsWith("/Camera") == true }
        assertEquals(2, cams().size)
        rule.runOnUiThread { m.change { it.copy(merge = true) } }; idle()
        assertEquals(1, cams().size)
        assertEquals(20, m.album(cams()[0].album!!).size)
        assertEquals(m.album(cams()[0].album!!).map { it.id }, m.album(cams()[0].album!!).map { it.id }.sortedDescending())
        // locking or hiding one means both
        rule.runOnUiThread { m.tuck(listOf(cams()[0].album!!), true, true) }; idle()
        assertTrue(cams().isEmpty() && m.shown.size == 10)
        rule.runOnUiThread { m.change { it.copy(merge = false) } }; idle()
        assertTrue(cams().isEmpty() && m.shown.size == 10)
    }

    @Test fun opensWithTheChosenTab() {
        fun next(f: (com.surge.gallery.data.Prefs) -> com.surge.gallery.data.Prefs): Int { rule.runOnUiThread { m.change(f) }; Thread.sleep(200); idle(); return Model(rule.activity.application).tab }
        assertEquals(0, next { it.copy(start = 0, last = 2) })
        assertEquals(2, next { it.copy(start = 2, last = 1) })
        assertEquals(3, next { it.copy(start = -1, last = 3) })
        next { com.surge.gallery.data.Prefs() }
    }

    /** The tab to start with is chosen on a page of its own. */
    @Test fun choosingTheStartTab() {
        rule.runOnUiThread { m.change { com.surge.gallery.data.Prefs() }; m.open(com.surge.gallery.ui.Page.Setting(com.surge.gallery.ui.Setting.GENERAL)) }; idle()
        rule.onNodeWithText("The tab used last").assertDoesNotExist()
        rule.onNodeWithText("Open Gallery with").performClick(); idle()
        assertTrue(m.pages.last { !it.going } is com.surge.gallery.ui.Page.Start)
        fun row(t: String) = rule.onNode(androidx.compose.ui.test.hasText(t) and androidx.compose.ui.test.isSelectable())
        row("Home").assertIsSelected()
        for (t in listOf("Photos", "Albums", "More")) row(t).assertIsNotSelected()
        row("Albums").performClick(); idle()
        assertEquals(2, m.prefs.start)
        row("Albums").assertIsSelected(); row("Home").assertIsNotSelected()
        rule.runOnUiThread { while (m.pages.isNotEmpty()) m.pages.removeAt(0); m.change { com.surge.gallery.data.Prefs() } }; idle()
    }

    /** The large map: who made it is said when it opens and not for long, and its look can be changed there. */
    @Test fun creditGoesAway() {
        com.surge.gallery.image.Maps.fake = { s -> android.graphics.Bitmap.createBitmap((s.w * s.density).toInt(), (s.h * s.density).toInt(), android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(s.paper.land) } }
        try {
            rule.runOnUiThread { m.change { it.copy(online = true, skin = "") }; m.open(com.surge.gallery.ui.Page.Map(doubleArrayOf(6.03, 80.22))) }; idle()
            rule.onNodeWithText("OpenStreetMap", substring = true).assertExists()
            rule.onNodeWithContentDescription("Show all photos").assertDoesNotExist()
            rule.mainClock.advanceTimeBy(5000)
            rule.onNodeWithText("OpenStreetMap", substring = true).assertDoesNotExist()
            rule.onNodeWithContentDescription("Map look").performClick(); idle()
            rule.onNodeWithText("Vintage").performClick(); idle()
            assertEquals("old", m.prefs.skin)
        } finally {
            rule.runOnUiThread { while (m.pages.isNotEmpty()) m.pages.removeAt(0); m.change { com.surge.gallery.data.Prefs() } }; idle()
            com.surge.gallery.image.Maps.fake = null
        }
    }

    /** 1.0.4 before it went out: after a new location was saved, the small map still showed the old place. */
    @Test fun smallMapFollowsThePlace() {
        val asked = ArrayList<Double>()
        com.surge.gallery.image.Maps.fake = { s -> asked += s.lat; android.graphics.Bitmap.createBitmap((s.w * s.density).toInt(), (s.h * s.density).toInt(), android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(if (s.lat > 7) 0xFFFF0000.toInt() else 0xFF0000FF.toInt()) } }
        try {
            val lat = androidx.compose.runtime.mutableDoubleStateOf(7.29)
            rule.runOnUiThread {
                m.change { it.copy(online = true) }
                rule.activity.setContent {
                    val at = lat.doubleValue
                    GalleryTheme(com.surge.gallery.data.Prefs(theme = "light")) { com.surge.gallery.ui.StillMap(m, Modifier.size(200.dp, 100.dp).testTag("map"), true, aim = remember(at) { { _, _ -> Triple(at, 80.0, 12.0) } }) }
                }
            }
            idle()
            fun middle() = rule.onNodeWithTag("map").captureToImage().toPixelMap()[100, 50].toArgb()
            assertEquals(0xFFFF0000.toInt(), middle())
            rule.runOnUiThread { lat.doubleValue = 6.03 }; idle()
            assertEquals(listOf(7.29, 6.03), asked)
            assertEquals(0xFF0000FF.toInt(), middle())
        } finally { com.surge.gallery.image.Maps.fake = null }
    }
}
