package com.surge.gallery.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.surge.gallery.BuildConfig
import com.surge.gallery.Hands
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sinh
import kotlin.math.tan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.snapshotter.MapSnapshotter

/** The flat world of web maps: both ways from 0 to 1, north and west are 0. */
object Flat {
    fun x(lon: Double) = (lon + 180) / 360
    fun y(lat: Double): Double { val r = lat.coerceIn(-85.05, 85.05) * PI / 180; return (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2 }
    fun lon(x: Double) = x * 360 - 180
    fun lat(y: Double) = atan(sinh(PI * (1 - 2 * y))) * 180 / PI
    /** How wide the world is at a zoom, in dp. */
    fun size(zoom: Double) = 512 * 2.0.pow(zoom)
}

/** The colors a map is painted in; [flat] is the calm look, without edges and with fewer names. */
data class Paper(val dark: Boolean, val land: Int, val water: Int, val green: Int, val town: Int, val house: Int, val road: Int, val edge: Int, val main: Int, val line: Int, val text: Int, val soft: Int, val sea: Int, val flat: Boolean = false)

/** A part of the map as a still picture: its middle, zoom, and size in dp. */
data class Shot(val lat: Double, val lon: Double, val zoom: Double, val w: Int, val h: Int, val density: Float, val paper: Paper, val words: Boolean = true)

/** Where the maps come from: OpenStreetMap's data, served by OpenFreeMap, drawn by MapLibre. */
object Maps {
    const val CREDITS = "OpenFreeMap © OpenMapTiles, data from OpenStreetMap"

    /** Stands in the addresses of the map's pieces for its newest edition, see [Atlas]. */
    const val NOW = "now"

    /** Draws instead of the real thing where there is none, for tests. */
    var fake: ((Shot) -> Bitmap)? = null

    private var ready = false

    // The library calls back into its own classes while it loads. Two threads loading it at the same time would wait
    // for each other forever, so whoever comes second waits here, before touching any of its classes.
    private val gate = Any()

    /** Loads what the map is drawn with, before anybody asks for a map. */
    fun warm() { if (fake == null) synchronized(gate) { if (!ready) runCatching { System.loadLibrary("maplibre") } } }

    /** For the main thread, before anything else of the library is used. */
    fun start(ctx: Context) = synchronized(gate) { if (!ready) set(ctx) }

    private fun set(ctx: Context) {
        ready = true
        MapLibre.getInstance(ctx.applicationContext)
        // the library would tell the server the app's name and the phone's; that is nobody's business
        val line = OkHttpClient.Builder()
            // the usual five pieces at a time are far too few for a map
            .dispatcher(Dispatcher().apply { maxRequests = 48; maxRequestsPerHost = 24 })
            .addInterceptor { c -> c.proceed(c.request().newBuilder().header("User-Agent", "MapLibre").build()) }.build()
        HttpRequestUtil.setOkHttpClient(line.newBuilder().addInterceptor(Atlas(ctx.applicationContext, line)).build())
        HttpRequestUtil.setLogEnabled(BuildConfig.DEBUG)
        // what was seen once stays on the phone, up to this size
        runCatching { OfflineManager.getInstance(ctx.applicationContext).setMaximumAmbientCacheSize(300L shl 20, null) }
    }

    // the last small pictures, ready at once
    private val mem = object : LruCache<Shot, Bitmap>(18 shl 20) { override fun sizeOf(key: Shot, value: Bitmap) = value.byteCount }
    fun had(s: Shot): Bitmap? = mem.get(s)
    private fun Bitmap.kept(s: Shot) = also { if (byteCount < 5 shl 20) mem.put(s, this) }

    /** How many pictures that were made before are being read right now. */
    val reading = java.util.concurrent.atomic.AtomicInteger()

    private val some = Semaphore(2)
    private fun dir(ctx: Context) = File(ctx.cacheDir, "maps")
    fun file(ctx: Context, s: Shot) = File(dir(ctx), "n%08x%08x.webp".format(s.copy(paper = s.paper.copy(land = 0)).hashCode(), s.hashCode()))

    /** The still picture, from the phone if it was made before. Null without a connection. With [calm] it is only made in a quiet moment. */
    suspend fun still(ctx: Context, s: Shot, keep: Boolean, load: Boolean, calm: Boolean = false): Bitmap? {
        fake?.let { return if (load) it(s) else null }
        val f = file(ctx, s)
        try {
            reading.incrementAndGet()
            withContext(Dispatchers.IO) { if (f.exists()) BitmapFactory.decodeFile(f.path)?.also { f.setLastModified(System.currentTimeMillis()) } else null }?.let { return it.kept(s) }
        } finally { reading.decrementAndGet() }
        if (!load) return null
        // starting the library takes a moment of the main thread. So never for a map whose size changes the next moment, and one that nobody opened just now can wait until nothing moves
        delay(90)
        if (calm) Hands.rest(6_000)
        val b = some.withPermit { withTimeoutOrNull(25_000) { withContext(Dispatchers.Main) { shoot(ctx, s) } } } ?: return null
        if (keep) withContext(Dispatchers.IO) {
            runCatching {
                f.parentFile!!.mkdirs()
                val part = File(f.path + ".part")
                part.outputStream().use { b.compress(Bitmap.CompressFormat.WEBP_LOSSY, 88, it) }
                part.renameTo(f)
                val all = f.parentFile!!.listFiles().orEmpty()
                if (all.size > 260) all.sortedBy { it.lastModified() }.take(60).forEach { it.delete() }
            }
        }
        return b.kept(s)
    }

    /** A look at the map with north exactly at the top. The library takes what isn't said for -1, and a still picture was turned by that one degree. */
    fun north(lat: Double, lon: Double, zoom: Double): CameraPosition = CameraPosition.Builder().target(LatLng(lat, lon)).zoom(zoom).bearing(0.0).tilt(0.0).build()

    private suspend fun shoot(ctx: Context, s: Shot): Bitmap? = suspendCancellableCoroutine { k ->
        try {
            start(ctx)
            val o = MapSnapshotter.Options(s.w, s.h).withPixelRatio(s.density).withLogo(false).withAttribution(false)
                .withCameraPosition(north(s.lat, s.lon, s.zoom))
                .withStyleBuilder(Style.Builder().fromJson(style(s.paper, s.words)))
            val m = MapSnapshotter(ctx.applicationContext, o)
            k.invokeOnCancellation { android.os.Handler(android.os.Looper.getMainLooper()).post { m.cancel() } }
            m.start({ r -> if (k.isActive) k.resume(r.bitmap) }, { if (k.isActive) k.resume(null) })
        } catch (e: Throwable) { if (e is CancellationException) throw e; if (k.isActive) k.resume(null) }
    }

    private fun Int.hex() = "\"#%06X\"".format(this and 0xFFFFFF)

    /** The whole look of the map. The tiles follow the OpenMapTiles scheme. Without [words] nothing is written on it. */
    fun style(p: Paper, words: Boolean = true): String {
        val layers = ArrayList<String>()
        fun line(vararg stops: Number) = """["interpolate",["exponential",1.5],["zoom"],${stops.joinToString(",")}]"""
        fun add(id: String, type: String, from: String?, filter: String?, paint: String, layout: String? = null, min: Double? = null, max: Double? = null) {
            if (type == "symbol" && !words) return
            layers += buildString {
                append("""{"id":"$id","type":"$type"""")
                if (from != null) append(""","source":"m","source-layer":"$from"""")
                if (filter != null) append(""","filter":$filter""")
                if (min != null) append(""","minzoom":$min""")
                if (max != null) append(""","maxzoom":$max""")
                if (layout != null) append(""","layout":{$layout}""")
                append(""","paint":{$paint}}""")
            }
        }
        fun of(key: String, vararg v: String) = """["match",["get","$key"],[${v.joinToString(",") { "\"$it\"" }}],true,false]"""
        val area = """["==",["geometry-type"],"Polygon"]"""
        val way = """["==",["geometry-type"],"LineString"]"""
        add("land", "background", null, null, """"background-color":${p.land.hex()}""")
        add("town", "fill", "landuse", of("class", "residential", "suburb", "neighbourhood", "commercial", "industrial", "retail"), """"fill-color":${p.town.hex()},"fill-opacity":["interpolate",["linear"],["zoom"],7,0,9,1]""")
        add("cover", "fill", "landcover", of("class", "wood", "grass", "wetland"), """"fill-color":${p.green.hex()},"fill-opacity":["match",["get","class"],"wood",0.85,0.55],"fill-antialias":false""")
        add("sand", "fill", "landcover", of("class", "sand"), """"fill-color":${p.main.hex()},"fill-opacity":0.25""")
        add("park", "fill", "park", null, """"fill-color":${p.green.hex()},"fill-opacity":0.6""")
        add("river", "line", "waterway", null, """"line-color":${p.water.hex()},"line-width":${line(8, .5, 12, 1.4, 16, 5, 20, 16)}""")
        add("water", "fill", "water", """["!=",["get","brunnel"],"tunnel"]""", """"fill-color":${p.water.hex()}""")
        add("runway", "line", "aeroway", """["all",$way,${of("class", "runway", "taxiway")}]""", """"line-color":${p.road.hex()},"line-width":["interpolate",["exponential",1.5],["zoom"],10,["match",["get","class"],"runway",1.5,0.5],16,["match",["get","class"],"runway",26,8]]""", min = 10.0)
        add("house", "fill", "building", null, """"fill-color":${p.house.hex()},"fill-opacity":["interpolate",["linear"],["zoom"],13.5,0,14.5,1],"fill-outline-color":${(if (p.flat) p.house else p.edge).hex()}""", min = 13.5)
        val round = """"line-cap":"round","line-join":"round""""
        val small = of("class", "minor", "service", "track", "minor_construction")
        val middle = of("class", "secondary", "tertiary", "secondary_construction", "tertiary_construction")
        val large = of("class", "primary", "trunk")
        val huge = of("class", "motorway")
        add("path", "line", "transportation", of("class", "path", "pedestrian"), """"line-color":${p.road.hex()},"line-width":${line(14, 1, 18, 4)}""", round, 14.0)
        add("rail", "line", "transportation", of("class", "rail", "transit"), """"line-color":${p.line.hex()},"line-opacity":${if (p.flat) .4 else .7},"line-width":${line(10, .5, 15, 1.4, 20, 4)}${if (p.flat) "" else ""","line-dasharray":[3,2]"""}""", min = 10.0)
        add("ferry", "line", "transportation", of("class", "ferry"), """"line-color":${p.sea.hex()},"line-opacity":${if (p.flat) .3 else .5},"line-dasharray":[4,3],"line-width":1""", min = 8.0)
        if (p.flat) {
            // streets without edges, a little thinner
            add("small", "line", "transportation", small, """"line-color":${p.road.hex()},"line-width":${line(12.5, .4, 14, 1.5, 18, 10, 20, 34)}""", round, 12.5)
            add("middle", "line", "transportation", middle, """"line-color":${p.road.hex()},"line-width":${line(9, .4, 12, 1.8, 16, 7.5, 20, 48)}""", round, 9.0)
            add("large", "line", "transportation", large, """"line-color":${p.main.hex()},"line-opacity":["interpolate",["linear"],["zoom"],6,0.4,10,1],"line-width":${line(6, .6, 12, 2.6, 16, 10, 20, 60)}""", round, 6.0)
            add("huge", "line", "transportation", huge, """"line-color":${p.main.hex()},"line-width":${line(5, .6, 10, 2.2, 14, 5.5, 20, 66)}""", round, 5.0)
        } else {
            add("small0", "line", "transportation", small, """"line-color":${p.edge.hex()},"line-width":${line(13, .8, 14, 2.6, 18, 15, 20, 46)}""", round, 13.0)
            add("middle0", "line", "transportation", middle, """"line-color":${p.edge.hex()},"line-width":${line(9, .8, 12, 3, 16, 11, 20, 66)}""", round, 9.5)
            add("large0", "line", "transportation", large, """"line-color":${p.edge.hex()},"line-width":${line(7, 1.2, 12, 4.4, 16, 14, 20, 74)}""", round, 7.0)
            add("huge0", "line", "transportation", huge, """"line-color":${p.edge.hex()},"line-width":${line(5, 1, 10, 4, 14, 8.5, 20, 84)}""", round, 5.0)
            add("small", "line", "transportation", small, """"line-color":${p.road.hex()},"line-width":${line(13, .4, 14, 1.6, 18, 13, 20, 42)}""", round, 13.0)
            add("middle", "line", "transportation", middle, """"line-color":${p.road.hex()},"line-width":${line(9, .4, 12, 2, 16, 9.5, 20, 62)}""", round, 9.5)
            add("large", "line", "transportation", large, """"line-color":${p.main.hex()},"line-opacity":["interpolate",["linear"],["zoom"],7,0.6,10,1],"line-width":${line(7, .8, 12, 3, 16, 12, 20, 70)}""", round, 7.0)
            add("huge", "line", "transportation", huge, """"line-color":${p.main.hex()},"line-width":${line(5, .7, 10, 2.8, 14, 7, 20, 80)}""", round, 5.0)
        }
        add("state0", "line", "boundary", """["all",["==",["get","admin_level"],4],["!=",["get","maritime"],1]]""", """"line-color":${p.line.hex()},"line-opacity":0.55,"line-dasharray":[3,2],"line-width":1""", min = 4.0)
        add("land0", "line", "boundary", """["all",["==",["get","admin_level"],2],["!=",["get","maritime"],1]]""", """"line-color":${p.line.hex()},"line-width":${line(2, .8, 8, 1.8)}""", round)
        // the name in the letters of the phone's language where there is one
        val name = """"text-field":["coalesce",["get","name:en"],["get","name_en"],["get","name:latin"],["get","name"]]"""
        fun font(f: String) = """"text-font":["Noto Sans $f"]"""
        val halo = """"text-halo-color":${p.land.hex()},"text-halo-width":1.4"""
        fun grow(vararg stops: Number) = """"text-size":["interpolate",["linear"],["zoom"],${stops.joinToString(",")}]"""
        // the calm look sets the names of large and small areas apart by their letters
        val caps = if (p.flat) ""","text-transform":"uppercase","text-letter-spacing":0.12""" else ""
        add("streets", "symbol", "transportation_name", null, """"text-color":${p.soft.hex()},$halo""", """$name,${font("Regular")},${grow(13, 10.5, 18, 14)},"symbol-placement":"line","symbol-spacing":${if (p.flat) 480 else 320}""", if (p.flat) 14.0 else 13.0)
        add("seas", "symbol", "water_name", null, """"text-color":${p.sea.hex()},"text-halo-color":${p.water.hex()},"text-halo-width":1""", """$name,${font("Italic")},${grow(3, 11, 12, 13.5)},"text-max-width":6,"text-letter-spacing":0.06""")
        add("sights", "symbol", "poi", """["all",["has","name"],["<=",["get","rank"],["step",["zoom"],6,16,14,17,40]]]""", """"text-color":${p.soft.hex()},$halo""", """$name,${font("Regular")},"text-size":11,"text-max-width":8""", if (p.flat) 16.0 else 15.0)
        add("parts", "symbol", "place", of("class", "suburb", "quarter", "neighbourhood", "hamlet"), """"text-color":${p.soft.hex()},$halo""", """$name,${font("Regular")},${if (p.flat) grow(11, 9, 15, 11.5) else grow(11, 10.5, 15, 13.5)},"text-max-width":7,"symbol-sort-key":["get","rank"]$caps""", if (p.flat) 12.0 else 11.0)
        add("villages", "symbol", "place", of("class", "village"), """"text-color":${p.text.hex()},$halo""", """$name,${font("Regular")},${grow(9, 10.5, 15, 15)},"text-max-width":7,"symbol-sort-key":["get","rank"]""", 9.0, 16.0)
        add("towns", "symbol", "place", of("class", "town"), """"text-color":${p.text.hex()},$halo""", """$name,${font("Regular")},${grow(6, 11, 14, 17)},"text-max-width":7,"symbol-sort-key":["get","rank"]""", 6.0, 16.0)
        add("states", "symbol", "place", of("class", "state", "province"), """"text-color":${p.soft.hex()},$halo""", """$name,${font("Regular")},"text-size":${if (p.flat) 10 else 11},"text-max-width":8${caps.ifEmpty { ""","text-letter-spacing":0.08""" }}""", 5.0, 8.0)
        add("cities", "symbol", "place", of("class", "city"), """"text-color":${p.text.hex()},$halo""", """$name,${font("Bold")},${if (p.flat) grow(4, 10, 8, 12.5, 13, 18) else grow(4, 10.5, 8, 14, 13, 21)},"text-max-width":7,"symbol-sort-key":["get","rank"]""", 3.5, 15.0)
        add("countries", "symbol", "place", of("class", "country"), """"text-color":${p.text.hex()},$halo""", """$name,${font("Bold")},${if (p.flat) grow(1, 8.5, 5, 13) else grow(1, 9.5, 5, 14.5)},"text-max-width":6.5,"symbol-sort-key":["get","rank"]$caps""", 1.5, 7.0)
        return """{"version":8,"glyphs":"${BuildConfig.TILES}/fonts/{fontstack}/{range}.pbf","sources":{"m":{"type":"vector","tiles":["${BuildConfig.TILES}/$NOW/{z}/{x}/{y}.pbf"],"minzoom":0,"maxzoom":14}},"layers":[${layers.joinToString(",")}]}"""
    }
}

/** Photos on the map, ready to be put together. The first ones are the ones that show. */
class Places(val ids: LongArray, val lat: DoubleArray, val lon: DoubleArray, private val last: Int = 0) {
    val n = ids.size
    val x = DoubleArray(n) { Flat.x(lon[it]) }
    val y = DoubleArray(n) { Flat.y(lat[it]) }
    private val made = HashMap<Int, List<Pin>>()

    /** The pins at a zoom: photos closer together than a pin is wide share one. Half steps, so pins don't jump about all the time. */
    fun pins(zoom: Double): List<Pin> {
        val z = floor(zoom * 2 + .25).toInt().coerceIn(0, 40)
        synchronized(made) { made[z]?.let { return it } }
        val gap = 66 / Flat.size(z / 2.0)
        val grid = HashMap<Long, ArrayList<Pin>>()
        val all = ArrayList<Pin>()
        for (i in 0 until n) {
            val a = floor(x[i] / gap).toLong()
            val b = floor(y[i] / gap).toLong()
            var best: Pin? = null
            var far = Double.MAX_VALUE
            for (p in a - 1..a + 1) for (q in b - 1..b + 1) grid[p shl 32 xor q]?.forEach { c ->
                val dx = x[c.first] - x[i]
                val dy = y[c.first] - y[i]
                val d = dx * dx + dy * dy
                if (d < gap * gap && d < far) { far = d; best = c }
            }
            (best ?: Pin(i).also { grid.getOrPut(a shl 32 xor b) { ArrayList() } += it; all += it }).add(i)
        }
        synchronized(made) { if (made.size > 12) made.clear(); made[z] = all }
        return all
    }

    /** The view to start with: the streets around the spot where the [last] photo was taken. It only takes certain steps, so that one more photo there doesn't mean another map. */
    fun home(): Triple<Double, Double, Double>? {
        if (n == 0) return null
        val step = 16 / Flat.size(NEAR)
        fun snap(v: Double) = (Math.round(v / step) * step).coerceIn(0.0, 1.0)
        // a pin stands above its spot, so the spot goes below the middle
        return Triple(Flat.lat(snap(y[last] - 26 / Flat.size(NEAR))), Flat.lon(snap(x[last])), NEAR)
    }

    private companion object { const val NEAR = 14.0 }
}

/** One or more photos at a spot; [first] is the photo that shows. */
class Pin(val first: Int) {
    private var all = IntArray(4)
    var n = 0; private set
    fun add(i: Int) { if (n == all.size) all = all.copyOf(n * 2); all[n++] = i }
    val list: List<Int> get() = all.take(n)
}
