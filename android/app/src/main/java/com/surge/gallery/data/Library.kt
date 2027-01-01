package com.surge.gallery.data

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.os.Bundle
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns as C
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Everything on the phone, newest first. */
class Library(val items: List<Item>, val trashed: List<Item>) {
    /** Folder to its photos, newest first. */
    val albums: Map<String, List<Item>> = items.groupBy { it.dir }
    val byId: Map<Long, Item> = HashMap<Long, Item>(items.size * 2).apply { items.forEach { put(it.id, it) } }
    fun same(l: Library) = items == l.items && trashed == l.trashed

    companion object {
        fun dayOf(ms: Long, zone: ZoneId): Int =
            Instant.ofEpochMilli(ms).atZone(zone).run { year * 10000 + monthValue * 100 + dayOfMonth }

        /** Right after the phone was switched on its storage may not be there yet; then this waits for it, for two minutes at most. */
        private suspend fun ask(ctx: Context, cols: Array<String>, args: Bundle): Cursor? {
            var wait = 250L
            var all = 0L
            while (true) {
                try {
                    val c = ctx.contentResolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), cols, args, null)
                    if (c != null || all > 120_000) return c
                } catch (e: IllegalArgumentException) {
                    if (all > 120_000) throw e
                }
                delay(wait)
                all += wait
                wait = (wait * 2).coerceAtMost(2000)
            }
        }

        private val newest = compareByDescending<Item> { it.date }.thenByDescending { it.id }

        /**
         * Everything as it was the last time, with what came or went since then: asking the phone for thousands of photos takes a while, and the first page would have to
         * be put together twice. Null when nothing was kept yet.
         */
        suspend fun last(ctx: Context): Library? = coroutineScope {
            val new = async { load(ctx, FEW) }
            val old = withContext(Dispatchers.IO) { runCatching { Shelf(ctx).read() }.getOrNull() }
            if (old == null) { new.cancel(); null } else join(old, new.await().items)
        }

        /** [few] are the ones that were changed last, at most [FEW]. Older ones are still as they were; of the others only those are left that are among them. */
        fun join(old: Library, few: List<Item>, most: Int = FEW): Library {
            val from = if (few.size < most) Long.MIN_VALUE else few.minOf { it.modified }
            val ids = few.mapTo(HashSet()) { it.id }
            return Library((few + old.items.filter { it.modified <= from && it.id !in ids }).sortedWith(newest), old.trashed.filter { it.id !in ids })
        }

        /** Keeps the list for the next start. */
        suspend fun keep(ctx: Context, l: Library) = withContext(Dispatchers.IO) { writing.withLock { runCatching { Shelf(ctx).write(l) } } }
        private val writing = Mutex()
        private const val FEW = 400

        /** [limit] reads only the ones that were changed last. */
        suspend fun load(ctx: Context, limit: Int = 0): Library = withContext(Dispatchers.IO) {
            val cols = arrayOf(
                C._ID, C.DATA, "datetaken", C.DATE_MODIFIED, C.SIZE, C.WIDTH, C.HEIGHT, C.DURATION, C.MIME_TYPE,
                C.MEDIA_TYPE, C.IS_FAVORITE, C.ORIENTATION, C.IS_TRASHED, C.DATE_EXPIRES
            )
            val args = Bundle().apply {
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${C.MEDIA_TYPE} IN (1,3)")
                putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${C.DATE_MODIFIED} DESC")
                if (limit > 0) putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
                else putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
            }
            val live = ArrayList<Item>()
            val gone = ArrayList<Item>()
            val dirs = HashMap<String, String>()
            val zone = ZoneId.systemDefault()
            ask(ctx, cols, args)?.use { c ->
                while (c.moveToNext()) {
                    val path = c.getString(1) ?: continue
                    val slash = path.lastIndexOf('/')
                    if (slash < 1) continue
                    val dir = path.substring(0, slash).let { d -> dirs.getOrPut(d) { d } }
                    val modified = c.getLong(3) * 1000
                    val taken = if (c.isNull(2)) 0L else c.getLong(2)
                    val date = if (taken > 0) taken else modified
                    val rot = c.getInt(11)
                    val turned = rot == 90 || rot == 270
                    val w = c.getInt(5)
                    val h = c.getInt(6)
                    val item = Item(
                        id = c.getLong(0), path = path, dir = dir, date = date, modified = modified, size = c.getLong(4),
                        w = if (turned) h else w, h = if (turned) w else h, dur = c.getLong(7), mime = c.getString(8).orEmpty(),
                        video = c.getInt(9) == 3, fav = c.getInt(10) == 1, rot = rot, expires = c.getLong(13) * 1000,
                        day = dayOf(date, zone)
                    )
                    if (c.getInt(12) == 1) gone += item else live += item
                }
            }
            live.sortWith(newest)
            gone.sortWith(compareByDescending { it.expires })
            Library(live, gone)
        }
    }
}

/** The file with the list of all photos. It is only there to be quick: whatever is in it is read from the phone again right after the start. */
private class Shelf(ctx: Context) {
    private val file = File(ctx.noBackupFilesDir, "library")

    fun write(l: Library) {
        val part = File(file.path + ".part")
        DataOutputStream(part.outputStream().buffered(1 shl 16)).use { o ->
            o.writeInt(FORM)
            o.writeUTF(ZoneId.systemDefault().id)
            val all = l.items + l.trashed
            fun words(of: (Item) -> String): Map<String, Int> { val w = LinkedHashMap<String, Int>(); all.forEach { w.getOrPut(of(it)) { w.size } }; o.writeInt(w.size); w.keys.forEach(o::writeUTF); return w }
            val dirs = words { it.dir }
            val mimes = words { it.mime }
            for (part in listOf(l.items, l.trashed)) {
                o.writeInt(part.size)
                for (i in part) {
                    o.writeLong(i.id); o.writeInt(dirs.getValue(i.dir)); o.writeUTF(i.path.substring(i.dir.length)); o.writeLong(i.date); o.writeLong(i.modified); o.writeLong(i.size)
                    o.writeInt(i.w); o.writeInt(i.h); o.writeLong(i.dur); o.writeInt(mimes.getValue(i.mime)); o.writeBoolean(i.video); o.writeBoolean(i.fav); o.writeInt(i.rot); o.writeLong(i.expires); o.writeInt(i.day)
                }
            }
            o.writeInt(FORM)
        }
        part.renameTo(file)
    }

    fun read(): Library? {
        if (!file.exists()) return null
        val i = DataInputStream(ByteArrayInputStream(file.readBytes()))
        if (i.readInt() != FORM) return null
        val zone = ZoneId.systemDefault()
        // somewhere else on earth the days begin at another time
        val moved = i.readUTF() != zone.id
        val dirs = Array(i.readInt()) { i.readUTF() }
        val mimes = Array(i.readInt()) { i.readUTF() }
        fun part() = List(i.readInt()) {
            val id = i.readLong()
            val dir = dirs[i.readInt()]
            val path = dir + i.readUTF()
            val date = i.readLong()
            Item(
                id, path, dir, date, i.readLong(), i.readLong(), i.readInt(), i.readInt(), i.readLong(), mimes[i.readInt()], i.readBoolean(), i.readBoolean(), i.readInt(), i.readLong(), null,
                i.readInt().let { if (moved) Library.dayOf(date, zone) else it }
            )
        }
        val l = Library(part(), part())
        return l.takeIf { i.readInt() == FORM }
    }

    private companion object { const val FORM = 0x47414C01 }
}
