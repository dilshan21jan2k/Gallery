package com.surge.gallery.image

import android.content.Context
import com.surge.gallery.BuildConfig
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.lang.ref.SoftReference
import java.nio.ByteBuffer
import java.util.zip.GZIPInputStream

/**
 * Stands between the map and the internet. The whole world from far away and the usual letters come with the app, so they are
 * there at once. For everything else it knows the address of the newest edition of the map: that is looked up in the
 * background once a day, and the map never has to wait for it.
 */
class Atlas(private val ctx: Context, private val line: OkHttpClient) : Interceptor {
    private val base = BuildConfig.TILES
    private val file = File(ctx.noBackupFilesDir, "edition")
    private val lock = Any()
    @Volatile private var edition: String? = null
    // when the edition was looked up, in the background and because a piece was missing
    @Volatile private var asked = 0L
    private var missed = 0L

    override fun intercept(chain: Interceptor.Chain): Response {
        val r = chain.request()
        val p = r.url.pathSegments
        if (p[0] == "fonts" && p.size == 3) letters(p[1], p[2])?.let { return own(r, it) }
        if (p[0] != Maps.NOW || p.size != 4) return chain.proceed(r)
        val z = p[1].toIntOrNull(); val x = p[2].toIntOrNull(); val y = p[3].removeSuffix(".pbf").toIntOrNull()
        if (z == null || x == null || y == null) return chain.proceed(r)
        World.piece(ctx, z, x, y)?.let { return own(r, it) }
        fun at(e: String) = r.newBuilder().url(e.replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y")).build()
        val now = newest(null) ?: throw IOException("No edition")
        val a = chain.proceed(at(now))
        if (a.code != 404 && a.code != 410) return a.lasting()
        // an old edition goes away at some time
        val next = newest(now)
        if (next == null || next == now) return a
        a.close()
        return chain.proceed(at(next)).lasting()
    }

    /** Kept for two months; then the map asks whether it has changed. */
    private fun Response.lasting() = if (isSuccessful) newBuilder().removeHeader("Expires").header("Cache-Control", "max-age=5184000").build() else this

    private fun own(r: Request, b: ByteArray) = Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("OK")
        .header("Cache-Control", "max-age=31536000").body(b.toResponseBody("application/x-protobuf".toMediaType())).build()

    private fun letters(font: String, range: String): ByteArray? =
        runCatching { ctx.assets.open("map/${font.removePrefix("Noto Sans ")}-$range").use { it.readBytes() } }.getOrNull()

    /** Where the pieces of the newest edition are (at the very first start: of the one from when the app was made), other than [but] if there is one already. */
    private fun newest(but: String?): String? {
        val now = System.currentTimeMillis()
        val e = edition ?: synchronized(lock) {
            edition ?: (runCatching { file.readText() }.getOrNull() ?: runCatching { ctx.assets.open("map/edition").use { it.readBytes().decodeToString() } }.getOrNull())?.trim()?.takeIf(::fits)?.also { edition = it }
        }
        if (e != null && e != but) {
            if (now - maxOf(file.lastModified(), asked) > DAY) {
                asked = now
                line.newCall(plan()).enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) = Unit
                    override fun onResponse(call: Call, response: Response) { runCatching { read(response) } }
                })
            }
            return e
        }
        return synchronized(lock) {
            // somebody else may have found it in the meantime
            edition?.takeIf { it != but }?.let { return it }
            if (but != null && now - missed < 60_000) return e
            if (but != null) missed = now
            read(line.newCall(plan()).execute()) ?: e
        }
    }

    private fun plan() = Request.Builder().url("$base/planet").build()
    private fun fits(e: String) = e.startsWith("$base/") && "{z}" in e && "{x}" in e && "{y}" in e

    private fun read(r: Response): String? = r.use {
        if (!it.isSuccessful) return null
        val e = JSONObject(it.body!!.string()).getJSONArray("tiles").getString(0)
        if (!fits(e)) return null
        edition = e
        runCatching { file.writeText(e) }
        e
    }

    private companion object { const val DAY = 20 * 3600_000L }
}

/** The world from far away, made for this app: only what its map shows. One file with all pieces, one after the other. */
object World {
    private var kept = SoftReference<ByteBuffer>(null)

    private fun book(ctx: Context): ByteBuffer = synchronized(this) { kept.get() ?: ByteBuffer.wrap(ctx.assets.open("map/world.bin").use { it.readBytes() }).also { kept = SoftReference(it) } }

    fun piece(ctx: Context, z: Int, x: Int, y: Int): ByteArray? {
        if (z !in 0..8) return null
        val b = book(ctx)
        val top = b.getInt(4)
        if (z > top || x !in 0 until (1 shl z) || y !in 0 until (1 shl z)) return null
        fun before(zoom: Int) = ((1 shl 2 * zoom) - 1) / 3
        val i = before(z) + (x shl z) + y
        val start = 8 + 4 * before(top + 1)
        val from = if (i == 0) 0 else b.getInt(8 + 4 * (i - 1))
        val to = b.getInt(8 + 4 * i)
        return GZIPInputStream(b.array().inputStream(start + from, to - from)).use { it.readBytes() }
    }
}
