package com.surge.gallery.image

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Bitmap
import android.location.Address
import android.location.Geocoder
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.surge.gallery.Hands
import com.surge.gallery.data.Item
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A town and where it is. [name] is "Kandy|LK", [line] the whole address if there is one. */
class Spot(val name: String, val lat: Double, val lon: Double, val line: String? = null)

/** Names towns without the internet, from GeoNames' list of places. */
class Cities(bytes: ByteArray) {
    private val b = ByteBuffer.wrap(bytes)
    private val n = b.int
    private val countries: List<String>
    private val geo: Int
    private val pop: Int
    private val cc: Int
    private val name = IntArray(n)
    private val data = bytes

    init {
        val c = b.short.toInt()
        countries = List(c) { String(bytes, 6 + it * 2, 2) }
        geo = 6 + c * 2
        pop = geo + n * 4
        cc = pop + n
        var p = cc + n
        for (i in 0 until n) { name[i] = p; p += 1 + (bytes[p].toInt() and 255) }
    }

    private fun lat(i: Int) = b.getShort(geo + i * 4) / 100.0

    /** "Kandy|LK" for the town that names this spot best: near, and well known. */
    fun find(la: Double, lo: Double): String? {
        var a = 0
        var z = n
        while (a < z) { val m = (a + z) ushr 1; if (lat(m) < la - .5) a = m + 1 else z = m }
        val k = cos(la * PI / 180) * 111.2
        var best = -1
        var score = Double.MAX_VALUE
        while (a < n && lat(a) <= la + .5) {
            var dx = abs(b.getShort(geo + a * 4 + 2) / 100.0 - lo)
            if (dx > 180) dx = 360 - dx
            dx *= k
            if (dx < 55) {
                val dy = (lat(a) - la) * 111.2
                val d = sqrt(dx * dx + dy * dy)
                val s = (d + 1) / 10.0.pow((data[pop + a].toInt() and 255) / 30.0 * .2).coerceAtLeast(3.0)
                if (d < 55 && s < score) { score = s; best = a }
            }
            a++
        }
        if (best < 0) return null
        val at = name[best]
        return String(data, at + 1, data[at].toInt() and 255) + "|" + countries[data[cc + best].toInt() and 255]
    }

    private fun nameAt(i: Int) = String(data, name[i] + 1, data[name[i]].toInt() and 255)
    private fun code(i: Int) = countries[data[cc + i].toInt() and 255]

    /** Towns whose name starts with what was typed, the best known first. "Paris, Fr" and "paris france" ask for the country as well. */
    fun search(words: String, max: Int = 30): List<Spot> {
        val w = plain(words.trim())
        if (w.isEmpty()) return emptyList()
        val comma = w.indexOf(',')
        if (comma > 0) return look(w.substring(0, comma).trim(), w.substring(comma + 1).trim(), max)
        val all = look(w, "", max)
        val cut = w.lastIndexOf(' ')
        return if (all.isEmpty() && cut > 0) look(w.substring(0, cut).trim(), w.substring(cut + 1), max) else all
    }

    private fun look(town: String, land: String, max: Int): List<Spot> {
        val lands = BooleanArray(countries.size) { land.isEmpty() || countries[it].equals(land, true) || plain(country("|" + countries[it])).startsWith(land) }
        val want = town.encodeToByteArray()
        val hits = ArrayList<Pair<Int, Int>>()
        for (i in 0 until n) {
            if (!lands[data[cc + i].toInt() and 255]) continue
            var p = name[i] + 1
            val end = p + (data[name[i]].toInt() and 255)
            var same = 0
            while (p < end && same < want.size) {
                val c = data[p].toInt()
                if (c >= 0) {
                    if ((if (c in 65..90) c + 32 else c) != want[same].toInt()) break
                    same++; p++
                } else {
                    // a letter with an accent counts as the plain one
                    val more = if (c and 0xE0 == 0xC0) 1 else if (c and 0xF0 == 0xE0) 2 else 3
                    var letter = c and (0x3F shr more)
                    for (k in 1..more) letter = letter shl 6 or (data[p + k].toInt() and 0x3F)
                    val f = simple.getOrPut(letter) { plain(String(Character.toChars(letter))).encodeToByteArray() }
                    var k = 0
                    while (k < f.size && same < want.size && f[k] == want[same]) { k++; same++ }
                    if (k < f.size && same < want.size) break
                    p += 1 + more
                }
            }
            if (same == want.size) hits += i to (data[pop + i].toInt() and 255) + if (p == end) 45 else 0
        }
        return hits.sortedByDescending { it.second }.take(max).map { (i, _) -> Spot(nameAt(i) + "|" + code(i), lat(i), b.getShort(geo + i * 4 + 2) / 100.0) }
    }

    companion object {
        fun plain(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(marks, "").lowercase(Locale.ROOT)
        private val marks = Regex("\\p{Mn}+")
        private val simple = ConcurrentHashMap<Int, ByteArray>()

        fun town(place: String) = place.substringBefore('|')
        private val names = ConcurrentHashMap<String, String>()
        fun country(place: String): String = names.getOrPut(place.substringAfter('|')) { Locale("", place.substringAfter('|')).displayCountry }
        fun full(place: String) = listOf(town(place), country(place)).filter { it.isNotEmpty() }.joinToString(", ")
    }
}

/** Sets of shots that look alike, best first. */
class Similar(val sets: List<List<Item>>) { val extra = sets.sumOf { it.size - 1 } }

/** Learns about the photos in the background, once per photo, and remembers it. */
class Info(private val ctx: Context, private val thumbs: Thumbs) : SQLiteOpenHelper(ctx, "info.db", null, 4) {
    private class Look(val mod: Long, val hash: Long, val sharp: Float)

    private val places = ConcurrentHashMap<Long, String>()
    private val seen = ConcurrentHashMap<Long, Long>()
    private val looks = ConcurrentHashMap<Long, Look>()
    private val spots = ConcurrentHashMap<Long, DoubleArray>()
    /** What the files say about the kind of the photo, only where they do. */
    private val kinds = ConcurrentHashMap<Long, Int>()
    /** Town names that came from the phone's map service, one for each square of about a kilometer. Empty: it knows none there. */
    private val cells = ConcurrentHashMap<Long, String>()
    /** False when the user doesn't want anything from the internet. */
    @Volatile var online = { true }
    private var quiet = 0L
    private val coder by lazy { if (Geocoder.isPresent()) Geocoder(ctx, Locale.getDefault()) else null }
    @Volatile private var ready = false
    private val gate = Mutex()
    private var job: Job? = null
    private val cities by lazy { Cities(ctx.assets.open("cities.bin").use { it.readBytes() }) }

    /** Goes up when more places are known. */
    var rev by mutableIntStateOf(0)
        private set
    /** What was learned earlier is read again. Before that nobody can say that there are no places. */
    var known by mutableStateOf(false)
        private set
    var similar by mutableStateOf<Similar?>(null)
    /** How many similar shots there were the last time; looking again takes a moment. */
    private var before by mutableStateOf<Int?>(null)
    val spare: Int? get() = similar?.extra ?: before
    private val notes by lazy { ctx.getSharedPreferences("info", Context.MODE_PRIVATE) }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE place(id INTEGER PRIMARY KEY, mod INTEGER, name TEXT, lat REAL, lon REAL, kind INTEGER)")
        db.execSQL("CREATE TABLE cell(k INTEGER PRIMARY KEY, name TEXT)")
        db.execSQL("CREATE TABLE look(id INTEGER PRIMARY KEY, mod INTEGER, hash INTEGER, sharp REAL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, a: Int, b: Int) {
        // the small pictures became sharper with 1.0.1, so the old numbers can't be compared with new ones
        if (a < 2) db.execSQL("DELETE FROM look")
        // the map needs the exact spots; the names stay until the photos were read again
        if (a < 3) {
            db.execSQL("ALTER TABLE place ADD COLUMN lat REAL")
            db.execSQL("ALTER TABLE place ADD COLUMN lon REAL")
            db.execSQL("UPDATE place SET mod=-1 WHERE name IS NOT NULL")
            db.execSQL("CREATE TABLE cell(k INTEGER PRIMARY KEY, name TEXT)")
        }
        // selfies, portraits and panoramas are looked for since 1.0.7
        if (a < 4) {
            db.execSQL("ALTER TABLE place ADD COLUMN kind INTEGER")
            db.execSQL("UPDATE place SET mod=-1")
        }
    }

    /** "Kandy|LK", or null when the photo doesn't say or wasn't read yet. */
    fun place(id: Long): String? = places[id]

    /** Where a photo was taken: latitude and longitude. */
    fun at(id: Long): DoubleArray? = spots[id]

    /** The sum of [Kinds] of a photo, as far as it is known. */
    fun kinds(it: Item): Int {
        if (it.video) return 0
        val k = kinds[it.id] ?: 0
        // next to its better version the untouched picture would only show up twice
        return if (Kinds.original(it.name)) k and Kinds.SELFIE else k or Kinds.byName(it.name)
    }

    /** Whether this photo's file has been read; one from another app or in Private never is. */
    fun knows(id: Long) = (seen[id] ?: -1) >= 0

    /** The place of this photo was changed or taken out: shown at once, before [learn] reads the file again. */
    suspend fun setPlace(id: Long, at: DoubleArray?) {
        val name = withContext(Dispatchers.IO) {
            at?.let { name(it[0], it[1]) }.also { writableDatabase.execSQL("UPDATE place SET name=?, lat=?, lon=? WHERE id=?", arrayOf<Any?>(it, at?.get(0), at?.get(1), id)) }
        }
        if (name != null) places[id] = name else places.remove(id)
        if (at != null) spots[id] = at else spots.remove(id)
        withContext(Dispatchers.Main) { rev++ }
    }

    /** "Kandy|LK" for a spot, and spots for what someone types. Reads the list of towns the first time, so not for the main thread. */
    fun name(lat: Double, lon: Double) = cells[cell(lat, lon)]?.ifEmpty { null } ?: cities.find(lat, lon)
    fun search(words: String) = cities.search(words)

    private fun cell(lat: Double, lon: Double) = floor(lat * 100).toLong() * 100_000 + floor(lon * 100).toLong()
    private fun Address.town(): String? = (locality ?: subLocality ?: subAdminArea ?: adminArea)?.let { it.replace('|', ' ') + "|" + countryCode.orEmpty() }
    private fun Address.line(): String? = runCatching { getAddressLine(0) }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun note(k: Long, name: String?) {
        cells[k] = name.orEmpty()
        writableDatabase.execSQL("INSERT OR REPLACE INTO cell VALUES(?,?)", arrayOf<Any?>(k, name.orEmpty()))
    }

    /** The town and the address of a spot, from the phone's map service, else the town from the built-in list. */
    @Suppress("DEPRECATION")
    suspend fun address(lat: Double, lon: Double): Spot = withContext(Dispatchers.IO) {
        val a = if (online()) runCatching { coder?.getFromLocation(lat, lon, 1)?.firstOrNull() }.getOrNull() else null
        a?.town()?.let { note(cell(lat, lon), it) }
        Spot(a?.town() ?: name(lat, lon) ?: "|", lat, lon, a?.line())
    }

    /** Spots for what someone typed: numbers, a map link, a plus code ([near] says where a short one is meant), a town or an address. */
    @Suppress("DEPRECATION")
    suspend fun find(text: String, near: DoubleArray?): List<Spot> = withContext(Dispatchers.IO) {
        val q = text.trim()
        if (q.isEmpty()) return@withContext emptyList()
        Coordinates.parse(q)?.let { return@withContext listOf(Spot(name(it[0], it[1]) ?: "|", it[0], it[1], Coordinates.text(it[0], it[1]))) }
        fun ask(s: String, n: Int) = if (online() && s.length > 2) runCatching { coder?.getFromLocationName(s, n) }.getOrNull().orEmpty().filter { it.hasLatitude() && it.hasLongitude() } else emptyList()
        Plus.split(q)?.let { (code, town) ->
            val c = if (Plus.full(code)) Plus.decode(code) else {
                val from = if (town.isEmpty()) near else search(town).firstOrNull()?.let { doubleArrayOf(it.lat, it.lon) } ?: ask(town, 1).firstOrNull()?.let { doubleArrayOf(it.latitude, it.longitude) }
                Plus.near(code, from?.get(0) ?: return@withContext emptyList(), from[1])
            }
            return@withContext listOf(Spot(name(c.lat, c.lon) ?: "|", c.lat, c.lon, code))
        }
        val towns = search(q).take(8)
        val more = ask(q, 5).map { a -> Spot(a.town() ?: "|", a.latitude, a.longitude, a.line()) }
        // the service finds streets and sights as well; a town that both know is shown once
        fun same(a: Spot, b: Spot) = Cities.town(a.name) == Cities.town(b.name) && abs(a.lat - b.lat) < .1 && abs(a.lon - b.lon) < .1
        if (towns.isEmpty()) more else towns + more.filter { m -> towns.none { same(it, m) } }
    }

    fun learn(scope: CoroutineScope, all: List<Item>, shown: List<Item>) {
        job?.cancel()
        job = scope.launch(Dispatchers.IO) {
            wake()
            findPlaces(all)
            // the names from the built-in list are there already, so this may take its time
            launch { askTowns(shown) }
            findSimilar(shown)
        }
    }

    /** Reads what was learned earlier. This can start before the photos are there. */
    suspend fun wake() = withContext(Dispatchers.IO) { gate.withLock { if (!ready) restore() } }

    /** Nearly all of these were looked at already, so what isn't known about them isn't there. */
    fun sure(l: List<Item>) = known && l.count { seen[it.id] != it.modified } < 40

    private suspend fun restore() {
        readableDatabase.rawQuery("SELECT k,name FROM cell", null).use { while (it.moveToNext()) cells[it.getLong(0)] = it.getString(1) }
        readableDatabase.rawQuery("SELECT id,mod,name,lat,lon,kind FROM place", null).use {
            while (it.moveToNext()) {
                val id = it.getLong(0)
                seen[id] = it.getLong(1)
                it.getString(2)?.let { n -> places[id] = n }
                if (!it.isNull(3)) spots[id] = doubleArrayOf(it.getDouble(3), it.getDouble(4))
                if (it.getInt(5) != 0) kinds[id] = it.getInt(5)
            }
        }
        // the first page waits for the places
        val n = notes.getInt("spare", -1)
        withContext(NonCancellable + Dispatchers.Main) { before = n.takeIf { it >= 0 }; known = true; rev++ }
        readableDatabase.rawQuery("SELECT id,mod,hash,sharp FROM look", null).use {
            while (it.moveToNext()) looks[it.getLong(0)] = Look(it.getLong(1), it.getLong(2), it.getFloat(3))
        }
        ready = true
    }

    private suspend fun findPlaces(all: List<Item>) = coroutineScope {
        val todo = all.filter { seen[it.id] != it.modified }
        for (part in todo.chunked(48)) {
            ensureActive()
            Hands.rest()
            val got = part.chunked(16).map { few ->
                async { few.map { val t = Meta.told(it); Triple(it, t, t.at?.let { p -> name(p[0], p[1]) }) } }
            }.awaitAll().flatten()
            writableDatabase.run {
                beginTransaction()
                try {
                    for ((it, t, name) in got) execSQL("INSERT OR REPLACE INTO place(id,mod,name,lat,lon,kind) VALUES(?,?,?,?,?,?)", arrayOf<Any?>(it.id, it.modified, name, t.at?.get(0), t.at?.get(1), t.kind))
                    setTransactionSuccessful()
                } finally { endTransaction() }
            }
            for ((it, t, name) in got) {
                seen[it.id] = it.modified
                if (name != null) places[it.id] = name else places.remove(it.id)
                if (t.at != null) spots[it.id] = t.at else spots.remove(it.id)
                if (t.kind != 0) kinds[it.id] = t.kind else kinds.remove(it.id)
            }
            if (got.any { it.second.at != null || it.second.kind != 0 }) { Hands.rest(); withContext(Dispatchers.Main) { rev++ } }
        }
        // only now it is certain when there are none
        if (todo.isNotEmpty() && spots.isEmpty()) withContext(Dispatchers.Main) { rev++ }
    }

    /** Asks the phone's map service for the towns of the photos, once for each square kilometer, the newest photos first. */
    @Suppress("DEPRECATION")
    private suspend fun askTowns(shown: List<Item>) {
        val c = coder ?: return
        if (!online() || SystemClock.elapsedRealtime() < quiet) return
        val todo = LinkedHashMap<Long, ArrayList<Long>>()
        for (it in shown) { val p = spots[it.id] ?: continue; val k = cell(p[0], p[1]); if (!cells.containsKey(k)) todo.getOrPut(k) { ArrayList() } += it.id }
        var fresh = false
        var told = SystemClock.elapsedRealtime()
        for ((k, ids) in todo) {
            if (!online()) break
            Hands.rest()
            val p = spots[ids[0]] ?: continue
            // about 100 meters is enough for a town
            val a = try { c.getFromLocation(Math.round(p[0] * 1000) / 1000.0, Math.round(p[1] * 1000) / 1000.0, 1) } catch (e: Exception) { quiet = SystemClock.elapsedRealtime() + 120_000; break }
            currentCoroutineContext().ensureActive()
            val name = a?.firstOrNull()?.town()
            note(k, name)
            if (name != null) {
                for (id in ids) { places[id] = name; writableDatabase.execSQL("UPDATE place SET name=? WHERE id=?", arrayOf<Any?>(name, id)) }
                fresh = true
            }
            if (fresh && SystemClock.elapsedRealtime() - told > 2500) { Hands.rest(); fresh = false; told = SystemClock.elapsedRealtime(); withContext(Dispatchers.Main) { rev++ } }
            delay(150)
        }
        if (fresh) { Hands.rest(); withContext(Dispatchers.Main) { rev++ } }
    }

    private suspend fun findSimilar(shown: List<Item>) {
        // only photos taken moments apart in the same album can be the same shot
        val runs = ArrayList<List<Item>>()
        shown.filter { !it.video && !it.gif }.groupBy { it.dir }.values.forEach { l ->
            var run = ArrayList<Item>()
            for (p in l) {
                if (run.isNotEmpty() && run.last().date - p.date > 30_000) { if (run.size > 1) runs += run; run = ArrayList() }
                run += p
            }
            if (run.size > 1) runs += run
        }
        val sets = ArrayList<List<Item>>()
        for (run in runs) {
            coroutineScope { ensureActive() }
            val l = run.map { Hands.rest(4_000); it to look(it) }
            val left = l.toMutableList()
            while (left.size > 1) {
                val first = left.removeAt(0)
                val same = arrayListOf(first)
                val rest = left.iterator()
                while (rest.hasNext()) {
                    val o = rest.next()
                    if (same.any { s -> s.second != null && o.second != null && far(s.second!!.hash, o.second!!.hash) <= NEAR }) { same += o; rest.remove() }
                }
                if (same.size > 1) sets += same.sortedWith(
                    compareByDescending<Pair<Item, Look?>> { it.first.fav }.thenByDescending { it.first.w.toLong() * it.first.h > 0 && it.second!!.sharp > 0 }
                        .thenByDescending { it.second!!.sharp }
                ).map { it.first }
            }
        }
        sets.sortByDescending { it[0].date }
        Hands.rest()
        val s = Similar(sets)
        notes.edit().putInt("spare", s.extra).apply()
        withContext(Dispatchers.Main) { similar = s }
    }

    private fun look(it: Item): Look? {
        looks[it.id]?.let { l -> if (l.mod == it.modified) return l }
        val b = runCatching { thumbs.soft(it)?.let(::plain) }.getOrNull() ?: return null
        val l = Look(it.modified, hash(b), sharp(b))
        looks[it.id] = l
        writableDatabase.execSQL("INSERT OR REPLACE INTO look VALUES(?,?,?,?)", arrayOf<Any?>(it.id, l.mod, l.hash, l.sharp))
        return l
    }

    companion object {
        /** How many of the 64 comparisons may differ between two shots of the same thing. */
        const val NEAR = 12
        fun far(a: Long, b: Long) = java.lang.Long.bitCount(a xor b)

        private fun gray(p: Int) = ((p shr 16 and 255) * 77 + (p shr 8 and 255) * 150 + (p and 255) * 29) shr 8

        /** One bit per neighbour pair on a 9 by 8 version of the picture: which side is brighter. */
        fun hash(b: Bitmap): Long {
            val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
            val sum = LongArray(72)
            val num = IntArray(72)
            for (y in 0 until b.height) {
                val row = y * 8 / b.height * 9
                for (x in 0 until b.width) { val c = row + x * 9 / b.width; sum[c] += gray(px[y * b.width + x]).toLong(); num[c]++ }
            }
            var h = 0L
            for (y in 0 until 8) for (x in 0 until 8) {
                val i = y * 9 + x
                h = h shl 1 or (if (sum[i] / num[i].coerceAtLeast(1) > sum[i + 1] / num[i + 1].coerceAtLeast(1)) 1L else 0L)
            }
            return h
        }

        /** Higher when edges are crisp. */
        fun sharp(b: Bitmap): Float {
            val w = b.width
            val px = IntArray(w * b.height).also { b.getPixels(it, 0, w, 0, 0, w, b.height) }
            for (i in px.indices) px[i] = gray(px[i])
            var s = 0.0
            var q = 0.0
            var n = 0
            for (y in 1 until b.height - 1) for (x in 1 until w - 1) {
                val i = y * w + x
                val v = (4 * px[i] - px[i - 1] - px[i + 1] - px[i - w] - px[i + w]).toDouble()
                s += v; q += v * v; n++
            }
            return if (n == 0) 0f else (q / n - s / n * (s / n)).toFloat()
        }
    }
}
