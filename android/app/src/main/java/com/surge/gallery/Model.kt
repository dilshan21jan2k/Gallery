package com.surge.gallery

import android.app.Application
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.FileProvider
import com.surge.gallery.data.Card
import com.surge.gallery.data.Cloud
import com.surge.gallery.data.Contacts
import com.surge.gallery.data.Daily
import com.surge.gallery.data.Done
import com.surge.gallery.data.Entry
import com.surge.gallery.data.FileOps
import com.surge.gallery.data.Item
import com.surge.gallery.data.Library
import com.surge.gallery.data.Prefs
import com.surge.gallery.data.Progress
import com.surge.gallery.data.Rolls
import com.surge.gallery.data.Store
import com.surge.gallery.data.Strange
import com.surge.gallery.data.Trouble
import com.surge.gallery.data.Vault
import com.surge.gallery.data.WrongWord
import com.surge.gallery.data.albumName
import com.surge.gallery.image.pack
import com.surge.gallery.image.Info
import com.surge.gallery.image.Kinds
import com.surge.gallery.image.Meta
import com.surge.gallery.image.Mp4
import com.surge.gallery.image.People
import com.surge.gallery.image.Person
import com.surge.gallery.image.Thumbs
import com.surge.gallery.ui.Page
import com.surge.gallery.ui.Selection
import com.surge.gallery.ui.Sheet
import com.surge.gallery.ui.title
import com.surge.gallery.ui.Town
import com.surge.gallery.ui.ViewerState
import com.surge.gallery.ui.about
import java.io.File
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** These photos, the newest first, in another order: see [com.surge.gallery.data.Prefs.photoSort]. */
fun List<Item>.by(sort: String): List<Item> = when (sort) {
    "old" -> reversed()
    "name" -> sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    "size" -> sortedByDescending { it.size }
    else -> this
}

class App : Application() {
    lateinit var model: Model
    override fun onCreate() {
        super.onCreate()
        Crash.watch(this)
        model = Model(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND) model.thumbs.trim()
    }
}

/** Keeps the last crash so it can be shown, and sent to whoever fixes it, at the next start. */
object Crash {
    private fun file(ctx: Context) = File(ctx.filesDir, "crash.txt")
    fun watch(ctx: Context) {
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                file(ctx).writeText("Gallery ${BuildConfig.VERSION_NAME}, Android ${android.os.Build.VERSION.RELEASE}, ${android.os.Build.MODEL}\n\n" + e.stackTraceToString())
            }
            old?.uncaughtException(t, e)
        }
    }

    fun take(ctx: Context): String? = file(ctx).takeIf { it.exists() }?.let { f -> f.readText().also { f.delete() } }
}

/** [show] brings what it is about on screen. */
class Note(val text: String, val undo: (suspend () -> Unit)?, val show: (() -> Unit)? = null) { val at = SystemClock.uptimeMillis() }

class Work(val text: String, val done: Int, val total: Int)

fun count(n: Int, one: String, many: String = one + "s") = "%,d ".format(n) + if (n == 1) one else many

/** Everything the screens show and do. Lives as long as the app does. */
class Model(val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store = Store(app)
    val vault = Vault(app)
    val ops = FileOps(app)
    val thumbs = Thumbs(app, vault)
    val views = com.surge.gallery.image.Views(app, thumbs)
    val info = Info(app, thumbs)
    init { info.online = { prefs.online } }
    /** Who is in the photos. */
    val people = People(app, vault).also { it.free = { thumbs.awake && thumbs.idle && viewer?.still != false && !Hands.busy } }

    var prefs by mutableStateOf(store.load()); private set
    var lib by mutableStateOf<Library?>(null); private set
    var hidden by mutableStateOf<List<Item>>(emptyList()); private set
    /** Private could not be opened; nothing may be added then, or what is in it would be lost. */
    var vaultBroken by mutableStateOf(false); private set
    var vaultOpen by mutableStateOf(false); private set
    /** Albums, groups, covers and the PIN of Private. */
    var secret by mutableStateOf(com.surge.gallery.data.Secret()); private set
    var allowed by mutableStateOf(false)

    /** The tab to open with, and to come back to. */
    val home get() = (if (prefs.start < 0) prefs.last else prefs.start).coerceIn(0, 3)

    // what is on screen
    var tab by mutableStateOf(home)
    /** Where the map on the More tab looks; the large map starts there. */
    var spot: Triple<Double, Double, Double>? = null
    /** The small window of a ⋮ button. */
    var menu by mutableStateOf<com.surge.gallery.ui.Menu?>(null)
    val pages = mutableStateListOf<Page>()
    private var seen by mutableStateOf<ViewerState?>(null)
    /** The photo that is open. Opened from a page that lies above another open photo, it takes that one's place. */
    var viewer: ViewerState?
        get() = seen
        set(v) {
            if (v != null) {
                seen?.stop()
                // from somebody's page to a photo, to the name in it, and to another photo: their page is there only once
                val top = pages.lastOrNull { !it.going } as? Page.Someone
                if (top?.over == true) pages.removeAll { it !== top && it is Page.Someone && it.id == top.id }
                pages.forEach { it.over = false }
            }
            seen = v
        }
    var sheet by mutableStateOf<Sheet?>(null)
    var sel by mutableStateOf<Selection?>(null)
    var note by mutableStateOf<Note?>(null)
    var work by mutableStateOf<Work?>(null)
    /** The lock screen is up. */
    var locked by mutableStateOf(prefs.appLock)
    private var busy = false
    @Volatile private var stopping = false

    /** Asks for the finger, face or PIN; set by the activity. */
    var ask: ((String, () -> Unit) -> Unit)? = null
    /** Asks for the finger or face only, next to a PIN of our own; false when the phone knows none. */
    var touch: ((String, () -> Unit) -> Boolean)? = null

    fun change(f: (Prefs) -> Prefs) {
        val p = f(prefs)
        if (p != prefs) { prefs = p; store.save(p) }
    }

    private val disk = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** The same for Private. Nothing is written before it was read, or what is there would be lost. */
    fun keep(f: (com.surge.gallery.data.Secret) -> com.surge.gallery.data.Secret) {
        val s = f(secret)
        if (s == secret || !vaultOpen) return
        secret = s
        disk.execute { runCatching { vault.writeNotes(s.text()) } }
    }

    fun say(text: String, undo: (suspend () -> Unit)? = null) { note = Note(text, undo) }

    private var greeted = false
    /** Opened for the first time after Gallery has updated itself: a word about it. */
    fun renewed() {
        if (greeted || !updates.arrived) return
        greeted = true
        runCatching { app.getSystemService(android.app.NotificationManager::class.java).cancel(com.surge.gallery.data.Renewed.NOTE) }
        note = Note("Updated to Gallery ${BuildConfig.VERSION_NAME}", null) { open(Page.Setting(com.surge.gallery.ui.Setting.UPDATES)) }
    }

    /* ---------- the library ---------- */

    /** Photos outside locked and hidden albums: what Photos, Home, Favorites, search and the rest may show. */
    val shown by derivedStateOf {
        val l = lib?.items.orEmpty()
        val k = prefs.locked + prefs.tucked
        if (k.isEmpty()) l else l.filter { it.dir !in k }
    }

    /** Decides which photos the strip on Home shows: others every time Gallery starts. */
    var dice = System.nanoTime()
    /** The words at the top of Home, in a random order. The next one comes when Gallery is opened again, never while somebody looks at it. */
    private val hints = com.surge.gallery.ui.Hints.shuffled()
    private var turn by androidx.compose.runtime.mutableIntStateOf(0)
    val hint get() = told ?: hints[turn]
    fun nextHint() { turn = (turn + 1) % hints.size; told = updates.word() }
    /** New versions of Gallery itself. */
    val updates = com.surge.gallery.data.Updates(app, scope)
    /** What stands there instead, when there is a new version. It changes only while nobody looks, like the hints. */
    var told by mutableStateOf(updates.word())
        private set
    /** The album they come from; null is all of them. An album that is gone, hidden or locked is as good as none chosen. */
    val homeDir: String? by derivedStateOf {
        val all = lib?.albums.orEmpty()
        fun ok(dir: String) = dir !in prefs.tucked && !isLocked(dir) && all[dir]?.any { !it.video } == true
        when (val d = prefs.homeFrom) {
            "*" -> null
            "" -> all.keys.firstOrNull { it.endsWith("/DCIM/Camera") && ok(it) }
            else -> d.takeIf(::ok) ?: all.keys.firstOrNull { it.endsWith("/DCIM/Camera") && ok(it) }
        }
    }

    /** All photos of one kind, for the cards on the More tab. */
    fun kind(what: String, all: List<Item> = shown): List<Item> {
        val k = when (what) { "selfie" -> Kinds.SELFIE; "portrait" -> Kinds.PORTRAIT; "pano" -> Kinds.PANO; "sphere" -> Kinds.SPHERE; else -> 0 }
        return all.filter { if (what == "video") it.video else if (what == "motion") it.motion else info.kinds(it) and k != 0 }
    }

    /** What the Photos tab shows, in the order the user chose. */
    val photos by derivedStateOf { shown.by(prefs.photoSort) }

    /** With "Merge albums": every album that isn't alone, and all that count as one with it. */
    private val sets by derivedStateOf {
        val out = HashMap<String, List<String>>()
        if (prefs.merge) {
            val have = lib?.albums?.keys.orEmpty() + prefs.made - prefs.tucked
            for (near in prefs.order.filter { it.group != null }.map { it.albums } + listOf(prefs.order.mapNotNull { it.album }))
                near.filter { it in have }.groupBy { albumName(it).lowercase() }.values.forEach { l -> if (l.size > 1) l.forEach { out[it] = l } }
        }
        out
    }
    private val joined by derivedStateOf {
        val out = HashMap<String, List<Item>>()
        sets.values.distinct().forEach { l ->
            val all = l.flatMap { lib?.albums?.get(it).orEmpty() }.sortedWith(compareByDescending<Item> { it.date }.thenByDescending { it.id })
            l.forEach { out[it] = all }
        }
        out
    }

    /** The folders behind an album: usually just one. */
    fun mates(dir: String): List<String> = sets[dir] ?: listOf(dir)
    private fun mates(dirs: Collection<String>) = dirs.flatMap(::mates).distinct()

    fun album(dir: String): List<Item> = joined[dir] ?: lib?.albums?.get(dir).orEmpty()
    fun isLocked(dir: String) = sets[dir]?.any { it in prefs.locked } ?: (dir in prefs.locked)

    /** The albums in Private and their photos. */
    private val inside by derivedStateOf { hidden.groupBy { it.dir } }
    private val insideId by derivedStateOf { hidden.associateBy { it.id } }

    /** Any photo by its number, also one in Private. */
    fun item(id: Long): Item? = if (id < 0) insideId[id] else lib?.byId?.get(id)

    /** Albums in their order, with groups and covers: the ones everybody sees, or the ones in Private. Both work the same. */
    @androidx.compose.runtime.Stable
    inner class Shelf(val vault: Boolean) {
        val prefs: Prefs get() = if (vault) secret.shelf else this@Model.prefs
        fun change(f: (Prefs) -> Prefs) = if (vault) keep { it.copy(shelf = f(it.shelf)) } else this@Model.change(f)
        /** The folders behind an album. */
        fun mates(dir: String): List<String> = if (vault) listOf(dir) else this@Model.mates(dir)
        fun album(dir: String): List<Item> = if (vault) inside[dir].orEmpty() else this@Model.album(dir)
        fun isLocked(dir: String) = !vault && this@Model.isLocked(dir)
        fun cover(dir: String): Item? = if (vault) secretCover(dir) else openCover(dir)
        fun title(e: Entry) = e.album?.let(::albumName) ?: e.name
        private fun dirs(e: Entry) = e.album?.let { listOf(it) } ?: e.albums

        /** The page as it should look now: only what exists, sorted the way the user chose. */
        val entries by derivedStateOf {
            val have = if (vault) inside.keys + prefs.made else lib?.albums?.keys.orEmpty() + prefs.made - prefs.tucked
            fun on(dir: String) = dir in have && mates(dir)[0] == dir
            val known = HashSet<String>()
            val list = prefs.order.mapNotNull { e ->
                e.album?.let(known::add); known += e.albums
                if (e.album != null) e.takeIf { on(it.album!!) } else e.copy(albums = e.albums.filter(::on)).takeIf { it.albums.isNotEmpty() }
            } + if (vault) (have - known).sortedBy { albumName(it).lowercase() }.map { Entry(album = it) } else emptyList()
            when (prefs.albumSort) {
                "name" -> list.sortedBy { title(it).lowercase() }
                "recent" -> list.sortedByDescending { e -> dirs(e).maxOf { album(it).firstOrNull()?.date ?: 0 } }
                "count" -> list.sortedByDescending { e -> dirs(e).sumOf { album(it).size } }
                else -> list
            }
        }

        /** Saves the order as it is on screen, keeping what isn't there right now (an SD card, an empty folder). */
        fun arrange(list: List<Entry>) = change { p ->
            val on = list.map { it.key }.toSet()
            val full = p.order.associateBy { it.key }
            p.copy(order = list.map { full[it.key] ?: it } + p.order.filter { it.key !in on }, albumSort = "")
        }

        fun arrangeGroup(id: String, dirs: List<String>) = change { p ->
            p.copy(order = p.order.map { e -> if (e.group == id) e.copy(albums = dirs + e.albums.filter { it !in dirs }) else e })
        }

        /** One album dropped on another: a new group with a name, or into the group that is there. */
        fun merge(a: String, b: String) {
            val old = prefs
            // what is on screen becomes the user's own order, so the new group stays where it was made
            if (vault || prefs.albumSort.isNotEmpty()) arrange(entries)
            val into = prefs.order.firstOrNull { it.key == b } ?: return
            val id = java.util.UUID.randomUUID().toString().take(8)
            // folders that are shown as one album go along with it
            val along = mates(a) + if (into.group == null) mates(b) else emptyList()
            change { p -> (along - a - b).fold(p.merged(a, b, id, "New group")) { q, d -> q.merged(d, "group:" + (into.group ?: id), id, "") } }
            if (into.group != null) return say("Added to ${into.name}") { change { old } }
            sheet = Sheet.Name("Name this group", "New group", "Create", cancel = { change { old } }) { t ->
                change { p -> p.copy(order = p.order.map { if (it.group == id) it.copy(name = t) else it }) }
                say("Group created") { change { old } }
            }
        }

        fun group(dirs: List<String>, name: String) {
            val old = prefs
            if (vault) arrange(entries)
            change { it.grouped(dirs, java.util.UUID.randomUUID().toString().take(8), name) }
            say("Group created") { change { old } }
        }

        fun leaveGroup(id: String, dirs: List<String>) { val old = prefs; change { it.movedOut(id, dirs) }; say("Moved out of the group") { change { old } } }
        fun ungroup(id: String) { val old = prefs; change { it.ungrouped(id) }; say("Group removed. Its albums are back in ${if (vault) "Private" else "Albums"}.") { change { old } } }

        fun setCover(dir: String, id: Long?, cut: String? = null) {
            val old = prefs
            change { it.copy(covers = if (id == null) it.covers - dir else it.covers + (dir to id), cuts = if (cut == null) it.cuts - dir else it.cuts + (dir to cut), arts = it.arts - dir) }
            say(if (id == null) "Cover removed. The newest photo shows again." else "Cover changed") { change { it.copy(covers = old.covers, cuts = old.cuts, arts = old.arts) } }
        }

        /** Gives the album one of the covers that Gallery brings along. */
        fun setArt(dir: String, art: String) {
            val old = prefs
            change { it.copy(covers = it.covers - dir, cuts = it.cuts - dir, arts = it.arts + (dir to art)) }
            say("Cover changed") { change { it.copy(covers = old.covers, cuts = old.cuts, arts = old.arts) } }
        }
        fun art(dir: String): String? = prefs.arts[dir]?.takeIf { a -> com.surge.gallery.ui.Arts.of(dir).any { it.first == a } }

        /** Cuts [part] out of [b], the picture of this item, and makes it the cover of the album. */
        fun cutCover(dir: String, it: Item, b: android.graphics.Bitmap, part: android.graphics.Rect) {
            scope.launch {
                val name = withContext(Dispatchers.IO) {
                    runCatching {
                        val n = part.width().coerceAtMost(1080)
                        val small = com.surge.gallery.image.shrink(b, n, n, part)
                        if (vault) this@Model.vault.addCover(java.io.ByteArrayOutputStream().also { o -> check(small.pack(o, 93)) }.toByteArray())
                        else {
                            coverDir.mkdirs()
                            val name = "${java.util.UUID.randomUUID().toString().take(8)}-${System.currentTimeMillis()}.jpg"
                            File(coverDir, name).outputStream().use { o -> check(small.pack(o, 93)) }
                            name
                        }
                    }.getOrNull()
                }
                pages.forEach { p -> if (p is Page.Cover || p is Page.CoverFrom || p is Page.Crop) p.leave() }
                if (name == null) say("The cover couldn’t be saved") else setCover(dir, it.id, name)
            }
        }

        fun newAlbum(name: String): String? = if (vault) newSecret(name) else this@Model.newAlbum(name)
        fun rename(e: Entry, name: String) = if (vault) renameSecret(e, name) else this@Model.rename(e, name)
        /** An album whose folder belongs to the phone or another app. */
        fun fixed(dir: String) = !vault && this@Model.fixed(dir)
    }

    /** The Albums page. */
    val shelf = Shelf(false)
    /** The albums in Private. */
    val safe = Shelf(true)
    fun shelf(vault: Boolean) = if (vault) safe else shelf

    private val coverDir = File(app.filesDir, "covers")
    private val cuts = HashMap<String, Item>()

    private fun secretCover(dir: String): Item? {
        val it = secret.shelf.covers[dir]?.let(insideId::get) ?: return inside[dir]?.firstOrNull()
        val cut = secret.shelf.cuts[dir] ?: return it
        return cuts.getOrPut(cut) {
            if (!vault.hasCover(cut)) return it
            Item(-(1L shl 52) - (cut.hashCode().toLong() and 0xFFFFFFFF), "$dir/$cut", dir, it.date, 1, 1, 1, 1, 0, "image/jpeg", false, false, vault = cut)
        }
    }

    /** The photo on an album's face: the one the user chose (or the part of it that was cut out), else the newest. */
    fun cover(dir: String) = shelf.cover(dir)
    fun setCover(dir: String, id: Long?, cut: String? = null) = shelf.setCover(dir, id, cut)

    private fun openCover(dir: String): Item? {
        val it = prefs.covers[dir]?.let { lib?.byId?.get(it) }?.takeIf { it.dir !in prefs.tucked || it.dir in mates(dir) } ?: return album(dir).firstOrNull()
        val cut = prefs.cuts[dir] ?: return it
        // a picture of its own, with a number that no photo of the phone has
        return cuts.getOrPut(cut) {
            val f = File(coverDir, cut)
            // settings can come from an older phone, the picture doesn't
            if (!f.exists()) return it
            Item((1L shl 52) + (cut.hashCode().toLong() and 0xFFFFFFFF), f.path, dir, it.date, cut.substringAfter('-').substringBefore('.').toLongOrNull() ?: 1, 1, 1, 1, 0, "image/jpeg", false, false)
        }
    }

    /** A photo that goes behind a lock leaves the face of albums elsewhere. */
    private fun Prefs.uncovered(gone: Set<Long>, but: Collection<String> = emptySet()): Prefs {
        val out = covers.filter { (d, id) -> d !in but && id in gone }.keys
        return if (out.isEmpty()) this else copy(covers = covers - out, cuts = cuts - out)
    }

    /** Reads what isn't known yet about the photos, in the background. */
    fun learn() { scope.launch { study() } }
    private fun study() { val all = lib?.items.orEmpty(); info.learn(scope, all, shown); people.learn(scope, all, shown) }

    /** Everybody in the photos that may be shown, those with the most photos first. */
    var persons by mutableStateOf<List<Person>>(emptyList()); private set
    /** The ones the user took out of the list. */
    var removed by mutableStateOf<List<Person>>(emptyList()); private set
    /** The people were read, and it is known who of them can be seen. */
    var met by mutableStateOf(false); private set
    init {
        scope.launch {
            snapshotFlow { Triple(if (people.known) people.crowd else null, shown, lib) }.collectLatest { (some, on, all) ->
                val crowd = some.orEmpty()
                val (a, b) = if (crowd.isEmpty()) emptyList<Person>() to emptyList() else withContext(Dispatchers.Default) {
                    val order = HashMap<Long, Int>(on.size * 2)
                    on.forEachIndexed { i, it -> order[it.id] = i }
                    crowd.mapNotNull { c -> c.shown(order) { it !in order && all?.byId?.containsKey(it) == true } }.sortedWith(compareByDescending<Person> { it.ids.size }.thenBy { it.id }).partition { !it.off }
                }
                persons = a
                removed = b
                if (some != null && all != null) { if (!met) people.glance(on); met = true }
            }
        }
    }

    /** Where the photos were taken, the towns with the most photos first; null before the first look. */
    var towns by mutableStateOf<List<Town>?>(null); private set
    /** None of the photos knows where it was taken. */
    var nowhere by mutableStateOf(false); private set
    init {
        scope.launch {
            // while many photos are being read, there is something new all the time
            snapshotFlow { (if (lib == null || !info.known) null else shown) to info.rev }.conflate().collect { (l, _) ->
                if (l != null) {
                    val (t, none) = withContext(Dispatchers.Default) { Town.of(l, info::at) { info.place(it) }.let { it to (it.isEmpty() && info.sure(l)) } }
                    towns = t
                    nowhere = none
                    delay(700)
                }
            }
        }
    }

    /** What the contacts say about the people who are connected with one, by the person's id. */
    var cards by mutableStateOf<Map<Long, Card>>(emptyMap()); private set
    /** Goes up when the contacts have to be read again: they may be changed in another app, and the permission may come and go. */
    var phonebook by androidx.compose.runtime.mutableIntStateOf(0)
    /** Asks for the permission to read the contacts and says whether it was given. True: the user pressed a button for it. */
    var wish: ((Boolean, (Boolean) -> Unit) -> Unit)? = null
    /** Contacts that were looked for already, see below. */
    private val sought = HashSet<String>()
    init {
        scope.launch {
            snapshotFlow { persons.mapNotNull { p -> p.link?.let { p.id to it } } to phonebook }.collectLatest { (l, _) ->
                cards = if (l.isEmpty() || !Contacts.allowed(app)) emptyMap() else withContext(Dispatchers.IO) { l.mapNotNull { (id, link) -> runCatching { Contacts.card(app, link) }.getOrNull()?.let { id to it } }.toMap() }
                // contacts that were put together have a new address, and the old one works only for a while
                for ((id, link) in l) cards[id]?.link?.let { if (it != link) people.link(id, it) }
                // on a new phone the address is another one; then the full name finds the contact, if only one has it
                val lost = if (!Contacts.allowed(app)) emptyList() else l.filter { (id, link) -> id !in cards && sought.add(link) }
                if (lost.isNotEmpty()) {
                    val all = withContext(Dispatchers.IO) { runCatching { Contacts.all(app) }.getOrDefault(emptyList()) }.groupBy { it.words }
                    for ((id, _) in lost) { val w = person(id)?.name?.let(Contacts::words).orEmpty(); if (w.isNotEmpty()) all[w]?.singleOrNull()?.let { people.link(id, it.link) } }
                }
            }
        }
    }

    /* ---------- the backup ---------- */

    /** Shows a window of Google's and gives back what the user answered there. */
    var google: ((android.content.IntentSender, (Intent?) -> Unit) -> Unit)? = null
    val cloud = com.surge.gallery.data.Cloud(app, people) { (lib ?: Library.load(app)).items }

    /** The photos in the Drive. It always reads the whole list of the phone anew: the first one after the start is only a part. */
    val roll = com.surge.gallery.data.Roll(app, cloud, ops, ::isLocked, { withContext(Dispatchers.IO) { vault.known() } }) { Library.load(app).items }.also { r -> r.told = { if (thumbs.awake) say(it) } }
    /** Asks whether Gallery may show how far a backup is. */
    var notes: (() -> Unit)? = null

    /** A folder has another name now. */
    private fun renamed(from: String, to: String) {
        change { it.renamed(from, to) }
        cloud.set { s -> s.copy(albums = s.albums.mapTo(HashSet()) { if (it == from) to else it }, known = s.known + to) }
    }

    /** The albums to back up. New ones go along when it is time for the next backup. */
    fun choose(albums: Set<String>, fresh: Boolean, tell: Boolean = true) {
        val s = cloud.safe
        if (albums == s.albums && fresh == s.fresh) return
        cloud.set { it.copy(albums = albums, fresh = fresh, known = if (fresh) lib?.albums?.keys.orEmpty() + it.known else emptySet()) }
        if (tell && (albums - s.albums).isNotEmpty() && roll.going == null && roll.waits == null) say(com.surge.gallery.ui.nextText(app, cloud.safe)?.let { "They are backed up $it, or right away with “Back up now”" } ?: "Tap “Back up now” to back them up")
    }

    /** What was deleted here and is still in the Drive, for the page [p]. */
    suspend fun look(p: Page.Gone) {
        try {
            val l = roll.gone()
            // what another phone sent, or a whole album that isn't here, may still be wanted, and that is the user's decision
            p.picked = l.filter { it.here && it.ours }.mapTo(HashSet()) { it.key }
            p.boxes = l
        } catch (e: Trouble) { p.trouble = e.message.orEmpty() } catch (e: CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("Roll", "not compared", e); p.trouble = e.message ?: e.javaClass.simpleName }
    }

    /** Shows what was deleted on this phone and is still in the backup. */
    fun compare() {
        if (roll.going != null || roll.waits != null) return say("One moment, still working")
        cloudy { if (signedIn()) { sure { cloud.room() }; open(Page.Gone()) } }
    }

    /** Deletes these from the backup, once the user has said yes. */
    fun forget(l: List<com.surge.gallery.data.Roll.Gone>, then: () -> Unit) {
        val ids = l.flatMapTo(HashSet()) { a -> a.files.map { it.id } }
        sheet = Sheet.Ask("Delete ${count(ids.size, "file")} from the backup?", "They aren’t on this phone any more. In Google Drive they go to the Trash, and Google keeps them there for 30 days.", "Delete") {
            if (roll.going != null || roll.waits != null || cloud.busy != null) return@Ask say("One moment, still working")
            then()
            scope.launch { roll.sync(ids) }
        }
    }

    /** Backs up or restores photos right away, or when there is Wi‑Fi. */
    private fun photos(back: Boolean, any: Boolean) { notes?.invoke(); roll.waits = back; roll.any = any; Rolls.now(app, back, any) }

    /** Asks whether photos may use mobile data, if it matters, before anything is done. */
    private fun ways(go: (any: Boolean) -> Unit) {
        if (roll.going != null || roll.waits != null || cloud.busy != null) return say("One moment, still working")
        val net = app.getSystemService(android.net.ConnectivityManager::class.java)
        if (!cloud.safe.wifi) go(true)
        else if (net.activeNetwork != null && net.isActiveNetworkMetered) sheet = Sheet.Ask("You aren’t on Wi‑Fi", "Photos and videos can be large. Do you want to use mobile data for them?", "Use mobile data", "Wait for Wi‑Fi", { go(false) }) { go(true) }
        else go(false)
    }

    /** What the Drive has, for the page [p]. */
    suspend fun look(p: Page.Restore) {
        try {
            val l = coroutineScope { val who = async { cloud.kept() }; roll.look().also { p.people = who.await() } }
            // an album that isn't here at all is most likely wanted, one that is only thinner may be so on purpose
            p.picked = l.filter { it.missing.size == it.all.size }.mapTo(HashSet()) { it.dir }
            p.boxes = l
        } catch (e: Trouble) { p.trouble = e.message.orEmpty() } catch (e: CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("Roll", "not looked", e); p.trouble = e.message ?: e.javaClass.simpleName }
    }

    /** Brings the missing photos of these albums back. */
    fun bring(dirs: Set<String>) = ways { any -> cloud.set { it.copy(bring = dirs) }; photos(true, any) }

    private fun cloudy(f: suspend () -> Unit) {
        if (cloud.busy != null) return say("One moment, still working")
        scope.launch { try { f() } catch (e: Trouble) { say(e.message.orEmpty()) } catch (e: CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("Cloud", "failed", e); say("That didn’t work: ${e.message ?: e.javaClass.simpleName}") } }
    }

    private suspend fun signedIn(): Boolean = cloud.on || ask()
    private suspend fun ask(): Boolean {
        val ok = cloud.connect { w -> suspendCancellableCoroutine { c -> google?.invoke(w) { c.resume(it) } ?: c.resume(null) } }
        if (!ok) say("Not connected")
        return ok
    }
    /** When Google wants to hear it from the user once more, they are asked right away, and then it goes on. */
    private suspend fun <T> sure(f: suspend () -> T): T = try { f() } catch (e: Trouble) { if (e.why != com.surge.gallery.data.Snag.ASK || !ask()) throw e; f() }

    /**
     * Connects the user's Google Drive, and that is all they have to do there. What is in it from before, from this phone or another one, is shown
     * at once; without anything it goes on with the first backup.
     */
    fun connect() = cloudy {
        if (!signedIn()) return@cloudy
        val p = Page.Restore(true)
        cloud.search { look(p) }
        val names = persons.count { it.name.isNotEmpty() }
        if (p.trouble.isNotEmpty()) say(p.trouble)
        else if (p.people.any { !it.own || it.label.people > names } || p.boxes.orEmpty().any { it.missing.isNotEmpty() }) open(p)
        else begin()
    }

    /** Only the people, for those who chose a password and then no albums. */
    fun savePeople() { if (cloud.on && cloud.ready && cloud.safe.daily && cloud.busy == null && persons.any { it.name.isNotEmpty() }) cloudy { save(false) } }

    /** What is chosen before the first backup, one after the other: a password for the people, and the albums. */
    fun begin() {
        val s = cloud.safe
        if (!cloud.on || sheet != null) return
        if (!cloud.ready && s.daily) return backupWord { begin() }
        if (s.albums.isNotEmpty() || s.fresh || s.bring.isNotEmpty() || s.time > 0 || s.roll.time > 0) return savePeople()
        val all = lib?.albums?.keys.orEmpty().filter { roll.path(it) != null && !isLocked(it) }
        if (all.isEmpty()) return savePeople()
        open(Page.Chosen(setOfNotNull(all.firstOrNull { it.endsWith("/DCIM/Camera") } ?: all.maxByOrNull { lib?.albums?.get(it)?.size ?: 0 }), true, true))
    }
    fun disconnect() { sheet = Sheet.Ask("Disconnect Google Drive?", "Nothing is backed up any more. What is in your Google Drive stays there, and what is on this phone stays here.", "Disconnect") { cloudy { cloud.leave() } } }

    /** Brings everything up to date: first the people, which takes a moment, then the photos. */
    fun backUp(over: Boolean = false) {
        val s = cloud.safe
        if (!cloud.on) return connect()
        val some = s.albums.isNotEmpty() || s.fresh
        // nothing was ever backed up from here: a few things have to be chosen first
        if (!cloud.ready && s.daily || !some && s.time == 0L && s.roll.time == 0L) return if (!cloud.ready && s.daily && some) backupWord { backUp() } else begin()
        if (some) ways { any -> cloudy { sure { cloud.room(); if (cloud.ready) save(over, more = true) }; photos(false, any) } }
        else cloudy { sure { save(over) } }
    }
    private suspend fun save(over: Boolean, more: Boolean = false) {
        // the phone can't read its own note of the password any more, so it is asked for once again
        val done = try { cloud.save(over) } catch (e: Trouble) { if (e.why != com.surge.gallery.data.Snag.WORD) throw e else return backupWord { backUp(over) } }
        when (done) {
            Cloud.Done.SAVED -> if (!more) say("Backup saved in Google Drive")
            Cloud.Done.SAME -> if (!more) say("The backup is up to date")
            Cloud.Done.NOBODY -> if (!more) say("There is nobody to back up yet")
            Cloud.Done.ASK -> { val l = cloud.safe.other; if (l != null) sheet = Sheet.Ask("Replace the backup?", "The one of this phone in Google Drive has ${count(l.people, "name")}, and there ${if (persons.count { it.name.isNotEmpty() } == 1) "is" else "are"} only ${persons.count { it.name.isNotEmpty() }} here now. To keep the names, restore it first.", "Replace") { backUp(true) } }
        }
    }

    /** Shows what can be brought back. */
    fun restore() = cloudy { if (signedIn()) { sure { cloud.room() }; open(Page.Restore()) } }

    /** Asks for the password of the phone [k] is from, and puts its people back. */
    fun restorePeople(k: Cloud.Kept) = cloudy {
        val f = cloud.find(k)
        sheet = Sheet.Word(k.title(), "The backup ${f.label.about(app)} It has ${count(f.label.people, "name")}, and faces in ${count(f.label.photos, "photo")}. Type the password you chose on ${if (f.own) "this" else "that"} phone.", "Restore") { word ->
            try {
                val b = cloud.restore(f, word)
                pages.forEach { if (it is Page.Someone || it is Page.Naming) it.leave() }
                learn()
                say(if (b.people == 0) "Restored" else "${count(b.people, "person", "people")} restored. " + (if (b.here == b.photos) "All photos were found." else "%,d of %,d photos are on this phone.".format(b.here, b.photos))) { b.back(); learn() }
                // without this the names have no calls and birthdays
                if (b.links && !Contacts.allowed(app)) wish?.invoke(false) {}
                null
            } catch (e: WrongWord) { "That isn’t the password of this backup" } catch (e: Strange) { e.message } catch (e: Trouble) { e.message }
        }
    }

    fun web(ctx: Context, url: String) = try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Exception) { say("No app for web pages found") }

    /** Asks for a password for the backup of this phone. With [then] it is the first one, and more follows; whoever doesn't want the people in the backup can go on without. */
    fun backupWord(then: (() -> Unit)? = null) {
        val new = !cloud.ready
        sheet = Sheet.Word(
            if (new) "Choose a password" else "New password",
            (if (new) "Names and faces are encrypted with it before they go to Google Drive. " else "") + "It belongs to the backup of this phone. On your next phone you need it to bring the people back, and nobody can without it, so don’t forget it. The longer, the safer.",
            "Save", 4, then?.let { "Without people" to { cloud.set { s -> s.copy(daily = false) }; it() } }
        ) { word ->
            cloud.word(word)
            cloud.set { it.copy(daily = true) }
            if (then != null) { sheet = null; then() } else if (cloud.on) cloudy { save(false) } else say("Password changed")
            null
        }
    }

    fun person(id: Long): Person? = persons.firstOrNull { it.id == id }

    /** Gives somebody a name, and with [link] a contact. When there is somebody of that name or with that contact already, it may well be the same person. */
    fun call(p: Person, first: String, last: String, link: String? = null) {
        fun done() { scope.launch { people.name(p.id, first, last, link) }; if (first.isEmpty() && last.isEmpty()) say("Name removed") else if (link != null) say("Connected with $first".trim()) }
        val twin = persons.firstOrNull { it.id != p.id && (link != null && it.link == link || it.name.isNotEmpty() && it.name.equals("$first $last".trim(), true)) } ?: return done()
        sheet = Sheet.Ask(
            "Is this ${twin.name}?", "Somebody of this name is there already, with ${count(twin.ids.size, "photo")}. If it is the same person, their photos are put together.", "Same person", "Somebody else", ::done
        ) { scope.launch { people.same(p.id, twin.id, link); pages.forEach { if (it is Page.Someone && it.id == p.id) it.id = twin.id }; say("Put together") } }
    }

    /** Takes them out of the list. They stay known, so new photos don't bring them back, and it can be undone at any time. */
    fun removePeople(ids: Collection<Long>) {
        val l = persons.filter { it.id in ids }.ifEmpty { return }
        val who = l.map { it.id }
        scope.launch { people.off(who, true); say(if (l.size > 1) "%,d people removed".format(l.size) else "${l[0].name.ifEmpty { "Person" }} removed. The photos stay.") { people.off(who, false) } }
    }

    fun bringBack(p: Person) { scope.launch { people.off(listOf(p.id), false); say("${p.name.ifEmpty { "This person" }} is back in People") { people.off(listOf(p.id), true) } } }

    /** The best photo of the face is the cover again. */
    fun resetFace(p: Person) { scope.launch { people.cover(p.id); say("The best photo is the cover again") } }

    fun unlink(p: Person) { val was = p.link; scope.launch { people.link(p.id, null); say("Contact disconnected") { people.link(p.id, was) } } }

    /** Opens the phone's app for calls with this number, or the one for messages. Nothing is dialed or sent by itself. */
    fun reach(ctx: Context, number: String, write: Boolean) {
        val i = if (write) Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)) else Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null))
        try { ctx.startActivity(i) } catch (e: Exception) { say(if (write) "No app for messages found" else "No app for calls found") }
    }

    /** These are all one person: the one with a name stays, or else the one in most photos. */
    fun together(ids: Collection<Long>, then: () -> Unit) {
        val l = persons.filter { it.id in ids }
        if (l.size < 2) return
        val keep = l.firstOrNull { it.name.isNotEmpty() } ?: l[0]
        val names = l.map { it.name }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
        sheet = Sheet.Ask(
            "Are they the same person?", "Their photos are put together" + (if (keep.name.isEmpty()) "." else ", under the name ${keep.name}.") + (if (names.size > 1) " The other ${if (names.size > 2) "names are" else "name is"} dropped." else "") + " This can’t be undone.", "Put together"
        ) { then(); scope.launch { for (p in l) if (p !== keep) people.same(p.id, keep.id); say("Put together") } }
    }

    /** Faces that might be [p], too; the question on their page. */
    suspend fun maybe(p: Person): List<Person> {
        val l = people.maybe(p.id).filter { !quiz.closed(p.id, it.id) }.ifEmpty { return emptyList() }
        val on = shown
        return withContext(Dispatchers.Default) { val order = HashMap<Long, Int>(on.size * 2); on.forEachIndexed { i, it -> order[it.id] = i }; l.mapNotNull { c -> c.shown(order, 1) { true } } }
    }

    /** When to ask that. */
    val quiz by lazy { com.surge.gallery.data.Quiz(app) }

    fun answer(p: Person, who: Long, yes: Boolean) {
        scope.launch {
            val r = people.answer(p.id, who, yes)
            val name = p.first.ifEmpty { p.last }
            if (yes) {
                val new = r.new.toSet()
                fun photos() = shown.filter { it.id in new }
                val n = photos().size
                if (n == 0) say("Thanks, Gallery knows $name better now")
                else note = Note("${count(n, "photo")} added to $name", null) { photos().firstOrNull()?.let { viewer = com.surge.gallery.ui.ViewerState(this@Model, ::photos, it.id, null) } }
            } else say(if (r.out > 0) "Okay, not $name. ${count(r.out, "photo")} with that face ${if (r.out == 1) "was" else "were"} taken out." else "Okay, not $name. Gallery won’t ask about this face again.")
        }
    }

    /** Somebody else is in these photos. */
    fun notThem(ids: List<Long>, id: Long) {
        scope.launch {
            val more = people.other(ids, id)
            if (more > 0) say("Taken out, and ${count(more, "photo")} more with the same face.")
            else say("Taken out. ${if (ids.size == 1) "The photo stays" else "The photos stay"} where ${if (ids.size == 1) "it is" else "they are"}.")
        }
    }

    /** Cuts [part] out of [b], the picture of this photo, and makes it the cover of a person. */
    fun cutFace(id: Long, it: Item, b: android.graphics.Bitmap, part: android.graphics.Rect) {
        scope.launch {
            val ok = people.cover(id, it.id, b, part)
            pages.forEach { p -> if (p is Page.FaceFrom || p is Page.Crop) p.leave() }
            say(if (ok) "Cover changed" else "The cover couldn’t be saved")
        }
    }

    fun tuck(dirs: Collection<String>, on: Boolean, quiet: Boolean = false) {
        val all = if (on) mates(dirs) else dirs
        change { it.copy(tucked = if (on) it.tucked + all else it.tucked - all.toSet()) }
        learn()
        if (on && !quiet) say((if (dirs.size == 1) "Album hidden" else "${count(dirs.size, "album")} hidden") + ". Bring ${if (dirs.size == 1) "it" else "them"} back with Hide albums in the menu.") { change { it.copy(tucked = it.tucked - all.toSet()) } }
    }

    /** The albums page as it should look now. */
    val entries get() = shelf.entries
    fun title(e: Entry) = shelf.title(e)

    private var watching = false
    private val dirty = mutableStateOf(0)

    fun start() {
        if (watching) return
        watching = true
        val o = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { dirty.value++ }
        }
        app.contentResolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, o)
        app.contentResolver.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, o)
        // on a thread that steps aside for everything on screen
        kotlin.concurrent.thread(name = "icons", isDaemon = true) { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); com.surge.gallery.ui.Icon.warm() }
        // all at the same time: the first page is there as soon as the slowest of them
        scope.launch { info.wake() }
        scope.launch { people.wake() }
        scope.launch {
            if (lib == null) Library.last(app)?.let { if (lib == null) { lib = it; kept = it; ahead() } }
            reload()
            withContext(Dispatchers.IO) {
                runCatching { mend() }
                runCatching { val used = prefs.cuts.values.toSet(); coverDir.listFiles()?.forEach { if (it.name !in used) it.delete() } }
                runCatching { thumbs.sweep(lib!!.items) }
                runCatching { views.sweep(lib!!.items) }
                // copies made for sharing and for looking at files of other apps; fresh ones may still be in use
                val old = System.currentTimeMillis() - 3_600_000
                for (d in listOf("share", "view")) File(app.cacheDir, d).walkBottomUp().forEach { if (it.lastModified() < old) it.delete() }
            }
        }
        scope.launch { @OptIn(kotlinx.coroutines.FlowPreview::class) snapshotFlow { dirty.value }.drop(1).debounce(400).collect { com.surge.gallery.Hands.rest(4_000); if (work == null) reload() } }
        scope.launch {
            try {
                // without the notes the photos are still all there; the phone's lock opens them then
                val (l, s) = withContext(Dispatchers.IO) { vault.load() to runCatching { vault.readNotes()?.let(com.surge.gallery.data.Secret::of) }.getOrNull() }
                hidden = l
                if (s != null) secret = s
                vaultOpen = true
                withContext(Dispatchers.IO) { runCatching { vault.sweepCovers(secret.shelf.cuts.values.toSet()) } }
            } catch (e: Exception) { vaultBroken = true }
        }
    }

    suspend fun reload() {
        val l = Library.load(app)
        // mostly nothing is new, and then nothing on the page has to be put together again
        val was = lib
        val old = kept
        val (same, safe) = withContext(Dispatchers.Default) { (was?.same(l) == true) to (old?.same(l) == true) }
        if (!same) lib = l
        ahead()
        if (!safe) { kept = l; scope.launch { Library.keep(app, l) } }
        val first = prefs.order.isEmpty()
        val by = l.albums.keys.sortedWith(compareByDescending<String> { first && it.endsWith("/DCIM/Camera") }.thenByDescending { l.albums[it]!![0].date })
        change { p -> p.withAll(by).copy(made = p.made.filter { d -> d !in l.albums && File(d).isDirectory }) }
        study()
        thumbs.prepare(l.items)
        views.prepare(l.items)
    }

    /** The list of photos that is in the file for the next start. */
    private var kept: Library? = null
    /** The photos for the strip on Home, chosen before the page is there. */
    var picked: List<Item>? = null; private set

    /** The pictures of the first page are asked for while the page itself is still being made. */
    private suspend fun ahead() {
        if (settled || pages.isNotEmpty()) return
        when (tab) {
            0 -> {
                val all = homeDir.let { if (it == null) shown else album(it) }
                picked = withContext(Dispatchers.Default) { com.surge.gallery.ui.some(all, emptyList(), dice, com.surge.gallery.ui.MANY) }.also { l -> l.take(4).forEach { thumbs.want(it, com.surge.gallery.ui.tier(it)) } }
            }
            2 -> entries.take(15).flatMap { e -> if (e.group != null) e.albums.take(4) else listOfNotNull(e.album) }.filter { !isLocked(it) && shelf.art(it) == null }.mapNotNull(::cover).forEach { thumbs.want(it, Thumbs.M) }
        }
    }

    /** The first page is complete, with its pictures. */
    var settled by mutableStateOf(false); private set
    /** The start screen of Android is still in front of it. */
    var curtain by mutableStateOf(false)
    /** All is known that stands on the first page, and only its pictures are missing. */
    var looking = false; private set
    /** Nothing covers the first page any more. */
    var bare = false

    /** Waits for the pictures on the first page, for [most] milliseconds, and then shows it. */
    suspend fun settle(most: Long = 800) {
        looking = true
        kotlinx.coroutines.withTimeoutOrNull(most * BuildConfig.SLOW) {
            // what is drawn has asked for its pictures
            repeat(3) { androidx.compose.runtime.withFrameNanos { } }
            do {
                while (!thumbs.idle || people.reading.get() > 0 || com.surge.gallery.image.Maps.reading.get() > 0) delay(8)
                androidx.compose.runtime.withFrameNanos { }
            } while (!thumbs.idle)
        }
        settled = true
        thumbs.hidden = false
    }

    /** Shows a change at once; the phone's own list follows a moment later. */
    private fun patch(f: (Item) -> Item?) {
        val l = lib ?: return
        lib = Library(l.items.mapNotNull(f), l.trashed)
    }

    /* ---------- jobs ---------- */

    private fun run(text: String, total: Int, block: suspend (Progress) -> Unit) {
        if (busy) return say("One moment, still working")
        busy = true
        stopping = false
        scope.launch {
            val slow = launch { delay(350); if (work == null) work = Work(text, 0, total) }
            try {
                block { i -> if (!slow.isActive) scope.launch { if (work != null) work = Work(text, i, total) }; !stopping }
            } catch (e: Exception) {
                say("That didn’t work: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                slow.cancel()
                work = null
                busy = false
                if (vaultOpen) hidden = vault.items()
                scope.launch { reload() }
            }
        }
    }

    /** Ends a job after the file it is at; what is done stays done and can still be undone. */
    fun stop() { stopping = true }

    private fun rest(d: Done) = if (d.failed > 0) ". ${count(d.failed, "item")} couldn’t be changed" else ""
    private fun ids(d: Done) = d.ok.mapTo(HashSet()) { it.first.id }

    /** Asks first when the user wants that. */
    fun bin(items: List<Item>, then: () -> Unit = {}) {
        if (!prefs.askTrash) { then(); return trash(items) }
        sheet = Sheet.Ask("Move ${if (items.size == 1) if (items[0].video) "this video" else "this photo" else count(items.size, "item")} to Trash?", "You can bring ${if (items.size == 1) "it" else "them"} back for 30 days.", "Move to Trash") { then(); trash(items) }
    }

    fun trash(items: List<Item>) = run("Moving to Trash", items.size) { p ->
        val d = ops.trash(items, true, p)
        val gone = ids(d)
        patch { if (it.id in gone) null else it }
        say((if (d.ok.size == 1) "Moved to Trash" else count(d.ok.size, "item") + " moved to Trash") + rest(d)) {
            ops.trash(d.ok.map { it.first }, false); reload()
        }
    }

    fun restore(items: List<Item>) = run("Restoring", items.size) { p ->
        val d = ops.trash(items, false, p)
        reload()
        say(count(d.ok.size, "item") + " restored" + rest(d)) { ops.trash(d.ok.map { it.first }, true); reload() }
    }

    fun deleteForever(items: List<Item>) = run("Deleting", items.size) { p ->
        val d = ops.delete(items, p)
        people.forget(ids(d))
        reload()
        say(count(d.ok.size, "item") + " deleted" + rest(d))
    }

    fun favorite(items: List<Item>, on: Boolean, quiet: Boolean = false) {
        if (items.any { it.vault != null }) {
            scope.launch {
                runCatching { withContext(Dispatchers.IO) { vault.favorite(items, on) } }
                hidden = vault.items()
                if (!quiet) say(if (on) "Added to Favorites" else "Removed from Favorites")
            }
            return
        }
        val set = items.mapTo(HashSet()) { it.id }
        patch { if (it.id in set) it.copy(fav = on) else it }
        scope.launch {
            val d = ops.favorite(items, on)
            if (d.failed > 0) { reload(); say("${count(d.failed, "item")} couldn’t be changed") }
            else if (!quiet) say(if (on) "Added to Favorites" else "Removed from Favorites") { ops.favorite(items, !on); reload() }
        }
    }

    fun moveTo(items: List<Item>, dir: String) = run("Moving", items.size) { p ->
        val d = ops.move(items, dir, p)
        val now = d.ok.associate { it.first.id to it.second }
        patch { i -> now[i.id]?.let { i.copy(path = it, dir = dir) } ?: i }
        change { it.withAll(listOf(dir)) }
        say("${count(d.ok.size, "item")} moved to ${albumName(dir)}" + rest(d)) { ops.moveBack(d); reload() }
    }

    fun copyTo(items: List<Item>, dir: String) = run("Copying", items.size) { p ->
        val d = ops.copy(items, dir, p)
        change { it.withAll(listOf(dir)) }
        reload()
        val made = d.ok.mapTo(HashSet()) { it.second }
        say("${count(d.ok.size, "item")} copied to ${albumName(dir)}" + rest(d)) {
            lib?.items?.filter { it.path in made }?.let { ops.delete(it) }; reload()
        }
    }

    /* ---------- albums ---------- */

    fun newAlbum(name: String): String? {
        val bad = name.any { it in "/\\:*?\"<>|" } || name.startsWith(".")
        val dir = if (bad) null else ops.newAlbum(name)
        if (dir == null) { say("That name can’t be used for a folder"); return null }
        if (album(dir).isEmpty() && dir !in prefs.made) change { it.withNew(dir) }
        return dir
    }

    /** Folders that belong to the phone or another app, which would only make them again under the old name. */
    fun fixed(some: String): Boolean = mates(some).any(::stays)
    private fun stays(dir: String): Boolean {
        val root = Environment.getExternalStorageDirectory().path
        return !dir.startsWith("$root/") || dir.contains("/Android/") || dir == "$root/DCIM/Camera" || dir.endsWith("/Screenshots") || dir.count { it == '/' } <= root.count { it == '/' } + 1
    }

    fun rename(e: Entry, name: String) {
        if (e.group != null) {
            val old = prefs
            change { p -> p.copy(order = p.order.map { if (it.group == e.group) it.copy(name = name) else it }) }
            return say("Renamed") { change { old } }
        }
        val dir = e.album!!
        if (name.any { it in "/\\:*?\"<>|" } || name.startsWith(".")) return say("That name can’t be used for a folder")
        val dirs = mates(dir)
        if (dirs.size > 1) return run("Renaming", dirs.size) { p ->
            // several folders shown as one: all of them get the name, or keep theirs if it is taken
            val done = ArrayList<Pair<String, String>>()
            for ((i, d) in dirs.withIndex()) {
                if (!p(i)) break
                val to = ops.renameAlbum(d, name, lib?.albums?.get(d).orEmpty()) ?: continue
                renamed(d, to)
                pages.forEach { if (it is Page.Album && it.dir == d) it.dir = to }
                done += d to to
            }
            if (done.isEmpty()) return@run say("There is already an album with that name")
            reload()
            say("Renamed") {
                for ((from, to) in done) ops.renameAlbum(to, from.substringAfterLast('/'), lib?.albums?.get(to).orEmpty())?.let { back -> renamed(to, back) }
                reload()
            }
        }
        run("Renaming", 1) {
            val items = album(dir)
            val to = ops.renameAlbum(dir, name, items) ?: return@run say("There is already an album with that name")
            renamed(dir, to)
            patch { i -> if (i.dir == dir) i.copy(dir = to, path = "$to/${i.name}") else i }
            pages.forEach { if (it is Page.Album && it.dir == dir) it.dir = to }
            say("Renamed") {
                ops.renameAlbum(to, dir.substringAfterLast('/'), album(to))?.let { back -> renamed(to, back) }
                reload()
            }
        }
    }

    fun lock(some: Collection<String>, on: Boolean) {
        val dirs = mates(some)
        val old = prefs
        change { it.copy(locked = if (on) it.locked + dirs else it.locked - dirs.toSet()) }
        if (on) change { p -> p.uncovered(some.flatMap(::album).mapTo(HashSet()) { it.id }, dirs) }
        learn()
        if (on) say(if (some.size == 1) "Album locked" else "${count(some.size, "album")} locked") { change { it.copy(locked = it.locked - dirs.toSet(), covers = old.covers, cuts = old.cuts) } }
        else say("Unlocked") { change { it.copy(locked = it.locked + dirs) } }
    }

    fun trashAlbums(some: List<String>) = run("Moving to Trash", some.sumOf { album(it).size }) { p ->
        val before = prefs
        val dirs = mates(some)
        val d = ops.trash(some.flatMap { album(it) }.distinct(), true, p)
        val gone = ids(d)
        patch { if (it.id in gone) null else it }
        dirs.filter { it in prefs.made }.forEach { File(it).delete() }
        change { it.copy(made = it.made - dirs.toSet()) }
        say("Moved to Trash" + rest(d)) {
            before.made.filter { it in dirs }.forEach { File(it).mkdirs() }
            change { it.copy(made = before.made) }
            ops.trash(d.ok.map { it.first }, false); reload()
        }
    }

    /* ---------- Private ---------- */

    /** Opens Private, after the PIN or the phone's lock. */
    fun enter() {
        if (vaultBroken) return open(Page.Private(this))
        if (!vaultOpen) { scope.launch { snapshotFlow { vaultOpen || vaultBroken }.first { it }; enter() }; return }
        if (pages.any { !it.going && it.vault }) return
        if (secret.pin != null) open(Page.Lock(Page.Lock.OPEN))
        else if (secure()) ask?.invoke("Private") { open(Page.Private(this)) }
    }

    /** True when the PIN is right. Wrong ones are counted, see [com.surge.gallery.data.Secret.missed]. */
    suspend fun tryPin(digits: String): Boolean {
        val s = secret
        val p = s.pin ?: return true
        if (s.waits(System.currentTimeMillis()) > 0) return false
        val ok = withContext(Dispatchers.Default) { p.fits(digits) }
        keep { if (ok) it.copy(wrong = 0, until = 0) else it.missed(System.currentTimeMillis()) }
        return ok
    }

    /** A new PIN, or null to go back to the phone's lock. */
    suspend fun setPin(digits: String?) {
        val p = digits?.let { withContext(Dispatchers.Default) { com.surge.gallery.data.Pin.of(it) } }
        keep { it.copy(pin = p, wrong = 0, until = 0) }
    }

    /** A new album in Private. It gets a folder in Pictures when it leaves. */
    private fun newSecret(name: String): String? {
        if (name.any { it in "/\\:*?\"<>|" } || name.startsWith(".")) { say("That name can’t be used for a folder"); return null }
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES).path + "/" + name
        if (dir in inside || dir in secret.shelf.made) { say("There is already an album with that name"); return null }
        safe.arrange(safe.entries)
        safe.change { it.withNew(dir) }
        return dir
    }

    private fun renameSecret(e: Entry, name: String) {
        val old = secret.shelf
        if (e.group != null) {
            safe.change { p -> p.copy(order = p.order.map { if (it.group == e.group) it.copy(name = name) else it }) }
            return say("Renamed") { safe.change { old } }
        }
        val dir = e.album!!
        val to = dir.substringBeforeLast('/') + "/" + name
        if (name.any { it in "/\\:*?\"<>|" } || name.startsWith(".")) return say("That name can’t be used for a folder")
        if (to in inside || to in old.made) return say("There is already an album with that name")
        fun go(a: String, b: String, then: () -> Unit) = run("Renaming", 1) {
            withContext(Dispatchers.IO) { vault.move(inside[a].orEmpty(), b) }
            // the photos and the order change together, or the page of the album would be empty for a moment
            safe.change { it.renamed(a, b) }
            hidden = vault.items()
            pages.forEach { if (it is Page.Album && it.vault && it.dir == a) it.dir = b }
            then()
        }
        go(dir, to) { say("Renamed") { go(to, dir) {} } }
    }

    /** To another album in Private, or a second copy into it. */
    fun shelve(items: List<Item>, dir: String, copy: Boolean) = run(if (copy) "Copying" else "Moving", items.size) { p ->
        val before = items.groupBy { it.dir }
        var bad = 0
        val had = hidden.mapTo(HashSet()) { it.id }
        withContext(Dispatchers.IO) {
            if (copy) for ((i, it) in items.withIndex()) { if (!p(i)) break; try { vault.copy(it, dir) } catch (e: Exception) { bad++ } }
            else vault.move(items, dir)
        }
        safe.change { it.withAll(listOf(dir)).copy(made = it.made - dir) }
        hidden = vault.items()
        val made = hidden.filter { it.id !in had }
        say("${count(items.size - bad, "item")} ${if (copy) "copied" else "moved"} to ${albumName(dir)}" + if (bad > 0) ". ${count(bad, "item")} couldn’t be copied" else "") {
            withContext(Dispatchers.IO) { if (copy) made.forEach { vault.delete(it) } else before.forEach { (d, l) -> vault.move(l, d) } }
            hidden = vault.items()
        }
    }

    /** Whole albums leave Private. An empty one becomes a folder in Pictures all the same. */
    fun release(dirs: List<String>) {
        val items = dirs.flatMap { inside[it].orEmpty() }
        val empty = dirs.filter { inside[it].isNullOrEmpty() }
        for (d in empty) if (File(d).run { isDirectory || mkdirs() }) change { it.withNew(d) }
        val drop = { safe.change { it.without(dirs) } }
        if (items.isEmpty()) { drop(); return say("Back in Albums") }
        unhide(items, drop)
    }

    /** Deletes whole albums in Private, for good. */
    fun dropSecret(dirs: List<String>) {
        val items = dirs.flatMap { inside[it].orEmpty() }
        val gone = { safe.change { it.without(dirs) } }
        if (items.isEmpty()) { gone(); say("Deleted") } else deletePrivate(items, gone)
    }

    /** Encrypts these and removes the originals. [into] is the album in Private they go to, or the one of the same name. */
    fun hide(items: List<Item>, into: String? = null) {
        if (vaultBroken) return say("Private can’t be opened on this phone, so nothing was moved")
        if (!vaultOpen) return say("One moment, Private is still opening")
        val need = items.maxOfOrNull { it.size } ?: 0
        if (app.filesDir.usableSpace < need + 200_000_000) return say("Not enough free space to encrypt these files")
        run("Encrypting", items.size) { p ->
            var bad = 0
            val gone = HashSet<Long>()
            withContext(Dispatchers.IO) {
                for ((i, it) in items.withIndex()) {
                    if (!p(i)) break
                    try { vault.add(it, thumbs.forVault(it), into ?: it.dir, ops::remove); thumbs.forget(it); views.forget(it); gone += it.id } catch (e: Exception) { bad++ }
                }
            }
            safe.change { p -> val to = if (into != null) listOf(into) else items.map { it.dir }.distinct(); p.withAll(to).copy(made = p.made - to.toSet()) }
            hidden = vault.items()
            val was = prefs.cuts.values
            change { it.uncovered(gone) }
            (was - prefs.cuts.values.toSet()).forEach { File(coverDir, it).delete() }
            patch { if (it.id in gone) null else it }
            people.forget(gone)
            say((if (into != null) "Moved to ${albumName(into)}" else "Moved to Private. Find it under More.") + if (bad > 0) " ${count(bad, "item")} stayed where they were" else "")
        }
    }

    fun unhide(items: List<Item>, then: () -> Unit = {}) = run("Decrypting", items.size) { p ->
        var bad = 0
        val back = ArrayList<Pair<Item, String>>()
        withContext(Dispatchers.IO) {
            for ((i, it) in items.withIndex()) {
                if (!p(i)) break
                try { back += it to vault.takeOut(it) } catch (e: Exception) { bad++ }
            }
        }
        ops.settle(back.map { it.second }, back)
        hidden = vault.items()
        then()
        say("Back in Albums" + if (bad > 0) ". ${count(bad, "item")} stayed in Private" else "")
    }

    fun deletePrivate(items: List<Item>, then: () -> Unit = {}) = run("Deleting", items.size) { _ ->
        withContext(Dispatchers.IO) { items.forEach { vault.delete(it) } }
        hidden = vault.items()
        then()
        say("Deleted")
    }

    /** A name for a file that is free and allowed, or the reason why not. */
    fun badName(it: Item, name: String): String? {
        val f = File(it.path)
        val to = File(f.parentFile, name + if (f.extension.isEmpty()) "" else "." + f.extension)
        return when {
            it.vault != null && name.isNotBlank() && inside[it.dir].orEmpty().any { o -> o.id != it.id && o.name.equals(to.name, true) } -> "There is already a file with that name"
            name.isBlank() || name.any { c -> c in "/\\:*?\"<>|" } || name.startsWith(".") -> "That name can’t be used"
            it.vault == null && to.exists() && !to.name.equals(f.name, true) -> "There is already a file with that name"
            else -> null
        }
    }

    /**
     * Saves what was changed in "Edit details". What is null stays as it is; [noPlace] takes the location out.
     * Date and place are written into the photo itself, through a checked copy, so every other app sees them too.
     */
    fun edit(it: Item, name: String? = null, date: Long? = null, place: DoubleArray? = null, noPlace: Boolean = false) = run("Saving", 1) { _ ->
        if (name != null) badName(it, name)?.let { why -> return@run say(why) }
        if (it.vault != null) { editSecret(it, name, date, place, noPlace); return@run say("Saved") }
        val f = File(it.path)
        val to = if (name == null) f else File(f.parentFile, name + if (f.extension.isEmpty()) "" else "." + f.extension)
        withContext(Dispatchers.IO) {
            if (date != null || place != null || noPlace) {
                val time = f.lastModified()
                val size = f.length()
                when {
                    it.video -> Mp4.edit(f, date, place, noPlace)
                    Meta.canStrip(it.mime) -> rewrite(it) { part -> Meta.edit(part, date, place, noPlace) }
                    date == null || place != null || noPlace -> error("this kind of file can’t hold it")
                }
                // where the file can't hold a date, its own one counts. A second more makes the phone read the file again
                f.setLastModified(if (date != null && Meta.byFile(it)) date else if (f.length() == size) time + 1000 else time)
            }
            if (to != f && !f.renameTo(to)) error("the name can’t be changed")
        }
        val now = lib?.byId?.get(it.id) ?: it
        ops.settle(listOf(f.path, to.path).distinct(), listOf(now to to.path))
        if (place != null || noPlace) info.setPlace(it.id, place)
        reload()
        say(if (name != null && date == null && place == null && !noPlace) "Renamed" else if (noPlace && name == null && date == null) "Location removed" else if (place != null && name == null && date == null) "Location saved" else "Saved")
    }

    /** The same for a photo in Private. It is decrypted into Gallery's own storage for that, and only for as long as it takes. */
    private suspend fun editSecret(it: Item, name: String?, date: Long?, place: DoubleArray?, noPlace: Boolean) = withContext(Dispatchers.IO) {
        if (name != null) vault.rename(it, name + it.name.substringAfterLast('.', "").let { x -> if (x.isEmpty()) "" else ".$x" })
        if (date != null || place != null || noPlace) {
            val was = File(app.cacheDir, "strip-a${it.id}")
            val part = File(app.cacheDir, "strip-b${it.id}")
            try {
                vault.open(it).use { i -> was.outputStream().use { o -> i.copyTo(o, 1 shl 18) } }
                was.copyTo(part, true)
                when {
                    it.video -> Mp4.edit(part, date, place, noPlace)
                    Meta.canStrip(it.mime) -> { Meta.edit(part, date, place, noPlace); if (!Meta.sameImage(was, part)) error("the photo would have changed") }
                    date == null || place != null || noPlace -> error("this kind of file can’t hold it")
                }
                val d = date ?: it.date
                vault.replace(it, part, d, Library.dayOf(d, java.time.ZoneId.systemDefault()))
            } finally { was.delete(); part.delete() }
        }
        withContext(Dispatchers.Main) { hidden = vault.items() }
    }

    /** Changes a photo through a copy. The old one is kept until the new one is complete, see [mend]. */
    private fun rewrite(it: Item, change: (File) -> Unit) {
        val f = File(it.path)
        val part = File(app.cacheDir, "strip-${it.id}")
        val safe = File(app.filesDir, "keep-${it.id}")
        val note = File(app.filesDir, "keep-${it.id}.path")
        try {
            f.copyTo(part, true)
            change(part)
            if (!Meta.sameImage(f, part)) error("the photo would have changed")
            // written into the same file, so albums and hearts stay; the old one is kept until that is done
            FileOps.pour(f, safe)
            note.outputStream().use { o -> o.write(f.path.encodeToByteArray()); o.fd.sync() }
            val bad = runCatching { FileOps.pour(part, f) }.exceptionOrNull()
            if (bad != null) FileOps.pour(safe, f)
            note.delete()
            safe.delete()
            if (bad != null) throw bad
        } finally { part.delete() }
    }

    /** If Gallery was stopped while writing into a photo, the kept original goes back. */
    private fun mend() = app.filesDir.listFiles { f -> f.name.startsWith("keep-") }.orEmpty().forEach { f ->
        if (f.name.endsWith(".path")) {
            val safe = File(f.path.removeSuffix(".path"))
            val to = File(f.readText())
            if (safe.exists() && to.exists()) FileOps.pour(safe, to)
            safe.delete()
            f.delete()
        } else if (!File(f.path + ".path").exists()) f.delete()
    }

    /* ---------- sharing ---------- */

    /** Opens the phone's share menu. Without the place, the others get a copy that doesn't hold it. */
    fun share(ctx: Context, items: List<Item>, noPlace: Boolean = prefs.shareNoPlace) = run("Preparing", items.size) { p ->
        val uris = withContext(Dispatchers.IO) {
            items.mapIndexed { i, it -> if (p(i)) shareUri(it, noPlace) else null }.filterNotNull()
        }
        if (uris.size < items.size) return@run
        val kind = when { items.all { it.video } -> "video/*"; items.none { it.video } -> if (items.size == 1) items[0].mime else "image/*"; else -> "*/*" }
        val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        send.type = kind
        send.clipData = android.content.ClipData.newRawUri(null, uris[0]).also { c -> uris.drop(1).forEach { c.addItem(android.content.ClipData.Item(it)) } }
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(send, null))
    }

    internal fun shareUri(it: Item, noPlace: Boolean): Uri {
        val copy = it.vault != null || (noPlace && Meta.canStrip(it.mime)) || it.id == 0L
        if (!copy) return if (noPlace) MediaStore.getRedactedUri(app.contentResolver, it.uri) ?: it.uri else it.uri
        val dir = File(app.cacheDir, "share/${it.id}").apply { mkdirs() }
        val f = File(dir, it.name)
        if (it.vault != null) vault.open(it).use { i -> f.outputStream().use { o -> i.copyTo(o, 1 shl 18) } }
        else File(it.path).copyTo(f, true)
        if (noPlace && Meta.canStrip(it.mime)) Meta.strip(f)
        return FileProvider.getUriForFile(app, "${app.packageName}.files", f)
    }

    /* ---------- moving around ---------- */

    fun open(p: Page) {
        p.over = viewer != null
        viewer?.stop()
        pages += p
    }

    /** Closes what is on top; false when there is nothing left to close. */
    fun back(): Boolean {
        // a page over an open photo comes first, with whatever is being picked on it
        val over = pages.lastOrNull { !it.going }?.over == true
        when {
            menu != null -> menu = null
            sheet != null -> sheet = null
            over && sel != null -> sel = null
            over && choosing != null -> choosing?.picked = null
            pages.lastOrNull { !it.going }?.over == true -> pages.last { !it.going }.leave()
            viewer != null -> viewer?.back()
            sel != null -> sel = null
            choosing != null -> choosing?.picked = null
            pages.any { !it.going } -> pages.last { !it.going }.leave()
            tab != home -> tab = home
            else -> return false
        }
        return true
    }

    /** The page with everybody while some of them are being picked. */
    val choosing get() = (pages.lastOrNull { !it.going } as? Page.Everybody)?.takeIf { it.picked != null }

    val canGoBack get() = menu != null || sheet != null || viewer != null || sel != null || pages.any { !it.going } || tab != home

    /** True when the phone has a screen lock; without one there is nothing to lock with. */
    fun secure(): Boolean {
        val ok = app.getSystemService(android.app.KeyguardManager::class.java).isDeviceSecure
        if (!ok) say("Set a screen lock in your phone’s settings first")
        return ok
    }

    /** The same, but a PIN of Private's own is enough as well. */
    fun guarded() = secret.pin != null || secure()

    private var left = 0L

    fun onLeave() { left = SystemClock.elapsedRealtime(); thumbs.awake = false; viewer?.play?.away(true); nextHint() }

    /** Coming back after a while: the lock is on again, and secret pages are closed. */
    fun onReturn() {
        thumbs.awake = true
        viewer?.play?.away(false)
        phonebook++
        if (watching) updates.onShown()
        if (watching) scope.launch {
            Daily.plan(app, cloud)
            Rolls.plan(app, cloud)
            if (roll.going == null) { roll.waits = Rolls.waiting(app); roll.any = Rolls.any(app) }
            Rolls.seen(app)
            if (cloud.late()) try { cloud.quietly() } catch (e: CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("Cloud", "no backup", e) }
        }
        if (left == 0L || SystemClock.elapsedRealtime() - left < 30_000) return
        if (prefs.appLock) locked = true
        val at = pages.indexOfFirst { it.secret }
        if (at >= 0) {
            viewer = null; sel = null; sheet = null
            while (pages.size > at) pages.removeAt(pages.lastIndex)
            thumbs.dropPrivate()
        }
    }

    /** Something is on screen that shouldn't be seen in the list of open apps. */
    val veiled get() = pages.any { it.secret }
    /** Private is open, so nothing may take a picture of the screen. */
    val private_ get() = pages.any { it.vault }
}
