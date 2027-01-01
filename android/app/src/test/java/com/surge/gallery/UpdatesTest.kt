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

/** GitHub as far as Gallery needs it: a private page with releases. Files come from another server, as they do there. */
private class FakeHub {
    class Hit(val path: String, val head: Map<String, String>)
    val hits = CopyOnWriteArrayList<Hit>()
    /** What was asked of the other server. */
    val files = CopyOnWriteArrayList<Hit>()
    /** The keys that open the page, and one that GitHub knows but that opens something else. */
    val good = "github_pat_" + "A1b2C3d4E5f6G7h8I9j0K1_" + "x".repeat(59)
    val other = "github_pat_" + "Z".repeat(82)
    /** Knows the page, but may not read what is on it. */
    val blind = "github_pat_" + "Y".repeat(82)
    var open = false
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
        val key = h.head["authorization"]?.removePrefix("Bearer ")
        fun say(code: Int, text: String = "{}") { x.sendResponseHeaders(code, text.length.toLong()); x.responseBody.use { it.write(text.toByteArray()) } }
        val f = fails(x)
        if (key == good) x.responseHeaders.add("GitHub-Authentication-Token-Expiration", "2028-01-02 10:11:12 UTC")
        when {
            f != null -> say(f)
            key != null && key !in setOf(good, other, blind) -> say(401)
            !open && (key == null || key == other) -> say(404)
            h.path == HOME -> say(200)
            key == blind -> say(403)
            h.path == "$HOME/releases/latest" -> release?.let { say(200, it) } ?: say(404)
            h.path == "$HOME/releases?per_page=1" -> say(200, "[]")
            h.path.startsWith("$HOME/releases/assets/") && h.head["accept"] == "application/octet-stream" -> { x.responseHeaders.add("Location", "http://localhost:${store.address.port}/" + (if (h.path.endsWith("/71")) "news" else "apk") + "?sig=1"); x.sendResponseHeaders(302, -1) }
            else -> say(404)
        }
    }
    val base = "http://127.0.0.1:${hub.address.port}"
    fun close() { hub.stop(0); store.stop(0) }

    fun offer(version: String, body: ByteArray, sha: String = sha(body), size: Long = body.size.toLong()) {
        apk = body
        news = """{"version":"$version","size":$size,"sha256":"$sha","notes":["One thing"," Another "],"more":1}"""
        release = """{"tag_name":"$version","assets":[{"name":"Gallery.apk","id":72,"size":1},{"name":"updates.json","id":71}]}"""
    }

    companion object { const val HOME = "/repos/dilshan21jan2k/Gallery" }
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
        Updates.api = hub.base; Updates.current = "1.0.29"; Updates.start = { _, f -> started += f.readBytes() }; Updates.mayInstall = { true }; Updates.pause = 30; Updates.patience = 5 * 60_000; Updates.byItself = true
        line(true)
        hub.offer("1.0.30", apk)
        again()
        u.set { it.copy(key = java.util.Base64.getEncoder().encodeToString(hub.good.toByteArray().reversedArray())) }
    }
    @After fun down() { hub.close(); Updates.api = "https://api.github.com"; Updates.current = BuildConfig.VERSION_NAME; Updates.start = Installer::start; Updates.mayInstall = Installer::allowed; Updates.pause = 5_000; Updates.patience = 5 * 60_000 }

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

    /** The key goes to GitHub with every question, and never to the server the files come from. It is never written down as it is. */
    @Test fun keyStaysWithGitHub() {
        run { u.look() }; assertTrue(ready())
        // without a key first, then with it
        val keys = hub.hits.map { it.head["authorization"] }; assertEquals(listOf(null, "Bearer " + hub.good), keys.distinct()); assertTrue(keys.size >= 5 && keys.last() != null)
        assertEquals(2, hub.files.size); assertTrue(hub.files.none { "authorization" in it.head || it.head.values.any { v -> hub.good in v } })
        u.forget(); assertNull(run { u.unlock(" ${hub.good}\n") })
        assertEquals("2028-01-02", u.kept.ends); assertFalse(u.locked)
        app.dataDir.walkTopDown().filter { it.isFile && it.length() < 100_000 }.forEach { assertFalse(it.path, hub.good in it.readText()) }
        again(); hub.hits.clear(); u.set { it.copy(news = null) }; run { u.look() }
        assertEquals("Bearer " + hub.good, hub.hits.last().head["authorization"])
    }

    @Test fun onlyTheRightKey() {
        // nobody speaks of a key until GitHub wants one
        u.set { it.copy(key = "") }; assertFalse(u.locked)
        assertEquals(Why.SHUT, why { u.look() })
        assertNull("no key was ever there", u.kept.snag); assertTrue(u.locked)
        for (t in listOf("", "hello", "github_pat_short", "x" + hub.good, hub.good + " " + hub.good)) { hub.hits.clear(); assertTrue(t, run { u.unlock(t) }!!.startsWith("No key was copied")); assertTrue(hub.hits.isEmpty()) }
        assertTrue(run { u.unlock("ghp_" + "a".repeat(36)) }!!.contains("old kind")); assertTrue(hub.hits.isEmpty())
        assertEquals(Why.WRONG.text, run { u.unlock(hub.other) })
        assertEquals(Why.WRONG.text, run { u.unlock(hub.blind) })
        assertTrue(run { u.unlock("github_pat_" + "B".repeat(82)) }!!.contains("doesn’t know"))
        assertTrue(u.locked)
        // it opens the page, and there is something new right away
        assertNull(run { u.unlock(hub.good) }); assertTrue(ready())
        // a key that stops working is told, and a new one puts that right
        hub.fails = { x -> if (x.requestHeaders.containsKey("Authorization")) 401 else null }; u.set { it.copy(news = null) }; again()
        assertEquals(Why.OLD, why { u.look() }); assertEquals(Why.OLD, u.kept.snag); assertTrue(u.word()!!.contains("make a new one"))
        hub.fails = { null }; assertNull(run { u.unlock(hub.good) }); assertNull(u.kept.snag)
    }

    /** Should the page become public one day, no key is needed. */
    @Test fun publicPage() { assertTrue(u.keyed); hub.open = true; assertTrue(run { u.look() }); assertTrue(ready()); assertTrue(hub.hits.none { "authorization" in it.head }); assertFalse(u.locked || u.keyed || u.kept.shut) }

    @Test fun nothingNew() {
        for (v in listOf("1.0.29", "1.0.28", "0.9")) { hub.offer(v, apk); assertFalse(v, run { u.look() }); assertEquals(State.None, u.state) }
        for ((a, b) in listOf("1.0.30" to "1.0.9", "1.1" to "1.0.99", "2.0" to "1.9.9")) { assertTrue(Updates.newer(a, b)); assertFalse(Updates.newer(b, a)) }
        assertFalse(Updates.newer("1.0", "1.0.0"))
        // nothing is published yet
        hub.release = null; assertFalse(run { u.look() }); assertEquals(State.None, u.state)
        // once a day is enough
        assertFalse(u.due()); assertTrue(u.due(System.currentTimeMillis() + 25 * 3_600_000L))
    }

    /** An answer that isn't what it should be changes nothing. */
    @Test fun wrongAnswers() {
        val odd = listOf<() -> Unit>(
            { hub.offer("1.0.30", apk, sha = "abc") }, { hub.offer("1.0.30", apk, size = 0) }, { hub.offer("1.0.30", apk, size = 9_000_000_000) }, { hub.offer("1.0.30/../x", apk) },
            { hub.offer("1.0.30", apk); hub.news = "<html>" }, { hub.news = "{}" }, { hub.news = " ".repeat(3_000_000) },
            { hub.offer("1.0.30", apk); hub.release = "<html>" }, { hub.release = """{"assets":[]}""" }, { hub.release = """{"assets":[{"name":"updates.json","id":71}]}""" }, { hub.release = """{"assets":[{"name":"updates.json","id":"../x"},{"name":"Gallery.apk","id":72}]}""" },
        )
        for ((i, b) in odd.withIndex()) { b(); assertEquals("$i", Why.ODD, why { u.look() }); assertEquals("$i", State.None, u.state) }
        hub.offer("1.0.30", apk)
        for ((c, w) in listOf(500 to Why.LINE, 429 to Why.PAUSE, 418 to Why.ODD)) { hub.fails = { c }; assertEquals("$c", w, why { u.look() }); assertEquals(State.None, u.state) }
        hub.fails = { x -> x.responseHeaders.add("X-RateLimit-Remaining", "0"); 403 }; assertEquals(Why.PAUSE, why { u.look() })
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
        val n = hub.hits.count { it.path.endsWith("/latest") }
        line(true); u.onShown(); assertTrue(ready()); u.onShown(); wait(300) { false }
        assertEquals("without a key and with it", 2, n); assertEquals(2, hub.hits.count { it.path.endsWith("/latest") })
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
        assertFalse("the key stays", u.locked)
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
    private fun mine() { u = (app as App).model.updates; u.set { it.copy(key = java.util.Base64.getEncoder().encodeToString(hub.good.toByteArray().reversedArray())) } }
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
