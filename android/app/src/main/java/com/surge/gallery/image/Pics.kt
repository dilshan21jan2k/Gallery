package com.surge.gallery.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.exifinterface.media.ExifInterface
import com.surge.gallery.Hands
import com.surge.gallery.data.Item
import com.surge.gallery.data.Vault
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A photo at screen size. A [clear] one is see-through somewhere. */
class Pic(val bmp: Bitmap?, val moving: AnimatedImageDrawable?, val w: Int, val h: Int, val stamp: Long, val clear: Boolean = false) {
    val hdr = Build.VERSION.SDK_INT >= 34 && bmp?.hasGainmap() == true
    val aspect get() = w / h.toFloat()
    /** The same picture for the way between the grid and the whole screen, where it is cut to the shape of a tile. */
    val flight: Thumb? by lazy(LazyThreadSafetyMode.NONE) { bmp?.let { Thumb(it, Thumbs.L, stamp) } }
}

/** The open photo in larger sizes, the largest last, so that zooming in finds them ready. */
class Big(val id: Long, val sizes: List<Bitmap>)

/** A sharp piece of a zoomed photo; [at] is where it belongs, as parts of the whole. */
class Patch(val id: Long, val bmp: Bitmap, val at: RectF, val turn: Int) {
    fun draw(c: Canvas, whole: RectF, paint: Paint) {
        val l = whole.left + at.left * whole.width()
        val t = whole.top + at.top * whole.height()
        val w = at.width() * whole.width()
        val h = at.height() * whole.height()
        val s = c.save()
        c.translate(l + w / 2, t + h / 2)
        c.rotate(turn.toFloat())
        val a = if (turn % 180 == 0) w else h
        val b = if (turn % 180 == 0) h else w
        c.drawBitmap(bmp, null, RectF(-a / 2, -b / 2, a / 2, b / 2), paint)
        c.restoreToCount(s)
    }
}

/** Loads the photos around the one that is open, and everything that makes it sharp when it is zoomed. */
class Pics(private val vault: Vault, private val scope: CoroutineScope, private val views: Views? = null) {
    val map = mutableStateMapOf<Long, Pic>()
    val clips = mutableStateMapOf<Long, Clip>()
    /** What the camera app wrote into the file about the kind of photo. */
    val notes = mutableStateMapOf<Long, String>()
    var big by mutableStateOf<Big?>(null)
        private set
    var patch by mutableStateOf<Patch?>(null)
        private set
    /** The largest side the screen can draw in one go. */
    var limit = 4096
    private val jobs = HashMap<Long, Job>()
    private var bigJob: Job? = null
    private var bigId = 0L
    private var bigRuns = false
    /** Somebody zooms, so the full size can't wait for a quiet moment any more. */
    private var haste = false
    /** The photo that was too much for the memory; it is sharpened piece by piece. */
    private var tooBig = 0L
    private var zoomJob: Job? = null
    private var next: Want? = null
    private var region: Region? = null

    private class Region(val id: Long, val stamp: Long, val d: BitmapRegionDecoder, val turn: Int)
    private class Want(val item: Item, val see: RectF, val px: Int)

    /** Loads the first [now] of these, in this order, and forgets everything else. */
    fun keep(items: List<Item>, w: Int, h: Int, now: Int = items.size) {
        val ids = items.map { it.id }
        map.keys.filter { it !in ids }.forEach { k -> map.remove(k)?.moving?.stop() }
        jobs.keys.filter { it !in ids }.forEach { jobs.remove(it)?.cancel() }
        for (it in items.take(now)) {
            if (it.video || jobs[it.id]?.isActive == true) continue
            val old = map[it.id]
            if (old != null && old.stamp == it.modified) continue
            jobs[it.id] = scope.launch {
                val p = withContext(few) { runCatching { load(it, w, h) }.getOrNull() } ?: return@launch
                if (bigId == it.id) leave() // it was edited
                map[it.id] = p
                p.moving?.run { repeatCount = AnimatedImageDrawable.REPEAT_INFINITE; start() }
                if (it.id !in notes) {
                    val x = withContext(Dispatchers.IO) { Meta.notes(it, vault)?.let { x -> x to Meta.clip(it, vault, x) } }
                    x?.second?.let { c -> clips[it.id] = c }
                    notes[it.id] = x?.first.orEmpty()
                }
            }
        }
    }

    private fun load(it: Item, w: Int, h: Int): Pic {
        views?.get(it, w, h)?.let { v -> return Pic(v.bmp, null, v.w, v.h, it.modified) }
        if (it.svg) {
            val d = Drawing.of(it, vault)
            val k = minOf(w / d.w.toFloat(), h / d.h.toFloat())
            val b = d.draw((d.w * k).toInt(), (d.h * k).toInt())
            return Pic(b.gpu(), null, d.w, d.h, it.modified, b.clear())
        }
        val f = Fit(true) { a, b -> minOf(w / a.toFloat(), h / b.toFloat()) }
        try {
            val d = ImageDecoder.decodeDrawable(source(it, vault), f)
            val b = (d as? BitmapDrawable)?.bitmap?.let(f::finish)
            if (b != null) views?.put(it, b, w, h, f.w, f.h)
            return Pic(b?.gpu(), d as? AnimatedImageDrawable, f.w, f.h, it.modified, b?.clear() == true)
        } finally { f.free() }
    }

    /**
     * Gets the larger sizes of the open photo ready. A usual photo is loaded whole; from a very large one half its size,
     * and for the rest [sharpen] cuts out what is on screen.
     */
    fun ready(it: Item, wait: Long) {
        val pic = map[it.id] ?: return
        if (pic.bmp == null || pic.w <= pic.bmp.width * 1.05f) return
        if (wait == 0L) { haste = true; hurry(true) }
        if (bigId == it.id && (wait > 0 || bigRuns)) return
        bigJob?.cancel()
        bigId = it.id; bigRuns = false
        bigJob = scope.launch {
            // it is ten times as much as what is on screen: never while somebody goes from photo to photo
            suspend fun quiet() { while (Hands.busy && !haste) delay(50) }
            delay(wait)
            quiet()
            bigRuns = true
            val whole = withContext(slow) { runCatching { whole(it) }.getOrNull() }
            if (whole == null) { tooBig = it.id; return@launch }
            quiet()
            val b = withContext(slow) { runCatching { enlarge(whole, pic) }.getOrNull() }
            if (b == null) { tooBig = it.id; return@launch }
            if (map[it.id] !== pic) return@launch
            big = Big(it.id, b)
            if (b.last().width < pic.w * .95f) withContext(slow) { runCatching { region(it) } }
        }
    }

    private fun whole(it: Item): Bitmap = read(it, vault, true) { w, h ->
        var k = 1f
        while (w * k * (h * k) > WHOLE || maxOf(w, h) * k > limit) k /= 2
        k
    }.let { b -> if (b.allocationByteCount > 90_000_000) neat(b) else b }

    private fun enlarge(b: Bitmap, pic: Pic): List<Bitmap> {
        val l = arrayListOf(b.gpu())
        // in between, so that a little zoom doesn't have to skip pixels
        if (b.width > pic.bmp!!.width * 2.2f) l.add(0, shrink(b, b.width / 2, b.height / 2).gpu())
        if (l.none { it === b }) b.recycle()
        return l
    }

    /** The size that fits best when the photo is drawn [px] wide. */
    fun best(id: Long, px: Float): Bitmap? {
        val small = map[id]?.bmp ?: return null
        val l = big?.takeIf { it.id == id }?.sizes ?: return small
        return if (px <= small.width * 1.02f) small else l.firstOrNull { it.width >= px * .98f } ?: l.last()
    }

    /** Cuts out the part [see] (0 to 1) of a photo, sharp at [px] screen pixels across. Asked again and again while the fingers move; the last wish counts. */
    fun sharpen(it: Item, see: RectF, px: Int) {
        next = Want(it, RectF(see), px)
        if (zoomJob?.isActive == true) return
        zoomJob = scope.launch {
            while (true) {
                val n = next ?: break
                next = null
                val pic = map[n.item.id] ?: continue
                if (pic.bmp == null || n.see.width() * pic.w <= 1 || !lacks(n, pic)) continue
                val p = withContext(slow) { runCatching { cut(n.item, pic, n.see, n.px) }.getOrNull() }
                if (p != null) patch = p
            }
        }
    }

    /** What is loaded isn't sharp enough for this. */
    private fun lacks(n: Want, pic: Pic): Boolean {
        val need = minOf(n.px / n.see.width(), pic.w.toFloat()) * .92f
        val have = big?.takeIf { it.id == n.item.id }?.sizes?.last()?.width
        // the whole photo is on its way and will do
        if (have == null && tooBig != n.item.id && pic.w.toLong() * pic.h <= WHOLE && maxOf(pic.w, pic.h) <= limit) return false
        if ((have ?: pic.bmp!!.width) >= need) return false
        val p = patch?.takeIf { it.id == n.item.id } ?: return true
        val across = (if (p.turn % 180 == 0) p.bmp.width else p.bmp.height) / p.at.width()
        return !p.at.contains(n.see) || across < need
    }

    /** Back to normal size. */
    fun flat() { next = null; zoomJob?.cancel(); patch = null }

    /** Another photo is open. */
    fun leave() {
        flat(); bigJob?.cancel(); bigId = 0; haste = false; hurry(false)
        val old = big ?: return
        big = null
        // given back at once and not some time later, in the middle of a swipe; by then nothing draws it any more
        Handler(Looper.getMainLooper()).postDelayed({ old.sizes.forEach { it.recycle() } }, 600)
    }

    private fun region(it: Item): Region? {
        region?.takeIf { r -> r.id == it.id && r.stamp == it.modified }?.let { r -> return r }
        region?.let { r -> synchronized(r) { r.d.recycle() } }
        region = null
        val e = runCatching { if (it.vault != null) vault.open(it).use { s -> ExifInterface(s) } else ExifInterface(File(it.path)) }.getOrNull()
        // a mirrored photo would need a mirrored piece; the other sizes have to do
        if (e?.isFlipped == true) return null
        val d = if (it.vault != null) vault.open(it).use { s -> val b = s.readBytes(); BitmapRegionDecoder.newInstance(b, 0, b.size) }
        else BitmapRegionDecoder.newInstance(it.path)
        return Region(it.id, it.modified, d, e?.rotationDegrees ?: 0).also { r -> region = r }
    }

    private fun cut(it: Item, pic: Pic, see: RectF, px: Int): Patch? {
        val r = region(it) ?: return null
        // a little more than what is visible, so a small move stays sharp
        val m = .12f
        val at = RectF((see.left - see.width() * m).coerceAtLeast(0f), (see.top - see.height() * m).coerceAtLeast(0f), (see.right + see.width() * m).coerceAtMost(1f), (see.bottom + see.height() * m).coerceAtMost(1f))
        val u = Rect((at.left * pic.w).toInt(), (at.top * pic.h).toInt(), (at.right * pic.w).toInt(), (at.bottom * pic.h).toInt())
        if (u.isEmpty) return null
        val raw = raw(u, pic.w, pic.h, r.turn)
        var sample = 1
        while (u.width() / (sample * 2) >= px * (at.width() / see.width())) sample *= 2
        val b = synchronized(r) {
            r.d.decodeRegion(raw, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.HARDWARE })
        } ?: return null
        return Patch(it.id, b, RectF(u.left / pic.w.toFloat(), u.top / pic.h.toFloat(), u.right / pic.w.toFloat(), u.bottom / pic.h.toFloat()), r.turn)
    }

    fun release() {
        jobs.values.forEach { it.cancel() }
        leave()
        map.values.forEach { it.moving?.stop() }
        map.clear()
        region?.let { r -> synchronized(r) { r.d.recycle() } }
        region = null
    }

    companion object {
        /** Up to this many pixels a photo is loaded whole. */
        const val WHOLE = 17_000_000L
        /** Not all at once, so that what moves on screen keeps its share. */
        private val few = Dispatchers.IO.limitedParallelism(2)
        /** One large piece of work at a time, and behind everything that moves unless there is a [hurry]. */
        @Volatile private var tid = 0
        private val slow = Executors.newSingleThreadExecutor { r -> Thread({ tid = Process.myTid(); Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "pics-large").apply { isDaemon = true } }.asCoroutineDispatcher()
        private fun hurry(on: Boolean) { if (tid != 0) runCatching { Process.setThreadPriority(tid, if (on) Process.THREAD_PRIORITY_DEFAULT else Process.THREAD_PRIORITY_BACKGROUND) } }

        /** From a piece of the upright photo, [w] by [h], to the same piece in the file, which is turned by [turn]. */
        fun raw(u: Rect, w: Int, h: Int, turn: Int) = when (turn) {
            90 -> Rect(u.top, w - u.right, u.bottom, w - u.left)
            180 -> Rect(w - u.right, h - u.bottom, w - u.left, h - u.top)
            270 -> Rect(h - u.bottom, u.left, h - u.top, u.right)
            else -> Rect(u)
        }
    }
}
