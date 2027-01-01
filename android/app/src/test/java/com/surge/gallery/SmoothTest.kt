package com.surge.gallery

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import com.surge.gallery.data.Item
import com.surge.gallery.data.Library
import com.surge.gallery.ui.GalleryTheme
import com.surge.gallery.ui.Screen
import com.surge.gallery.ui.ViewerState
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** What is set up again while something moves; on a phone that is what makes a movement stutter. */
@OptIn(InternalComposeTracingApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w412dp-h915dp-mdpi")
class SmoothTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var m: Model
    private val made = ArrayList<String>()
    private var on = false

    @Before fun start() {
        com.surge.gallery.image.Film.make = { _, _ -> Dud() }
        com.surge.gallery.image.Eyes.make = { _, _ -> Known { i -> listOfNotNull(
            Known.face("ana", i.id, l = .1f, r = .25f), if (i.id % 3 != 0L) Known.face("ben", i.id, l = .4f, r = .55f) else null, if (i.id % 2 == 0L) Known.face("cleo", i.id, l = .7f, r = .85f) else null
        ) } }
        m = Model(rule.activity.application)
        rule.activity.deleteDatabase("people.db")
        val dirs = listOf("Camera", "Paris", "Food", "Winter", "Goa").map { "/p/$it" }
        val items = (0 until 400).map { i -> Item(1000L - i, "${dirs[i % 5]}/$i.jpg", dirs[i % 5], 10_000L - i, 0, 1, 400, 300, 0, "image/jpeg", false, false, day = 20251228 - i / 20) }
        rule.runOnUiThread {
            Model::class.java.getDeclaredMethod("setLib", Library::class.java).apply { isAccessible = true }.invoke(m, Library(items, emptyList()))
            m.change { it.withAll(dirs).copy(tips = setOf("pinch", "drag")) }
            m.tab = 1
            m.people.free = { true }; m.learn()
            rule.activity.setContent { GalleryTheme(com.surge.gallery.data.Prefs(theme = "light", colors = "sea")) { Screen(m) } }
        }
        wait { m.persons.size == 3 && m.people.asked }
        for ((p, n) in m.persons.map { it.id }.zip(listOf("Ana Silva", "Ben Perera", "Cleo Fernando"))) { rule.runOnUiThread { m.call(m.person(p)!!, n.substringBefore(' '), n.substringAfter(' ')) }; wait { m.person(p)?.name == n } }
        Composer.setTracer(object : CompositionTracer {
            override fun isTraceInProgress() = on
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) { if (info.startsWith("com.surge")) made += info.substringAfter("com.surge.gallery.").replace(Regex(" \\((\\w+)\\.kt:(\\d+)\\)"), ":$2") }
            override fun traceEventEnd() = Unit
        })
    }
    @After fun end() { on = false }

    private fun wait(what: () -> Boolean) { val end = System.currentTimeMillis() + 30_000; while (!what()) { check(System.currentTimeMillis() < end) { "took too long" }; Thread.sleep(10); ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS); rule.mainClock.advanceTimeBy(20) }; rule.waitForIdle() }
    private fun idle() { repeat(4) { rule.waitForIdle(); ShadowLooper.idleMainLooper(); rule.mainClock.advanceTimeBy(400) }; rule.waitForIdle() }

    private class Frame(val ms: Double, val what: List<String>)
    private val pen = android.graphics.RenderNode("pen").apply { setPosition(0, 0, 412, 915) }

    /** One picture on the screen: what it takes, and what is set up for it. */
    private fun frame(before: () -> Unit = {}): Frame {
        made.clear(); on = true
        val t = System.nanoTime()
        before()
        rule.mainClock.advanceTimeByFrame()
        rule.runOnUiThread { val c = pen.beginRecording(); try { rule.activity.window.decorView.draw(c) } finally { pen.endRecording() } }
        val ms = (System.nanoTime() - t) / 1e6
        on = false
        ShadowLooper.idleMainLooper(); Thread.sleep(2); ShadowLooper.idleMainLooper()
        return Frame(ms, made.toList())
    }

    private fun turn(): List<Frame> {
        val l = ArrayList<Frame>()
        l += frame { rule.onRoot().performTouchInput { down(Offset(330f, 450f)) } }
        for (i in 1..8) l += frame { rule.onRoot().performTouchInput { moveTo(Offset(330f - i * 25, 450f), 0) } }
        l += frame { rule.onRoot().performTouchInput { up() } }
        repeat(45) { l += frame() }
        return l
    }

    private fun lift(from: Float, to: Float): List<Frame> {
        val l = ArrayList<Frame>()
        l += frame { rule.onRoot().performTouchInput { down(Offset(200f, from)) } }
        for (i in 1..8) l += frame { rule.onRoot().performTouchInput { moveTo(Offset(200f, from + (to - from) * i / 8), 0) } }
        l += frame { rule.onRoot().performTouchInput { up() } }
        repeat(40) { l += frame() }
        return l
    }

    private fun report(name: String, runs: List<List<Frame>>) {
        val n = runs.minOf { it.size }
        val mid = List(n) { k -> runs.map { it[k].ms }.sorted()[runs.size / 2] }
        println("== $name: middle of ${runs.size} runs, ms a frame: " + mid.joinToString(" ") { "%.1f".format(it) })
        for (k in 0 until n) { val w = runs.last()[k].what; if (w.isNotEmpty()) println("   frame $k (${"%.1f".format(mid[k])} ms), ${w.size}: " + w.groupingBy { it }.eachCount().entries.take(60).joinToString { (a, c) -> if (c > 1) "$a×$c" else a }) }
    }

    /** Tabs, pages and lists. */
    @Test fun measureRest() {
        org.junit.Assume.assumeTrue(System.getenv("GALLERY_BENCH") != null)
        rule.runOnUiThread { m.tab = 0 }; idle(); idle()
        fun still(n: Int) = List(n) { frame() }
        fun slide(a: Offset, b: Offset, n: Int): List<Frame> = listOf(frame { rule.onRoot().performTouchInput { down(a) } }) + (1..8).map { i -> frame { rule.onRoot().performTouchInput { moveTo(a + (b - a) * (i / 8f), 0) } } } + frame { rule.onRoot().performTouchInput { up() } } + still(n)
        rule.mainClock.autoAdvance = false
        val on = List(3) { ArrayList<List<Frame>>() }; val back = List(3) { ArrayList<List<Frame>>() }
        repeat(10) {
            for (k in 0..2) on[k] += slide(Offset(330f, 640f), Offset(130f, 640f), 40)
            for (k in 0..2) back[k] += slide(Offset(130f, 640f), Offset(330f, 640f), 40)
        }
        for (k in 0..2) { report("tab $k to ${k + 1}", on[k].drop(4)); report("tab ${3 - k} to ${2 - k}", back[k].drop(4)) }
        println("tab ${m.tab}")
        val h = ArrayList<List<Frame>>(); val g = ArrayList<List<Frame>>()
        repeat(8) { h += slide(Offset(200f, 700f), Offset(200f, 400f), 60); slide(Offset(200f, 400f), Offset(200f, 760f), 60) }
        report("scrolling Home", h.drop(3))
        rule.runOnUiThread { m.tab = 1 }; still(60)
        repeat(8) { g += slide(Offset(200f, 700f), Offset(200f, 300f), 60) }
        report("scrolling Photos", g.drop(3))
        for ((name, page) in listOf<Pair<String, () -> com.surge.gallery.ui.Page>>("an album" to { com.surge.gallery.ui.Page.Album(m, "/p/Paris") }, "a person" to { com.surge.gallery.ui.Page.Someone(m, m.persons[0].id) }, "Settings" to { com.surge.gallery.ui.Page.Settings() }, "People" to { com.surge.gallery.ui.Page.Everybody() })) {
            val o = ArrayList<List<Frame>>(); val c = ArrayList<List<Frame>>()
            repeat(9) { o += listOf(frame { rule.runOnUiThread { m.open(page()) } }) + still(40); c += listOf(frame { rule.runOnUiThread { m.back() } }) + still(30) }
            report("opening $name", o.drop(3)); report("leaving $name", c.drop(3))
        }
        rule.mainClock.autoAdvance = true
    }

    @Test fun measure() {
        org.junit.Assume.assumeTrue(System.getenv("GALLERY_BENCH") != null)
        for (names in listOf(false, true)) {
            rule.runOnUiThread { m.viewer = ViewerState(m, { m.photos }, 1000L, null).apply { this.names = names } }; idle()
            rule.mainClock.autoAdvance = false
            val runs = List(24) { turn() }
            report(if (names) "turning with names" else "turning", runs.drop(9))
            rule.mainClock.autoAdvance = true
            rule.runOnUiThread { m.viewer = null }; idle()
        }
        rule.runOnUiThread { m.viewer = ViewerState(m, { m.photos }, 1000L, null) }; idle()
        rule.mainClock.autoAdvance = false
        val a = ArrayList<List<Frame>>(); val b = ArrayList<List<Frame>>()
        repeat(16) { a += lift(700f, 450f); b += lift(300f, 600f) }
        report("details up", a.drop(5)); report("details away", b.drop(5))
        rule.mainClock.autoAdvance = true
        rule.runOnUiThread { m.viewer = null }; idle()
        rule.mainClock.autoAdvance = false
        val c = ArrayList<List<Frame>>(); val e = ArrayList<List<Frame>>()
        repeat(14) {
            c += listOf(frame { rule.onRoot().performTouchInput { down(Offset(60f, 180f)) } }, frame { rule.onRoot().performTouchInput { up() } }) + List(40) { frame() }
            e += listOf(frame { rule.runOnUiThread { m.viewer!!.close() } }) + List(30) { frame() }
        }
        report("opening a photo", c.drop(4)); report("closing it", e.drop(4))
        rule.mainClock.autoAdvance = true
    }
}
