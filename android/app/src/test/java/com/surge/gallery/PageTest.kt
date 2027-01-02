package com.surge.gallery

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import com.surge.gallery.data.Item
import com.surge.gallery.data.Library
import com.surge.gallery.data.Prefs
import com.surge.gallery.image.Maps
import com.surge.gallery.image.Shot
import com.surge.gallery.ui.GalleryTheme
import com.surge.gallery.ui.Page
import com.surge.gallery.ui.Screen
import com.surge.gallery.ui.ViewerState
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit.MILLISECONDS
import kotlin.math.cos
import kotlin.math.sin

/** Videos of the plan are photos as well: only their first picture is ever seen. */
@Implements(android.media.ThumbnailUtils::class)
class Still {
    companion object {
        @JvmStatic @Implementation
        fun createVideoThumbnail(file: File, size: android.util.Size, signal: android.os.CancellationSignal?): Bitmap {
            val b = android.graphics.BitmapFactory.decodeFile(file.path)!!
            val k = minOf(1f, size.width / maxOf(b.width, b.height).toFloat())
            return Bitmap.createScaledBitmap(b, (b.width * k).toInt(), (b.height * k).toInt(), true)
        }
    }
}

/**
 * The pictures and films for the page on GitHub: the real screens with the photos of a folder of their own, into build/page.
 * Only runs with GALLERY_PAGE=FOLDER. In there, page.json says what each photo is (see `items`); tools/page_maps.mjs has to
 * run for the maps. tools/page_pictures.py and tools/page_films.py put together what comes out of this.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w412dp-h915dp-xhdpi", shadows = [Still::class])
abstract class PageBase {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val src = File(System.getenv("GALLERY_PAGE") ?: "/none")
    private val out = File("build/page").apply { mkdirs() }
    private val plan by lazy { JSONObject(File(src, "page.json").readText()) }
    protected lateinit var m: Model
    protected fun ui(f: () -> Unit) = rule.runOnUiThread(f)
    protected val root = "/storage/emulated/0/"

    private val faces = HashMap<String, List<com.surge.gallery.image.Found>>()
    /** The photos everybody is in. */
    private val seen = HashMap<String, MutableSet<String>>()
    /**
     * What is in the folder: "photos" has a list of {file, album, date, at: [lat, lon], fav, faces: [[who, left, top, right, bottom, how good it is]], video: seconds},
     * "people" the names, [id, first name, last name], "albums" their order, "covers" the cover of each, and "show" what the pictures and films are about.
     */
    private val items by lazy {
        val l = plan.getJSONArray("photos")
        (0 until l.length()).map { i ->
            val p = l.getJSONObject(i); val f = File(src, p.getString("file"))
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(f.path, o)
            val t = LocalDateTime.parse(p.getString("date")).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            p.optJSONArray("faces")?.let { a ->
                faces[f.name] = (0 until a.length()).map { k ->
                    val x = a.getJSONArray(k)
                    val (left, top, right, bottom) = (1..4).map { x.getDouble(it).toFloat() }
                    Known.face(x.getString(0), f.name.hashCode().toLong(), left, top, right, bottom, fit = x.optDouble(5, .6).toFloat())
                }
                for (k in 0 until a.length()) seen.getOrPut(a.getJSONArray(k).getString(0)) { HashSet() } += f.path
            }
            val video = p.optLong("video")
            Item(100L + i, f.path, root + p.getString("album"), t, t, f.length(), o.outWidth, o.outHeight, video * 1000, if (video > 0) "video/mp4" else if (f.extension == "png") "image/png" else "image/jpeg", video > 0, p.optBoolean("fav"), day = Library.dayOf(t, ZoneId.systemDefault()))
        }.sortedByDescending { it.date }
    }

    @Before fun ready() {
        assumeTrue(src.exists())
        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(java.nio.IntBuffer.allocate(1))
        com.surge.gallery.image.Film.make = { _, _ -> Dud() }
        com.surge.gallery.image.Eyes.make = { _, _ -> Known { i -> faces[i.name].orEmpty() } }
        rule.activity.deleteDatabase("people.db")
        Maps.fake = ::map
        contacts()
    }
    @org.junit.After fun over() { Maps.fake = null }

    private fun map(s: Shot): Bitmap = synchronized(drawn) { drawn.getOrPut(s) {
        val q = JSONObject().put("style", Maps.style(s.paper, s.words)).put("lat", s.lat).put("lon", s.lon).put("zoom", s.zoom).put("w", s.w).put("h", s.h).put("density", s.density.toDouble())
        val c = URL("http://127.0.0.1:8031/").openConnection(Proxy.NO_PROXY) as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true; c.outputStream.use { it.write(q.toString().toByteArray()) }
        c.inputStream.use { android.graphics.BitmapFactory.decodeStream(it) }!!
    } }
    private val drawn = object : LinkedHashMap<Shot, Bitmap>(16, .75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<Shot, Bitmap>?) = size > 40 }

    private fun contacts() {
        com.surge.gallery.data.Contacts.allowed = { true }
        val p = plan.getJSONArray("people")
        val l = (0 until p.length()).map { i -> p.getJSONArray(i).run { com.surge.gallery.data.Contact("c/${getString(0)}", getString(1), getString(2), "555-01${10 + i * 7}") } }
        com.surge.gallery.data.Contacts.all = { l }
        com.surge.gallery.data.Contacts.card = { _, link -> com.surge.gallery.data.Card(link, listOf(com.surge.gallery.data.Card.Number(l.first { it.link == link }.number!!, "Mobile")), com.surge.gallery.data.Birthday(1988 + link.length * 7 % 9, 1 + (link.last().code * 5) % 12, 3 + (link.last().code * 11) % 24)) }
    }

    /** What the plan says to show. */
    private val show by lazy { plan.getJSONObject("show") }
    protected fun text(what: String): String = show.getString(what)
    protected fun list(what: String) = show.getJSONArray(what).let { a -> List(a.length()) { a.getString(it) } }
    protected fun plan(what: String) = list(what).map { root + it }
    protected fun plan(what: String, i: Int) = show.getJSONArray(what).getDouble(i)
    protected fun pick(what: String) = m.lib!!.items.first { it.path.endsWith("/" + text(what)) }
    /** Where a photo is in the grid of the Photos tab: an open photo knows its grid, so one is opened for a moment. */
    protected fun at(it: Item): Offset {
        rule.onAllNodes(isRoot())[0].performTouchInput { down(Offset(120f, 420f)); advanceEventTime(30); up() }; settle(30)
        val g = m.viewer!!.grid!!
        ui { m.viewer = null }; settle(20)
        return g.bounds(it.id)!!.center
    }
    /** Some albums are in Private, behind a PIN. */
    protected fun hide() {
        val l = m.lib!!.items.filter { x -> plan("private").any { x.dir == it } }.map { it.copy(id = -it.id) }
        ui {
            set("VaultOpen", true); set("Hidden", l)
            m.safe.change { it.withAll(plan("private")).copy(albumLevel = 1) }
            m.keep { it.copy(pin = com.surge.gallery.data.Pin.of("2580")) }
        }
    }

    protected fun settle(n: Int = 14) { repeat(n) { Thread.sleep(40); ShadowLooper.idleMainLooper(50, MILLISECONDS); rule.mainClock.advanceTimeBy(50); rule.waitForIdle() } }
    protected fun until(what: String, f: () -> Boolean) { val end = System.currentTimeMillis() + 60_000; while (!f()) { check(System.currentTimeMillis() < end) { "waited too long: $what" }; settle(1) } }
    protected fun album(name: String) = m.lib!!.albums.keys.first { it.endsWith("/$name") }
    protected fun set(n: String, v: Any?) = Model::class.java.declaredMethods.first { it.name.startsWith("set$n") }.apply { isAccessible = true }.invoke(m, v)

    /** Gallery with all photos, with everybody found and named, and every place known. */
    protected fun start(theme: String = "light", colors: String = "sea", more: (Prefs) -> Prefs = { it }) {
        m = Model(rule.activity.application)
        val l = Library(items, emptyList())
        val order = plan.getJSONArray("albums").let { a -> List(a.length()) { a.getString(it) } }
        val covers = plan.optJSONObject("covers")?.let { c -> c.keys().asSequence().associate { k -> root + k to items.first { it.path.endsWith("/" + c.getString(k)) }.id } }.orEmpty()
        ui {
            fun put(field: String, v: Any) = Model::class.java.getDeclaredField(field).apply { isAccessible = true }.set(m, v)
            show.optLong("dice").let { if (it != 0L) m.dice = it }
            if (show.has("hint")) put("hints", com.surge.gallery.ui.Hints.sortedBy { !it.startsWith(text("hint")) })
            set("Lib", l)
            m.change { more(it.withAll(order.map { n -> root + n }).copy(covers = covers, tips = setOf("pinch", "drag"), homeFrom = "*", theme = theme, colors = colors, autoPlay = false)) }
            m.info.learn(m.scope, l.items, l.items)
            rule.activity.enableEdgeToEdge()
            rule.activity.setContent { androidx.compose.runtime.key(m) { GalleryTheme(m.prefs) { Screen(m) } } }
            m.people.free = { true }; m.learn()
        }
        until("places") { m.shown.all { m.info.knows(it.id) } }
        until("people") { m.people.asked && m.persons.isNotEmpty() }
        val p = plan.getJSONArray("people")
        for (i in 0 until p.length()) p.getJSONArray(i).run { val who = getString(0); m.persons.maxByOrNull { x -> val all = seen[who].orEmpty(); x.ids.sumOf { id -> (if (m.item(id)!!.path in all) 1 else -1).toInt() } - all.size }?.let { x -> ui { m.call(x, getString(1), getString(2), "c/$who") } } }
        settle(20)
        // where the photos were taken, for those whose file doesn't say it
        var set = false
        val places = plan.getJSONArray("photos").let { a -> (0 until a.length()).map(a::getJSONObject).filter { it.has("at") }.associate { File(src, it.getString("file")).path to it.getJSONArray("at") } }
        ui { m.scope.launch { for (i in l.items) places[i.path]?.let { a: JSONArray -> if (m.info.at(i.id) == null) m.info.setPlace(i.id, doubleArrayOf(a.getDouble(0), a.getDouble(1))) }; set = true } }
        until("places set") { set && m.towns != null }
        settle(20); ui { m.note = null }; settle(6)
    }

    /** All windows over each other, as they are on the screen. */
    private fun look(): Bitmap {
        val v = rule.activity.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b)
        ui {
            for (w in android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                val p = w.layoutParams as? android.view.WindowManager.LayoutParams
                if (w !== v && p != null && p.flags and android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0) c.drawColor((p.dimAmount * 255).toInt() shl 24)
                val at = IntArray(2).also(w::getLocationOnScreen)
                val x = if (w === v || w.width >= v.width) at[0] else maxOf(at[0], (v.width - w.width) / 2)
                val y = if (w === v || w.height >= v.height * .8f) at[1] else maxOf(at[1], (v.height - w.height) / 2)
                c.save(); c.translate(x.toFloat(), y.toFloat()); w.draw(c); c.restore()
            }
        }
        return b
    }
    private fun Bitmap.to(f: File) = f.outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }

    protected fun shot(name: String, wait: Int = 24) {
        // nothing is drawn, and so no picture is asked for, before the first look
        repeat(3) { settle(wait / 3); look() }
        settle(4)
        look().to(File(out, "$name.png"))
    }

    /** Where something is, by what it says. */
    protected fun find(what: SemanticsMatcher, n: Int = 0) = rule.onAllNodes(what).fetchSemanticsNodes().let { l -> l[if (n < 0) l.size + n else n].boundsInRoot.center }
    protected fun named(what: String, part: Boolean = true) = hasContentDescription(what, substring = part)
    protected fun says(what: String) = hasText(what)

    /** Films the app while fingers move over it: 25 pictures a second of the app's own clock. Each finger is a soft dot. */
    protected inner class Reel(name: String) {
        private val step = 40L
        private val dir = File(out, "film-$name").apply { deleteRecursively(); mkdirs() }
        private val at = java.util.TreeMap<Int, Offset>()
        private val marks = StringBuilder()
        private var n = 0
        init { rule.mainClock.autoAdvance = false }
        private fun draw() {
            repeat(3) { Thread.sleep(4); ShadowLooper.idleMainLooper() }
            look().let { b -> Bitmap.createScaledBitmap(b, 560, b.height * 560 / b.width, true) }.to(File(dir, "%04d.png".format(n)))
            // where the fingers are, as parts of the screen: the dots are drawn later
            val v = rule.activity.window.decorView
            marks.append(at.values.joinToString(" ") { "%.4f,%.4f".format(java.util.Locale.ROOT, it.x / v.width, it.y / v.height) }).append('\n')
            File(dir, "marks.txt").writeText(marks.toString()); n++
        }
        /** The same, with fingers that are only seen: where nothing under them can be touched in a test, as on the map. */
        fun pretend(ms: Long, where: (Int, Float) -> Offset, f: (Float) -> Unit) { for (i in 0..1) at[i] = where(i, 0f); val all = (ms / step).toInt(); for (k in 1..all) { val x = k / all.toFloat(); val t = x * x * (3 - 2 * x); for (i in 0..1) at[i] = where(i, t); ui { f(t) }; time(); draw() }; at.clear() }
        private fun time() { rule.mainClock.advanceTimeBy(step); ShadowLooper.idleMainLooper(step, MILLISECONDS) }
        private fun roots() = rule.onAllNodes(isRoot())
        private fun top() = roots().let { it[it.fetchSemanticsNodes().lastIndex] }
        fun rest(ms: Long) = repeat((ms / step).toInt()) { if (at.isEmpty()) time() else { top().performTouchInput { move(step) }; ShadowLooper.idleMainLooper(step, MILLISECONDS) }; draw() }
        /** A finger that lies still: nothing is said about it, only time goes by. */
        fun hold(ms: Long) = repeat((ms / step).toInt()) { time(); draw() }
        /** Something changes by itself, [f] gets how far it is, softly at both ends. */
        fun play(ms: Long, f: (Float) -> Unit) { val all = (ms / step).toInt(); for (k in 1..all) { val x = k / all.toFloat(); ui { f(x * x * (3 - 2 * x)) }; time(); draw() } }
        fun down(i: Int, o: Offset) { at[i] = o; top().performTouchInput { down(i, o) } }
        fun up(vararg i: Int) { for (k in i) { at -= k; top().performTouchInput { up(k) } } }
        fun tap(o: Offset) { down(0, o); rest(120); up(0) }
        /** All fingers at once: [where] says for each how far along its way it is, from 0 to 1. */
        fun go(ms: Long, where: (Int, Float) -> Offset) {
            val all = (ms / step).toInt()
            for (k in 1..all) {
                val x = k / all.toFloat(); val t = x * x * (3 - 2 * x)
                for (i in at.keys.toList()) at[i] = where(i, t)
                top().performTouchInput { for ((i, o) in at) updatePointerTo(i, o); move(step) }
                ShadowLooper.idleMainLooper(step, MILLISECONDS); draw()
            }
        }
        fun swipe(a: Offset, b: Offset, ms: Long) { down(0, a); go(ms) { _, t -> a.to(b, t) }; up(0) }
    }
    protected fun Offset.to(o: Offset, t: Float) = Offset(x + (o.x - x) * t, y + (o.y - y) * t)
    /** The same once without the camera, so that every picture it needs is there already. */
    protected fun before(wait: Int = 20, f: () -> Unit) { ui(f); repeat(3) { settle(wait / 2); look() } }
}

/** The still screens. */
class PageStillsTest : PageBase() {
    private val looks = listOf("light" to "sea", "light" to "leaf", "light" to "clay", "light" to "orchid", "dark" to "sea", "dark" to "leaf", "dark" to "clay", "dark" to "orchid")
    private fun tabs(from: Int) {
        val (theme, colors) = looks[from]
        start(theme, colors)
        for ((i, n) in listOf("home", "photos", "albums", "more").withIndex()) { ui { m.tab = i }; shot("$n-$theme-$colors", 36) }
    }
    @Test fun tabs0() = tabs(0)
    @Test fun tabs1() = tabs(1)
    @Test fun tabs2() = tabs(2)
    @Test fun tabs3() = tabs(3)
    @Test fun tabs4() = tabs(4)
    @Test fun tabs5() = tabs(5)
    @Test fun tabs6() = tabs(6)
    @Test fun tabs7() = tabs(7)
}

/** Pages behind them. */
class PageMoreTest : PageBase() {
    @Test fun pages() {
        start(); m.change { it.copy(albumLevel = 1) }
        ui { m.tab = 1; m.viewer = ViewerState(m, { m.photos }, pick("open").id, null) }; shot("open", 40)
        ui { m.viewer = null; m.tab = 2; m.open(Page.Album(m, album(text("album")))) }; shot("album", 30)
        ui { m.pages.clear(); m.open(Page.Cover(album(text("cover")))) }; shot("cover", 30)
        ui { m.pages.clear(); m.open(Page.Clean()) }; shot("clean", 50)
        ui { m.pages.clear(); m.open(Page.Towns()) }; shot("towns", 40)
        ui { m.pages.clear(); m.open(Page.Everybody()) }; shot("everybody", 40)
        ui { m.pages.clear(); m.open(Page.Skins()) }; shot("skins", 40)
        ui { m.pages.clear(); m.tab = 1; m.viewer = ViewerState(m, { m.photos }, pick("details").id, null) }; settle(30)
        ui { m.viewer!!.ask = true }; shot("details", 40)
        ui { m.viewer!!.edit = true }; shot("edit", 30)
    }

    /** Private: what it asks for, and what is in there. */
    @Test fun inPrivate() {
        start("dark"); hide()
        ui { m.open(Page.Lock(Page.Lock.OPEN)) }; settle(20)
        ui { m.pages.clear(); m.open(Page.Private(m)) }; shot("private", 40)
        ui { m.pages.clear(); m.tab = 3; m.open(Page.Setting(com.surge.gallery.ui.Setting.PRIVACY)) }; shot("privacy", 30)
    }

    @Test fun backup() {
        val d = FakeDrive().use()
        org.robolectric.shadows.ShadowBuild.setModel("Pixel 9 Pro")
        start()
        ui { m.tab = 3; m.open(Page.Setting(com.surge.gallery.ui.Setting.BACKUP)) }; shot("backup-off", 30)
        fun done(what: () -> Boolean) {
            val end = System.currentTimeMillis() + 30_000
            while (!what() || m.cloud.busy != null) { check(System.currentTimeMillis() < end) { "took too long" }; Thread.sleep(20); ShadowLooper.idleMainLooper(20, MILLISECONDS); rule.mainClock.advanceTimeBy(20) }
            rule.mainClock.advanceTimeBy(100); rule.mainClock.autoAdvance = true
        }
        rule.mainClock.autoAdvance = false
        ui { m.connect() }; done { m.sheet is com.surge.gallery.ui.Sheet.Word }
        ui { val w = m.sheet as com.surge.gallery.ui.Sheet.Word; m.scope.launch { w.ok("one for the tests") } }
        rule.mainClock.autoAdvance = false; done { (m.pages.last() as? Page.Chosen)?.begin == true }
        rule.mainClock.autoAdvance = false; ui { m.back() }; repeat(30) { rule.mainClock.advanceTimeBy(30) }
        done { m.cloud.safe.time > 0 }
        val now = System.currentTimeMillis()
        ui {
            m.cloud.set { it.copy(mail = "you@gmail.com", used = 9_200_000_000, limit = 16_106_127_360, albums = plan("backup").toSet(), fresh = false, roll = it.roll.copy(start = now - 7_200_000, time = now - 7_000_000, count = 1204, size = 4_310_000_000)) }
            m.pages.clear(); m.open(Page.Setting(com.surge.gallery.ui.Setting.BACKUP)); m.note = null
        }
        shot("backup", 30)
        ui { m.open(Page.Chosen(plan("backup").toSet())) }; shot("backup-albums", 40)
        ui { m.back() }; settle(20)
        // what an older phone has left in the Drive
        var put = false
        ui { m.scope.launch {
            val none = object : com.surge.gallery.data.Drive.Marks { override fun get(): String? = null; override fun set(url: String?) = Unit }
            val t = File(rule.activity.cacheDir, "t").apply { mkdirs() }
            for ((k, path) in plan("backup").withIndex()) { val a = m.cloud.drive.album(path.removePrefix(root), ""); for (i in 0 until 48 - k * 7) m.cloud.drive.put(File(t, "PXL_$k$i.jpg").apply { writeBytes(ByteArray(90_000 + i)) }, "image/jpeg", 1_700_000_000_000, false, a.id, null, none) {} }
            put = true
        } }
        rule.mainClock.autoAdvance = false; done { put }
        d.backups.single().let { o -> val a = JSONObject(o.about.toString()); a.getJSONObject("appProperties").put("me", "old").put("phone", "Pixel 7 Pro").put("people", "14").put("time", "${now - 86_400_000}"); d.all["old"] = FakeDrive.One("old", a, o.data, false, 1); d.all -= o.id }
        val found = Page.Restore(true)
        rule.mainClock.autoAdvance = false
        ui { m.open(found) }; done { found.boxes != null }; settle(20); ui { m.note = null }; shot("restore", 30)
    }
}

/** The films, each what one or two fingers do. */
class PageFilmsTest : PageBase() {
    /** One album onto another: they become a group, and a third one joins. */
    @Test fun group() {
        start { it.copy(albumLevel = 1) }; ui { m.tab = 2 }; shot("film-group", 40)
        val (a, b, c) = list("group")
        val to = find(named("$b,"))
        val r = Reel("group"); r.rest(800)
        val x = find(named("$a,"))
        r.down(0, x); r.hold(720); r.go(840) { _, t -> x.to(to, t) }; r.rest(560); r.up(0)
        r.rest(280); ui { (m.sheet as? com.surge.gallery.ui.Sheet.Name)?.let { m.sheet = null; it.ok(text("groupName")) } }
        r.rest(1300)
        val y = find(named("$c,")); val g = find(named("${text("groupName")},"))
        r.down(0, y); r.hold(720); r.go(840) { _, t -> y.to(g, t) }; r.rest(480); r.up(0); r.rest(1200)
        r.tap(find(named("${text("groupName")},"))); r.rest(1900)
    }

    /** Two fingers together and apart: smaller and larger photos. */
    @Test fun pinch() {
        start(); ui { m.tab = 1 }; shot("film-pinch", 40)
        val r = Reel("pinch"); r.rest(600)
        val mid = Offset(412f, 900f)
        fun pinch(from: Float, to: Float, ms: Long) {
            fun at(i: Int, d: Float) = mid + Offset(d * .55f, -d * .84f) * (if (i == 0) 1f else -1f)
            r.down(0, at(0, from)); r.down(1, at(1, from)); r.rest(120); r.go(ms) { i, t -> at(i, from + (to - from) * t) }; r.rest(120); r.up(0, 1); r.rest(720)
        }
        pinch(430f, 260f, 760); pinch(430f, 150f, 760); pinch(90f, 480f, 1080); pinch(430f, 290f, 680); r.rest(400)
    }

    /** A photo is opened, taken off with two fingers, turned, made smaller, and flies back. */
    @Test fun turn() {
        start(); ui { m.tab = 1 }; shot("film-turn", 40)
        before { m.viewer = ViewerState(m, { m.photos }, pick("turn").id, null) }; ui { m.viewer = null }; settle(20)
        val spot = at(pick("turn"))
        val r = Reel("turn"); r.rest(600)
        r.tap(spot); r.rest(1200)
        val a = Offset(600f, 800f); val b = Offset(230f, 980f); val a1 = a + Offset(0f, 110f)
        r.down(0, a); r.go(280) { _, t -> a.to(a1, t) }; r.down(1, b)
        val mid = (a1 + b) / 2f; val d = (a1 - b) / 2f
        fun turn(i: Int, deg: Double, k: Float, by: Offset): Offset { val w = Math.toRadians(deg); val x = d * (if (i == 0) k else -k); return mid + by + Offset((x.x * cos(w) - x.y * sin(w)).toFloat(), (x.x * sin(w) + x.y * cos(w)).toFloat()) }
        r.go(1080) { i, t -> turn(i, -38.0 * t, 1f - .25f * t, Offset(-30f * t, -130f * t)) }
        r.go(1080) { i, t -> turn(i, -38.0 + 66 * t, .75f + .2f * t, Offset(-30f + 70f * t, -130f + 230f * t)) }
        r.rest(200); r.up(1, 0); r.rest(1400)
    }

    /** The details come up from below, with the place on a map. */
    @Test fun details() {
        start(); ui { m.tab = 1 }; settle(20)
        before { m.viewer = ViewerState(m, { m.photos }, pick("details").id, null) }; before { m.viewer!!.ask = true }; before { m.viewer!!.ask = false }; settle(20)
        val r = Reel("details"); r.rest(700)
        r.swipe(Offset(430f, 1330f), Offset(440f, 620f), 480); r.rest(2600)
        r.swipe(Offset(430f, 560f), Offset(440f, 1250f), 480); r.rest(900)
    }

    /** Names at the faces, and from there to the page of somebody. */
    @Test fun names() {
        start(); ui { m.tab = 1 }; settle(20)
        before { m.viewer = ViewerState(m, { m.photos }, pick("names").id, null) }; settle(20)
        val r = Reel("names"); r.rest(700)
        r.tap(find(named("Show names"))); r.rest(1700)
        r.tap(find(hasText(text("name"), substring = true))); r.rest(1900)
    }
}

class PageMovesTest : PageBase() {
    /** A few photos are chosen with one finger and put into another album. */
    @Test fun move() {
        start { it.copy(inLevel = 1) }; val to = album(text("moveTo"))
        ui { m.tab = 2; m.open(Page.Album(m, album(text("moveFrom")))) }; shot("film-move", 30)
        val g = (m.pages.last() as Page.Album).grid
        val l = m.shown.filter { it.dir == album(text("moveFrom")) }.sortedByDescending { it.date }.take(plan("move", 0).toInt())
        // the small pictures in the window are ready before it opens
        before { m.sheet = com.surge.gallery.ui.Sheet.Move(l, false) }; ui { m.sheet = null }; settle(20)
        val r = Reel("move"); r.rest(700)
        val a = g.bounds(l.first().id)!!.center; val b = g.bounds(l.last().id)!!.center
        r.down(0, a); r.hold(640); r.go(900) { _, t -> a.to(b, t) }; r.rest(160); r.up(0); r.rest(560)
        r.tap(find(says("Move"))); r.rest(1000)
        // no files are moved here, only what the app shows
        ui { Model::class.java.getDeclaredField("busy").apply { isAccessible = true }.set(m, true) }
        r.tap(find(says(text("moveTo"))))
        for (i in 0 until 40) { r.rest(40); if (m.sheet == null) break }
        ui {
            m.note = null; val ids = l.map { it.id }
            set("Lib", Library(m.lib!!.items.map { if (it.id in ids) it.copy(dir = to, path = to + "/" + File(it.path).name) else it }, emptyList()))
            m.say("${l.size} items moved to ${text("moveTo")}") { }
        }
        r.rest(1900)
    }

    /** An album is locked: nothing of it can be seen from then on. */
    @Test fun lock() {
        org.robolectric.Shadows.shadowOf(rule.activity.getSystemService(android.app.KeyguardManager::class.java)).setIsDeviceSecure(true)
        start("dark") { it.copy(albumLevel = 1) }; ui { m.tab = 2 }; shot("film-lock", 40)
        val r = Reel("lock"); r.rest(700)
        val a = find(named("${text("lock")},"))
        r.down(0, a); r.hold(720); r.up(0); r.rest(640)
        r.tap(find(says("Lock"))); r.rest(2200)
    }
}

class PagePlacesTest : PageBase() {
    /** From Home to somebody's page, and through the photos there. */
    @Test fun person() {
        start(); ui { m.tab = 0 }; settle(40)
        val who = m.persons.first { it.first == text("name") }
        before { m.open(Page.Someone(m, who.id)) }; ui { m.pages.clear() }; shot("film-person", 30)
        val r = Reel("person"); r.rest(900)
        r.tap(find(named(who.name))); r.rest(1700)
        r.swipe(Offset(600f, 1500f), Offset(600f, 900f), 400); r.rest(1300)
    }

    /** From the whole world into the streets, the photos part on the way. */
    @Test fun map() {
        start(); val p = Page.Map(); ui { m.tab = 3; m.open(p) }; settle(40)
        val to = m.info.at(pick("map").id)!!
        val from = plan("world", 0) to plan("world", 1)
        fun f(z: Double, t: Float) { val l = p.look!!; l.zoom = z; val k = com.surge.gallery.image.Flat; l.lat = k.lat(k.y(from.first) + (k.y(to[0]) - k.y(from.first)) * t); l.lon = from.second + (to[1] - from.second) * t }
        val far = plan("world", 2); val near = 13.2
        // what is off the middle has to come to it as fast as everything grows
        fun go(z: Double) = f(z, ((1 - Math.pow(2.0, far - z)) / (1 - Math.pow(2.0, far - near))).toFloat())
        ui { go(far) }; settle(30)
        val r = Reel("map"); r.rest(900)
        val steps = listOf(far, far + (near - far) * .36, far + (near - far) * .7, near)
        for ((a, b) in steps.zipWithNext()) {
            r.pretend(1000, { i, t -> Offset(412f, 900f) + Offset(.55f, -.84f) * ((70f + 330f * t) * (if (i == 0) 1f else -1f)) }) { t -> go(a + (b - a) * t) }; r.rest(520)
        }
        r.rest(1300)
    }

    /** By name and by town. */
    @Test fun search() {
        start(); before { m.open(Page.Search()) }
        val p = m.pages.last() as Page.Search
        for (w in list("search")) before { p.text = w }
        ui { p.text = "" }; settle(20)
        val r = Reel("search"); r.rest(700)
        for (w in list("search")) {
            for (c in w) { rule.onNode(hasSetTextAction()).performTextInput("$c"); r.rest(110) }
            r.rest(1500)
            if (w != list("search").last()) { for (k in w.length - 1 downTo 0) { ui { p.text = w.take(k) }; r.rest(40) }; r.rest(200) }
        }
    }

    /** The PIN, and the albums behind it. */
    @Test fun inside() {
        start("dark"); hide(); before { m.tab = 3 }
        before { m.open(Page.Private(m)) }; ui { m.pages.clear() }; settle(20)
        val r = Reel("inside"); r.rest(800)
        r.tap(find(says("Private"))); r.rest(800)
        for (c in "2580") { r.tap(find(says("$c"))); r.rest(160) }
        r.rest(2400)
    }
}
