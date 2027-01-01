package com.surge.gallery.data

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.util.AtomicFile
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.surge.gallery.BuildConfig
import com.surge.gallery.Hands
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** A version that can be installed: what updates.json of a release says about it. */
@Serializable
data class News(val version: String, val size: Long, val sha256: String, val notes: List<String> = emptyList())

/** What Gallery remembers about its updates. It stays on this phone and is in no backup. */
@Serializable
data class Renewal(
    /** New versions are fetched as soon as they are found, but not over mobile data. */
    val auto: Boolean = true,
    /** When GitHub answered the last time. */
    val looked: Long = 0,
    val news: News? = null,
    /** The user went to allow Gallery to install its updates. */
    val wanted: Long = 0,
    /** The version Android is installing right now. */
    val going: String = "",
    /** The version the user wants to leave for later, and since when. */
    val later: String = "",
    val since: Long = 0,
)

/**
 * New versions of Gallery itself. Every release on GitHub carries the app and a small file, updates.json, that says which version it is and what the app
 * file must look like (size and SHA-256). Gallery reads it once a day, fetches the app in the background and says when it is ready. Nothing is installed
 * without a tap, and Android only accepts an app that is signed with the same key as the Gallery that is running. It is the same way as in Surge: both files
 * are open to everybody, nobody signs in, and GitHub learns nothing but that somebody asked.
 */
class Updates(private val app: Context, private val scope: CoroutineScope) {
    sealed interface State {
        /** Nothing known yet, or nothing new. */
        data object None : State
        data object Looking : State
        /** [missed]: it couldn't be fetched. */
        data class Found(val news: News, val missed: Boolean = false) : State
        data class Loading(val news: News) : State
        data class Ready(val news: News) : State
        /** Android has it, and is about to close Gallery. */
        data class Going(val news: News) : State
    }

    /** What can be in the way. */
    enum class Why(val text: String) {
        /** There is no page for everybody, or nothing on it. */
        SHUT("Gallery’s page on GitHub isn’t public yet."),
        PAUSE("GitHub wants a break. Try again in an hour."),
        LINE("No connection to GitHub. Try again later."),
        ODD("GitHub’s answer makes no sense. Try again later."),
    }

    class Trouble(val why: Why) : IOException(why.name)

    private val file = AtomicFile(File(app.filesDir, "updates.json"))
    private val folder = File(app.noBackupFilesDir, "update")
    private val looking = Mutex()
    private var work: Job? = null
    private var round: Job? = null
    private var tried = 0L

    var kept by mutableStateOf(runCatching { JSON.decodeFromString(Renewal.serializer(), file.readFully().decodeToString()) }.getOrDefault(Renewal()))
        private set
    var state by mutableStateOf<State>(State.None)
        private set
    /** How much of it is there while it is fetched, from 0 to 1. */
    var share by mutableFloatStateOf(0f)
        private set
    /** Android wants to ask the user itself: its question, for the screen to open. */
    var question by mutableStateOf<Intent?>(null)
        private set
    /** This version was just installed by Gallery itself. */
    val arrived: Boolean

    init {
        arrived = kept.going == current
        val n = kept.news?.takeIf { newer(it.version, current) }
        if (n != null) state = if (apk(n).length() == n.size) State.Ready(n) else State.Found(n)
        // what was installed, or what a newer version took the place of
        folder.listFiles()?.forEach { f -> if (n == null || !f.name.startsWith(apk(n).name)) f.delete() }
        if (kept.going.isNotEmpty()) set { it.copy(going = "") }
    }

    private fun apk(n: News) = File(folder, "Gallery-${n.version}.apk")

    fun set(f: (Renewal) -> Renewal) {
        val k = f(kept)
        if (k == kept) return
        kept = k
        runCatching { file.startWrite().let { o -> try { o.write(JSON.encodeToString(Renewal.serializer(), k).toByteArray()); file.finishWrite(o) } catch (e: Exception) { file.failWrite(o); throw e } } }.onFailure { Log.w("Updates", "not saved", it) }
    }

    /** What is new in the version that is running, if it is known. */
    val notes get() = kept.news?.takeIf { it.version == current }?.notes.orEmpty()

    /** What Home has to say about it, or nothing. "Later" keeps it quiet for a few days. */
    fun word(now: Long = System.currentTimeMillis()): String? {
        val n = when (val s = state) { is State.Ready -> s.news; is State.Found -> s.news; else -> null }
        return when {
            n != null && n.version == kept.later && now - kept.since in 0 until LATER -> null
            state is State.Ready -> "Gallery ${n!!.version} is ready to install. Touch here to see what is new and to update."
            n != null && !kept.auto -> "Gallery ${n.version} is here. Touch this line to see what is new and to download it."
            else -> null
        }
    }
    fun later(n: News) = set { it.copy(later = n.version, since = System.currentTimeMillis()) }

    /* ---------- looking ---------- */

    private val net get() = app.getSystemService(ConnectivityManager::class.java)
    private val online get() = net.activeNetwork != null
    private val free get() = online && !net.isActiveNetworkMetered

    /** Gallery came to the front. */
    fun onShown() {
        val wanted = System.currentTimeMillis() - kept.wanted in 0..ALLOWING
        if (kept.wanted != 0L) set { it.copy(wanted = 0) }
        // back from Android's settings, where the user allowed Gallery to install its update: that is what they were about to do
        if (wanted && mayInstall(app)) { scope.launch { install() }; return }
        if (!byItself || round?.isActive == true) return
        round = scope.launch {
            delay(pause)
            Hands.rest()
            val now = System.currentTimeMillis()
            if (due(now) && online && now - tried !in 0 until AGAIN) {
                tried = now
                try { look() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
            }
            // found earlier, but not fetched: that was on mobile data, or the connection got lost
            if (state is State.Found && kept.auto && free) load()
        }
    }

    internal fun due(now: Long = System.currentTimeMillis()) = now - kept.looked !in 0 until DAY

    /** Asks GitHub. Returns whether there is something newer; throws [Trouble] if that couldn't be found out. */
    suspend fun look(): Boolean = looking.withLock {
        val before = state
        if (before is State.Loading || before is State.Going) return true
        if (before !is State.Ready) state = State.Looking
        try {
            val n = read(ask("$page/releases/latest/download/updates.json") { a -> check(a); text(a) })
            set { it.copy(looked = System.currentTimeMillis(), news = n) }
            if (!newer(n.version, current)) { state = State.None; return false }
            if (before is State.Ready && before.news == n) { state = before; return true }
            state = State.Found(n)
            if (kept.auto && free) load()
            true
        } finally {
            if (state == State.Looking) state = before as? State.Found ?: State.None
        }
    }

    /** What doesn't look as it should is an error, and nothing else happens. */
    internal fun read(text: String): News {
        val n = runCatching { JSON.decodeFromString(News.serializer(), text) }.getOrElse { throw Trouble(Why.ODD) }
        val ok = Regex("\\d{1,4}(\\.\\d{1,5}){1,3}").matches(n.version) && n.size in 1..MOST && Regex("[0-9a-f]{64}").matches(n.sha256)
        if (!ok) throw Trouble(Why.ODD)
        return n.copy(notes = n.notes.map { it.trim().take(400) }.filter { it.isNotEmpty() }.take(30))
    }

    /* ---------- asking GitHub ---------- */

    private suspend fun <T> ask(url: String, from: Long = 0, use: suspend (Response) -> T): T = withContext(Dispatchers.IO) {
        val q = Request.Builder().url(url)
        if (from > 0) q.header("Range", "bytes=$from-")
        try { http.newCall(q.build()).await().use { use(it) } }
        catch (e: CancellationException) { throw e }
        catch (e: Trouble) { throw e }
        catch (e: IOException) { throw Trouble(Why.LINE) }
    }

    private fun check(a: Response) {
        if (!a.isSuccessful) throw Trouble(when { a.code == 404 -> Why.SHUT; a.code == 429 || a.code == 403 -> Why.PAUSE; a.code >= 500 -> Why.LINE; else -> Why.ODD })
    }

    private fun text(a: Response): String {
        val s = a.body!!.source()
        if (s.request(TEXT + 1L)) throw Trouble(Why.ODD)
        return s.readUtf8()
    }

    /* ---------- fetching ---------- */

    /** Fetches the version that was found. What is there of it already isn't fetched again. */
    fun load() {
        val n = (state as? State.Found)?.news ?: return
        work?.cancel()
        share = 0f
        state = State.Loading(n)
        work = scope.launch {
            for (i in 1..4) {
                try { fetch(n); state = State.Ready(n); return@launch }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { if (e is Trouble && e.why != Why.LINE) break; if (i < 4) delay(i * pause) }
            }
            state = State.Found(n, true)
            // maybe GitHub has something else by now
            set { it.copy(looked = 0) }
        }
    }

    private suspend fun fetch(n: News) = withContext(Dispatchers.IO) {
        val whole = apk(n)
        if (whole.length() == n.size && sha(whole) == n.sha256) return@withContext
        folder.mkdirs()
        val part = File(whole.path + ".part")
        if (part.length() > n.size) part.delete()
        val have = part.length()
        if (have < n.size) ask("$page/releases/download/${n.version}/Gallery.apk", have) { a ->
            check(a)
            val on = a.code == 206 && a.header("content-range").orEmpty().startsWith("bytes $have-")
            if (a.code == 206 && !on) throw IOException("another part")
            RandomAccessFile(part, "rw").use { f ->
                var at = if (on) have else 0L
                f.setLength(at); f.seek(at)
                val buf = ByteArray(128 * 1024)
                val from = a.body!!.byteStream()
                while (true) {
                    ensureActive()
                    val r = from.read(buf)
                    if (r < 0) break
                    at += r
                    if (at > n.size) { f.setLength(0); throw IOException("larger than it should be") }
                    f.write(buf, 0, r)
                    share = (at * 100 / n.size) / 100f
                }
                if (at < n.size) throw IOException("the connection was lost")
                runCatching { f.fd.sync() }
            }
        }
        if (sha(part) != n.sha256) { part.delete(); throw IOException("damaged") }
        if (!part.renameTo(whole)) throw IOException("not saved")
    }

    private fun sha(f: File): String {
        val d = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(256 * 1024)
        f.inputStream().use { while (true) { val r = it.read(buf); if (r < 0) break; d.update(buf, 0, r) } }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    /* ---------- installing ---------- */

    /** Android lets Gallery install its updates. The user allows that once, in Android's settings. */
    val allowed get() = mayInstall(app)

    /** Where the user allows it. Afterwards the update goes on by itself (see [onShown]); Android may close Gallery when that is allowed. */
    fun askToAllow(): Intent { set { it.copy(wanted = System.currentTimeMillis()) }; return Installer.permission(app) }

    /** Hands the new version to Android, which closes Gallery and puts the new one in its place. False: it couldn't be started. */
    suspend fun install(): Boolean {
        val n = (state as? State.Ready)?.news ?: return false
        state = State.Going(n)
        val f = apk(n)
        // looked at once more: it may have been lying there for days
        if (!withContext(Dispatchers.IO) { f.length() == n.size && sha(f) == n.sha256 }) { f.delete(); state = State.Found(n, true); return false }
        set { it.copy(going = n.version) }
        try { withContext(Dispatchers.IO) { start(app, f) } } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("Updates", "not started", e); failed(false); return false }
        // if nothing came of it, it can be tried again
        scope.launch { delay(patience); if (state == State.Going(n)) state = State.Ready(n) }
        return true
    }

    /** Android asks the user first, with a window of its own. */
    fun ask(window: Intent) { question = window }
    fun asked() { question = null }

    /** Android didn't install it. [damaged]: this file won't ever do. */
    fun failed(damaged: Boolean) {
        set { it.copy(going = "") }
        val n = (state as? State.Going)?.news ?: return
        if (damaged) apk(n).delete()
        state = if (damaged) State.Found(n, true) else State.Ready(n)
    }

    /** For pictures of the page. */
    internal fun pretend(s: State, k: Renewal = kept, part: Float = 0f) { state = s; kept = k; share = part }

    companion object {
        const val REPO = "dilshan21jan2k/Gallery"
        private const val DAY = 24 * 3_600_000L
        /** When it didn't work, it isn't tried again for so long. */
        private const val AGAIN = 30 * 60_000L
        private const val LATER = 3 * DAY
        /** Allowing Gallery to install something shouldn't take longer than this; after that the user is asked again. */
        private const val ALLOWING = 10 * 60_000L
        /** No version of Gallery is larger than this, and no description of one. */
        private const val MOST = 600L shl 20
        private const val TEXT = 2 shl 20
        private val JSON = Json { ignoreUnknownKeys = true; coerceInputValues = true }

        // Tests have a page and an installer of their own.
        internal var page = "https://github.com/$REPO"
        internal var current = BuildConfig.VERSION_NAME
        internal var start: (Context, File) -> Unit = Installer::start
        internal var mayInstall: (Context) -> Boolean = Installer::allowed
        internal var pause = 5_000L
        internal var patience = 5 * 60_000L
        /** Off in tests, so that they don't ask GitHub. */
        internal var byItself = true

        /** GitHub sends Gallery on to the server with the files, but never from a secured address to an open one. */
        private val http by lazy { OkHttpClient.Builder().followSslRedirects(false).connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build() }

        internal fun newer(a: String, b: String): Boolean {
            val x = a.split('.').map { it.toIntOrNull() ?: 0 }
            val y = b.split('.').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(x.size, y.size)) x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 }).let { if (it != 0) return it > 0 }
            return false
        }
    }
}
