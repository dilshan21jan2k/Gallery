package com.surge.gallery.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Shader
import android.media.ThumbnailUtils
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.LruCache
import android.util.Size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.surge.gallery.Hands
import com.surge.gallery.data.Item
import com.surge.gallery.data.Vault
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.sqrt

/** The four corners of a tile, each with its own radius in pixels. */
class Corners(var tl: Float = 0f, var tr: Float = 0f, var br: Float = 0f, var bl: Float = 0f) {
    private var path: Path? = null
    private var radii: FloatArray? = null

    fun set(tl: Float, tr: Float, br: Float, bl: Float) = apply { this.tl = tl; this.tr = tr; this.br = br; this.bl = bl }
    fun all(r: Float) = set(r, r, r, r)
    /** Every corner on its way to [r]; [t] is how far. */
    fun toward(r: Float, t: Float) = set(tl + (r - tl) * t, tr + (r - tr) * t, br + (r - br) * t, bl + (r - bl) * t)

    fun draw(c: Canvas, x: Float, y: Float, w: Float, h: Float, paint: Paint) {
        if (tl == tr && tr == br && br == bl) {
            if (tl > .5f) c.drawRoundRect(x, y, x + w, y + h, tl, tl, paint) else c.drawRect(x, y, x + w, y + h, paint)
            return
        }
        val p = path ?: Path().also { path = it }
        val r = radii ?: FloatArray(8).also { radii = it }
        r[0] = tl; r[1] = tl; r[2] = tr; r[3] = tr; r[4] = br; r[5] = br; r[6] = bl; r[7] = bl
        p.rewind()
        p.addRoundRect(x, y, x + w, y + h, r, Path.Direction.CW)
        c.drawPath(p, paint)
    }
}

/** A small picture that is ready to draw. */
class Thumb(val bmp: Bitmap, val tier: Int, val stamp: Long) {
    private val shader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).also { it.shader = shader }
    private val m = Matrix()
    private var mw = -1f
    private var mh = -1f
    /** When it arrived, for the short fade; 0 when something was already on screen in its place. */
    var born = 0L

    /** Fills the box, cropping what doesn't fit, with corners of [r]. */
    fun draw(c: Canvas, x: Float, y: Float, w: Float, h: Float, r: Float, alpha: Float = 1f) = draw(c, x, y, w, h, even.all(r), alpha)

    fun draw(c: Canvas, x: Float, y: Float, w: Float, h: Float, r: Corners, alpha: Float = 1f) {
        if (w < 1 || h < 1) return
        if (w != mw || h != mh) {
            val k = maxOf(w / bmp.width, h / bmp.height)
            m.setScale(k, k)
            m.postTranslate((w - bmp.width * k) / 2, (h - bmp.height * k) / 2)
            shader.setLocalMatrix(m)
            mw = w; mh = h
        }
        paint.alpha = (alpha * 255).toInt()
        val s = c.save()
        c.translate(x, y)
        r.draw(c, 0f, 0f, w, h, paint)
        c.restoreToCount(s)
    }

    /** The picture as it looks in a box [full] wide, but only a part of it in the middle, [w] wide, with round corners. */
    fun slit(c: Canvas, x: Float, y: Float, w: Float, h: Float, full: Float, r: Float, alpha: Float) {
        if (w < .5f || h < 1) return
        if (full != mw || h != mh) {
            val k = maxOf(full / bmp.width, h / bmp.height)
            m.setScale(k, k)
            m.postTranslate((full - bmp.width * k) / 2, (h - bmp.height * k) / 2)
            shader.setLocalMatrix(m)
            mw = full; mh = h
        }
        paint.alpha = (alpha * 255).toInt()
        val a = (full - w) / 2
        val s = c.save()
        c.translate(x - a, y)
        c.drawRoundRect(a, 0f, a + w, h, r, r, paint)
        c.restoreToCount(s)
    }

    private companion object { val even = Corners() }
}

/**
 * Loads small pictures in the background, the ones on screen first. The grid asks again on every frame, so requests for
 * photos that scrolled away simply fall off the queue.
 *
 * Gallery makes these itself from the photo: the ones the phone offers are often the tiny preview the camera put into the
 * file, which has lost the note about its colors, and many are too small for big squares.
 */
class Thumbs(private val ctx: Context, private val vault: Vault) {
    companion object {
        /** Square, for 7 and 12 columns. */
        const val S = 0
        /** Whole picture, its short side half a screen wide. */
        const val M = 1
        /** Whole picture, as wide as the screen. */
        const val L = 2
        private const val QUEUE = 420
        /** How much room the kept files may take, and how many of the newest photos get theirs ahead of time. */
        private const val ROOM = 420L shl 20
        private const val AHEAD = 1500
    }

    /** Changes whenever new pictures arrived; reading it while drawing redraws then. */
    var tick by mutableIntStateOf(0)
        private set
    /** Gallery is on screen; only then are files made ahead of time. */
    @Volatile var awake = false
    /** Pictures don't fade in while the first page isn't shown yet. */
    var hidden = true

    private class Req(val key: Long, val item: Item, val tier: Int)

    private val dir = File(ctx.cacheDir, "pics").apply { mkdirs() }
    private val screen = ctx.resources.displayMetrics.run { minOf(widthPixels, heightPixels) }
    private val half = (screen / 2).coerceIn(400, 720)
    private val small = (screen * 1.1f / 7).toInt().coerceIn(150, 232)
    private val main = Handler(Looper.getMainLooper())
    private val mem = object : LruCache<Long, Thumb>(240 * 1024) {
        override fun sizeOf(key: Long, value: Thumb) = value.bmp.allocationByteCount / 1024 + 1
    }
    private val queue = LinkedHashMap<Long, Req>()
    private val busy = HashSet<Long>()
    private val bad = HashSet<Long>()
    private val waiting = HashMap<Long, MutableList<(Thumb?) -> Unit>>()
    private val gate = Object()
    /** Goes up when the list to prepare changes; the older run then stops. */
    @Volatile private var turn = 0

    init {
        repeat(Runtime.getRuntime().availableProcessors().coerceIn(3, 6)) {
            Thread {
                Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT + Process.THREAD_PRIORITY_LESS_FAVORABLE)
                work()
            }.apply { isDaemon = true; name = "thumbs-$it" }.start()
        }
    }

    private fun key(item: Item, tier: Int) = item.id * 4 + tier

    /** The picture in this size, or null; then it is on its way and [near] may have another size for now. */
    fun get(item: Item, tier: Int): Thumb? {
        val t = mem.get(key(item, tier))
        if (t == null || t.stamp != item.modified) want(item, tier)
        return t
    }

    fun peek(item: Item, tier: Int): Thumb? = mem.get(key(item, tier))

    /** Any size already in memory, the sharpest first. */
    fun near(item: Item, but: Int = -1): Thumb? {
        for (t in intArrayOf(L, M, S)) if (t != but) mem.get(key(item, t))?.let { return it }
        return null
    }

    fun want(item: Item, tier: Int) {
        val k = key(item, tier)
        synchronized(gate) {
            if (k in busy || k * 31 + item.modified in bad) return
            queue.remove(k)
            queue[k] = Req(k, item, tier)
            while (queue.size > QUEUE) queue.remove(queue.keys.first())
            gate.notify()
        }
    }

    /** Nothing on screen waits for its picture. */
    val idle get() = synchronized(gate) { queue.isEmpty() && busy.isEmpty() }

    /** Calls back on the main thread once the picture is there. */
    fun await(item: Item, tier: Int, then: (Thumb?) -> Unit) {
        get(item, tier)?.let { return then(it) }
        waiting.getOrPut(key(item, tier)) { ArrayList() } += then
    }

    fun trim() = mem.trimToSize(40 * 1024)

    /** Forgets Private pictures when leaving. */
    fun dropPrivate() = mem.snapshot().keys.filter { it < 0 }.forEach { mem.remove(it) }

    private fun work() {
        while (true) {
            val r = synchronized(gate) {
                while (queue.isEmpty()) gate.wait()
                queue.remove(queue.keys.last())!!.also { busy += it.key }
            }
            var made: Bitmap? = null
            val b = try { decode(r.item, r.tier) { made = it } } catch (_: Throwable) { null }
            val t = b?.let { Thumb(it, r.tier, r.item.modified) }
            main.post {
                synchronized(gate) { busy -= r.key; if (t == null) bad += r.key * 31 + r.item.modified }
                if (t != null) {
                    if (!hidden && near(r.item) == null) t.born = SystemClock.uptimeMillis()
                    mem.put(r.key, t)
                }
                tick++
                waiting.remove(r.key)?.forEach { it(t) }
            }
            made?.let { keep(r.item, it, r.tier == M) }
        }
    }

    /** [fresh] gets the picture when it was made just now and belongs into a file. */
    private fun decode(item: Item, tier: Int, fresh: (Bitmap) -> Unit): Bitmap? {
        if (tier == L && !(item.video && item.vault != null)) return large(item)
        val m = file(item, 'm')
        if (item.vault == null) (if (tier == S) file(item, 's') else m).takeIf { it.exists() }?.let { f ->
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.HARDWARE })?.let { return it }
            f.delete()
        }
        val old = item.vault != null || m.exists()
        val b = soft(item) ?: return null
        // these can't be kept as a normal picture
        if (b.glows()) return b.gpu()
        if (!old) fresh(b) else if (tier == S && item.vault == null) keep(item, b, false)
        return (if (tier == S) square(b) else b).gpu()
    }

    /** [kind] is s or m. Up to 1.0.16 see-through pictures were kept with something solid behind them, so all that could be one have other letters now. */
    private fun file(item: Item, kind: Char) = File(dir, "${item.id}-${item.modified / 1000}${if (!item.glass) kind else if (kind == 's') 't' else 'n'}")

    private fun square(b: Bitmap): Bitmap {
        val n = minOf(b.width, b.height)
        val x = (b.width - n) / 2
        val y = (b.height - n) / 2
        return minOf(n, small).let { shrink(b, it, it, Rect(x, y, x + n, y + n)) }
    }

    /** Writes the small files of a picture, the bigger one only when it is [both]. */
    private fun keep(item: Item, b: Bitmap, both: Boolean) {
        write(file(item, 's'), square(b), 88)
        if (both) write(file(item, 'm'), b, 90)
    }

    private fun write(f: File, b: Bitmap, quality: Int) {
        val part = File(dir, "${f.name}.${Thread.currentThread().id}")
        try {
            part.outputStream().use { b.pack(it, quality) }
            part.renameTo(f)
        } catch (_: Exception) {
            part.delete()
        }
    }

    /**
     * The middle size with pixels that can be read, from its file or made new. Null when the photo is gone: the camera
     * gives some of them a new name a moment after they were taken, and other apps move and delete them too.
     */
    fun soft(item: Item): Bitmap? = runCatching {
        if (item.vault != null) vault.thumb(item) { packed(make(item)) }?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        else file(item, 'm').takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) } ?: make(item)
    }.getOrNull()

    private fun make(item: Item): Bitmap {
        val b = if (item.video) video(item, half) else read(item, vault, true) { w, h ->
            val k = half / minOf(w, h).toFloat()
            // very long pictures get smaller instead of enormous
            k * minOf(1f, sqrt(half * half * 2.3f / (w * k * h * k)))
        }
        return if (b.glows()) b else neat(b)
    }

    /** A picture from a video whose short side is [side]. */
    private fun video(item: Item, side: Int): Bitmap {
        val a = if (item.w > 0 && item.h > 0) maxOf(item.w, item.h) / minOf(item.w, item.h).toFloat() else 16 / 9f
        val n = (side * a.coerceIn(1f, 2.4f)).toInt() + 1
        return ThumbnailUtils.createVideoThumbnail(File(item.path), Size(n, n), null)
    }

    private fun large(item: Item): Bitmap {
        return (if (item.video) video(item, screen) else read(item, vault, false) { w, h -> minOf(screen / w.toFloat(), screen * 2 / h.toFloat()) }).gpu()
    }

    /** The whole picture with pixels that can be read, up to 4096 on its longer side, for cutting something out of it. */
    fun full(item: Item): Bitmap = neat(if (item.video) video(item, 1080).run { if (config == Bitmap.Config.HARDWARE) copy(Bitmap.Config.ARGB_8888, false) else this }
        else read(item, vault, true) { w, h -> minOf(1f, 4096f / maxOf(w, h)) })

    private fun packed(b: Bitmap) = ByteArrayOutputStream().also { neat(b).pack(it, 90) }.toByteArray()

    /** The picture Private keeps next to the encrypted file. */
    fun forVault(item: Item): ByteArray? = runCatching { soft(item)?.let(::packed) }.getOrNull()

    /** Removes the files of a photo that went into Private. */
    fun forget(item: Item) { file(item, 's').delete(); file(item, 'm').delete() }

    /** Removes files of photos that are gone, and the oldest ones when they take too much room. */
    fun sweep(items: List<Item>) {
        val ids = items.associate { it.id to it.glass }
        File(ctx.cacheDir, "small").deleteRecursively() // from 1.0.0
        val l = dir.listFiles()?.filter { f -> (ids[f.name.substringBefore('-').toLongOrNull()]?.let { glass -> f.name.last() in if (glass) "tn" else "sm" } == true).also { if (!it) f.delete() } } ?: return
        var room = l.sumOf { it.length() }
        if (room > ROOM) for (f in l.filter { it.name.last() in "mn" }.sortedBy { it.lastModified() }) { room -= f.length(); f.delete(); if (room < ROOM * 3 / 4) break }
    }

    fun room() = dir.listFiles().orEmpty().sumOf { it.length() }

    /** Deletes all kept files; they come back when they are needed. */
    fun clear() { dir.listFiles()?.forEach { it.delete() } }

    /** Makes the files of photos that have none yet, one after the other, whenever there is nothing else to do. */
    fun prepare(items: List<Item>) {
        val mine = ++turn
        Thread {
            Process.setThreadPriority(Process.THREAD_PRIORITY_LOWEST)
            val power = ctx.getSystemService(PowerManager::class.java)
            val have = dir.list().orEmpty().toHashSet()
            for ((i, it) in items.withIndex()) {
                if (mine != turn) return@Thread
                if (it.vault != null || file(it, 's').name in have && (i >= AHEAD || file(it, 'm').name in have)) continue
                while (mine == turn && (!awake || Hands.busy || power.isPowerSaveMode || synchronized(gate) { queue.isNotEmpty() || busy.isNotEmpty() })) Thread.sleep(700)
                runCatching { soft(it)?.takeIf { b -> !b.glows() }?.let { b -> keep(it, b, i < AHEAD) } }
                Thread.sleep(8)
            }
        }.apply { isDaemon = true; name = "thumbs-ahead"; start() }
    }
}
