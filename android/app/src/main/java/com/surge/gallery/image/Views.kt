package com.surge.gallery.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.BitmapDrawable
import android.os.PowerManager
import android.os.Process
import com.surge.gallery.Hands
import com.surge.gallery.data.Item
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Photos as large as the screen, ready to be shown. A camera's picture has ten times as many pixels as the screen; reading all of them for every
 * photo somebody swipes to keeps the phone busy just when everything should glide. So the result is kept, with its colors and its extra brightness.
 * Nothing of Private is ever written here.
 */
class Views(private val ctx: Context, private val thumbs: Thumbs) {
    /** [w] and [h] are the size of the photo itself. */
    class View(val bmp: Bitmap, val w: Int, val h: Int)

    private val dir = File(ctx.cacheDir, "views").apply { mkdirs() }
    private val quiet = Executors.newSingleThreadExecutor { r -> Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "views").apply { isDaemon = true } }
    private val queued = AtomicInteger()
    @Volatile private var turn = 0
    /** The screen when it is held upright; only for that are pictures kept. */
    @Volatile private var box = 0 to 0

    private fun file(it: Item) = File(dir, "${it.id}-${it.modified / 1000}v")
    private fun can(it: Item) = it.vault == null && it.id > 0 && !it.video && !it.gif && !it.svg

    /** The kept picture of [it] for a screen of [w] by [h]; null when there is none. */
    fun get(it: Item, w: Int, h: Int): View? {
        if (!can(it) || w > h) return null
        val f = file(it)
        return try {
            val b = f.readBytes()
            f.setLastModified(System.currentTimeMillis())
            val head = ByteBuffer.wrap(b)
            if (head.int != MARK || head.int != w || head.int != h) { f.delete(); return null }
            val pw = head.int; val ph = head.int
            View(ImageDecoder.decodeBitmap(ImageDecoder.createSource(head.slice())) { d, _, _ -> d.allocator = ImageDecoder.ALLOCATOR_DEFAULT }, pw, ph)
        } catch (_: java.io.FileNotFoundException) { null } catch (_: Exception) { f.delete(); null }
    }

    /** How large the screen is, before the first photo is opened. */
    fun screen(w: Int, h: Int) { if (box.first == 0) box = minOf(w, h) to maxOf(w, h) }

    /** Whether it is worth keeping: only what takes long to read again. */
    private fun worth(b: Bitmap, pw: Int, ph: Int) = !b.hasAlpha() && !b.glows() && pw.toLong() * ph > b.width.toLong() * b.height * 3 / 2

    /** Keeps [b], which was just made for a screen of [w] by [h] from a photo of [pw] by [ph]. It is written later, in a quiet moment. */
    fun put(it: Item, b: Bitmap, w: Int, h: Int, pw: Int, ph: Int) {
        if (!can(it) || w > h) return
        box = w to h
        // somebody hurries through hundreds of photos: these come back another time
        if (!worth(b, pw, ph) || queued.get() > 5) return
        queued.incrementAndGet()
        quiet.execute { try { calm(); write(it, b, w, h, pw, ph) } finally { queued.decrementAndGet() } }
    }

    private val gone = HashSet<Long>()
    private fun calm() { var n = 0; while (Hands.busy && n++ < 100) Thread.sleep(150) }

    private fun write(it: Item, b: Bitmap, w: Int, h: Int, pw: Int, ph: Int) {
        val part = File(dir, "${it.id}.part")
        try {
            part.outputStream().buffered().use { o ->
                o.write(ByteBuffer.allocate(20).putInt(MARK).putInt(w).putInt(h).putInt(pw).putInt(ph).array())
                b.compress(Bitmap.CompressFormat.JPEG, 95, o)
            }
            // it may have gone into Private while this was being written
            synchronized(gone) { if (it.id in gone || !File(it.path).exists()) part.delete() else part.renameTo(file(it)) }
        } catch (_: Exception) { part.delete() }
    }

    /** Makes them for the newest photos, one after the other, while nothing else is going on. */
    fun prepare(items: List<Item>) {
        val (w, h) = box
        if (w <= 0 || h <= w) return
        val mine = ++turn
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_LOWEST)
            val power = ctx.getSystemService(PowerManager::class.java)
            for (it in items.asSequence().filter(::can).take(AHEAD)) {
                if (mine != turn) return@Thread
                if (file(it).exists()) continue
                while (mine == turn && (!thumbs.awake || Hands.busy || power.isPowerSaveMode || !thumbs.idle)) Thread.sleep(900)
                if (mine != turn) return@Thread
                runCatching {
                    val f = Fit(true) { a, b -> minOf(w / a.toFloat(), h / b.toFloat()) }
                    try {
                        // one that moves isn't a picture to keep
                        val b = (ImageDecoder.decodeDrawable(ImageDecoder.createSource(File(it.path)), f) as? BitmapDrawable)?.bitmap?.let(f::finish)
                        if (b != null && worth(b, f.w, f.h)) write(it, b, w, h, f.w, f.h)
                    } finally { f.free() }
                }
                Thread.sleep(60)
            }
        }, "views-ahead").apply { isDaemon = true; start() }
    }

    /** Removes those of photos that are gone or were changed, and the ones that weren't looked at for the longest time when they take too much room. */
    fun sweep(items: List<Item>) {
        val names = items.mapTo(HashSet()) { file(it).name }
        val l = dir.listFiles()?.filter { f -> (f.name in names).also { if (!it) f.delete() } } ?: return
        var room = l.sumOf { it.length() }
        if (room > ROOM) for (f in l.sortedBy { it.lastModified() }) { room -= f.length(); f.delete(); if (room < ROOM * 4 / 5) break }
    }

    /** For photos that go into Private: nothing of them may stay here, nor come later. */
    fun forget(it: Item) { synchronized(gone) { gone += it.id; file(it).delete() } }
    fun room() = dir.listFiles().orEmpty().sumOf { it.length() }
    fun clear() { turn++; dir.listFiles()?.forEach { it.delete() } }

    companion object {
        private const val MARK = 0x47560001
        /** How many of the newest photos get theirs ahead of time, and how much room all of them may take. */
        private const val AHEAD = 400
        private const val ROOM = 700L shl 20
    }
}
