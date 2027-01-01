package com.surge.gallery.data

import android.content.Context
import android.util.AtomicFile
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.StreamingAead
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import com.google.crypto.tink.streamingaead.StreamingAeadConfig
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.SeekableByteChannel
import java.security.MessageDigest
import java.util.UUID

@Serializable
private data class Kept(
    val id: Long, val file: String, val path: String, val date: Long, val modified: Long, val size: Long, val w: Int, val h: Int,
    val dur: Long, val mime: String, val video: Boolean, val fav: Boolean, val day: Int
)

/**
 * The Private space. Files are encrypted with AES-256-GCM (Google Tink) in Gallery's own storage; the key is wrapped by
 * the phone's secure keystore, so the files are useless anywhere else.
 */
class Vault(private val ctx: Context, private val makeKey: (Context) -> StreamingAead = ::phoneKey) {
    private val home = File(ctx.filesDir, "private").apply { mkdirs() }
    private val thumbs = File(home, "small").apply { mkdirs() }
    /** Where 1.0.0 kept them; their colors could be off. */
    private val old = File(home, "thumbs")
    private val index = AtomicFile(File(home, "index"))
    private val notes = AtomicFile(File(home, "notes"))
    private val lock = Mutex()
    private var kept: List<Kept> = emptyList()
    /** The list has been read. Before that nothing may be written, or the list on disk would be replaced by a shorter one. */
    @Volatile private var ready = false

    private val key: StreamingAead by lazy { makeKey(ctx) }

    /** Fails when the index can't be read; nothing may be added then. */
    fun load(): List<Item> {
        val indexed = index.baseFile.exists()
        if (indexed) {
            val text = key.newDecryptingStream(index.openRead(), INDEX).use { it.readBytes().decodeToString() }
            kept = Json.decodeFromString(ListSerializer(Kept.serializer()), text)
        }
        // left over from a stop in the middle of encrypting; the original is still in its folder then
        home.listFiles()?.forEach { if (it.isFile && it.name.endsWith(".part")) it.delete() }
        // without an index nothing says which files are leftovers, so all of them stay
        if (indexed) {
            val known = kept.mapTo(HashSet()) { it.file }
            home.listFiles()?.forEach { if (it.isFile && UUID_LIKE.matches(it.name) && it.name !in known) it.delete() }
        }
        ready = true
        // up to 1.0.16 the small pictures of see-through ones had something solid behind them: they are made anew when they are needed
        val done = File(thumbs, "clear")
        if (!done.exists()) { items().forEach { if (it.glass) File(thumbs, it.vault!!).delete() }; runCatching { done.createNewFile() } }
        return items()
    }

    /** What is in here, also when nobody has opened Private yet. Only for comparing. */
    fun known(): List<Item> = if (ready) items() else load()

    fun items() = kept.map {
        Item(
            it.id, it.path, it.path.substringBeforeLast('/'), it.date, it.modified, it.size, it.w, it.h, it.dur, it.mime,
            it.video, it.fav, vault = it.file, day = it.day
        )
    }.sortedByDescending { it.date }

    private fun save(list: List<Kept>) {
        check(ready) { "Private is still opening" }
        put(index, INDEX, Json.encodeToString(ListSerializer(Kept.serializer()), list))
        kept = list
    }

    private fun put(to: AtomicFile, name: ByteArray, text: String) {
        val bytes = ByteArrayOutputStream()
        key.newEncryptingStream(bytes, name).use { it.write(text.encodeToByteArray()) }
        val out = to.startWrite()
        try { out.write(bytes.toByteArray()); to.finishWrite(out) } catch (e: Exception) { to.failWrite(out); throw e }
    }

    /** What the app remembers about Private: the order of its albums, their covers and the PIN. Null when there is nothing yet. */
    fun readNotes(): String? = if (!notes.baseFile.exists()) null else key.newDecryptingStream(notes.openRead(), NOTES).use { it.readBytes().decodeToString() }

    @Synchronized fun writeNotes(text: String) = put(notes, NOTES, text)

    /** Keeps a picture that was cut out as the cover of an album in Private. Its name is good for [thumb]. */
    fun addCover(jpeg: ByteArray): String {
        val name = COVER + UUID.randomUUID()
        seal(File(thumbs, name), name).use { it.write(jpeg) }
        return name
    }

    /** Removes the covers that no album uses any more. */
    fun sweepCovers(used: Collection<String>) { thumbs.listFiles()?.forEach { if (it.name.startsWith(COVER) && it.name !in used) it.delete() } }

    fun hasCover(name: String) = File(thumbs, name).exists()

    /** Hearts on or off. */
    suspend fun favorite(items: Collection<Item>, on: Boolean) = edit(items) { it.copy(fav = on) }

    /** To another album in Private. Nothing is decrypted for that. */
    suspend fun move(items: Collection<Item>, dir: String) = edit(items) { it.copy(path = "$dir/" + it.path.substringAfterLast('/')) }

    suspend fun rename(item: Item, name: String) = edit(listOf(item)) { it.copy(path = it.path.substringBeforeLast('/') + "/" + name) }

    private suspend fun edit(items: Collection<Item>, f: (Kept) -> Kept) = lock.withLock {
        val some = items.mapTo(HashSet()) { it.vault }
        save(kept.map { if (it.file in some) f(it) else it })
    }

    /** A second one of its own, in the album [dir]. */
    suspend fun copy(item: Item, dir: String) = lock.withLock {
        check(ready) { "Private is still opening" }
        val k = kept.first { it.file == item.vault }
        store(k, item, { open(item) }) { all, name, size -> all + k.copy(id = next(), file = name, path = "$dir/${item.name}", size = size) }
    }

    /** Puts [now] in the place of the photo [item]: the same one with other notes in it, a new date for example. */
    suspend fun replace(item: Item, now: File, date: Long, day: Int) = lock.withLock {
        check(ready) { "Private is still opening" }
        val k = kept.first { it.file == item.vault }
        store(k, item, { FileInputStream(now) }) { all, name, size -> all.map { if (it.file == k.file) k.copy(file = name, size = size, date = date, day = day, modified = if (k.modified == k.date) date else System.currentTimeMillis()) else it } }
        listOf(File(home, k.file), File(thumbs, k.file), File(old, k.file)).forEach { it.delete() }
    }

    /** Encrypts what [from] gives into a new file, checks it, copies the small picture of [item] and saves the list that [list] makes of it. */
    private fun store(k: Kept, item: Item, from: () -> InputStream, list: (List<Kept>, String, Long) -> List<Kept>) {
        val name = UUID.randomUUID().toString()
        val part = File(home, "$name.part")
        val file = File(home, name)
        val small = File(thumbs, name)
        try {
            val want = MessageDigest.getInstance("SHA-256")
            val size = from().use { i -> seal(part, name).use { o -> pump(i, o, want) } }
            val got = MessageDigest.getInstance("SHA-256")
            key.newDecryptingStream(FileInputStream(part), name.toByteArray()).use { pump(it, null, got) }
            if (!want.digest().contentEquals(got.digest())) error("check failed")
            runCatching { thumb(item) }.getOrNull()?.let { t -> seal(small, name).use { it.write(t) } }
            if (!part.renameTo(file)) error("can't store")
            save(list(kept, name, size))
        } catch (e: Exception) {
            part.delete(); file.delete(); small.delete()
            throw e
        }
    }

    private fun next() = (kept.minOfOrNull { it.id } ?: 0L).coerceAtMost(0L) - 1

    /**
     * Encrypts [item], reads the result back and compares it with the original, and only then removes the original.
     * [thumb] is its small picture as JPEG, [dir] the album it goes to; that is also the folder it gets when it leaves Private.
     */
    suspend fun add(item: Item, thumb: ByteArray?, remove: (Item) -> Unit) = add(item, thumb, item.dir, remove)

    suspend fun add(item: Item, thumb: ByteArray?, dir: String, remove: (Item) -> Unit) = lock.withLock {
        check(ready) { "Private is still opening" }
        val name = UUID.randomUUID().toString()
        val part = File(home, "$name.part")
        val file = File(home, name)
        val small = File(thumbs, name)
        val original = File(item.path)
        try {
            val want = MessageDigest.getInstance("SHA-256")
            val size = FileInputStream(original).use { i -> seal(part, name).use { o -> pump(i, o, want) } }
            val got = MessageDigest.getInstance("SHA-256")
            key.newDecryptingStream(FileInputStream(part), name.toByteArray()).use { pump(it, null, got) }
            if (!want.digest().contentEquals(got.digest())) error("check failed")
            if (thumb != null) seal(small, name).use { it.write(thumb) }
            if (!part.renameTo(file)) error("can't store")
            val before = kept
            save(before + Kept(
                next(), name, if (dir == item.dir) item.path else "$dir/${item.name}", item.date, item.modified, size,
                item.w, item.h, item.dur, item.mime, item.video, item.fav, item.day
            ))
            // if the original can't be removed the encrypted copy goes again, but only while the original really is still there
            try { remove(item) } catch (e: Exception) {
                if (original.length() != size) return@withLock
                save(before)
                throw e
            }
        } catch (e: Exception) {
            part.delete(); file.delete(); small.delete()
            throw e
        }
    }

    /** Decrypts the file back into its old folder. Returns its new path. */
    suspend fun takeOut(item: Item): String = lock.withLock {
        val old = File(item.path)
        val dir = old.parentFile!!.apply { mkdirs() }
        val to = FileOps.unique(dir, old.name)
        val part = File(dir, ".${to.name}.part")
        try {
            open(item).use { i -> FileOutputStream(part).use { o -> i.copyTo(o, 1 shl 18); o.fd.sync() } }
            if (part.length() != item.size) error("size differs")
            part.setLastModified(item.modified)
            if (!part.renameTo(to)) error("can't name the file")
        } finally {
            part.delete()
        }
        forget(item)
        to.path
    }

    suspend fun delete(item: Item) = lock.withLock { forget(item) }

    private fun forget(item: Item) {
        save(kept.filter { it.file != item.vault })
        File(home, item.vault!!).delete()
        File(thumbs, item.vault).delete()
        File(old, item.vault).delete()
    }

    fun open(item: Item): InputStream = key.newDecryptingStream(FileInputStream(File(home, item.vault!!)), item.vault.toByteArray())

    fun channel(item: Item): SeekableByteChannel =
        key.newSeekableDecryptingChannel(FileInputStream(File(home, item.vault!!)).channel, item.vault.toByteArray())

    /** The small picture as JPEG, or as PNG when it is see-through; [again] makes it from the photo itself when only the one of 1.0.0 is there. */
    fun thumb(item: Item, again: () -> ByteArray? = { null }): ByteArray? {
        val f = File(thumbs, item.vault!!)
        if (!f.exists()) {
            val was = File(old, item.vault)
            val b = if (item.video) null else runCatching(again).getOrNull()
            if (b != null) {
                val part = File(thumbs, "${item.vault}.${Thread.currentThread().id}")
                seal(part, item.vault).use { it.write(b) }
                part.renameTo(f)
                was.delete()
                // deleted or taken out in the meantime
                if (kept.none { it.file == item.vault }) f.delete()
            } else if (was.exists()) was.renameTo(f)
        }
        return f.takeIf { it.exists() }?.let { key.newDecryptingStream(FileInputStream(it), item.vault.toByteArray()).use { s -> s.readBytes() } }
    }

    private fun seal(f: File, name: String): OutputStream {
        val raw = FileOutputStream(f)
        return key.newEncryptingStream(object : OutputStream() {
            override fun write(b: Int) = raw.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) = raw.write(b, off, len)
            override fun flush() = raw.flush()
            override fun close() { raw.use { it.flush(); it.fd.sync() } }
        }, name.toByteArray())
    }

    private fun pump(i: InputStream, o: OutputStream?, md: MessageDigest): Long {
        val b = ByteArray(1 shl 18)
        var all = 0L
        while (true) { val n = i.read(b); if (n < 0) return all; md.update(b, 0, n); o?.write(b, 0, n); all += n }
    }

    private companion object {
        val INDEX = "index".toByteArray()
        val NOTES = "notes".toByteArray()
        const val COVER = "cover-"
        val UUID_LIKE = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
    }
}

/** The key that encrypts the files; it is stored wrapped by another one that never leaves the phone's secure chip. */
private fun phoneKey(ctx: Context): StreamingAead {
    StreamingAeadConfig.register()
    return AndroidKeysetManager.Builder()
        .withSharedPref(ctx, "vault", "vault_key")
        .withKeyTemplate(KeyTemplates.get("AES256_GCM_HKDF_1MB"))
        .withMasterKeyUri("android-keystore://gallery_vault")
        .build().keysetHandle
        .getPrimitive(RegistryConfiguration.get(), StreamingAead::class.java)
}
