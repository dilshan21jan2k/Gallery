package com.surge.gallery.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Environment
import android.os.PersistableBundle
import android.text.format.Formatter
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.surge.gallery.App
import com.surge.gallery.Hands
import com.surge.gallery.R
import com.surge.gallery.count
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Photos and videos of chosen albums in the user's Google Drive: up as they are, byte for byte, and back into the folders they came
 * from. Nothing in the Drive is deleted because it is gone from the phone, unless the user asks for exactly that, see [sync].
 * [secret] is what is in Private.
 */
class Roll(
    private val app: Context, private val cloud: Cloud, private val ops: FileOps, private val locked: (String) -> Boolean,
    private val secret: suspend () -> List<Item> = { emptyList() }, private val photos: suspend () -> List<Item>
) {
    /** What is going on: [done] of [all] files, [sent] of [size] bytes. */
    data class Going(val back: Boolean, val text: String, val done: Int = 0, val all: Int = 0, val sent: Long = 0, val size: Long = 0)

    var going by mutableStateOf<Going?>(null)
        private set
    /** The user asked for it, but the phone waits for a network. True for a restore. */
    var waits by mutableStateOf<Boolean?>(null)
        internal set
    /** It may use mobile data this time. */
    var any by mutableStateOf(false)
        internal set
    /** Told in the end what happened. */
    var told: (String) -> Unit = {}

    private val drive get() = cloud.drive
    private val turn = Mutex()
    private var work: Job? = null
    private var halted = false

    /* ---------- folders ---------- */

    private val root: String get() = Environment.getExternalStorageDirectory().path

    /** "DCIM/Camera" and the memory card, if it is on one. */
    fun path(dir: String): Pair<String, String>? = when {
        dir == root -> "" to ""
        dir.startsWith("$root/") -> dir.substring(root.length + 1) to ""
        else -> Regex("/storage/([\\w-]+)(?:/(.*))?").matchEntire(dir)?.run { groupValues[2] to groupValues[1] }
    }

    /** The same folder on this phone. Without the memory card, it is the one of that name in the phone itself. Null for one where photos have no place. */
    fun dir(path: String, card: String): String? {
        val parts = path.split('/').filter { it.isNotEmpty() }
        if (parts.any { it == "." || it == ".." || it.any(Char::isISOControl) }) return null
        if (parts.size > 1 && parts[0].equals("Android", true) && !parts[1].equals("media", true)) return null
        val there = if (Regex("[\\w-]+").matches(card)) File("/storage/$card").takeIf { it.canWrite() }?.path else null
        return (listOf(there ?: root) + parts).joinToString("/")
    }

    /** The albums that are backed up, with those that are new since the last time. */
    fun albums(all: Collection<String>): Set<String> {
        val s = cloud.safe
        val new = if (s.fresh) all.filter { it !in s.known && it !in s.albums && !locked(it) } else emptyList()
        if (new.isNotEmpty()) cloud.set { it.copy(albums = it.albums + new, known = it.known + all) }
        return cloud.safe.albums
    }

    /* ---------- what there is to do ---------- */

    /** One file for the Drive. [old] is what is in its place, [from] what may be the same photo, left behind where it was before. */
    class Up(val item: Item, val path: String, val card: String, val old: Drive.Photo?, val from: List<Drive.Photo>)
    class Plan(val up: List<Up>, val hearts: List<Pair<Drive.Photo, Item>>, val same: Int)

    /** Compares the phone with the Drive. [all] is everything on the phone, [dirs] the albums that are wanted. */
    fun plan(all: List<Item>, dirs: Set<String>, folders: List<Drive.Album>, there: List<Drive.Photo>): Plan {
        val where = HashMap<String, Pair<String, String>?>()
        val place = folders.associate { it.id to (it.path to it.card) }
        // two phones may have sent different photos with the same name, so there can be more than one
        val by = HashMap<Pair<Pair<String, String>?, String>, ArrayList<Drive.Photo>>()
        for (p in there) by.getOrPut(place[p.album] to p.name) { ArrayList(1) } += p
        val here = HashSet<Pair<Pair<String, String>?, String>>()
        for (i in all) here += where.getOrPut(i.dir) { path(i.dir) } to i.name
        // photos in the Drive that aren't in that place any more; maybe they were moved
        val loose = HashMap<Pair<Long, Long>, ArrayList<Drive.Photo>>()
        for (p in there) if (cloud.ours(p) && place[p.album] to p.name !in here) loose.getOrPut(p.size to p.mod / 1000) { ArrayList() } += p
        val up = ArrayList<Up>()
        val hearts = ArrayList<Pair<Drive.Photo, Item>>()
        var same = 0
        for (i in all) {
            if (i.dir !in dirs || i.size <= 0) continue
            val at = where[i.dir] ?: continue
            val l = by[at to i.name].orEmpty()
            val like = l.filter { it.size == i.size && it.mod / 1000 == i.modified / 1000 }
            if (like.isNotEmpty()) { same++; like.firstOrNull { cloud.ours(it) }?.let { if (it.fav != i.fav) hearts += it to i }; continue }
            // the photo of another phone is never replaced: this one is put beside it
            val p = l.firstOrNull { cloud.ours(it) }
            up += Up(i, at.first, at.second, p, if (p == null) loose[i.size to i.modified / 1000].orEmpty() else emptyList())
        }
        return Plan(up, hearts, same)
    }

    /* ---------- up ---------- */

    /** How far it is, for several files at the same time. */
    private inner class Meter(val back: Boolean, val text: String, val all: Int, val size: Long) {
        val done = AtomicInteger()
        val whole = AtomicLong()
        val part = ConcurrentHashMap<Any, Long>()
        fun show() { going = Going(back, text, done.get(), all, (whole.get() + part.values.sum()).coerceAtMost(size), size) }
        /** Counts a file, however it went. */
        inline fun <T> count(key: Any, bytes: Long, f: () -> T): T = try { f() } finally { part.remove(key); whole.addAndGet(bytes); done.incrementAndGet() }
    }

    /** Three at a time: most of the time a small file only waits for answers. */
    private suspend fun <T> crew(m: Meter, l: List<T>, calm: Boolean = true, f: suspend (T) -> Unit) = coroutineScope {
        val show = launch { while (true) { m.show(); delay(300) } }
        val next = AtomicInteger()
        val all = List(3) { launch(Dispatchers.IO) { while (true) { ensureActive(); if (calm) Hands.rest(2_500); f(l.getOrNull(next.getAndIncrement()) ?: break) } } }
        all.forEach { it.join() }
        show.cancel()
    }

    private suspend fun turn(back: Boolean, text: String, f: suspend () -> Boolean): Boolean {
        if (!turn.tryLock()) { waits = null; return false }
        waits = null
        halted = false
        work = currentCoroutineContext().job
        going = Going(back, text)
        try { return f() } finally { work = null; going = null; turn.unlock() }
    }

    /** Stops what is going on, or waiting. */
    fun halt() {
        halted = true
        Rolls.drop(app)
        Rolls.plan(app, cloud, over = true)
        waits = null
        cloud.set { it.copy(bring = emptySet()) }
        work?.cancel()
    }

    private val marks by lazy { app.getSharedPreferences("roll", Context.MODE_PRIVATE) }

    /** Brings the Drive up to date with the chosen albums. True: it is worth another try soon. */
    suspend fun save(): Boolean = turn(false, "Looking for changes") {
        val begun = System.currentTimeMillis()
        var left = 0
        var bad = 0
        var sum = -1 to 0L
        fun end(snag: String, soon: Boolean, all: Boolean) = cloud.set {
            it.copy(roll = it.roll.copy(time = if (all) System.currentTimeMillis() else it.roll.time, left = left, bad = bad, snag = snag, soon = soon, count = if (sum.first < 0) it.roll.count else sum.first, size = if (sum.first < 0) it.roll.size else sum.second, told = if (snag.isEmpty()) "" else it.roll.told))
        }
        try {
            cloud.set { it.copy(roll = it.roll.copy(start = begun, soon = false)) }
            val all = photos()
            val dirs = albums(all.mapTo(HashSet()) { it.dir })
            if (dirs.isEmpty()) return@turn false
            cloud.room()
            if (!cloud.safe.flat && drive.flatten()) cloud.set { it.copy(flat = true) }
            val there = drive.photos()
            val folders = drive.albums(there)
            val plan = withContext(Dispatchers.Default) { plan(all, dirs, folders, there) }
            left = plan.up.size
            val size = AtomicLong(there.sumOf { it.size })
            val n = AtomicInteger(there.size)
            val s = cloud.safe
            val free = AtomicLong(if (s.limit > 0) s.limit - s.used else Long.MAX_VALUE / 2)
            val full = AtomicInteger()
            val failed = AtomicInteger()
            val odd = AtomicInteger()
            val over = AtomicInteger()
            val taken = ConcurrentHashMap.newKeySet<String>()
            val known = ConcurrentHashMap<Pair<String, String>, Drive.Album>()
            for (f in folders) known.putIfAbsent(f.path to f.card, f)
            // all folders first, and the list of them, so that every photo that arrives can also find its way back
            val extra = ArrayList<Drive.Album>()
            for (at in plan.up.mapTo(LinkedHashSet()) { it.path to it.card }) if (!known.containsKey(at)) known[at] = drive.album(at.first, at.second).also { extra += it }
            if (folders.isNotEmpty() || extra.isNotEmpty()) try { drive.note(folders + extra) } catch (e: Trouble) { if (e.why != Snag.ODD) throw e; Log.w("Roll", "no list of the folders", e) }
            suspend fun one(u: Up, m: Meter) {
                val f = File(u.item.path)
                if (!f.exists()) return
                val long = f.length()
                val mod = f.lastModified()
                val sum = f.md5()
                if (u.old != null && u.old.md5 == sum) return drive.note(u.old, mod, u.item.fav)
                val to = known.getValue(u.path to u.card)
                u.from.firstOrNull { it.md5 == sum && taken.add(it.id) }?.let { drive.move(it, f.name, to.id); return }
                if (free.addAndGet(-long) < 0) { free.addAndGet(long); full.incrementAndGet(); return }
                val key = "${u.card}/${u.path}/${f.name}|$long|$mod"
                val mark = object : Drive.Marks { override fun get() = marks.getString(key, null); override fun set(url: String?) = marks.edit().run { if (url == null) remove(key) else putString(key, url) }.apply() }
                val p = drive.put(f, u.item.mime, mod, u.item.fav, to.id, u.old, mark) { m.part[u] = it }
                if (p.md5 != sum) {
                    // it changed on the way, or arrived damaged: not a backup, so it is done again the next time
                    if (u.old == null) drive.remove(p) else drive.note(p, 0, u.item.fav)
                    throw Trouble(Snag.ODD)
                }
                size.addAndGet(p.size - (u.old?.size ?: 0))
                if (u.old == null) n.incrementAndGet()
            }
            for ((p, i) in plan.hearts) drive.note(p, p.mod, i.fav)
            val m = Meter(false, "Backing up", plan.up.size, plan.up.sumOf { it.item.size })
            try {
                // the newest first
                crew(m, plan.up) { u ->
                    m.count(u, u.item.size) {
                        try { one(u, m); odd.set(0) } catch (e: Trouble) {
                            // a file that went away or can't be read is no reason to stop
                            if (e.why == Snag.NET && !File(u.item.path).exists()) Unit
                            else if (e.why != Snag.ODD && e.why != Snag.GONE || odd.incrementAndGet() > 12) throw e
                            else { Log.w("Roll", "not saved", e); failed.incrementAndGet() }
                        } catch (e: java.io.IOException) { Log.w("Roll", "not read", e); failed.incrementAndGet() }
                        over.incrementAndGet()
                    }
                }
            } finally {
                left = plan.up.size - over.get() + full.get()
                bad = failed.get()
                sum = n.get() to size.get()
            }
            withContext(NonCancellable) { runCatching { cloud.room() } }
            if (full.get() > 0) throw Trouble(Snag.FULL)
            if (bad == 0) marks.edit().clear().apply()
            end("", false, true)
            told(if (plan.up.isEmpty()) "Your photos are backed up" else count(plan.up.size - bad, "file") + " backed up" + if (bad > 0) ", $bad couldn’t be saved" else "")
            false
        } catch (e: CancellationException) {
            end("", !halted && left > 0, false); throw e
        } catch (e: Trouble) {
            Log.w("Roll", "no backup of the photos", e)
            end(e.message.orEmpty(), e.why.again, false)
            told(e.message.orEmpty())
            e.why.again
        }
    }

    /* ---------- and back ---------- */

    /** An album in the Drive. [dir] is where it goes, [missing] what isn't on this phone. */
    class Box(val dir: String, val all: List<Drive.Photo>, val missing: List<Drive.Photo>) { val size = missing.sumOf { it.size } }

    /** What the Drive has, the largest albums first. */
    suspend fun look(): List<Box> {
        val there = drive.photos()
        val folders = drive.albums(there)
        val all = photos()
        cloud.set { it.copy(roll = it.roll.copy(count = there.size, size = there.sumOf { p -> p.size })) }
        return withContext(Dispatchers.IO) {
            val here = HashMap<String, Long>()
            // a photo that is in another album now isn't missing, and neither is one that got another name in its own
            val moved = HashSet<Triple<String, Long, Long>>()
            for (i in all) { here[i.path] = i.size; moved += Triple(i.name, i.size, i.modified / 1000); moved += Triple("${i.dir}/", i.size, i.modified / 1000) }
            val by = there.groupBy { it.album }
            folders.mapNotNull { f -> val d = dir(f.path, f.card); if (d == null) null else d to by[f.id].orEmpty() }.groupBy({ it.first }, { it.second }).mapNotNull { (d, l) ->
                val some = l.flatten()
                if (some.isEmpty()) null else Box(d, some, some.filter { p ->
                    val path = "$d/${clean(p.name)}"
                    here[path] != p.size && Triple(p.name, p.size, p.mod / 1000) !in moved && Triple("$d/", p.size, p.mod / 1000) !in moved && File(path).let { !it.exists() || it.length() != p.size }
                })
            }.sortedByDescending { it.all.size }
        }
    }

    /* ---------- what was deleted on the phone ---------- */

    /** An album in the Drive with the [files] that aren't on this phone. [here]: the album itself still is. [ours]: this phone sent them; the others may never have been here. */
    class Gone(val dir: String, val files: List<Drive.Photo>, val here: Boolean, val ours: Boolean = true) { val size = files.sumOf { it.size }; val key get() = if (ours) dir else "$dir//" }

    /**
     * What the Drive has and this phone doesn't, the albums with the most of it first. The only copy of something that is still on the phone, in
     * another album, with another name or in Private, isn't part of it, and neither is what was on a memory card that isn't in the phone now.
     */
    suspend fun gone(): List<Gone> {
        val all = photos()
        // when there seems to be nothing at all, the phone couldn't be read; that everything was deleted is much less likely
        if (all.isEmpty()) throw Trouble(Snag.EMPTY)
        val there = drive.photos()
        val folders = drive.albums(there)
        val hidden = secret()
        return withContext(Dispatchers.IO) {
            val paths = all.mapTo(HashSet()) { it.path }
            val dirs = all.mapTo(HashSet()) { it.dir }
            val by = there.groupBy { it.album }
            val boxes = folders.mapNotNull { f ->
                if (f.card.isNotEmpty() && !(Regex("[\\w-]+").matches(f.card) && File("/storage/${f.card}").canRead())) return@mapNotNull null
                dir(f.path, f.card)?.let { it to by[f.id].orEmpty() }
            }.groupBy({ it.first }, { it.second }).mapValues { (d, l) -> l.flatten().map { "$d/${clean(it.name)}" to it } }
            // which photos of the phone have a copy of their own in the Drive; of all others, the one in the Drive may be the only one
            val own = boxes.values.flatten().mapTo(HashSet()) { (path, p) -> Triple(path, p.size, p.mod / 1000) }
            val only = hidden.mapTo(HashSet()) { it.size to it.modified / 1000 }
            for (i in all) if (Triple(i.path, i.size, i.modified / 1000) !in own) only += i.size to i.modified / 1000
            val names = hidden.mapTo(HashSet()) { it.name to it.size }
            boxes.flatMap { (d, l) ->
                val files = l.filter { (path, p) -> path !in paths && p.size to p.mod / 1000 !in only && p.name to p.size !in names && !File(path).exists() }.map { it.second }
                files.groupBy { cloud.ours(it) }.map { (ours, f) -> Gone(d, f, d in dirs, ours) }
            }.sortedWith(compareByDescending<Gone> { it.ours }.thenByDescending { it.here }.thenByDescending { it.files.size })
        }
    }

    /**
     * Takes the photos with these [ids] out of the backup because they were deleted on this phone. Only the user's own tap leads here; there is no other
     * way by which a photo in the backup gets deleted. They go to the Trash of the Drive, where Google keeps them for a while.
     */
    suspend fun sync(ids: Set<String>): Boolean = turn(false, "Deleting from the backup") {
        val failed = AtomicInteger()
        val done = AtomicInteger()
        val freed = AtomicLong()
        try {
            // looked at once more: something may have come back meanwhile
            val todo = gone().flatMap { it.files }.filter { it.id in ids }
            val m = Meter(false, "Deleting from the backup", todo.size, 0)
            try {
                crew(m, todo, false) { p ->
                    m.count(p, 0) {
                        try { drive.bin(p); done.incrementAndGet(); freed.addAndGet(p.size) } catch (e: Trouble) {
                            if (e.why == Snag.GONE) { done.incrementAndGet(); freed.addAndGet(p.size) } else if (e.why == Snag.ODD) failed.incrementAndGet() else throw e
                        }
                    }
                }
            } finally { cloud.set { it.copy(roll = it.roll.copy(count = (it.roll.count - done.get()).coerceAtLeast(0), size = (it.roll.size - freed.get()).coerceAtLeast(0))) } }
            withContext(NonCancellable) { runCatching { cloud.room() } }
            told(count(done.get(), "file") + " deleted from the backup" + if (failed.get() > 0) ", ${failed.get()} couldn’t be" else "")
            failed.get() == 0
        } catch (e: Trouble) { Log.w("Roll", "not in step", e); told(e.message.orEmpty()); false }
    }

    private fun clean(name: String) = name.map { if (it == '/' || it.isISOControl()) '_' else it }.joinToString("").let { if (it.isBlank() || it == "." || it == "..") "photo" else it }

    /** Puts what is missing of the albums in [Safe.bring] back into its folders. True: it is worth another try soon. */
    suspend fun restore(): Boolean = turn(true, "Getting ready") {
        val want = cloud.safe.bring
        if (want.isEmpty()) return@turn false
        val came = ArrayList<String>()
        val hearts = HashSet<String>()
        val name = Mutex()
        suspend fun settle(least: Int) {
            val (l, h) = name.withLock { if (came.size < least || came.isEmpty()) return; (came.toList() to hearts.toSet()).also { came.clear(); hearts.clear() } }
            ops.arrived(l, h)
        }
        try {
            val boxes = look().filter { it.dir in want }
            val todo = boxes.flatMap { b -> b.missing.map { b.dir to it } }
            val need = todo.sumOf { it.second.size }
            val free = withContext(Dispatchers.IO) { File(root).usableSpace }
            if (need + (100L shl 20) > free) throw Trouble(Snag.ROOM, "${Formatter.formatShortFileSize(app, need)} are needed")
            val m = Meter(true, "Restoring", todo.size, need)
            val failed = AtomicInteger()
            suspend fun one(dir: String, p: Drive.Photo) {
                val home = File(dir)
                if (!home.isDirectory && !home.mkdirs() && !home.isDirectory) throw java.io.IOException("no folder $dir")
                val part = File(home, ".${p.id}.part")
                try {
                    drive.load(p, part) { m.part[p] = it }
                    if (p.md5.isNotEmpty() && part.md5() != p.md5) { part.delete(); throw Trouble(Snag.ODD) }
                } catch (e: CancellationException) { if (halted) part.delete(); throw e }
                if (p.mod > 0) part.setLastModified(p.mod)
                name.withLock {
                    val old = File(home, clean(p.name))
                    if (old.exists() && old.length() == p.size && old.md5() == p.md5) { part.delete(); return@withLock }
                    val to = FileOps.unique(home, old.name)
                    if (!part.renameTo(to)) { part.delete(); throw java.io.IOException("no name for ${to.path}") }
                    came += to.path
                    if (p.fav) hearts += to.path
                }
                // it lives on this phone now, so changes here count for the backup as well
                if (!cloud.ours(p)) try { drive.note(p, p.mod, p.fav) } catch (e: Trouble) { Log.w("Roll", "still of the other phone", e) }
                settle(40)
            }
            crew(m, todo) { (dir, p) ->
                m.count(p, p.size) {
                    try { one(dir, p) } catch (e: Trouble) { if (e.why != Snag.ODD && e.why != Snag.GONE) throw e; Log.w("Roll", "not restored", e); failed.incrementAndGet() }
                    catch (e: java.io.IOException) { Log.w("Roll", "not written", e); failed.incrementAndGet() }
                }
            }
            settle(1)
            val bad = failed.get()
            cloud.set { it.copy(bring = emptySet(), roll = it.roll.copy(snag = ""), albums = it.albums.ifEmpty { boxes.mapTo(HashSet()) { b -> b.dir } }) }
            told(if (todo.isEmpty()) "Everything is on this phone already" else count(todo.size - bad, "file") + " restored" + if (bad > 0) ", $bad couldn’t be" else "")
            false
        } catch (e: CancellationException) {
            withContext(NonCancellable) { settle(1) }; throw e
        } catch (e: Trouble) {
            Log.w("Roll", "not restored", e)
            withContext(NonCancellable) { settle(1) }
            if (!e.why.again) cloud.set { it.copy(bring = emptySet()) }
            told(e.message.orEmpty())
            e.why.again
        }
    }
}

/** Does the backup of the photos when its time has come, and what the user started by hand. */
class Rolls : JobService() {
    private var work: Job? = null
    private var stopped = false

    override fun onStartJob(p: JobParameters): Boolean {
        val m = (application as App).model
        val back = p.jobId == BACK
        val shown = Build.VERSION.SDK_INT >= 34 && p.jobId != ID && p.isUserInitiatedJob
        if (shown) setNotification(p, NOTE, Tell.going(this, null, back), JOB_END_NOTIFICATION_POLICY_REMOVE)
        if (!Environment.isExternalStorageManager()) { jobFinished(p, false); return true }
        stopped = false
        if (p.jobId == ID) runs = true
        m.start()
        work = m.scope.launch {
            var again = false
            val told = m.roll.told
            var said = ""
            // one that comes by itself doesn't speak up while somebody looks at photos
            m.roll.told = { said = it; if (p.jobId != ID) told(it) }
            val bar = if (shown) launch { snapshotFlow { m.roll.going }.conflate().collect { g -> if (g != null) runCatching { Tell.show(this@Rolls, NOTE, Tell.going(this@Rolls, g, back)) }; delay(1000) } } else null
            try { again = if (back) m.roll.restore() else m.roll.save(); if (p.jobId == ID) m.cloud.quietly() } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("Roll", "failed", e); said = "That didn’t work: ${e.message ?: e.javaClass.simpleName}" } finally {
                m.roll.told = told
                bar?.cancel()
                if (!stopped) {
                    if (p.jobId == ID) runs = false else m.roll.waits = if (again) back else null
                    jobFinished(p, again)
                    // what was started by hand has its end told, and trouble of the other ones only once
                    val s = m.cloud.safe.roll
                    if (!again && said.isNotEmpty() && !m.thumbs.awake) {
                        if (p.jobId != ID) Tell.show(this@Rolls, END, Tell.end(this@Rolls, said))
                        else if (s.snag.isNotEmpty() && s.snag != s.told) { Tell.show(this@Rolls, END, Tell.end(this@Rolls, "Backup: " + s.snag)); m.cloud.set { it.copy(roll = it.roll.copy(told = s.snag)) } }
                    }
                    if (!again) plan(this@Rolls, m.cloud, over = true)
                }
            }
        }
        return true
    }

    override fun onStopJob(p: JobParameters): Boolean {
        stopped = true
        work?.cancel()
        val again = p.stopReason != JobParameters.STOP_REASON_USER && p.stopReason != JobParameters.STOP_REASON_CANCELLED_BY_APP
        if (p.jobId == ID) runs = false else if (again) (application as App).model.roll.waits = p.jobId == BACK
        return again
    }

    companion object {
        const val ID = 9
        const val HAND = 10
        const val BACK = 11
        private const val NOTE = 21
        private const val END = 22
        /** The planned one is at work; planning it anew would stop it. */
        @Volatile private var runs = false
        private fun jobs(ctx: Context) = ctx.getSystemService(JobScheduler::class.java)
        private fun job(ctx: Context, id: Int) = JobInfo.Builder(id, ComponentName(ctx, Rolls::class.java))

        /** When the next backup is due; null when there is none. */
        fun due(s: Safe): Long? {
            if (s.mail.isEmpty() || s.every == Every.HAND || s.albums.isEmpty() && !s.fresh) return null
            // an interrupted one goes on soon
            if (s.roll.soon) return s.roll.start + 3_600_000L
            // one that began a little early was already the one of that time
            val from = maxOf(if (s.roll.start == 0L) 0 else s.roll.start + 5 * 60_000L, s.set)
            return if (from == 0L) 0 else next(s, from)
        }

        /** The first moment after [from] that fits what was chosen. */
        fun next(s: Safe, from: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
            val t = Instant.ofEpochMilli(from).atZone(zone)
            val time = LocalTime.of(s.at / 60 % 24, s.at % 60)
            val day = t.toLocalDate()
            fun days(from: Long, to: Long) = (from..to).asSequence().map { day.plusDays(it) }
            val all: Sequence<LocalDateTime> = when (s.every) {
                Every.SIX, Every.TWELVE -> generateSequence(day.minusDays(1).atTime(time)) { it.plusHours(s.every.hours.toLong()) }
                Every.THREE -> days(if (from > s.set) 3 else 0, 4).map { it.atTime(time) }
                Every.WEEK -> days(0, 7).filter { it.dayOfWeek.value == s.weekday }.map { it.atTime(time) }
                Every.MONTH -> (0L..2L).asSequence().map { YearMonth.from(day).plusMonths(it) }.map { it.atDay(s.date.coerceIn(1, it.lengthOfMonth())).atTime(time) }
                else -> days(0, 2).map { it.atTime(time) }
            }
            return all.map { it.atZone(zone) }.first { it.isAfter(t) }.toInstant().toEpochMilli()
        }

        /** Makes sure that the next backup comes. One started by hand comes first, until it is [over]. */
        fun plan(ctx: Context, c: Cloud, now: Long = System.currentTimeMillis(), over: Boolean = false) {
            runCatching {
                val jobs = jobs(ctx)
                val due = due(c.safe) ?: return jobs.cancel(ID)
                if (runs || !over && jobs.getPendingJob(HAND) != null) return
                val s = c.safe
                val mark = "$due ${s.wifi} ${s.power}"
                if (jobs.getPendingJob(ID)?.extras?.getString("mark") == mark) return
                jobs.schedule(
                    job(ctx, ID).setPersisted(true).setRequiresBatteryNotLow(true).setRequiresCharging(s.power).setMinimumLatency((due - now).coerceAtLeast(0))
                        .setRequiredNetworkType(if (s.wifi) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY)
                        .setBackoffCriteria(10 * 60_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL).setExtras(PersistableBundle().apply { putString("mark", mark) }).build()
                )
            }.onFailure { Log.w("Roll", "no backup planned", it) }
        }

        /** Right away, and for as long as it takes, also when Gallery is closed. [any]: over mobile data as well. */
        fun now(ctx: Context, back: Boolean, any: Boolean) {
            fun make(big: Boolean) = job(ctx, if (back) BACK else HAND).setRequiredNetworkType(if (any) JobInfo.NETWORK_TYPE_ANY else JobInfo.NETWORK_TYPE_UNMETERED).apply { if (big && Build.VERSION.SDK_INT >= 34) setUserInitiated(true) else setPersisted(true) }.build()
            val ok = runCatching { jobs(ctx).schedule(make(true)) == JobScheduler.RESULT_SUCCESS }.getOrDefault(false)
            if (!ok) jobs(ctx).schedule(make(false))
            // the planned one would only do the same
            if (!back && !runs) jobs(ctx).cancel(ID)
        }

        /** What was started by hand and waits for its turn: true for a restore. */
        fun waiting(ctx: Context): Boolean? = runCatching { jobs(ctx).run { if (getPendingJob(BACK) != null) true else if (getPendingJob(HAND) != null) false else null } }.getOrNull()
        /** Whether that may use mobile data. */
        @Suppress("DEPRECATION")
        fun any(ctx: Context) = runCatching { jobs(ctx).run { getPendingJob(BACK) ?: getPendingJob(HAND) }?.networkType == JobInfo.NETWORK_TYPE_ANY }.getOrDefault(false)

        /** Gallery is open, so nobody has to be told any more how it ended. */
        fun seen(ctx: Context) { runCatching { ctx.getSystemService(NotificationManager::class.java).cancel(END) } }

        fun drop(ctx: Context) { runCatching { jobs(ctx).run { if (getPendingJob(HAND) != null) cancel(HAND); if (getPendingJob(BACK) != null) cancel(BACK) } } }
    }
}

/** The "Stop" in the notification. */
class Halt : BroadcastReceiver() { override fun onReceive(ctx: Context, i: Intent) { (ctx.applicationContext as App).model.roll.halt() } }

private object Tell {
    private const val CHANNEL = "backup"
    private fun manager(ctx: Context) = ctx.getSystemService(NotificationManager::class.java)
    private fun open(ctx: Context) = PendingIntent.getActivity(ctx, 0, ctx.packageManager.getLaunchIntentForPackage(ctx.packageName), PendingIntent.FLAG_IMMUTABLE)

    private fun make(ctx: Context): Notification.Builder {
        manager(ctx).createNotificationChannel(NotificationChannel(CHANNEL, "Backup", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        return Notification.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.backup).setContentIntent(open(ctx)).setVisibility(Notification.VISIBILITY_PUBLIC)
    }

    fun going(ctx: Context, g: Roll.Going?, back: Boolean): Notification = make(ctx).setContentTitle(if (back) "Restoring your photos" else "Backing up your photos").setOngoing(true).setOnlyAlertOnce(true)
        .setCategory(Notification.CATEGORY_PROGRESS)
        .addAction(Notification.Action.Builder(null as Icon?, "Stop", PendingIntent.getBroadcast(ctx, 0, Intent(ctx, Halt::class.java), PendingIntent.FLAG_IMMUTABLE)).build())
        .apply {
            if (g != null && g.all > 0) { setContentText(line(ctx, g)); setProgress(1000, if (g.size > 0) (g.sent * 1000 / g.size).toInt() else 0, false) } else { setContentText(g?.text ?: "One moment"); setProgress(0, 0, true) }
        }.build()

    fun end(ctx: Context, text: String): Notification = make(ctx).setContentTitle(text).setAutoCancel(true).build()
    fun show(ctx: Context, id: Int, n: Notification) = manager(ctx).notify(id, n)
}

/** "34 of 1,310, 1.2 GB left" */
fun line(ctx: Context, g: Roll.Going) = "%,d of %,d".format((g.done + 1).coerceAtMost(g.all), g.all) + (g.size - g.sent).let { if (it > 0) ", ${Formatter.formatShortFileSize(ctx, it)} left" else "" }
