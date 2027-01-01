package com.surge.gallery.data

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/** The result of working on several files: what went well, as old path to new path, and how many didn't. */
class Done(val ok: List<Pair<Item, String>>, val failed: Int)

/** Told how far a job is; answers false when the user stopped it. */
typealias Progress = (Int) -> Boolean

/** Everything that changes files. Nothing here deletes an original before its copy is complete. */
class FileOps(private val ctx: Context) {
    private val resolver get() = ctx.contentResolver
    private val any = Bundle().apply {
        putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
        putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
    }

    suspend fun move(items: List<Item>, dir: String, p: Progress = { true }): Done = each(items, p) { it ->
        val src = File(it.path)
        if (src.parent == dir) return@each it.path
        val to = unique(File(dir).also { d -> d.mkdirs() }, src.name)
        carry(src, to)
        to.path
    }.also { d -> settle(d.ok.map { it.first.path } + d.ok.map { it.second }, d.ok) }

    suspend fun copy(items: List<Item>, dir: String, p: Progress = { true }): Done = each(items, p) { it ->
        val to = unique(File(dir).also { d -> d.mkdirs() }, it.name)
        copyFile(File(it.path), to)
        to.path
    }.also { d -> settle(d.ok.map { it.second }, emptyList()) }

    /** Puts moved files back where they were. */
    suspend fun moveBack(done: Done) = withContext(Dispatchers.IO) {
        done.ok.forEach { (item, now) ->
            val home = File(item.path)
            home.parentFile?.mkdirs()
            if (!home.exists()) runCatching { carry(File(now), home) }
        }
        settle(done.ok.map { it.second } + done.ok.map { it.first.path }, done.ok.map { it.first to it.first.path })
    }

    suspend fun trash(items: List<Item>, on: Boolean, p: Progress = { true }): Done =
        each(items, p) { set(it, MediaStore.MediaColumns.IS_TRASHED, if (on) 1 else 0); it.path }

    suspend fun favorite(items: List<Item>, on: Boolean): Done =
        each(items) { set(it, MediaStore.MediaColumns.IS_FAVORITE, if (on) 1 else 0); it.path }

    suspend fun delete(items: List<Item>, p: Progress = { true }): Done = each(items, p) { remove(it); it.path }

    fun remove(item: Item) {
        if (resolver.delete(item.uri, any) < 1 && File(item.path).exists() && !File(item.path).delete()) error("not deleted")
    }

    private fun set(item: Item, column: String, value: Int) {
        val v = ContentValues().apply { put(column, value) }
        if (resolver.update(item.uri, v, any) < 1) error("not changed")
    }

    /** Renames the folder itself, so other apps see the new name too. */
    suspend fun renameAlbum(dir: String, name: String, items: List<Item>): String? = withContext(Dispatchers.IO) {
        val from = File(dir)
        val to = File(from.parentFile, name)
        if (to.exists() || !from.renameTo(to)) return@withContext null
        settle(items.map { it.path } + items.map { "${to.path}/${it.name}" }, items.map { it to "${to.path}/${it.name}" })
        to.path
    }

    fun newAlbum(name: String): String? {
        val d = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), name)
        return if (d.isDirectory || d.mkdirs()) d.path else null
    }

    private suspend fun each(items: List<Item>, p: Progress = { true }, work: suspend (Item) -> String): Done = withContext(Dispatchers.IO) {
        val ok = ArrayList<Pair<Item, String>>()
        var bad = 0
        for ((i, item) in items.withIndex()) {
            if (!p(i)) break
            try { ok += item to work(item) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { bad++ }
        }
        Done(ok, bad)
    }

    /** Tells the phone's media list about changed files and carries the hearts over if it made new entries. */
    suspend fun settle(paths: List<String>, moved: List<Pair<Item, String>>) {
        val uris = scan(paths)
        moved.forEach { (item, path) ->
            val uri = uris[path] ?: return@forEach
            if (item.fav) runCatching {
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_FAVORITE, 1) }, any)
            }
        }
    }

    /** New files, with the hearts some of them had. */
    suspend fun arrived(paths: List<String>, hearts: Set<String>) {
        val uris = scan(paths)
        for (p in hearts) uris[p]?.let { runCatching { resolver.update(it, ContentValues().apply { put(MediaStore.MediaColumns.IS_FAVORITE, 1) }, any) } }
    }

    private suspend fun scan(paths: List<String>): Map<String, Uri> {
        if (paths.isEmpty()) return emptyMap()
        val found = ConcurrentHashMap<String, Uri>()
        withTimeoutOrNull(patience) {
            suspendCancellableCoroutine { c ->
                val left = java.util.concurrent.atomic.AtomicInteger(paths.size)
                MediaScannerConnection.scanFile(ctx, paths.toTypedArray(), null) { path, uri ->
                    if (uri != null) found[path] = uri
                    if (left.decrementAndGet() == 0 && c.isActive) c.resume(Unit)
                }
            }
        }
        return found
    }

    companion object {
        /** How long the phone may take to look at new files. */
        var patience = 20_000L

        /** Moves one file. Between two storages (a memory card) a plain rename isn't possible, so it copies first. */
        fun carry(from: File, to: File) {
            if (from.renameTo(to)) return
            copyFile(from, to)
            if (!from.delete()) { to.delete(); error("can't remove ${from.path}") }
        }

        fun unique(dir: File, name: String): File {
            var f = File(dir, name)
            val dot = name.lastIndexOf('.').let { if (it < 1) name.length else it }
            var n = 1
            while (f.exists()) f = File(dir, name.substring(0, dot) + " (${n++})" + name.substring(dot))
            return f
        }

        /** Writes into the file that is there. (Kotlin's copyTo would delete it first, and the phone would forget its heart.) */
        fun pour(from: File, to: File) {
            FileInputStream(from).use { i -> FileOutputStream(to).use { o -> i.copyTo(o, 1 shl 18); o.fd.sync() } }
            if (to.length() != from.length()) error("writing is incomplete")
        }

        /** Writes to a hidden name first, so a half-finished copy never looks like a photo. */
        fun copyFile(from: File, to: File) {
            val part = File(to.parentFile, ".${to.name}.part")
            try {
                FileInputStream(from).use { i -> FileOutputStream(part).use { o -> i.copyTo(o, 1 shl 18); o.fd.sync() } }
                if (part.length() != from.length()) error("copy is incomplete")
                part.setLastModified(from.lastModified())
                if (!part.renameTo(to)) error("can't name the copy")
            } finally {
                part.delete()
            }
        }
    }
}
