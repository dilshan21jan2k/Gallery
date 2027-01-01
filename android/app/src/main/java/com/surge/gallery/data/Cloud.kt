package com.surge.gallery.data

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.net.ConnectivityManager
import android.os.Build
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.surge.gallery.App
import com.surge.gallery.BuildConfig
import com.surge.gallery.image.Copy
import com.surge.gallery.image.People
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A backup as it describes itself: which phone it is from, when it was made, and what is in it. */
@Serializable
data class Label(val phone: String = "", val time: Long = 0, val people: Int = 0, val photos: Int = 0)

/** What Gallery remembers about the backup. It stays on this phone and isn't part of any backup itself. */
@Serializable
data class Safe(
    /** This phone, also after Gallery was installed anew. It has a backup of its own, and never touches the one of another phone. */
    val me: String = "",
    /** It is so new that everything it sent says so; what was sent before 1.0.22 doesn't say who sent it. */
    val late: Boolean = false,
    val mail: String = "",
    val daily: Boolean = true,
    val wifi: Boolean = true,
    /** When the backup was last known to be up to date. */
    val time: Long = 0,
    val size: Long = 0,
    val people: Int = 0,
    val photos: Int = 0,
    /** Tells whether something has changed since. */
    val print: String = "",
    /** The folder in Google Drive. */
    val folder: String = "",
    /** Why it didn't work the last time, and since when it doesn't. */
    val snag: String = "",
    val since: Long = 0,
    /** A backup that would be replaced; the user has to decide first. */
    val other: Label? = null,
    /** They did: the next backup may take its place. */
    val mine: Boolean = false,
    /** What the password became, readable for this phone only. */
    val key: String = "",
    val salt: String = "",
    val rounds: Int = 0,
    /** The user chose the password. */
    val own: Boolean = false,
    /** Of the Drive, in bytes; no limit is 0. */
    val used: Long = 0,
    val limit: Long = 0,
    /** The folders of the albums whose photos are backed up; and with [fresh] those that come up later as well. */
    val albums: Set<String> = emptySet(),
    val fresh: Boolean = false,
    /** The folders in the Drive have the names of the albums; before 1.0.13 they were those of the phone. */
    val flat: Boolean = false,
    /** The albums there were when [fresh] was looked at the last time. */
    val known: Set<String> = emptySet(),
    val every: Every = Every.DAY,
    /** When it is time for that: minutes after midnight, the day of the week from 1, Monday, to 7, and the day of the month. */
    val at: Int = 2 * 60,
    val weekday: Int = 7,
    val date: Int = 1,
    /** When this was chosen. What would have been due before that isn't made up for. */
    val set: Long = 0,
    val power: Boolean = false,
    val roll: Rolled = Rolled(),
    /** The albums in the Drive that are being restored. */
    val bring: Set<String> = emptySet(),
)

/** How often the photos are backed up. */
@Serializable
enum class Every(val text: String, val hours: Int) {
    SIX("Every 6 hours", 6), TWELVE("Every 12 hours", 12), DAY("Every day", 24), THREE("Every 3 days", 72), WEEK("Every week", 168), MONTH("Every month", 720), HAND("Only by hand", 0)
}

/** How the last backup of the photos went. [start] is when it began, [time] when everything was there; [count] and [size] are what the Drive has. [soon]: it was interrupted and goes on soon. */
@Serializable
data class Rolled(val start: Long = 0, val time: Long = 0, val count: Int = 0, val size: Long = 0, val left: Int = 0, val bad: Int = 0, val snag: String = "", val told: String = "", val soon: Boolean = false)

/** Keeps an encrypted copy of the people in the user's Google Drive, and gets it back from there. */
class Cloud(private val app: Context, private val people: People, private val photos: suspend () -> List<Item>) {
    private val file = AtomicFile(File(app.filesDir, "cloud.json"))
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val access = Access.make()
    private val chest = Chest.make()
    private val turn = Mutex()

    var safe by mutableStateOf(runCatching { json.decodeFromString(Safe.serializer(), file.readFully().decodeToString()) }.getOrDefault(Safe()).let { if (it.me.isEmpty()) it.copy(me = id(), late = true) else it })
        private set
    /** Android gives every app a number for the phone that stays the same. What is made of it can't be traced back to it, and only goes into the user's own Drive. */
    private fun id(): String = android.provider.Settings.Secure.getString(app.contentResolver, android.provider.Settings.Secure.ANDROID_ID)?.takeIf { it.length >= 8 }
        ?.let { n -> MessageDigest.getInstance("SHA-256").digest("Gallery $n".toByteArray()).take(8).joinToString("") { "%02x".format(it) } } ?: UUID.randomUUID().toString().take(13)
    /** What is going on right now. */
    var busy by mutableStateOf<String?>(null)
        private set
    /** There is an account to back up to. */
    val on get() = safe.mail.isNotEmpty()
    /** There is a password, so the people can be backed up. */
    val ready get() = safe.key.isNotEmpty()

    /** This phone sent it. Only such photos are ever changed, moved or replaced in the backup; another phone may still need its own. */
    fun ours(p: Drive.Photo) = if (p.by.isEmpty()) !safe.late else p.by == safe.me

    fun set(f: (Safe) -> Safe) {
        var s = f(safe)
        if (s == safe) return
        val time = safe.every != s.every || safe.at != s.at || safe.weekday != s.weekday || safe.date != s.date
        val then = time || safe.wifi != s.wifi || safe.power != s.power || safe.albums != s.albums || safe.fresh != s.fresh || safe.mail != s.mail
        val new = safe.daily != s.daily || safe.wifi != s.wifi || safe.mail.isEmpty() != s.mail.isEmpty()
        // a new time counts from now on, and so do the first albums
        if (time || safe.albums.isEmpty() && !safe.fresh && (s.albums.isNotEmpty() || s.fresh)) s = s.copy(set = System.currentTimeMillis())
        safe = s
        runCatching { file.startWrite().let { o -> try { o.write(json.encodeToString(Safe.serializer(), s).toByteArray()); file.finishWrite(o) } catch (e: Exception) { file.failWrite(o); throw e } } }.onFailure { Log.w("Cloud", "not saved", it) }
        if (new) Daily.plan(app, this, true)
        if (then) Rolls.plan(app, this)
    }

    /** The key to the Drive, and since when it is there; asking for it each time would take longer than a small photo. */
    private var pass: Pair<String, Long>? = null
    private val door = Mutex()
    internal val drive = Drive({ safe.me }) { old -> door.withLock {
        val p = pass
        val now = SystemClock.elapsedRealtime()
        if (p != null && p.first != old && now - p.second < 40 * 60_000) return@withLock p.first
        if (old != null) access.clear(app, old)
        (access.token(app, safe.mail) ?: throw Trouble(Snag.ASK)).also { pass = it to now }
    } }

    /** How full the Drive is. */
    suspend fun room() { val a = drive.about(); set { it.copy(used = a.used, limit = a.limit) } }

    private suspend fun <T> job(what: String, f: suspend () -> T): T = turn.withLock {
        busy = what
        try { f() } catch (e: Trouble) { set { it.copy(snag = e.message.orEmpty(), since = if (it.since == 0L) System.currentTimeMillis() else it.since) }; throw e } finally { busy = null }
    }

    /* ---------- the account ---------- */

    /** Asks for the user's Google Drive. [show] shows Google's window and waits for the answer. False: they changed their mind. */
    suspend fun connect(show: suspend (IntentSender) -> Intent?): Boolean = job("Connecting") {
        var window: IntentSender? = null
        val key = access.token(app, safe.mail) { window = it } ?: run {
            val data = show(window ?: throw Trouble(Snag.ODD)) ?: return@job false
            access.answer(app, data) ?: throw Trouble(Snag.ASK)
        }
        val a = Drive { old -> if (old != null) throw Trouble(Snag.ASK); key }.about()
        val mail = a.mail
        if (mail.isEmpty()) throw Trouble(Snag.ODD)
        pass = null
        set { (if (it.mail == mail) it else it.copy(time = 0, print = "", folder = "", other = null, mine = false, roll = Rolled(), bring = emptySet())).copy(mail = mail, snag = "", since = 0, used = a.used, limit = a.limit) }
        true
    }

    /** Gallery can't use the Drive any more. The backup stays there. */
    suspend fun leave() = job("Disconnecting") {
        access.leave(app, safe.mail)
        pass = null
        set { it.copy(mail = "", time = 0, size = 0, print = "", folder = "", snag = "", since = 0, other = null, mine = false, roll = Rolled(), bring = emptySet(), used = 0, limit = 0) }
    }

    /* ---------- the password ---------- */

    private fun keep(k: Sealed.Key) {
        val b = Base64.getEncoder()
        set { it.copy(key = b.encodeToString(chest.close(k.bytes)), salt = b.encodeToString(k.salt), rounds = k.rounds, own = true, print = "", snag = if (it.snag == Snag.WORD.text) "" else it.snag) }
    }

    /** From the next backup on, this is the password. */
    suspend fun word(text: String) = withContext(Dispatchers.Default) { Sealed.key(text) }.let { keep(it) }

    private suspend fun key(): Sealed.Key = withContext(Dispatchers.Default) {
        val b = Base64.getDecoder()
        if (safe.key.isNotEmpty()) runCatching { Sealed.Key(b.decode(safe.salt), safe.rounds, chest.open(b.decode(safe.key))) }.onFailure { Log.w("Cloud", "the key is gone", it) }.getOrNull()?.let { return@withContext it }
        throw Trouble(Snag.WORD)
    }

    /* ---------- there ---------- */

    enum class Done { SAVED, SAME, NOBODY, ASK }

    /**
     * Brings the backup of this phone up to date. It asks first ([Done.ASK], see [Safe.other]) when that would replace one with many more
     * names than there are here. [over]: the user said yes.
     */
    suspend fun save(over: Boolean = false): Done = job("Backing up") {
        val old = drive.people().firstOrNull { it.info["me"] == safe.me }
        val c = people.copy(photos())
        if (old != null && !safe.mine && (c.empty || !over)) {
            val l = old.label()
            if (l.people >= 2 && c.named * 2 < l.people) { set { it.copy(other = l, folder = old.folder ?: it.folder, snag = "", since = 0) }; return@job Done.ASK }
        }
        if (c.empty) { set { it.copy(snag = "", since = 0) }; return@job Done.NOBODY }
        val data = withContext(Dispatchers.Default) { c.write() }
        val print = withContext(Dispatchers.Default) { Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(data)) }
        val now = System.currentTimeMillis()
        val same = old != null && !over && print == safe.print
        val f = if (same) old!! else {
            val key = key()
            val shut = withContext(Dispatchers.Default) { Sealed.close(data, key) }
            drive.save(old, shut, Drive.name(phone), mapOf("me" to safe.me, "phone" to phone.take(40), "time" to "$now", "people" to "${c.named}", "photos" to "${c.faces.distinctBy { it.photo }.size}"))
        }
        set { it.copy(time = now, size = f.size, people = f.label().people, photos = f.label().photos, print = print, folder = f.folder ?: it.folder, snag = "", since = 0, other = null, mine = false) }
        if (same) Done.SAME else Done.SAVED
    }

    /** What people call this phone: "Pixel 7 Pro", or "Galaxy S23", as others only have a number for a name. */
    private val phone: String get() = (if (Build.MANUFACTURER.equals("Google", true)) null else android.provider.Settings.Global.getString(app.contentResolver, android.provider.Settings.Global.DEVICE_NAME))?.takeIf { it.isNotBlank() } ?: Build.MODEL.orEmpty()

    private fun Drive.File.label() = Label(info["phone"].orEmpty(), info["time"]?.toLongOrNull() ?: 0, info["people"]?.toIntOrNull() ?: 0, info["photos"]?.toIntOrNull() ?: 0)

    /* ---------- and back ---------- */

    /** The people of one phone in the Drive. [own]: of this one. */
    class Kept(val label: Label, val own: Boolean, internal val file: Drive.File)
    /** The same, downloaded, but still locked. */
    class Found(val label: Label, val own: Boolean, internal val file: ByteArray)

    /** The people of every phone that was backed up to this account, the newest first. */
    suspend fun kept(): List<Kept> = drive.people().map { Kept(it.label(), it.info["me"] == safe.me, it) }.also { l -> l.firstNotNullOfOrNull { it.file.folder }?.let { f -> set { s -> s.copy(folder = f) } } }

    /** Looks for what is there already; meanwhile nothing else is done. */
    suspend fun <T> search(f: suspend () -> T): T = job("Looking for backups", f)

    suspend fun find(k: Kept): Found = job("Getting the backup") { Found(k.label, k.own, drive.load(k.file)).also { set { s -> s.copy(snag = "", since = 0) } } }

    /** What came back: the people with a name, how many of the [photos] in the backup are [here], and a way [back]. */
    class Back(val people: Int, val here: Int, val photos: Int, val links: Boolean, val back: suspend () -> Unit)

    /** Opens the backup with the password it was made with, and puts everybody back. Fails with [WrongWord]. */
    suspend fun restore(f: Found, word: String): Back = job("Restoring") {
        val (c, key) = withContext(Dispatchers.Default) { Sealed.open(f.file, word).let { (b, k) -> Copy.read(b) to k } }
        val all = photos()
        val before = people.copy(all)
        val was = safe
        val here = people.put(c, all)
        // this phone's own backup goes on with the password it has; one of another phone stays as it is, and this phone gets its own
        if (f.own) { keep(key); set { it.copy(other = null, mine = true, print = "") } }
        Back(c.named, here, c.photos.size, c.people.any { it.link != null }) { people.put(before, photos(), true)
            // the password only goes back to what it was if the restore changed it; another one may have been chosen since
            set { if (f.own) it.copy(key = was.key, salt = was.salt, rounds = was.rounds, own = was.own, other = was.other, mine = was.mine, print = "") else it.copy(print = "") }
        }
    }

    /* ---------- by itself ---------- */

    /** For the daily job; says whether it is worth another try soon. */
    suspend fun quietly(): Boolean = try { if (on && safe.daily && ready) save(); false } catch (e: Trouble) { Log.w("Cloud", "no backup", e); e.why.again }

    /** The daily job hasn't had its turn for a while, but now there is a network. */
    fun late(now: Long = System.currentTimeMillis()): Boolean {
        if (!on || !safe.daily || !ready || safe.other != null || busy != null || now - safe.time < 36 * 3_600_000L || now - tried < 6 * 3_600_000L) return false
        val net = app.getSystemService(ConnectivityManager::class.java)
        if (net.activeNetwork == null || safe.wifi && net.isActiveNetworkMetered) return false
        tried = now
        return true
    }
    private var tried = 0L
}

/** Updates the backup once a day, also after the phone was restarted. */
class Daily : JobService() {
    private var work: Job? = null
    override fun onStartJob(p: JobParameters): Boolean {
        val m = (application as App).model
        work = m.scope.launch {
            val again = try { m.cloud.quietly() } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("Cloud", "no backup", e); false }
            jobFinished(p, again)
        }
        return true
    }

    override fun onStopJob(p: JobParameters): Boolean { work?.cancel(); return true }

    companion object {
        const val ID = 8
        /** [new]: something about it has changed. */
        fun plan(ctx: Context, c: Cloud, new: Boolean = false) {
            runCatching {
                val jobs = ctx.getSystemService(JobScheduler::class.java)
                if (!c.on || !c.safe.daily) return jobs.cancel(ID)
                if (new || jobs.getPendingJob(ID) == null) jobs.schedule(
                    JobInfo.Builder(ID, ComponentName(ctx, Daily::class.java)).setPeriodic(24 * 3_600_000L).setPersisted(true).setRequiresBatteryNotLow(true)
                        .setRequiredNetworkType(if (c.safe.wifi) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY).build()
                )
            }.onFailure { Log.w("Cloud", "no daily backup", it) }
        }
    }
}
