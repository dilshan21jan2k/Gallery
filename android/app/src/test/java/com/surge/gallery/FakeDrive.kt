package com.surge.gallery

import android.content.Context
import android.content.Intent
import android.content.IntentSender
import com.surge.gallery.data.Access
import com.surge.gallery.data.Chest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.buffer
import org.json.JSONArray
import org.json.JSONObject

/** A Google Drive in memory that answers like the real one, as far as Gallery asks. */
class FakeDrive : Interceptor {
    class One(val id: String, val about: JSONObject, var data: ByteArray = ByteArray(0), var trashed: Boolean = false, var at: Int = 0) {
        val name get() = about.getString("name")
        val what get() = about.optJSONObject("appProperties")?.optString("what").orEmpty()
        val parent get() = about.optJSONArray("parents")?.optString(0)
    }
    /** A large file on its way: which one it belongs to, how large it will be, and what is there already. */
    private class Way(val one: One, val size: Long, var data: ByteArray = ByteArray(0))

    companion object { var last: FakeDrive? = null }
    val all = LinkedHashMap<String, One>()
    val asked = ArrayList<String>()
    /** Keys that are good right now. */
    var good = "key1"
    /** Answers everything with this error, or with no answer at all for "net". */
    var fails: Pair<Int, String>? = null
    private var n = 0
    private fun next(): String { do n++ while ("id$n" in all); return "id$n" }
    private val open = HashMap<String, Way>()
    /** The connection breaks after so many bytes of the next upload or download. */
    var cut: Int? = null
    /** How many files fit on a page of a list. */
    var page = 1000
    var limit = 0L
    /** What arrives of this file isn't what was sent. */
    var spoil = ""
    /** Bytes of photos and of the people that were received. */
    var received = 0L
    val photos get() = synchronized(this) { all.values.filter { it.what == "photo" && !it.trashed } }
    /** "DCIM/Camera/1.jpg": where a photo was on the phone, by what its folder says. */
    fun phone(o: One): String = all[o.parent]!!.about.getJSONObject("appProperties").let { p -> (0 until p.getString("parts").toInt()).joinToString("") { p.getString("p$it") } }.let { if (it.isEmpty()) "" else "$it/" } + o.name
    /** "Backups/Gallery backup/Camera/1.jpg" */
    fun path(o: One): String = (o.parent?.let { all[it] }?.let { path(it) + "/" } ?: "") + o.name

    val folders get() = synchronized(this) { all.values.filter { it.about.optString("mimeType").endsWith("folder") }.map { it.about.getString("name") } }
    val backups get() = synchronized(this) { all.values.filter { it.what == "people" && !it.trashed } }

    override fun intercept(chain: Interceptor.Chain): Response = synchronized(this) {
        val q = chain.request()
        val u = q.url
        val body = q.body?.let { b -> Buffer().also(b::writeTo).readByteArray() } ?: ByteArray(0)
        fun say(code: Int, text: ByteArray = ByteArray(0), where: String? = null) = Response.Builder().request(q).protocol(Protocol.HTTP_2).code(code).message("").body(text.toResponseBody("application/json".toMediaType())).apply { if (where != null) header("Location", where) }.build()
        fun bad(code: Int, why: String) = say(code, """{"error":{"code":$code,"message":"x","errors":[{"domain":"global","reason":"$why"}]}}""".toByteArray())
        asked += "${q.method} ${u.encodedPath}"
        fails?.let { (c, why) -> if (why == "net") throw java.io.IOException("no net"); return bad(c, why) }
        if (q.header("Authorization") != "Bearer $good") return bad(401, "authError")
        fun show(o: One) = JSONObject().put("id", o.id).put("name", o.name).put("size", "${o.data.size}").put("md5Checksum", java.security.MessageDigest.getInstance("MD5").digest(o.data).joinToString("") { "%02x".format(it) }).apply { o.about.optJSONObject("appProperties")?.let { put("appProperties", it) }; put("parents", o.about.optJSONArray("parents") ?: JSONArray().put("root")) }
        fun make(): One = One(next(), JSONObject(String(body))).also { all[it.id] = it; it.at = n }
        /** Changes what is said about a file; pictures of its properties are put together. */
        fun change(o: One, new: JSONObject) { new.keys().forEach { k -> if (k == "appProperties") { val p = o.about.optJSONObject(k) ?: JSONObject().also { o.about.put(k, it) }; val c = new.getJSONObject(k); c.keys().forEach { x -> p.put(x, c.get(x)) } } else o.about.put(k, new.get(k)) } }
        fun fill(o: One, d: ByteArray) { o.data = if (spoil.isNotEmpty() && o.name == spoil) d.copyOf(d.size / 2) else d; o.at = ++n; all[o.id] = o }
        val path = u.encodedPath
        when {
            path == "/drive/v3/about" -> say(200, """{"user":{"emailAddress":"somebody@example.com"},"storageQuota":{"usage":"${all.values.sumOf { it.data.size.toLong() }}"${if (limit > 0) ",\"limit\":\"$limit\"" else ""}}}""".toByteArray())
            path == "/drive/v3/files" && q.method == "GET" -> {
                val s = u.queryParameter("q")!!
                val name = Regex("name = '((?:[^'\\\\]|\\\\.)*)'").find(s)?.groupValues?.get(1)?.replace(Regex("\\\\(.)"), "$1")
                val inside = Regex("'([^']*)' in parents").find(s)?.groupValues?.get(1)
                val l = all.values.filter { o ->
                    !o.trashed && if ("appProperties has" in s) o.what == Regex("key='what' and value='(\\w+)'").find(s)!!.groupValues[1]
                    else (name == null || o.about.getString("name") == name) && o.about.optString("mimeType").let { it.isNotEmpty() && it in s } && (inside == null || o.about.optJSONArray("parents")?.optString(0) == inside)
                }.sortedByDescending { it.at }
                val from = u.queryParameter("pageToken")?.toInt() ?: 0
                val many = minOf(page, u.queryParameter("pageSize")!!.toInt())
                say(200, JSONObject().put("files", JSONArray(l.drop(from).take(many).map(::show))).apply { if (l.size > from + many) put("nextPageToken", "${from + many}") }.toString().toByteArray())
            }
            path == "/drive/v3/files" && q.method == "POST" -> say(200, show(make()).toString().toByteArray())
            path.startsWith("/upload/drive/v3/files") -> {
                val broken = cut?.let { c -> if (body.size > c) { cut = null; c } else null }
                if (q.method == "PUT") {
                    val way = open[u.queryParameter("upload_id")] ?: return bad(404, "notFound")
                    val range = q.header("Content-Range")
                    if (range != null && range.startsWith("bytes */")) check(body.isEmpty() && range == "bytes */${way.size}")
                    else {
                        check(way.data.size == (range?.removePrefix("bytes ")?.substringBefore('-')?.toInt() ?: 0)) { "a gap at $range" }
                        way.data += body.copyOf(broken ?: body.size); received += broken ?: body.size
                        if (broken != null) throw java.io.IOException("broken")
                    }
                    if (way.data.size < way.size) return say(308).newBuilder().apply { if (way.data.isNotEmpty()) header("Range", "bytes=0-${way.data.size - 1}") }.build()
                    open.values -= way; fill(way.one, way.data); return say(200, show(way.one).toString().toByteArray())
                }
                if (broken != null) throw java.io.IOException("broken")
                val id = path.removePrefix("/upload/drive/v3/files").trim('/')
                if (u.queryParameter("uploadType") == "multipart") {
                    check(body.size < 5.5 * 1024 * 1024 && q.header("Content-Type") == null)
                    val type = q.body!!.contentType()!!; check("${type.type}/${type.subtype}" == "multipart/related")
                    val parts = okhttp3.MultipartReader(Buffer().write(body), type.parameter("boundary")!!)
                    val new = JSONObject(parts.nextPart()!!.body.readUtf8()); val data = parts.nextPart()!!.body.readByteArray(); check(parts.nextPart() == null)
                    val o = if (id.isEmpty()) One(next(), new) else (all[id] ?: return bad(404, "notFound")).also { change(it, new) }
                    if (limit > 0 && all.values.sumOf { it.data.size.toLong() } + data.size > limit) return bad(403, "storageQuotaExceeded")
                    if (o.what != "folders") received += data.size; fill(o, data); return say(200, show(o).toString().toByteArray())
                }
                check(u.queryParameter("uploadType") == "resumable")
                val o = if (id.isEmpty()) make().also { all -= it.id } else (all[id] ?: return bad(404, "notFound")).also { change(it, JSONObject(String(body))) }
                open["${++n}"] = Way(o, q.header("X-Upload-Content-Length")!!.toLong())
                say(200, where = "https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&upload_id=$n")
            }
            u.queryParameter("alt") == "media" -> all[path.substringAfterLast('/')]?.let { o ->
                val from = q.header("Range")?.let { it.removePrefix("bytes=").substringBefore('-').toInt() } ?: 0
                val d = o.data.copyOfRange(from, o.data.size)
                val c = cut?.takeIf { it < d.size }
                if (c == null) say(if (from > 0) 206 else 200, d)
                else { cut = null; say(if (from > 0) 206 else 200).newBuilder().body(object : ResponseBody() {
                    override fun contentType() = null; override fun contentLength() = d.size.toLong()
                    override fun source() = object : okio.ForwardingSource(Buffer().write(d, 0, c)) { override fun read(sink: Buffer, byteCount: Long) = super.read(sink, byteCount).also { if (it < 0) throw java.io.IOException("broken") } }.buffer()
                }).build() }
            } ?: bad(404, "notFound")
            q.method == "PATCH" -> all[path.substringAfterLast('/')]?.let { o ->
                val new = JSONObject(String(body))
                if (new.has("trashed")) o.trashed = new.remove("trashed") as Boolean
                change(o, new)
                u.queryParameter("addParents")?.let { check(o.parent == u.queryParameter("removeParents")); o.about.put("parents", JSONArray().put(it)) }
                say(200, show(o).toString().toByteArray())
            } ?: bad(404, "notFound")
            q.method == "DELETE" -> if (all.remove(path.substringAfterLast('/')) == null) bad(404, "notFound") else say(204)
            else -> bad(400, "badRequest")
        }
    }

    /** Puts this in the place of the real one, for everything that is made from now on. */
    fun use(): FakeDrive {
        last = this
        com.surge.gallery.data.Drive.http = OkHttpClient.Builder().addInterceptor(this).build()
        Access.make = { access }
        Chest.make = { object : Chest { override fun close(b: ByteArray) = b.reversedArray(); override fun open(b: ByteArray) = b.reversedArray() } }
        return this
    }

    var allowed = true
    val access = object : Access {
        override suspend fun token(ctx: Context, mail: String, ask: ((IntentSender) -> Unit)?): String? = if (allowed) good else null
        override fun answer(ctx: Context, data: Intent?): String? = good
        override suspend fun clear(ctx: Context, token: String) { good = "key2" }
        override suspend fun leave(ctx: Context, mail: String) = Unit
    }
}
