// Gallery is under the GPL-3.0, with an additional permission for the Google Play services libraries used here.
// Its words are in the README, under License.

package com.surge.gallery.data

import android.accounts.Account
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink

/** Why the backup didn't work. */
enum class Snag(val text: String, val again: Boolean = false) {
    ASK("Google wants to know again whether Gallery may use Google Drive"),
    SETUP("Google didn’t let Gallery in. Try it again later."),
    API("Google Drive isn’t turned on for Gallery yet. Try it again later."),
    BOX("Google Drive wasn’t allowed. Connect again and leave the check mark for Google Drive on."),
    FULL("Your Google Drive is full"),
    ROOM("There isn’t enough room on this phone"),
    NET("No connection to Google Drive", true),
    GONE("There is no backup in your Google Drive"),
    WORD("The backup of the people needs a password"),
    NONE("Google Play services are needed for the backup"),
    EMPTY("No photos were found on this phone, so nothing was compared"),
    ODD("Google Drive didn’t answer as expected", true),
}

class Trouble(val why: Snag, more: String? = null) : IOException(listOfNotNull(why.text, more).joinToString(": "))

/** Lets Gallery into the user's Google Drive, but only to the files it made itself. */
interface Access {
    /** The key to the Drive of [mail], good for about an hour. Without the user's consent it is null, and [ask] gets the window to show. */
    suspend fun token(ctx: Context, mail: String, ask: ((IntentSender) -> Unit)? = null): String?
    /** What the user answered in that window. */
    fun answer(ctx: Context, data: Intent?): String?
    /** This one isn't good any more. */
    suspend fun clear(ctx: Context, token: String)
    suspend fun leave(ctx: Context, mail: String)

    companion object { var make: () -> Access = { GoogleAccess } }
}

private object GoogleAccess : Access {
    /** Files that Gallery made itself, and nothing else. */
    private val scopes = listOf(Scope("https://www.googleapis.com/auth/drive.file"))
    private fun account(mail: String) = Account(mail, "com.google")

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { c ->
        addOnCompleteListener { t -> val e = t.exception; if (e != null) c.resumeWithException(e) else if (t.isCanceled) c.cancel() else c.resume(t.result) }
    }

    private fun trouble(e: ApiException) = when (e.statusCode) {
        CommonStatusCodes.NETWORK_ERROR, CommonStatusCodes.TIMEOUT, CommonStatusCodes.INTERRUPTED, CommonStatusCodes.INTERNAL_ERROR -> Trouble(Snag.NET)
        CommonStatusCodes.API_NOT_CONNECTED, CommonStatusCodes.SERVICE_DISABLED, CommonStatusCodes.SERVICE_VERSION_UPDATE_REQUIRED, com.google.android.gms.common.ConnectionResult.SERVICE_MISSING -> Trouble(Snag.NONE)
        CommonStatusCodes.SIGN_IN_REQUIRED, CommonStatusCodes.RESOLUTION_REQUIRED, CommonStatusCodes.INVALID_ACCOUNT, CommonStatusCodes.CANCELED -> Trouble(Snag.ASK)
        CommonStatusCodes.DEVELOPER_ERROR -> Trouble(Snag.SETUP)
        else -> Trouble(Snag.SETUP, "code ${e.statusCode}")
    }

    private fun AuthorizationResult.key(): String? { if (scopes.none { it.scopeUri in grantedScopes }) throw Trouble(Snag.BOX); return accessToken }

    override suspend fun token(ctx: Context, mail: String, ask: ((IntentSender) -> Unit)?): String? = try {
        val r = Identity.getAuthorizationClient(ctx).authorize(AuthorizationRequest.builder().setRequestedScopes(scopes).apply { if (mail.isNotEmpty()) setAccount(account(mail)) }.build()).await()
        if (r.hasResolution()) { val w = r.pendingIntent; if (ask != null && w != null) ask(w.intentSender); null } else r.key()
    } catch (e: ApiException) { throw trouble(e) }

    override fun answer(ctx: Context, data: Intent?): String? = try { Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(data).key() } catch (e: ApiException) { throw trouble(e) }

    override suspend fun clear(ctx: Context, token: String) { runCatching { Identity.getAuthorizationClient(ctx).clearToken(ClearTokenRequest.builder().setToken(token).build()).await() } }

    override suspend fun leave(ctx: Context, mail: String) { runCatching { Identity.getAuthorizationClient(ctx).revokeAccess(RevokeAccessRequest.builder().setAccount(account(mail)).setScopes(scopes).build()).await() } }
}

/** The checksum Google Drive gives for a file as well. */
fun java.io.File.md5(): String {
    val d = MessageDigest.getInstance("MD5")
    inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }
    return d.digest().joinToString("") { "%02x".format(it) }
}

/** The answer to a call; leaving stops the call. */
internal suspend fun Call.await(): Response = suspendCancellableCoroutine { c ->
    c.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (!c.isCancelled) c.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) { c.resume(response) { _, r, _ -> r.close() } }
    })
}

/**
 * The part of Google Drive that Gallery uses: the folder "Gallery backup" inside "Backups", with a file for the people of each phone, one folder for each
 * album, and a list of where the albums were on the phone. With the permission it has, Gallery sees nothing but what it made itself. [token] gives the key; with a key that was refused, it gets another one.
 */
class Drive(private val me: () -> String = { "" }, private val token: suspend (String?) -> String) {
    /** The backup of the people of one phone, with what Gallery wrote down about it; that much can be read without the password. */
    class File(val id: String, val size: Long, val info: Map<String, String>, val folder: String?)

    private class Refused(val code: Int, val reason: String) : IOException("$code $reason")

    /** The address of the account, and how full it is; without a [limit] there is room for everything. */
    class About(val mail: String, val used: Long, val limit: Long)
    suspend fun about(): About = json(get("$API/about?fields=user(emailAddress),storageQuota(limit,usage)")).let { o ->
        val q = o.at("storageQuota")
        About(o.at("user").text("emailAddress").orEmpty(), q.text("usage")?.toLongOrNull() ?: 0, q.text("limit")?.toLongOrNull() ?: 0)
    }

    /** The people of every phone that was ever backed up here, the newest first. */
    suspend fun people(): List<File> = all("appProperties has { key='what' and value='people' }", FIELDS).map(::file).sortedByDescending { it.info["time"]?.toLongOrNull() ?: 0 }

    suspend fun load(f: File): ByteArray = get("$API/files/${f.id}?alt=media")

    /** Puts [data] in the place of [old], or into a new file called [name]; Drive keeps the older ones for some time. */
    suspend fun save(old: File?, data: ByteArray, name: String, info: Map<String, String>): File {
        val about = buildJsonObject {
            putJsonObject("appProperties") { put("what", "people"); info.forEach { (k, v) -> put(k, v) } }
            put("name", name)
            if (old == null) {
                put("mimeType", TYPE)
                putJsonArray("parents") { add(home()) }
            }
        }.toString().toRequestBody(JSON)
        val at = "$UPLOAD/files${if (old == null) "" else "/${old.id}"}?uploadType=resumable&fields=$FIELDS".toHttpUrl()
        // first what it is, then the content; this way it can be of any size
        val place = send { Request.Builder().url(at).method(if (old == null) "POST" else "PATCH", about).header("X-Upload-Content-Type", TYPE).header("X-Upload-Content-Length", "${data.size}") }.use { it.header("Location") } ?: throw Trouble(Snag.ODD)
        return file(json(send { Request.Builder().url(place).put(data.toRequestBody(TYPE.toMediaType())) }.use { it.body!!.bytes() }))
    }

    /* ---------- photos and videos ---------- */

    /** The folder of an album. [path] is where the album was on the phone, like "DCIM/Camera", and [card] the memory card it was on, if it was on one. */
    class Album(val id: String, val path: String, val card: String, val name: String)

    /** A photo or video as it is in the Drive. [mod] is the date of the file on the phone, in milliseconds, and [by] the phone that sent it; before 1.0.22 that wasn't written down. */
    class Photo(val id: String, val name: String, val size: Long, val md5: String, val mod: Long, val fav: Boolean, val album: String, val by: String = "")

    suspend fun albums(): List<Album> = all("appProperties has { key='what' and value='album' }", "id,name,appProperties").map(::album)

    private fun album(o: JsonObject): Album = o.props().let { p -> Album(o.text("id") ?: throw Trouble(Snag.ODD), (0 until (p["parts"]?.toIntOrNull() ?: 0)).joinToString("") { p["p$it"].orEmpty() }, p["card"].orEmpty(), o.text("name").orEmpty()) }

    suspend fun photos(step: (Int) -> Unit = {}): List<Photo> = all("appProperties has { key='what' and value='photo' }", PHOTO, step).mapNotNull { runCatching { photo(it) }.getOrNull() }

    /** The albums of the photos [there]. What a folder says about itself decides; for one that doesn't say anything any more, the list beside the folders is asked. */
    suspend fun albums(there: List<Photo>): List<Album> {
        val l = albums()
        val ids = l.mapTo(HashSet()) { it.id }
        return if (there.all { it.album in ids }) l else l + noted().filter { it.id !in ids }
    }

    /**
     * The folder of an album, made if there is none. In the Drive it lies beside the others and has the album's name; where the album is on the phone
     * is written to the folder itself, out of sight.
     */
    suspend fun album(path: String, card: String): Album {
        val home = home()
        var tries = 0
        while (true) {
            val new = making.withLock {
                val there = albums()
                there.firstOrNull { it.path == path && it.card == card } ?: run {
                    val name = title(path, card, there.mapTo(HashSet()) { it.name.lowercase() })
                    val about = buildJsonObject { put("name", name); put("mimeType", DIR); putJsonArray("parents") { add(home) }; putJsonObject("appProperties") { place(path, card).forEach { (k, v) -> put(k, v) } } }.toString().toRequestBody(JSON)
                    // when no answer comes the folder may be there nevertheless, so it is looked for before another one is made
                    try { json(send(again = false) { Request.Builder().url("$API/files?fields=id").post(about) }.use { it.body!!.bytes() }).text("id")?.let { Album(it, path, card, name) } ?: throw Trouble(Snag.ODD) }
                    catch (e: Trouble) { if (e.why != Snag.NET || ++tries > 2) throw e; null }
                }
            }
            if (new != null) return new
            delay(1500)
        }
    }

    /** What is written to the folder of an album. It must be short, so a long path is cut into pieces. */
    private fun place(path: String, card: String): Map<String, String> {
        val parts = ArrayList<String>()
        val one = StringBuilder()
        for (c in path.codePoints().toArray()) { if (one.toString().toByteArray().size > 90) { parts += one.toString(); one.clear() }; one.appendCodePoint(c) }
        if (one.isNotEmpty()) parts += one.toString()
        return mapOf("what" to "album", "card" to card, "parts" to "${parts.size}", "flat" to "1") + parts.mapIndexed { i, p -> "p$i" to p }
    }

    /**
     * Up to version 1.0.12 the folders of the phone were copied, "Photos/DCIM/Camera". This moves the folders of the albums out of there and gives them the
     * names of the albums; the photos stay in them and nothing is sent again. Nothing is deleted either: the empty rest is put together in one folder that
     * says so, because Gallery couldn't see it if the user had put something of their own there.
     */
    suspend fun flatten(): Boolean {
        val home = home()
        val all = all("mimeType = '$DIR'", "id,name,parents,appProperties")
        fun JsonObject.parent() = (this["parents"] as? JsonArray)?.firstOrNull()?.jsonPrimitive?.content.orEmpty()
        val (albums, rest) = all.partition { it.props()["what"] == "album" }
        val (done, old) = albums.partition { it.props()["flat"] == "1" }
        val taken = done.mapNotNullTo(HashSet()) { it.text("name")?.lowercase() }
        var fine = true
        suspend fun to(o: JsonObject, inside: String, what: JsonObject) = try {
            val from = o.parent()
            send { Request.Builder().url("$API/files/${o.text("id")}?fields=id" + if (from == inside || from.isEmpty()) "" else "&addParents=$inside&removeParents=$from").patch(what.toString().toRequestBody(JSON)) }.close()
        } catch (e: Trouble) { if (e.why != Snag.ODD && e.why != Snag.GONE) throw e; fine = false }
        for ((a, o) in old.map { album(it) to it }.sortedBy { it.first.path }) {
            val name = title(a.path, a.card, taken).also { taken += it.lowercase() }
            to(o, home, buildJsonObject { put("name", name); putJsonObject("appProperties") { put("flat", "1") } })
        }
        val left = rest.firstOrNull { it.parent() == home && it.text("name") in setOf("Photos", REST) } ?: return fine
        val inside = albums.mapTo(HashSet()) { it.text("id") }
        for (o in rest) if (o.parent() in inside) to(o, left.text("id")!!, JsonObject(emptyMap()))
        if (fine && left.text("name") != REST) to(left, home, buildJsonObject { put("name", REST) })
        return fine
    }

    /** The list beside the folders, for people as well: which folder is which one on the phone. Written only when something has changed. */
    suspend fun note(l: Collection<Album>) {
        val text = NICE.encodeToString(JsonObject.serializer(), buildJsonObject {
            put("about", "Where each album of this backup was on the phone. Gallery uses this to put the photos back into exactly the same folders, so please leave this file here.")
            putJsonArray("albums") { l.sortedBy { it.name.lowercase() }.forEach { a -> add(buildJsonObject { put("folder", a.name); put("on the phone", a.path); if (a.card.isNotEmpty()) put("memory card", a.card); put("id", a.id) }) } }
        }).toByteArray()
        val sum = MessageDigest.getInstance("MD5").digest(text).joinToString("") { "%02x".format(it) }
        val old = all("appProperties has { key='what' and value='folders' }", "id,appProperties,md5Checksum").firstOrNull()
        if (old?.text("md5Checksum") == sum) return
        val home = home()
        val about = buildJsonObject { put("name", LIST); put("mimeType", "application/json"); putJsonObject("appProperties") { put("what", "folders") }; if (old == null) putJsonArray("parents") { add(home) } }.toString().toRequestBody(JSON)
        val url = "$UPLOAD/files${if (old == null) "" else "/${old.text("id")}"}?uploadType=multipart&fields=id".toHttpUrl()
        send { Request.Builder().url(url).method(if (old == null) "POST" else "PATCH", MultipartBody.Builder().setType("multipart/related".toMediaType()).addPart(about).addPart(text.toRequestBody("application/json".toMediaType())).build()) }.close()
    }

    /** What that list says. */
    private suspend fun noted(): List<Album> {
        val id = all("appProperties has { key='what' and value='folders' }", "id").firstOrNull()?.text("id") ?: return emptyList()
        return runCatching { json(get("$API/files/$id?alt=media")) }.getOrElse { if (it is Trouble && it.why == Snag.NET) throw it; return emptyList() }.let { it["albums"] as? JsonArray }.orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            Album(o.text("id") ?: return@mapNotNull null, o.text("on the phone") ?: return@mapNotNull null, o.text("memory card").orEmpty(), o.text("folder").orEmpty())
        }
    }

    /** Remembers how far a large file got, so that it goes on from there. */
    interface Marks { fun get(): String?; fun set(url: String?) }

    /**
     * Uploads the file as it is, byte for byte, in the place of [old] or as a new one. [step] is told how much is there.
     * What Drive has in the end is checked by the caller with [Photo.md5].
     */
    suspend fun put(f: java.io.File, mime: String, mod: Long, fav: Boolean, album: String, old: Photo?, marks: Marks, step: (Long) -> Unit): Photo {
        val type = (mime.toMediaTypeOrNull() ?: TYPE.toMediaType())
        val about = buildJsonObject {
            put("name", f.name); put("modifiedTime", Instant.ofEpochMilli(mod).toString())
            putJsonObject("appProperties") { put("what", "photo"); put("mod", "$mod"); put("fav", if (fav) "1" else "0"); put("by", me()) }
            if (old == null) putJsonArray("parents") { add(album) }
        }.toString().toRequestBody(JSON)
        val to = "$UPLOAD/files${if (old == null) "" else "/${old.id}"}"
        val how = if (old == null) "POST" else "PATCH"
        val size = f.length()
        if (size <= SMALL) {
            val url = "$to?uploadType=multipart&fields=$PHOTO".toHttpUrl()
            return photo(json(send { Request.Builder().url(url).method(how, MultipartBody.Builder().setType("multipart/related".toMediaType()).addPart(about).addPart(Part(f, type, 0, size, step)).build()) }.use { it.body!!.bytes() }))
        }
        val url = "$to?uploadType=resumable&fields=$PHOTO".toHttpUrl()
        var place = marks.get()
        var asked = place != null
        var tries = 0
        while (true) {
            var from = 0L
            val at = place
            if (at != null && asked) {
                // how much of it is there already?
                val r = try { send(300..399) { Request.Builder().url(at).put(ByteArray(0).toRequestBody()).header("Content-Range", "bytes */$size") } } catch (e: Trouble) { if (e.why == Snag.GONE || e.why == Snag.ODD) null else throw e }
                if (r == null) { place = null; marks.set(null); asked = false; continue }
                r.use { if (it.code < 300) { marks.set(null); return photo(json(it.body!!.bytes())) }; from = it.header("Range")?.substringAfterLast('-')?.toLongOrNull()?.plus(1) ?: 0 }
                step(from)
            }
            val here = at ?: (send { Request.Builder().url(url).method(how, about).header("X-Upload-Content-Type", "$type").header("X-Upload-Content-Length", "$size") }.use { it.header("Location") } ?: throw Trouble(Snag.ODD)).also { place = it; marks.set(it) }
            try {
                val r = send(300..399, false) { Request.Builder().url(here).put(Part(f, type, from, size, step)).apply { if (from > 0) header("Content-Range", "bytes $from-${size - 1}/$size") } }
                r.use { if (it.code < 300) { marks.set(null); return photo(json(it.body!!.bytes())) } }
            } catch (e: Trouble) {
                if (e.why == Snag.GONE) { place = null; marks.set(null); asked = false; if (++tries > 3) throw e; continue }
                if (e.why != Snag.NET || ++tries > 4 || !f.exists()) throw e
                delay(1500L * tries * tries)
            }
            if (++tries > 12) throw Trouble(Snag.NET)
            asked = true
        }
    }

    /** The same photo is in another album now, or has another name. */
    suspend fun move(p: Photo, name: String, album: String): Photo = photo(json(send {
        Request.Builder().url("$API/files/${p.id}?fields=$PHOTO" + if (album == p.album) "" else "&addParents=$album&removeParents=${p.album}").patch(buildJsonObject { put("name", name) }.toString().toRequestBody(JSON))
    }.use { it.body!!.bytes() }))

    /** From then on it is a photo of this phone, whoever sent it. */
    suspend fun note(p: Photo, mod: Long, fav: Boolean) = change(p.id, buildJsonObject { putJsonObject("appProperties") { put("mod", "$mod"); put("fav", if (fav) "1" else "0"); put("by", me()) } })

    private suspend fun change(id: String, what: JsonObject) { send { Request.Builder().url("$API/files/$id?fields=id").patch(what.toString().toRequestBody(JSON)) }.close() }

    /** Into the Trash of the Drive. Only for photos that the user deletes from the backup. */
    suspend fun bin(p: Photo) = change(p.id, buildJsonObject { put("trashed", true) })

    /** Only for a file that arrived damaged a moment ago. */
    suspend fun remove(p: Photo) { send { Request.Builder().url("$API/files/${p.id}").delete() }.close() }

    /** Downloads into [to]; after a break in the connection it goes on where it was. */
    suspend fun load(p: Photo, to: java.io.File, step: (Long) -> Unit) {
        var tries = 0
        while (true) {
            var have = to.length()
            if (p.size in 1..have) if (have == p.size) return else { to.delete(); have = 0 }
            try {
                send { Request.Builder().url("$API/files/${p.id}?alt=media").apply { if (have > 0) header("Range", "bytes=$have-") } }.use { r -> withContext(Dispatchers.IO) {
                    val more = r.code == 206 && have > 0
                    var n = if (more) have else 0
                    java.io.FileOutputStream(to, more).use { o ->
                        val i = r.body!!.byteStream(); val b = ByteArray(1 shl 16)
                        while (true) { ensureActive(); val k = try { i.read(b) } catch (e: IOException) { throw Trouble(Snag.NET) }; if (k < 0) break; o.write(b, 0, k); n += k; step(n) }
                        o.fd.sync()
                    }
                } }
                if (to.length() == p.size) return
                throw Trouble(Snag.NET)
            } catch (e: Trouble) { if (e.why != Snag.NET || ++tries > 4) throw e; delay(1500L * tries * tries) }
        }
    }

    /** A file from [from] to its end. */
    private class Part(val f: java.io.File, val type: MediaType, val from: Long, val size: Long, val step: (Long) -> Unit) : RequestBody() {
        override fun contentType() = type
        override fun contentLength() = size - from
        override fun writeTo(sink: BufferedSink) {
            java.io.RandomAccessFile(f, "r").use { r ->
                r.seek(from)
                val b = ByteArray(1 shl 16)
                var n = from
                while (n < size) { val k = r.read(b, 0, minOf(b.size.toLong(), size - n).toInt()); if (k < 0) throw IOException("shorter than before"); sink.write(b, 0, k); n += k; step(n) }
            }
        }
    }

    private fun photo(o: JsonObject): Photo = o.props().let { p ->
        Photo(o.text("id") ?: throw Trouble(Snag.ODD), o.text("name").orEmpty(), o.text("size")?.toLongOrNull() ?: 0, o.text("md5Checksum").orEmpty(), p["mod"]?.toLongOrNull() ?: 0, p["fav"] == "1", (o["parents"] as? JsonArray)?.firstOrNull()?.jsonPrimitive?.content.orEmpty(), p["by"].orEmpty())
    }

    /** Everything that fits, page by page. */
    private suspend fun all(what: String, fields: String, step: (Int) -> Unit = {}): List<JsonObject> {
        val l = ArrayList<JsonObject>()
        var next: String? = null
        do {
            val o = json(get("$API/files".toHttpUrl().newBuilder().addQueryParameter("q", "$what and trashed = false").addQueryParameter("pageSize", "1000").addQueryParameter("fields", "nextPageToken,files($fields)").apply { next?.let { addQueryParameter("pageToken", it) } }.build()))
            (o["files"] as? JsonArray)?.forEach { l += it.jsonObject }
            next = o.text("nextPageToken")
            step(l.size)
        } while (next != null)
        return l
    }

    /* ---------- folders ---------- */

    private suspend fun home() = folder("Gallery backup", folder("Backups", null))

    /** The people and the photos may be saved at the same time; one after the other, no folder is made twice. */
    private val making = Mutex()

    /** The folder of this name that Gallery made, or a new one. */
    private suspend fun folder(name: String, inside: String?): String = making.withLock {
        val q = "name = '${name.replace("\\", "\\\\").replace("'", "\\'")}' and mimeType = '$DIR' and trashed = false" + if (inside == null) "" else " and '$inside' in parents"
        val l = json(get("$API/files".toHttpUrl().newBuilder().addQueryParameter("q", q).addQueryParameter("orderBy", "createdTime").addQueryParameter("pageSize", "1").addQueryParameter("fields", "files(id)").build()))
        (l["files"] as? JsonArray)?.firstOrNull()?.jsonObject?.text("id")?.let { return@withLock it }
        val about = buildJsonObject { put("name", name); put("mimeType", DIR); if (inside != null) putJsonArray("parents") { add(inside) } }.toString().toRequestBody(JSON)
        json(send { Request.Builder().url("$API/files?fields=id").post(about) }.use { it.body!!.bytes() }).text("id") ?: throw Trouble(Snag.ODD)
    }

    private fun file(o: JsonObject) = File(
        o.text("id") ?: throw Trouble(Snag.ODD), o.text("size")?.toLongOrNull() ?: 0, o.props(),
        (o["parents"] as? JsonArray)?.firstOrNull()?.jsonPrimitive?.content
    )

    private suspend fun get(url: String) = get(url.toHttpUrl())
    private suspend fun get(url: HttpUrl) = send { Request.Builder().url(url) }.use { it.body!!.bytes() }

    /** [fine] are answers that are good as well. Something large isn't sent [again] by itself. */
    private suspend fun send(fine: IntRange = IntRange.EMPTY, again: Boolean = true, what: suspend () -> Request.Builder): Response = withContext(Dispatchers.IO) {
        var key = token(null)
        var fresh = false
        var round = 0
        while (true) {
            val r = try { http.newCall(what().header("Authorization", "Bearer $key").build()).await() } catch (e: IOException) { if (again && round++ < 1) { delay(1500); continue }; throw Trouble(Snag.NET) }
            if (r.isSuccessful || r.code in fine) return@withContext r
            val e = r.use { Refused(it.code, reason(it.body?.string().orEmpty())) }
            when {
                e.code == 401 && !fresh -> { fresh = true; key = token(key) }
                e.code == 401 -> throw Trouble(Snag.ASK)
                (e.code == 429 || e.code >= 500 || e.reason.contains("ateLimitExceeded")) -> if (round++ < 5) delay(1000L shl round) else throw Trouble(Snag.NET)
                e.reason == "accessNotConfigured" || e.reason == "SERVICE_DISABLED" -> throw Trouble(Snag.API)
                e.reason == "storageQuotaExceeded" -> throw Trouble(Snag.FULL)
                e.reason == "insufficientPermissions" || e.reason == "ACCESS_TOKEN_SCOPE_INSUFFICIENT" -> throw Trouble(Snag.BOX)
                e.code == 404 -> throw Trouble(Snag.GONE)
                else -> throw Trouble(Snag.ODD, "${e.code} ${e.reason}".trim())
            }
        }
        @Suppress("UNREACHABLE_CODE") error("")
    }

    private fun reason(s: String): String = runCatching {
        val e = Json.parseToJsonElement(s).jsonObject.at("error")
        (e["errors"] as? JsonArray)?.firstOrNull()?.jsonObject?.text("reason") ?: (e["details"] as? JsonArray)?.firstNotNullOfOrNull { it.jsonObject.text("reason") } ?: e.text("status").orEmpty()
    }.getOrDefault("")

    private fun json(b: ByteArray): JsonObject = try { Json.parseToJsonElement(b.decodeToString()).jsonObject } catch (e: IllegalArgumentException) { throw Trouble(Snag.ODD) }
    private fun JsonObject.at(k: String): JsonObject = this[k] as? JsonObject ?: JsonObject(emptyMap())
    private fun JsonObject.props() = (this["appProperties"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.content }.orEmpty()
    private fun JsonObject.text(k: String): String? = runCatching { this[k]?.jsonPrimitive?.content }.getOrNull()

    companion object {
        /** What the folder of an album is called. Two albums of the same name are told apart by the folder they are in. [taken] is in small letters. */
        fun title(path: String, card: String, taken: Set<String>): String {
            val parts = path.split('/').filter { it.isNotEmpty() }
            val name = if (parts.isEmpty()) if (card.isEmpty()) "Internal storage" else "Memory card" else albumName(parts.last())
            val more = listOfNotNull(name, if (parts.size > 1) "$name (${albumName(parts[parts.size - 2])})" else null, if (card.isNotEmpty() && parts.isNotEmpty()) "$name (Memory card)" else null)
            return more.firstOrNull { it.lowercase() !in taken } ?: generateSequence(2) { it + 1 }.map { "$name ($it)" }.first { it.lowercase() !in taken }
        }

        private const val LIST = "Album folders.json"
        /** The folders of before, which are empty now. */
        private const val REST = "Old folders (empty, can be deleted)"
        private val NICE = Json { prettyPrint = true }
        private const val API = "https://www.googleapis.com/drive/v3"
        private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3"
        private const val FIELDS = "id,size,appProperties,parents"
        private const val PHOTO = "id,name,size,md5Checksum,parents,appProperties"
        /** Up to this size a file goes with one request. */
        const val SMALL = 5L * 1024 * 1024
        private const val DIR = "application/vnd.google-apps.folder"
        private const val TYPE = "application/octet-stream"
        private val JSON = "application/json; charset=UTF-8".toMediaType()
        /** What the file with the people of a phone is called. */
        fun name(phone: String) = "People, ${phone.filter { !it.isISOControl() && it !in "/\\" }.trim().ifEmpty { "phone" }}.gallerybackup"
        /** Tests put a Drive of their own behind this one. */
        var http: OkHttpClient = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build()
    }
}
