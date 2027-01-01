package com.surge.gallery

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.net.NetworkInfo
import com.surge.gallery.data.Chest
import com.surge.gallery.data.Installed
import com.surge.gallery.data.Installer
import com.surge.gallery.data.Renewed
import com.surge.gallery.data.Updates
import com.surge.gallery.data.Updates.State
import com.surge.gallery.data.Updates.Why
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowNetworkInfo
import org.robolectric.shadows.ShadowToast

/** GitHub as far as Gallery needs it: a page with releases that everybody can read. Files come from another server, as they do there. */
private class FakeHub {
    class Hit(val path: String, val head: Map<String, String>)
    val hits = CopyOnWriteArrayList<Hit>()
    /** What was asked of the other server. */
    val files = CopyOnWriteArrayList<Hit>()
    /** Everybody can see the page. */
    var open = true
    /** The version that is published. */
    var release: String? = null
    var news = ""
    var apk = ByteArray(0)
    var fails: ((HttpExchange) -> Int?) = { null }
    /** The connection breaks after so many bytes, as often as it says. */
    var cut = 0
    var cuts = 0
    private fun serve(f: (HttpExchange) -> Unit) = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply { executor = Executors.newCachedThreadPool(); createContext("/") { x -> try { f(x) } catch (_: Exception) { } finally { x.close() } }; start() }
    private fun hit(x: HttpExchange) = Hit(x.requestURI.toString(), x.requestHeaders.entries.associate { it.key.lowercase() to it.value.joinToString() })
    private val store = serve { x ->
        val h = hit(x); files += h
        val b = if (h.path == "/news?sig=1") news.toByteArray() else apk
        val from = h.head["range"]?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
        if (from > 0) x.responseHeaders.add("Content-Range", "bytes $from-${b.size - 1}/${b.size}")
        x.sendResponseHeaders(if (from > 0) 206 else 200, (b.size - from).toLong())
        if (h.path == "/apk?sig=1" && cuts > 0) { cuts--; x.responseBody.write(b, from, minOf(cut, b.size - from)); x.responseBody.flush() } else x.responseBody.use { it.write(b, from, b.size - from) }
    }
    private val hub = serve { x ->
        val h = hit(x); hits += h
        fun to(what: String) { x.responseHeaders.add("Location", "http://localhost:${store.address.port}/$what?sig=1"); x.sendResponseHeaders(302, -1) }
        val f = fails(x)
        when {
            f != null -> x.sendResponseHeaders(f, -1)
            open && release != null && h.path == "$HOME/releases/latest/download/updates.json" -> to("news")
            open && h.path == "$HOME/releases/download/$release/Gallery.apk" -> to("apk")
            else -> x.sendResponseHeaders(404, -1)
        }
    }
    val base = "http://127.0.0.1:${hub.address.port}"
    fun close() { hub.stop(0); store.stop(0) }

    fun offer(version: String, body: ByteArray, sha: String = sha(body), size: Long = body.size.toLong()) {
        apk = body
        news = """{"version":"$version","size":$size,"sha256":"$sha","notes":["One thing"," Another "],"more":1}"""
        release = version
    }

    companion object { const val HOME = "/dilshan21jan2k/Gallery" }
}

private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

/** New versions of Gallery: found, fetched, checked and handed to Android. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class UpdatesTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val hub = FakeHub()
    private val apk = ByteArray(3_000_000) { (it * 31 + it / 977).toByte() }
    private val started = CopyOnWriteArrayList<ByteArray>()
    private val folder get() = File(app.noBackupFilesDir, "update")
    private lateinit var u: Updates

    @Before fun up() {
        Chest.make = { object : Chest { override fun close(b: ByteArray) = b.reversedArray(); override fun open(b: ByteArray) = b.reversedArray() } }
        Updates.page = hub.base + FakeHub.HOME; Updates.current = "1.0.29"; Updates.start = { _, f -> started += f.readBytes() }; Updates.mayInstall = { true }; Updates.pause = 30; Updates.patience = 5 * 60_000; Updates.byItself = true
        line(true)
        hub.offer("1.0.30", apk)
        again()
    }
    @After fun down() { hub.close(); Updates.page = "https://github.com/dilshan21jan2k/Gallery"; Updates.current = BuildConfig.VERSION_NAME; Updates.start = Installer::start; Updates.mayInstall = Installer::allowed; Updates.pause = 5_000; Updates.patience = 5 * 60_000 }

    /** Gallery is started anew. */
    private fun again() { u = Updates(app, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)) }
    private fun line(wifi: Boolean?) = shadowOf(app.getSystemService(ConnectivityManager::class.java)).setActiveNetworkInfo(
        if (wifi == null) null else ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED, if (wifi) ConnectivityManager.TYPE_WIFI else ConnectivityManager.TYPE_MOBILE, 0, true, NetworkInfo.State.CONNECTED))
    private fun wait(ms: Long = 10_000, what: () -> Boolean): Boolean { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end) { ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS); if (what()) return true; Thread.sleep(5) }; return what() }
    private fun <T> run(f: suspend () -> T): T { val a = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).async { f() }; assertTrue(wait { a.isCompleted }); a.getCompletionExceptionOrNull()?.let { throw it }; return a.getCompleted() }
    private fun ready() = wait { u.state is State.Ready }
    private fun why(f: suspend () -> Unit): Why = try { run(f); throw AssertionError("nothing wrong") } catch (e: Updates.Trouble) { e.why }

    @Test fun foundFetchedAndStarted() {
        assertTrue(run { u.look() })
        assertTrue("${u.state}", ready())
        assertEquals(listOf("One thing", "Another"), (u.state as State.Ready).news.notes)
        assertTrue(started.isEmpty()) // never by itself
        assertTrue(run { u.install() })
        assertTrue(started.single().contentEquals(apk))
        assertTrue(u.state is State.Going)
        assertFalse(run { u.install() })
    }

    /** Nobody signs in: two open addresses are read, and nothing about the user goes along. */
    @Test fun openToEverybody() {
        assertEquals("https://github.com/" + Updates.REPO, "https://github.com" + FakeHub.HOME)
        run { u.look() }; assertTrue(ready())
        assertEquals(listOf("${FakeHub.HOME}/releases/latest/download/updates.json", "${FakeHub.HOME}/releases/download/1.0.30/Gallery.apk"), hub.hits.map { it.path })
        for (h in hub.hits + hub.files) assertEquals(setOf("host", "connection", "accept-encoding", "user-agent"), h.head.keys - "range")
    }

    /** As long as the page isn't public there is nothing to be had, and that is all there is to say. As soon as it is, it works. */
    @Test fun notPublicYet() {
        hub.open = false; assertEquals(Why.SHUT, why { u.look() }); assertEquals(State.None, u.state); assertNull(u.word()); assertTrue("it looks again", u.due())
        hub.open = true; assertTrue(run { u.look() }); assertTrue(ready())
    }

    /** What 1.0.22 has left behind, with a key for GitHub: it is read, and the key is gone with the first change. */
    @Test fun fromTheOneBefore() {
        val f = File(app.filesDir, "updates.json")
        f.writeText("""{"auto":false,"looked":5,"news":{"version":"1.0.30","size":3000000,"sha256":"${sha(apk)}","asset":7},"key":"c2VjcmV0","ends":"2028-01-02","shut":true,"snag":"OLD"}""")
        again(); assertFalse(u.kept.auto); assertTrue(u.state is State.Found)
        u.set { it.copy(auto = true) }; assertFalse(f.readText(), "c2VjcmV0" in f.readText() || "snag" in f.readText())
        u.load(); assertTrue(ready())
    }

    @Test fun nothingNew() {
        for (v in listOf("1.0.29", "1.0.28", "0.9")) { hub.offer(v, apk); assertFalse(v, run { u.look() }); assertEquals(State.None, u.state) }
        for ((a, b) in listOf("1.0.30" to "1.0.9", "1.1" to "1.0.99", "2.0" to "1.9.9")) { assertTrue(Updates.newer(a, b)); assertFalse(Updates.newer(b, a)) }
        assertFalse(Updates.newer("1.0", "1.0.0"))
        // nothing is published yet
        hub.release = null; assertEquals(Why.SHUT, why { u.look() }); assertEquals(State.None, u.state)
        // once a day is enough
        assertFalse(u.due()); assertTrue(u.due(System.currentTimeMillis() + 25 * 3_600_000L))
    }

    /** An answer that isn't what it should be changes nothing. */
    @Test fun wrongAnswers() {
        val odd = listOf<() -> Unit>(
            { hub.offer("1.0.30", apk, sha = "abc") }, { hub.offer("1.0.30", apk, size = 0) }, { hub.offer("1.0.30", apk, size = 9_000_000_000) }, { hub.offer("1.0.30/../x", apk) },
            { hub.offer("1.0.30", apk); hub.news = "<html>" }, { hub.news = "{}" }, { hub.news = " ".repeat(3_000_000) },
        )
        for ((i, b) in odd.withIndex()) { b(); assertEquals("$i", Why.ODD, why { u.look() }); assertEquals("$i", State.None, u.state) }
        hub.offer("1.0.30", apk)
        for ((c, w) in listOf(500 to Why.LINE, 429 to Why.PAUSE, 403 to Why.PAUSE, 404 to Why.SHUT, 418 to Why.ODD)) { hub.fails = { c }; assertEquals("$c", w, why { u.look() }); assertEquals(State.None, u.state) }
        hub.close(); assertEquals(Why.LINE, why { u.look() })
        assertTrue(started.isEmpty()); assertTrue(folder.listFiles().orEmpty().isEmpty())
    }

    /** Something else than what was announced is never kept, and never installed. */
    @Test fun damagedIsThrownAway() {
        hub.offer("1.0.30", apk, sha = sha(ByteArray(5)))
        run { u.look() }
        assertTrue(wait { (u.state as? State.Found)?.missed == true })
        assertTrue(folder.listFiles().orEmpty().isEmpty()); assertTrue("it looks again", u.due())
        hub.offer("1.0.30", apk); run { u.look() }; assertTrue(ready())
        // changed while it was waiting
        folder.listFiles()!!.single().writeBytes(apk.copyOf().also { it[1000] = (it[1000] + 1).toByte() })
        assertFalse(run { u.install() }); assertTrue(started.isEmpty()); assertTrue(u.state is State.Found); assertTrue(folder.listFiles().orEmpty().isEmpty())
    }

    /** Half of it is there from the last time, and then the connection breaks twice. */
    @Test fun goesOnWhereItStopped() {
        folder.mkdirs(); File(folder, "Gallery-1.0.30.apk.part").writeBytes(apk.copyOf(1_800_000))
        hub.cut = 400_000; hub.cuts = 2
        run { u.look() }; assertTrue(ready())
        val from = hub.files.filter { it.path.startsWith("/apk") }.map { it.head["range"]!!.removePrefix("bytes=").removeSuffix("-").toInt() }
        assertEquals(3, from.size); assertEquals(1_800_000, from[0]); assertTrue("$from", from[1] in 1_800_001..2_200_000 && from[2] > from[1])
        assertTrue(run { u.install() }); assertTrue(started.single().contentEquals(apk))
    }

    @Test fun onlyWhatIsWanted() {
        u.set { it.copy(auto = false) }; run { u.look() }
        assertTrue(u.state is State.Found); assertTrue(u.word()!!.contains("1.0.30 is here"))
        u.set { it.copy(auto = true) }; line(false); run { u.look() }; wait(200) { false }
        assertTrue(u.state is State.Found); assertTrue(hub.files.none { it.path.startsWith("/apk") }); assertNull("it comes by itself", u.word())
        u.load(); assertTrue(ready())
        assertTrue(u.word()!!.contains("1.0.30 is ready"))
        u.later((u.state as State.Ready).news); assertNull(u.word()); assertTrue(u.word(System.currentTimeMillis() + 4 * 86_400_000L) != null)
        hub.offer("1.0.31", apk); line(true); run { u.look() }; assertTrue(wait { (u.state as? State.Ready)?.news?.version == "1.0.31" }); assertTrue(u.word() != null)
    }

    /** Without a connection nothing happens. As soon as Gallery is opened with one, it looks, and once that costs nothing, it fetches. Another look comes a day later. */
    @Test fun looksByItself() {
        line(null); u.onShown(); wait(300) { false }; assertTrue(hub.hits.isEmpty())
        line(false); u.onShown(); assertTrue(wait { u.state is State.Found }); wait(300) { false }; assertTrue(hub.files.none { it.path.startsWith("/apk") })
        fun looks() = hub.hits.count { it.path.endsWith("/updates.json") }
        val n = looks()
        line(true); u.onShown(); assertTrue(ready()); u.onShown(); wait(300) { false }
        assertEquals(1, n); assertEquals(1, looks())
    }

    /** Gallery was closed with an update waiting; and what is left after it was installed. */
    @Test fun waitsAndCleansUp() {
        run { u.look() }; assertTrue(ready())
        again(); assertTrue(u.state is State.Ready); assertEquals(emptyList<String>(), u.notes)
        run { u.install() }
        // it came to nothing
        again(); assertFalse(u.arrived); assertTrue(u.state is State.Ready)
        run { u.install() }; Updates.current = "1.0.30"
        again(); assertTrue(u.arrived); assertEquals(State.None, u.state); assertTrue(folder.listFiles().orEmpty().isEmpty()); assertEquals(listOf("One thing", "Another"), u.notes)
        again(); assertFalse("only once", u.arrived)
    }

    /** The first time, the user has to allow it in Android's settings. Back in Gallery, the update goes on, even if Android closed Gallery meanwhile. */
    @Test fun allowedFirst() {
        run { u.look() }; assertTrue(ready()); Updates.mayInstall = { false }
        assertEquals("package:com.surge.gallery", u.askToAllow().dataString)
        u.onShown(); wait(200) { false }; assertTrue("still not allowed", started.isEmpty())
        u.askToAllow(); Updates.mayInstall = { true }
        again(); u.onShown(); assertTrue(wait { started.size == 1 })
        // opening Gallery doesn't install anything otherwise
        u.failed(false); u.onShown(); wait(200) { false }; assertEquals(1, started.size)
    }

    /** What is really given to Android. */
    @Test @Config(application = App::class) fun handedToAndroid() {
        mine(); Updates.start = Installer::start; run { u.look() }; assertTrue(ready()); assertTrue(run { u.install() })
        assertEquals("com.surge.gallery", app.packageManager.packageInstaller.mySessions.single().appPackageName)
    }

    /** The updates of the app itself, which get Android's answers. */
    private fun mine() { u = (app as App).model.updates }
    private fun answer(status: Int, more: Intent.() -> Unit = {}) = Installed().onReceive(app, Intent().putExtra(PackageInstaller.EXTRA_STATUS, status).apply(more))

    @Test @Config(application = App::class) fun whatAndroidAnswers() {
        mine()
        run { u.look() }; assertTrue(ready())
        // the user said no: it can be tried again, and nothing needs to be said
        run { u.install() }; answer(PackageInstaller.STATUS_FAILURE_ABORTED); assertTrue(u.state is State.Ready); assertEquals(0, ShadowToast.shownToastCount())
        run { u.install() }; answer(PackageInstaller.STATUS_FAILURE_STORAGE); assertTrue(u.state is State.Ready); assertEquals("There isn’t enough space for the update", ShadowToast.getTextOfLatestToast())
        run { u.install() }; answer(PackageInstaller.STATUS_FAILURE_INVALID); assertTrue(u.state is State.Found); assertTrue(folder.listFiles().orEmpty().isEmpty())
        // Android wants to ask the user itself
        run { u.look() }; assertTrue(ready()); run { u.install() }
        answer(PackageInstaller.STATUS_PENDING_USER_ACTION) { putExtra(Intent.EXTRA_INTENT, Intent("the.question")) }
        assertEquals("the.question", u.question!!.action); u.asked(); assertNull(u.question); assertTrue(u.state is State.Going)
        // no answer at all, or it couldn't even be started
        u.failed(false); Updates.patience = 100; run { u.install() }; assertTrue(ready())
        Updates.start = { _, _ -> throw java.io.IOException("no space") }; assertFalse(run { u.install() }); assertTrue(u.state is State.Ready)
    }

    /** A quiet word when the new version is there, but not when it was installed by hand. */
    @Test @Config(application = App::class) fun tellsWhenItIsDone() {
        val nm = shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
        Renewed().onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED)); assertEquals(0, nm.size())
        File(app.filesDir, "updates.json").writeText("""{"going":"${BuildConfig.VERSION_NAME}"}"""); Updates.current = BuildConfig.VERSION_NAME
        (app as App).model = Model(app)
        Renewed().onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED)); assertEquals("Gallery is up to date", nm.allNotifications.single().extras.getString("android.title"))
        (app as App).model.renewed(); assertEquals(0, nm.size()); assertEquals("Updated to Gallery ${BuildConfig.VERSION_NAME}", (app as App).model.note!!.text)
    }
}
