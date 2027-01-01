package com.surge.gallery.image

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.graphics.RectF
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.surge.gallery.Hands
import com.surge.gallery.data.Item
import com.surge.gallery.data.Vault
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Somebody who is in several photos. [ids] are the photos, the newest first; [photo] is the one with the best view of the face, at [spot]. [cut] is the name of a cover the user made, [link] finds them in the phone's contacts, and [off] ones were taken out of the list. */
@Immutable
class Person(val id: Long, val first: String, val last: String, val ids: List<Long>, val photo: Long, val spot: RectF, val cut: String?, val link: String? = null, val off: Boolean = false) {
    val name = "$first $last".trim()
    /** Changes when the picture does. */
    val face = cut ?: "$photo-${(spot.left * 1000).toInt()}-${(spot.top * 1000).toInt()}"
}

/** Everybody as they were found, before leaving out the photos that may not be shown. */
class Crowd(val id: Long, val first: String, val last: String, val cut: String?, val photos: LongArray, val spots: Array<RectF>, val fit: FloatArray, val link: String? = null, val off: Boolean = false) {
    /** The person with only the photos in [order], which also gives their order; null when there are too few of them. A cover made from a photo that is [barred] stays out, too. */
    fun shown(order: Map<Long, Int>, least: Int = People.LEAST, barred: (Long) -> Boolean): Person? {
        val on = photos.indices.filter { photos[it] in order }
        if (on.isEmpty()) return null
        val ids = on.map { photos[it] }.distinct().sortedBy { order[it] }
        if (ids.size < if (first.isEmpty() && last.isEmpty() && !off) least else 1) return null
        val best = on.maxWith(compareBy({ fit[it] }, { photos[it] }))
        return Person(id, first, last, ids, photos[best], spots[best], cut?.takeIf { !barred(People.source(it)) }, link, off)
    }
}

/** What an answer changed: the photos that somebody got, and how many left them. */
class Reply(val new: List<Long>, val out: Int)

/** A face in a photo, at [spot], and the id of the person it belongs to. [off]: one that the user took out of the list. */
@Immutable
class Seen(val who: Long, val spot: RectF, val off: Boolean)

/**
 * Finds out who is in the photos, once per photo, and remembers it in a file of its own that no other app gets.
 * Faces that are alike belong to one person: a new face goes to the person it is most like on average, and two persons that turn
 * out to be the same become one. The two networks that see a face never change, but what is known about a person grows with every
 * photo, and most of all with what the user says: a name, "the same person", "not this person", and the answers to [maybe].
 *
 * What came out of a backup about photos that aren't on this phone (yet) waits under a negative number: their faces already help
 * to recognize people, and when the photo arrives, it needs no look.
 */
class People(private val ctx: Context, vault: Vault) : SQLiteOpenHelper(ctx, "people.db", null, 3) {
    private class Mark(val n: Long, var photo: Long, val f: Found, var who: Long, var not: Set<Long>) {
        val spot = RectF(f.l, f.t, f.r, f.b)
        var look: Look? = null
        /** When a blurry one was compared with everybody. */
        var tried = 0L
    }
    /** One way somebody looks, for example with glasses or as a child: the average of the faces that look like that. */
    private class Look {
        /** All faces added up; while there is only [one], which is the case for most strangers, that is enough. */
        private var sum: FloatArray? = null
        private var one: ByteArray? = null
        var n = 0
        fun add(c: ByteArray) {
            if (n++ == 0) { one = c; sum = null; return }
            val s = sum ?: FloatArray(512) { i -> one!![i].toFloat() }.also { sum = it; one = null }
            for (i in s.indices) s[i] += c[i]
        }
        fun drop(c: ByteArray) {
            n--
            sum?.let { s -> for (i in s.indices) s[i] -= c[i] }
            if (n == 0) { sum = null; one = null }
        }
        fun like(c: ByteArray): Float {
            if (n == 0) return -1f
            val a = sum
            var s = 0f
            if (a != null) for (i in a.indices) s += a[i] * c[i]
            else { val b = one!!; var k = 0; for (i in b.indices) k += b[i] * c[i]; s = k.toFloat() }
            return s / UNIT / n
        }
        /** [c] is one of these: how much it is like the others. */
        fun but(c: ByteArray): Float { if (n < 2) return -1f; var k = 0; for (x in c) k += x * x; return (like(c) * n - k.toFloat() / UNIT) / (n - 1) }
        fun like(o: Look): Float {
            if (n == 0 || o.n == 0) return -1f
            val a = sum ?: return o.like(one!!)
            val b = o.sum ?: return like(o.one!!)
            var s = 0f
            for (i in a.indices) s += a[i] * b[i]
            return s / UNIT / n / o.n
        }
    }

    /**
     * Everything that is known about one person. What is learned about them are their looks: a face that is theirs although it
     * is not like the others, because the user said so, starts a look of its own, and from then on that one is recognized, too.
     * One average for everything would be like neither of them.
     */
    private inner class Team(val id: Long) {
        /** When something about them changed. */
        var at = ++clock
        private val looks = ArrayList<Look>(1)
        /** How many faces count; the blurry ones don't. */
        var n = 0
        val all = ArrayList<Mark>()
        var first = ""
        var last = ""
        var cut: String? = null
        var link: String? = null
        /** Taken out of the list by the user. Their faces still find them, or they would soon be back as somebody new. */
        var off = false
        /** Not compared with the others since it changed. */
        var fresh = true
        val named get() = first.isNotEmpty() || last.isNotEmpty()
        fun add(m: Mark) {
            m.who = id; all += m; fresh = true; at = ++clock
            if (m.f.weak) return
            n++
            val l = looks.map { it to it.like(m.f.code) }.maxByOrNull { it.second }?.takeIf { it.second > LOOK }?.first ?: Look().also { looks += it }
            l.add(m.f.code); m.look = l
        }
        fun drop(m: Mark) {
            m.who = 0; all -= m; at = ++clock
            val l = m.look ?: return
            n--; m.look = null
            l.drop(m.f.code)
            if (l.n == 0) looks -= l
        }
        /** A single face that is unlike the others says something only about those the user knows. */
        private inline fun best(f: (Look) -> Float): Float { var s = -1f; for (l in looks) if (looks.size == 1 || named || l.n > 1) s = maxOf(s, f(l)); return s }
        fun like(c: ByteArray): Float = best { it.like(c) }
        /** How much one of their own faces is like the rest. */
        fun rest(m: Mark): Float = best { if (it === m.look) it.but(m.f.code) else it.like(m.f.code) }
        fun like(o: Team): Float = best { a -> o.best { b -> a.like(b) } }
    }

    /** Counts everything that is learned. */
    private var clock = 0L
    private val eyes by lazy { Eyes.make(ctx, vault) }
    private fun line(name: String) = Executors.newSingleThreadExecutor { r -> Thread({ Process.setThreadPriority(6); r.run() }, name).apply { isDaemon = true } }.asCoroutineDispatcher()
    /** Everything that is known about people changes on this thread only. */
    private val one = line("people")
    /** Photos are looked at on another one, so that a new name doesn't have to wait for that. */
    private val far = line("faces")
    private val seen = HashMap<Long, Long>()
    private val gone = HashSet<Long>()
    private val marks = HashMap<Long, ArrayList<Mark>>()
    private val teams = HashMap<Long, Team>()
    /** The photos of a backup that aren't here. */
    private val wait = HashMap<Long, Snap>()
    private var ready = false
    private var job: Job? = null
    private val power by lazy { ctx.getSystemService(PowerManager::class.java) }

    /** Everybody who was found so far. */
    var crowd by mutableStateOf<List<Crowd>>(emptyList())
        private set
    /** How many photos were looked at, and how many there are; null when there is nothing left to do. */
    var todo by mutableStateOf<Pair<Int, Int>?>(null)
        private set
    /** The photos were looked through at least once since Gallery was opened. */
    var asked by mutableStateOf(false)
        private set
    /** What was learned earlier is read again. Before that nobody can say that there is nobody. */
    var known by mutableStateOf(false)
        private set
    /** How many pictures of faces are being read right now. */
    val reading = java.util.concurrent.atomic.AtomicInteger()
    /** Where the face of [id] is in the photo [photo]. */
    fun spot(id: Long, photo: Long): RectF? = crowd.firstOrNull { it.id == id }?.run { spots.getOrNull(photos.indexOf(photo)) }
    /** Gallery is on screen and has nothing more important to do. */
    var free: () -> Boolean = { true }
    /** The phone is being charged and lent some time, see [Night]. */
    @Volatile var night = false

    override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging() }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE seen(photo INTEGER PRIMARY KEY, mod INTEGER, gone INTEGER)")
        db.execSQL("CREATE TABLE face(n INTEGER PRIMARY KEY AUTOINCREMENT, photo INTEGER, l REAL, t REAL, r REAL, b REAL, fit REAL, weak INTEGER, code BLOB, who INTEGER, other TEXT)")
        db.execSQL("CREATE INDEX of ON face(photo)")
        // only those the user did something with
        db.execSQL("CREATE TABLE person(id INTEGER PRIMARY KEY, first TEXT, last TEXT, cut TEXT, link TEXT, off INTEGER NOT NULL DEFAULT 0)")
        db.execSQL(SHOT)
    }
    override fun onUpgrade(db: SQLiteDatabase, a: Int, b: Int) {
        if (a < 2) { db.execSQL("ALTER TABLE person ADD COLUMN link TEXT"); db.execSQL("ALTER TABLE person ADD COLUMN off INTEGER NOT NULL DEFAULT 0") }
        if (a < 3) db.execSQL(SHOT)
    }

    private inline fun save(f: SQLiteDatabase.() -> Unit) = writableDatabase.run { beginTransaction(); try { f(); setTransactionSuccessful() } finally { endTransaction() } }

    private fun restore() {
        readableDatabase.rawQuery("SELECT photo,mod,gone FROM seen", null).use { while (it.moveToNext()) { seen[it.getLong(0)] = it.getLong(1); if (it.getLong(2) != 0L) gone += it.getLong(0) } }
        readableDatabase.rawQuery("SELECT n,photo,l,t,r,b,fit,weak,code,who,other FROM face ORDER BY n", null).use {
            while (it.moveToNext()) {
                val m = Mark(it.getLong(0), it.getLong(1), Found(it.getFloat(2), it.getFloat(3), it.getFloat(4), it.getFloat(5), it.getFloat(6), it.getInt(7) != 0, it.getBlob(8)), it.getLong(9), it.getString(10)?.split(',')?.mapNotNull { s -> s.toLongOrNull() }?.toSet().orEmpty())
                marks.getOrPut(m.photo) { ArrayList(2) } += m
                if (m.who != 0L) teams.getOrPut(m.who) { Team(m.who) }.add(m)
            }
        }
        readableDatabase.rawQuery("SELECT id,first,last,cut,link,off FROM person", null).use {
            while (it.moveToNext()) teams.getOrPut(it.getLong(0)) { Team(it.getLong(0)) }.run { first = it.getString(1).orEmpty(); last = it.getString(2).orEmpty(); cut = it.getString(3); link = it.getString(4); off = it.getInt(5) != 0 }
        }
        shots("photo<0").forEach { wait[it.id] = it }
        teams.values.forEach { it.fresh = false }
        for (l in marks.values) for (m in l) m.tried = clock
        ready = true
    }

    private fun crowd(t: Team): Crowd { val on = if (wait.isEmpty()) t.all else t.all.filter { it.photo > 0 }; return Crowd(t.id, t.first, t.last, t.cut, LongArray(on.size) { on[it].photo }, Array(on.size) { on[it].spot }, FloatArray(on.size) { on[it].f.fit }, t.link, t.off) }

    private suspend fun tell() {
        val l = teams.values.filter { t -> t.named || t.off || t.all.size >= LEAST }.map(::crowd)
        withContext(Dispatchers.Main) { crowd = l; known = true }
    }

    /** Reads what was learned earlier. This can start before the photos are there. */
    suspend fun wake() = withContext(one) {
        // the first page waits for it, so this once it isn't something for the background
        Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT)
        try { if (!ready) restore() } finally { Process.setThreadPriority(6) }
        if (!known) tell()
    }

    /** When nearly all of [shown] were looked at already, whoever isn't known isn't there. */
    suspend fun glance(shown: List<Item>) = withContext(one) {
        if (!asked && ready && shown.count { !it.video && !it.gif && seen[it.id] != it.modified } < 40) withContext(Dispatchers.Main) { asked = true }
    }

    /** Looks at the photos in [shown] that weren't looked at yet, the newest first. [all] are the photos of the phone: what was learned about others is thrown away after a month, as they may come back from the Trash. */
    fun learn(scope: CoroutineScope, all: List<Item>, shown: List<Item>) {
        job?.cancel()
        job = scope.launch(one) {
            wake()
            if (all.isEmpty()) return@launch Night.done(ctx)
            tidy(all)
            val pics = shown.filter { !it.video && !it.gif }
            if (arrive(all)) tell()
            val left = pics.filter { seen[it.id] != it.modified }
            var told = SystemClock.elapsedRealtime()
            var quick = 0
            if (left.isNotEmpty()) Night.plan(ctx)
            for ((i, it) in left.withIndex()) {
                while (!night && (!free() || power.isPowerSaveMode)) delay(400)
                // a few new photos aren't worth a word
                if ((left.size > 40 || todo != null) && i % 8 == 0) withContext(Dispatchers.Main) { todo = pics.size - left.size + i to pics.size }
                val l = try { withContext(far) { eyes.look(it) } } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("People", "skipped a photo", e); emptyList() }
                    // the two networks can't run on this phone: no people then, but everything else goes on
                    catch (e: LinkageError) { Log.w("People", "no search for faces", e); break }
                currentCoroutineContext().ensureActive()
                put(it, l)
                if (l.isNotEmpty() && SystemClock.elapsedRealtime() - told > if (quick < 4) 1500 else 5000) { quick++; join(); Hands.rest(); tell(); told = SystemClock.elapsedRealtime() }
            }
            if (left.isNotEmpty()) { join(); again(); Hands.rest(); tell(); withContext(far) { eyes.rest() } }
            withContext(Dispatchers.Main) { todo = null; asked = true }
            sweep()
            Night.done(ctx)
        }
    }

    /** The faces of one photo find their persons. Nobody is in a photo twice. */
    private fun put(it: Item, l: List<Found>) {
        val old = marks.remove(it.id).orEmpty()
        val new = ArrayList<Mark>()
        save {
            old.forEach { o -> teams[o.who]?.let { t -> t.drop(o); if (t.all.isEmpty() && !t.named) lose(t) } }
            if (old.isNotEmpty()) execSQL("DELETE FROM face WHERE photo=?", arrayOf(it.id))
            for (f in l) {
                val row = android.content.ContentValues().apply { put("photo", it.id); put("l", f.l); put("t", f.t); put("r", f.r); put("b", f.b); put("fit", f.fit); put("weak", if (f.weak) 1 else 0); put("code", f.code); put("who", 0) }
                // the photo was changed: what the user said about this face still counts
                val was = old.firstOrNull { o -> o.spot.centerX() in f.l..f.r && o.spot.centerY() in f.t..f.b }
                new += Mark(insertOrThrow("face", null, row), it.id, f, 0, was?.not.orEmpty())
            }
            place(new)
            for (m in new) if (m.who != 0L || m.not.isNotEmpty()) write(m)
            execSQL("INSERT OR REPLACE INTO seen VALUES(?,?,0)", arrayOf(it.id, it.modified))
        }
        if (old.isNotEmpty()) stale(setOf(it.id))
        if (new.isNotEmpty()) marks[it.id] = new
        seen[it.id] = it.modified
        gone -= it.id
    }

    private fun SQLiteDatabase.write(m: Mark) = execSQL("UPDATE face SET who=?, other=? WHERE n=?", arrayOf<Any?>(m.who, m.not.joinToString(",").ifEmpty { null }, m.n))

    private fun place(l: List<Mark>, found: Boolean = true, among: Collection<Team> = teams.values) {
        val pairs = ArrayList<Triple<Float, Mark, Team>>()
        for (m in l) for (t in among) {
            if (t.id in m.not) continue
            val s = t.like(m.f.code)
            if (s > if (m.f.weak) SURE else SAME) pairs += Triple(s, m, t)
        }
        pairs.sortByDescending { it.first }
        val taken = marks[l.firstOrNull()?.photo ?: return].orEmpty().mapNotNullTo(HashSet()) { teams[it.who] }
        for ((_, m, t) in pairs) if (m.who == 0L && taken.add(t)) t.add(m)
        if (found) for (m in l) if (m.who == 0L && !m.f.weak) { val id = number(m); teams[id] = Team(id).apply { add(m) } }
    }

    /** Somebody new has the number of their first face, unless that is taken: the face may have been taken out of the very person who was found with it. */
    private fun number(m: Mark): Long {
        if (m.n !in teams && m.n !in m.not) return m.n
        writableDatabase.execSQL("UPDATE sqlite_sequence SET seq=seq+1 WHERE name='face'")
        return writableDatabase.rawQuery("SELECT seq FROM sqlite_sequence WHERE name='face'", null).use { it.moveToFirst(); it.getLong(0) }
    }

    /** Persons that turned out to be the same become one. */
    private fun join() {
        val open = ArrayDeque(teams.values.filter { it.fresh && it.n > 0 })
        while (open.isNotEmpty()) {
            val a = open.removeFirst()
            if (!a.fresh || teams[a.id] !== a) continue
            val b = teams.values.asSequence().filter { it !== a }.map { it to a.like(it) }.filter { it.second > SAME && !apart(a, it.first) }.maxByOrNull { it.second }?.first
            a.fresh = false
            if (b != null) open += unite(a, b)
        }
    }

    /** Never one person: two names, the user said so, or both are in the same photo again and again. */
    private fun apart(a: Team, b: Team): Boolean {
        if (a.named && b.named) return true
        if (a.all.any { b.id in it.not } || b.all.any { a.id in it.not }) return true
        val few = if (a.all.size < b.all.size) a else b
        val many = (if (few === a) b else a).all.mapTo(HashSet()) { it.photo }
        val both = few.all.count { it.photo in many }
        return both >= 2 && both > few.all.size * .08f
    }

    private fun unite(a: Team, b: Team, keep: Team = if (a.named != b.named) (if (a.named) a else b) else if (a.all.size != b.all.size) (if (a.all.size > b.all.size) a else b) else if (a.id < b.id) a else b): Team {
        val away = if (keep === a) b else a
        teams -= away.id
        val l = away.all.toList()
        l.forEach { keep.add(it) }
        if (!keep.named) { keep.first = away.first; keep.last = away.last }
        if (keep.cut == null) keep.cut = away.cut
        if (keep.link == null) keep.link = away.link
        save {
            execSQL("UPDATE face SET who=? WHERE who=?", arrayOf(keep.id, away.id))
            execSQL("DELETE FROM person WHERE id=?", arrayOf(away.id))
            note(keep)
            // who isn't the one isn't the other either
            for (m in marks.values.asSequence().flatten()) if (away.id in m.not) { m.not = m.not - away.id + keep.id; write(m) }
        }
        return keep
    }

    /** Nobody has any use for a person without a name and without photos. */
    private fun SQLiteDatabase.lose(t: Team) { teams -= t.id; if (t.off || t.cut != null) execSQL("DELETE FROM person WHERE id=?", arrayOf(t.id)) }

    private fun SQLiteDatabase.note(t: Team) = if (t.named || t.cut != null || t.off) execSQL("INSERT OR REPLACE INTO person(id,first,last,cut,link,off) VALUES(?,?,?,?,?,?)", arrayOf<Any?>(t.id, t.first, t.last, t.cut, t.link, if (t.off) 1 else 0)) else execSQL("DELETE FROM person WHERE id=?", arrayOf(t.id))

    /**
     * The blurry ones get another chance when more is known. Only with those who changed since they were compared the last time: thousands of blurry faces
     * and everybody in a large library took a phone half a minute, after every single answer.
     */
    private fun again() = save {
        val new = teams.values.sortedByDescending { it.at }
        val now = clock
        for (l in marks.values) {
            val o = l.filter { it.who == 0L && it.f.weak }.ifEmpty { continue }
            val since = o.minOf { it.tried }
            val few = new.takeWhile { it.at > since }
            if (few.isNotEmpty()) place(o, false, few)
            for (m in o) { m.tried = now; if (m.who != 0L) write(m) }
        }
    }

    private fun tidy(all: List<Item>) {
        val have = all.mapTo(HashSet(all.size * 2)) { it.id }
        val now = System.currentTimeMillis()
        save {
            for (id in seen.keys) if (id !in have && gone.add(id)) execSQL("UPDATE seen SET gone=? WHERE photo=?", arrayOf(now, id))
            val back = gone.filter { it in have }
            for (id in back) execSQL("UPDATE seen SET gone=0 WHERE photo=?", arrayOf(id))
            gone -= back.toSet()
        }
        val late = ArrayList<Long>()
        readableDatabase.rawQuery("SELECT photo FROM seen WHERE gone>0 AND gone<?", arrayOf((now - 31L * 86_400_000).toString())).use { while (it.moveToNext()) late += it.getLong(0) }
        // photos of a backup that haven't come in a year won't come any more
        if (wait.isNotEmpty()) readableDatabase.rawQuery("SELECT photo FROM shot WHERE photo<0 AND since<?", arrayOf((now - 365L * 86_400_000).toString())).use { while (it.moveToNext()) late += it.getLong(0) }
        if (late.isNotEmpty()) erase(late)
    }

    private fun erase(ids: Collection<Long>, covers: Boolean = false) {
        val some = ids.toSet()
        save {
            if (covers) for (t in teams.values) t.cut?.let { c -> if (source(c) in some) { File(own, c).delete(); pics.remove(c); t.cut = null; note(t) } }
            for (id in ids) {
                marks.remove(id)?.forEach { m -> teams[m.who]?.let { t -> t.drop(m); if (t.all.isEmpty() && !t.named) lose(t) } }
                seen -= id; gone -= id; wait -= id
                execSQL("DELETE FROM face WHERE photo=?", arrayOf(id))
                execSQL("DELETE FROM seen WHERE photo=?", arrayOf(id))
                execSQL("DELETE FROM shot WHERE photo=?", arrayOf(id))
            }
        }
        stale(some)
    }

    /** The faces cut out of these photos are no good any more. */
    private fun stale(ids: Set<Long>) {
        made.listFiles()?.forEach { f -> if (f.name.substringBefore('-').toLongOrNull() in ids) f.delete() }
        pics.snapshot().keys.forEach { if (it.substringBefore('-').toLongOrNull() in ids) pics.remove(it) }
    }

    /* ---------- what the user does ---------- */

    private suspend fun act(f: () -> Unit) = withContext(one) { if (!ready) restore(); f(); tell() }

    /** Forgets the faces in these photos at once; they went into Private or are deleted for good. */
    suspend fun forget(ids: Collection<Long>) = act { erase(ids, true) }

    /** With [link], the person is connected with that contact from now on. Without a name there is no contact either. */
    suspend fun name(id: Long, first: String, last: String, link: String? = null) = act {
        teams[id]?.let { t -> t.first = first; t.last = last; if (link != null) t.link = link; if (!t.named) t.link = null; save { note(t) } }
    }

    /** Connects somebody with a contact, or with none. */
    suspend fun link(id: Long, link: String?) = act { teams[id]?.let { t -> t.link = link; save { note(t) } } }

    /** Takes them out of the list, or brings them back. Nothing happens to their photos, and what was learned about them stays. */
    suspend fun off(ids: Collection<Long>, on: Boolean) = act { save { for (id in ids) teams[id]?.let { t -> t.off = on; note(t) } } }

    /** [away] is the same person as [keep]. */
    suspend fun same(away: Long, keep: Long, link: String? = null) = act { val a = teams[away]; val b = teams[keep]; if (a != null && b != null && a !== b) { if (b.link == null) b.link = link; wiser(unite(a, b, b)) } }

    /** More is known about [t] now: whoever was only not alike enough before joins them. */
    private fun wiser(t: Team) { t.fresh = true; join(); again() }

    /**
     * Who might also be [id]: alike, but not enough to be sure, the likeliest first. The user knows, and from the answer Gallery
     * learns another look of theirs. A blurry face that belongs to nobody has the number of the face, below zero.
     */
    suspend fun maybe(id: Long): List<Crowd> = withContext(one) {
        if (!ready) { restore(); tell() }
        val t = teams[id]?.takeIf { it.n > 0 } ?: return@withContext emptyList()
        val here = t.all.mapTo(HashSet()) { it.photo }
        val l = ArrayList<Pair<Float, Crowd>>()
        for (o in teams.values) {
            if (o === t || o.named || o.off || o.n == 0) continue
            val s = t.like(o)
            // nobody is in a photo twice
            if (s > ASK && o.all.count { it.photo in here } * 2 < o.all.size && !apart(t, o)) l += s to crowd(o)
        }
        for (p in marks.values) for (m in p) if (m.who == 0L && m.f.weak && m.photo > 0 && m.photo !in here && id !in m.not) {
            val s = t.like(m.f.code)
            if (s > HAZE) l += s - (SURE - SAME) to Crowd(-m.n, "", "", null, longArrayOf(m.photo), arrayOf(m.spot), floatArrayOf(m.f.fit))
        }
        // those in many photos are worth more, but a likely one comes first
        l.sortedByDescending { (s, c) -> s + c.photos.size.coerceAtMost(12) * .006f }.take(24).map { it.second }
    }

    /** What the user says about one of [maybe]: [who] is [id], or isn't. It's never asked again. */
    suspend fun answer(id: Long, who: Long, yes: Boolean): Reply {
        var r = Reply(emptyList(), 0)
        act { r = answered(id, who, yes) }
        return r
    }

    private fun answered(id: Long, who: Long, yes: Boolean): Reply {
        val t = teams[id] ?: return Reply(emptyList(), 0)
        val had = t.all.mapTo(HashSet()) { it.photo }
        var out = 0
        if (who < 0) {
            val m = marks.values.asSequence().flatten().firstOrNull { it.n == -who && it.who == 0L } ?: return Reply(emptyList(), 0)
            if (yes) t.add(m) else m.not += id
            save { write(m) }
        } else {
            val o = teams[who]?.takeIf { it !== t } ?: return Reply(emptyList(), 0)
            if (yes) unite(o, t, t) else save {
                for (m in o.all) { m.not += id; write(m) }
                // now that these are two, some of the photos may be with the wrong one
                out = follow(t, setOf(o))
            }
        }
        if (yes) wiser(t)
        return Reply(t.all.mapNotNull { m -> m.photo.takeIf { it > 0 && it !in had } }.distinct(), out)
    }

    /** The faces in this photo that belong to somebody. */
    suspend fun faces(photo: Long): List<Seen> = withContext(one) {
        if (!ready) { restore(); tell() }
        marks[photo].orEmpty().mapNotNull { m -> teams[m.who]?.let { Seen(m.who, m.spot, it.off) } }
    }

    /** Somebody else is in these photos, not [id]. Says how many photos followed because the same face is in them. */
    suspend fun other(ids: Collection<Long>, id: Long): Int { var n = 0; act { n = leave(ids, id) }; return n }

    private fun leave(ids: Collection<Long>, id: Long): Int {
        val t = teams[id] ?: return 0
        var n = 0
        save {
            val new = HashSet<Team>()
            for (p in ids) marks[p]?.filter { it.who == id }?.forEach { m -> t.drop(m); m.not += id; place(listOf(m)); write(m); teams[m.who]?.let { new += it } }
            n = follow(t, new)
            if (t.all.isEmpty()) { teams -= id; execSQL("DELETE FROM person WHERE id=?", arrayOf(id)) }
        }
        return n
    }

    /** Whoever in [t] is much more like one of [new] than like the rest was the same mistake and goes there. */
    private fun SQLiteDatabase.follow(t: Team, new: Set<Team>): Int {
        var n = 0
        while (t.n > 1) {
            var top = FAR
            var who: Mark? = null
            var to: Team? = null
            for (m in t.all) {
                if (m.f.weak) continue
                val s = t.rest(m)
                for (o in new) { val x = o.like(m.f.code); if (x > SAME && x - s > top && o.id !in m.not && marks[m.photo].orEmpty().none { it.who == o.id }) { top = x - s; who = m; to = o } }
            }
            // one after the other: each one that leaves makes the difference between the two clearer
            val m = who ?: break
            t.drop(m); m.not += t.id; to!!.add(m); write(m); n++
        }
        return n
    }

    /** [part] of [b], the picture of the photo [from], becomes the cover; without them it is the best view of the face again. */
    suspend fun cover(id: Long, from: Long = 0, b: Bitmap? = null, part: Rect? = null): Boolean = runCatching {
        val name = if (b == null || part == null) null else withContext(Dispatchers.IO) {
            own.mkdirs()
            "own-$from-${System.currentTimeMillis()}".also { n -> val s = part.width().coerceAtMost(720); File(own, n).outputStream().use { o -> check(plain(shrink(b, s, s, part)).compress(Bitmap.CompressFormat.JPEG, 93, o)) } }
        }
        act { teams[id]?.let { t -> t.cut?.let { File(own, it).delete() }; t.cut = name; save { note(t) } } }
    }.isSuccess

    /* ---------- the backup ---------- */

    private fun shots(where: String): List<Snap> = readableDatabase.rawQuery("SELECT photo,path,size,date,w,h FROM shot WHERE $where", null).use { c -> List(c.count) { c.moveToNext(); Snap(c.getLong(0), c.getString(1), c.getLong(2), c.getLong(3), c.getInt(4), c.getInt(5)) } }
    private fun SQLiteDatabase.note(s: Snap, id: Long = s.id) = execSQL("INSERT OR REPLACE INTO shot VALUES(?,?,?,?,?,?,?)", arrayOf<Any?>(id, s.path, s.size, s.date, s.w, s.h, System.currentTimeMillis()))

    /** Everything that is known now. [all] are the photos of the phone; those in the Trash and on a card that was taken out are still in it, too. */
    suspend fun copy(all: List<Item>): Copy = withContext(one) {
        if (!ready) { restore(); tell() }
        val old = shots("1").associateByTo(HashMap()) { it.id }
        val now = ArrayList<Snap>()
        save {
            for (it in all) if (it.id in seen) { val s = Snap.of(it); now += s; if (old.remove(it.id) != s) note(s) }
            for (s in old.values) if (s.id in seen || s.id in wait) now += s else execSQL("DELETE FROM shot WHERE photo=?", arrayOf(s.id))
        }
        now.sortBy { it.id }
        val have = now.mapTo(HashSet(now.size * 2)) { it.id }
        val faces = marks.values.asSequence().flatten().filter { it.photo in have }.sortedBy { it.n }.map { Copy.Face(it.n, it.photo, it.f, it.who, it.not) }.toList()
        val people = teams.values.filter { it.named || it.off || it.cut != null }.sortedBy { it.id }.map { t -> Copy.Who(t.id, t.first, t.last, t.link, t.off, t.cut?.let(::source) ?: 0, t.cut?.let { c -> runCatching { File(own, c).readBytes() }.getOrNull() }) }
        Copy(now, faces, people)
    }

    /**
     * Puts the people of a backup back, and says how many of its photos are on this phone. What was learned here about other
     * photos stays, and somebody who got a name here keeps it, unless the backup knows them under another one. With [only],
     * everything is as in the backup and nothing else is kept.
     */
    suspend fun put(c: Copy, all: List<Item>, only: Boolean = false): Int = withContext(one) {
        job?.cancel()
        if (!ready) restore()
        var n = 0
        try {
            save { n = install(c, all, only) }
        } catch (e: Exception) {
            // the file still has what was there before
            seen.clear(); gone.clear(); marks.clear(); teams.clear(); wait.clear()
            restore()
            throw e
        } finally { tell() }
        n
    }

    private fun SQLiteDatabase.install(c: Copy, all: List<Item>, only: Boolean): Int {
        val at = Snap.find(c.photos, all.filter { !it.video && !it.gif })
        // numbers of the backup go on after the ones in use here
        val base = maxOf(rawQuery("SELECT seq FROM sqlite_sequence WHERE name='face'", null).use { if (it.moveToNext()) it.getLong(0) else 0L }, teams.keys.maxOrNull() ?: 0L)
        val to = HashMap<Long, Long>(c.photos.size * 2)
        for ((i, s) in c.photos.withIndex()) to[s.id] = at[s.id]?.id ?: -(i + 1L)
        val new = HashMap<Long, Team>()
        val put = ArrayList<Mark>(c.faces.size)
        for (f in c.faces) {
            val m = Mark(base + f.n, to[f.photo] ?: continue, f.f, 0, f.not.mapTo(HashSet()) { base + it })
            put += m
            if (f.who != 0L) new.getOrPut(base + f.who) { Team(base + f.who) }.add(m)
        }
        for ((i, w) in c.people.withIndex()) new.getOrPut(base + w.id) { Team(base + w.id) }.run {
            first = w.first; last = w.last; link = w.link; off = w.off
            if (w.cover != null) { own.mkdirs(); cut = "own-${to[w.from].let { if (it == null) "0" else if (it < 0) "n${-it}" else "$it" }}-${System.currentTimeMillis() + i}".also { File(own, it).writeBytes(w.cover) } }
        }
        // those who have a name here are looked up in the backup before their faces make room
        val twins = if (only) emptyList() else teams.values.filter { it.named && it.n > 0 }.mapNotNull { a -> new.values.map { it to a.like(it) }.filter { it.second > SAME }.maxByOrNull { it.second }?.let { a to it.first } }

        val room = if (only) marks.keys.toList() else wait.keys + at.values.map { it.id }
        for (id in room) marks.remove(id)?.forEach { m -> teams[m.who]?.drop(m); execSQL("DELETE FROM face WHERE n=?", arrayOf(m.n)) }
        if (only) { seen.clear(); gone.clear(); teams.clear(); execSQL("DELETE FROM seen"); execSQL("DELETE FROM person"); execSQL("DELETE FROM shot") }
        wait.clear()
        execSQL("DELETE FROM shot WHERE photo<0")

        for (s in c.photos) {
            val it = at[s.id]
            if (it != null) { seen[it.id] = it.modified; gone -= it.id; execSQL("INSERT OR REPLACE INTO seen VALUES(?,?,0)", arrayOf(it.id, it.modified)) }
            else { val n = to[s.id]!!; wait[n] = s.copy(id = n); note(s, n) }
        }
        compileStatement("INSERT INTO face(n,photo,l,t,r,b,fit,weak,code,who,other) VALUES(?,?,?,?,?,?,?,?,?,?,?)").use { s ->
            for (m in put) {
                marks.getOrPut(m.photo) { ArrayList(2) } += m
                s.clearBindings()
                s.bindLong(1, m.n); s.bindLong(2, m.photo)
                listOf(m.f.l, m.f.t, m.f.r, m.f.b, m.f.fit).forEachIndexed { i, x -> s.bindDouble(3 + i, x.toDouble()) }
                s.bindLong(8, if (m.f.weak) 1 else 0); s.bindBlob(9, m.f.code); s.bindLong(10, m.who)
                if (m.not.isNotEmpty()) s.bindString(11, m.not.joinToString(","))
                s.executeInsert()
            }
        }
        // a person's number is that of a face, also when the face is gone
        val top = maxOf(base, new.keys.maxOrNull() ?: 0L, put.maxOfOrNull { it.n } ?: 0L)
        execSQL("UPDATE sqlite_sequence SET seq=? WHERE name='face'", arrayOf(top))
        if (rawQuery("SELECT 1 FROM sqlite_sequence WHERE name='face'", null).use { it.count } == 0) execSQL("INSERT INTO sqlite_sequence(name,seq) VALUES('face',?)", arrayOf(top))

        // among themselves they were compared long ago
        new.values.forEach { it.fresh = false; teams[it.id] = it; note(it) }
        for ((a, b) in twins) unite(a, b, b)
        for (t in teams.values.toList()) if (t.id !in new && t.all.isEmpty()) { teams -= t.id; execSQL("DELETE FROM person WHERE id=?", arrayOf(t.id)) }
        join()
        made.listFiles()?.forEach { it.delete() }
        pics.evictAll()
        return at.size
    }

    /** Photos of the backup that have come to this phone since: what is known about them counts again. */
    private fun arrive(all: List<Item>): Boolean {
        if (wait.isEmpty()) return false
        val at = Snap.find(wait.values, all.filter { !it.video && !it.gif && it.id !in seen })
        if (at.isEmpty()) return false
        save {
            for ((n, it) in at) {
                wait -= n
                execSQL("DELETE FROM shot WHERE photo=?", arrayOf(n))
                execSQL("UPDATE face SET photo=? WHERE photo=?", arrayOf(it.id, n))
                execSQL("INSERT OR REPLACE INTO seen VALUES(?,?,0)", arrayOf(it.id, it.modified))
                marks.remove(n)?.let { l -> l.forEach { m -> m.photo = it.id }; marks[it.id] = l }
                seen[it.id] = it.modified
                for (t in teams.values) t.cut?.let { c ->
                    if (!c.startsWith("own-n${-n}-")) return@let
                    val new = "own-${it.id}-${c.substringAfterLast('-')}"
                    if (File(own, c).renameTo(File(own, new))) { t.cut = new; note(t) }
                }
            }
        }
        return true
    }

    /* ---------- their pictures ---------- */

    private val own = File(ctx.filesDir, "faces")
    private val made = File(ctx.cacheDir, "faces")
    private val pics = object : LruCache<String, Bitmap>(28 * 1024) { override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount / 1024 + 1 }
    private val gate = Semaphore(2)

    /** The round picture of somebody, if it is in memory. */
    fun ready(p: Person): Bitmap? = pics.get(p.face)

    /** The picture of somebody: their cover, or the face cut out of [photo]. */
    suspend fun picture(p: Person, photo: Item?): Bitmap? = ready(p) ?: try { reading.incrementAndGet(); cut(p, photo) } finally { reading.decrementAndGet() }

    private suspend fun cut(p: Person, photo: Item?): Bitmap? = gate.withPermit {
        ready(p) ?: withContext(Dispatchers.IO) {
            runCatching {
                val f = File(made, p.face)
                val b = p.cut?.let { BitmapFactory.decodeFile(File(own, it).path) } ?: BitmapFactory.decodeFile(f.path) ?: if (photo == null) null else {
                    val whole = plain(decode(android.graphics.ImageDecoder.createSource(File(photo.path)), true) { w, h -> minOf(FACE.toFloat() / around(p.spot, w, h).width(), 2800f / maxOf(w, h)) })
                    val part = around(p.spot, whole.width, whole.height)
                    val n = minOf(part.width(), FACE)
                    shrink(whole, n, n, part).also { c -> made.mkdirs(); File(made, "${p.face}.part").let { o -> o.outputStream().use { c.compress(Bitmap.CompressFormat.JPEG, 92, it) }; o.renameTo(f) } }
                }
                b?.gpu()?.also { pics.put(p.face, it) }
            }.getOrNull()
        }
    }

    /** Deletes pictures of faces that aren't used any more. */
    private fun sweep() {
        val used = teams.values.mapNotNullTo(HashSet()) { it.cut }
        own.listFiles()?.forEach { if (it.name !in used && System.currentTimeMillis() - it.lastModified() > 60_000) it.delete() }
        val old = System.currentTimeMillis() - 30L * 86_400_000
        made.listFiles()?.forEach { f -> if (f.lastModified() < old || f.name.substringBefore('-').toLongOrNull() !in marks) f.delete() }
    }

    companion object {
        /** From so many photos on, somebody without a name shows up. */
        const val LEAST = 3
        /** How alike two faces have to be, on average: 0 for strangers, 1 for the same picture. In public test photos strangers stay below .3. */
        const val SAME = .42f
        /** The same for a blurry face. */
        const val SURE = .5f
        /** From here on it's worth asking; of two thousand strangers, less than one is that much like somebody. */
        const val ASK = .27f
        /** The same for a blurry face. */
        const val HAZE = .4f
        /** A face of somebody that is less like their others than this shows another look of theirs. */
        const val LOOK = .4f
        /** How much more a face has to be like somebody else to leave a person by itself. */
        const val FAR = .07f
        private const val FACE = 460
        /** How photos are found again on another phone. Negative numbers: they come from a backup and aren't here. */
        private const val SHOT = "CREATE TABLE shot(photo INTEGER PRIMARY KEY, path TEXT, size INTEGER, date INTEGER, w INTEGER, h INTEGER, since INTEGER)"
        private const val UNIT = PhoneEyes.STEP * PhoneEyes.STEP

        /** The photo a cover was cut from. */
        fun source(cut: String) = cut.split('-').getOrNull(1)?.toLongOrNull() ?: 0L

        /** The square around a face at [s] in a photo [w] by [h] that shows the whole head. */
        fun around(s: RectF, w: Int, h: Int): Rect {
            val n = (maxOf(s.width() * w, s.height() * h) * 1.75f).roundToInt().coerceIn(1, minOf(w, h))
            val x = (s.centerX() * w - n / 2f).roundToInt().coerceIn(0, w - n)
            val y = ((s.centerY() - s.height() * .06f) * h - n / 2f).roundToInt().coerceIn(0, h - n)
            return Rect(x, y, x + n, y + n)
        }
    }
}
