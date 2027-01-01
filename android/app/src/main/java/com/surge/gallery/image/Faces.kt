package com.surge.gallery.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import com.surge.gallery.data.Item
import com.surge.gallery.data.Vault
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt
import org.tensorflow.lite.Interpreter

/**
 * A face in a photo. [l], [t], [r] and [b] are parts of the photo's width and height. [fit] says how good a picture of
 * somebody it makes. A [weak] one is too blurry to tell for sure who it is. [code] describes it with 512 numbers; the more alike
 * those of two faces are, the more likely it is the same person.
 */
class Found(val l: Float, val t: Float, val r: Float, val b: Float, val fit: Float, val weak: Boolean, val code: ByteArray)

/** Finds the faces in a photo. */
interface Eyes {
    fun look(item: Item): List<Found>
    /** Gives the memory back until the next look. */
    fun rest()

    companion object {
        /** Tests without a phone put something else here. */
        var make: (Context, Vault) -> Eyes = { c, v -> PhoneEyes(c, v) }
    }
}

/** Two small neural networks that run on the phone itself: YuNet finds the faces, GhostFaceNet describes them. Nothing goes over the internet. */
class PhoneEyes(private val ctx: Context, private val vault: Vault) : Eyes {
    private class Net(ctx: Context, name: String, input: Int, output: Int) {
        private val model = ctx.assets.open(name).use { it.readBytes() }.let { b -> ByteBuffer.allocateDirect(b.size).order(ByteOrder.nativeOrder()).put(b).rewind() as ByteBuffer }
        private val run = Interpreter(model, Interpreter.Options().setNumThreads(1))
        private val a = ByteBuffer.allocateDirect(input * 4).order(ByteOrder.nativeOrder())
        private val z = ByteBuffer.allocateDirect(output * 4).order(ByteOrder.nativeOrder())
        val from: FloatBuffer = a.asFloatBuffer()
        val to: FloatBuffer = z.asFloatBuffer()
        fun go() { a.rewind(); z.rewind(); run.run(a, z) }
        fun close() = run.close()
    }

    /** A face as it was found: a box and five points (eyes, nose, corners of the mouth) in pixels of the picture. */
    private class Raw(val sure: Float, val x: Float, val y: Float, val w: Float, val h: Float, val p: FloatArray) {
        fun over(o: Raw): Float {
            val a = (minOf(x + w, o.x + o.w) - maxOf(x, o.x)).coerceAtLeast(0f) * (minOf(y + h, o.y + o.h) - maxOf(y, o.y)).coerceAtLeast(0f)
            return a / (w * h + o.w * o.h - a)
        }
    }

    private var find: Net? = null
    private var tell: Net? = null
    private val sheet by lazy { Bitmap.createBitmap(N, N, Bitmap.Config.ARGB_8888) }
    private val px = IntArray(N * N)
    private val row = FloatArray(N * N * 3)

    override fun rest() { find?.close(); tell?.close(); find = null; tell = null }

    private fun read(item: Item, long: Int): Bitmap? = try { decode(source(item, vault), true) { w, h -> long.toFloat() / maxOf(w, h) } } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }

    override fun look(item: Item): List<Found> {
        if (item.svg) return emptyList()
        val b = read(item, LONG) ?: return emptyList()
        var l = find(b, N, .7f)
        // a face that fills the photo is easier to see from farther away
        if (l.isEmpty()) l = find(b, N * 2 / 5, .8f)
        l = l.filter { it.w >= 22 }.sortedByDescending { it.w }.take(40)
        if (l.isEmpty()) return emptyList()
        // the small ones in a group are looked at more closely
        val real = maxOf(item.w, item.h, b.width, b.height).toFloat() / maxOf(b.width, b.height)
        val near = if (real > 1.4f && l.any { it.w < 70 }) read(item, LONG * 2) else null
        return l.map { f -> if (near != null && f.w < 70) tell(near, f, near.width.toFloat() / b.width, b, real) else tell(b, f, 1f, b, real) }
    }

    private fun find(b: Bitmap, side: Int, least: Float): List<Raw> {
        val net = find ?: Net(ctx, "find.tflite", N * N * 3, ROWS * 16).also { find = it }
        val k = side.toFloat() / maxOf(b.width, b.height)
        val w = (b.width * k).roundToInt().coerceAtLeast(1)
        val h = (b.height * k).roundToInt().coerceAtLeast(1)
        sheet.eraseColor(0xFF000000.toInt())
        Canvas(sheet).drawBitmap(if (k < 1f) shrink(b, w, h) else b, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        sheet.getPixels(px, 0, N, 0, 0, N, N)
        for (i in px.indices) { val p = px[i]; row[i * 3] = (p and 255).toFloat(); row[i * 3 + 1] = (p shr 8 and 255).toFloat(); row[i * 3 + 2] = (p shr 16 and 255).toFloat() }
        net.from.rewind(); net.from.put(row)
        net.go()
        val o = FloatArray(16)
        val all = ArrayList<Raw>()
        net.to.rewind()
        for (s in intArrayOf(8, 16, 32)) for (y in 0 until N / s) for (x in 0 until N / s) {
            net.to.get(o)
            val sure = sqrt(o[14].coerceIn(0f, 1f) * o[15].coerceIn(0f, 1f))
            if (sure < least) continue
            val fw = exp(o[2]) * s / k
            val fh = exp(o[3]) * s / k
            all += Raw(sure, (x + o[0]) * s / k - fw / 2, (y + o[1]) * s / k - fh / 2, fw, fh, FloatArray(10) { i -> (o[4 + i] + if (i % 2 == 0) x else y) * s / k })
        }
        all.sortByDescending { it.sure }
        val out = ArrayList<Raw>()
        for (f in all) if (out.none { it.over(f) > .3f }) out += f
        return out
    }

    /** Turns and moves the face [f] so that its eyes, nose and mouth are where the network knows them, and describes it. [z] is how much larger [b] is than the picture it was found in. */
    private fun tell(b: Bitmap, f: Raw, z: Float, small: Bitmap, real: Float): Found {
        val net = tell ?: Net(ctx, "tell.tflite", 112 * 112 * 3, 512).also { tell = it }
        val p = FloatArray(10) { f.p[it] * z }
        var mx = 0f; var my = 0f; var tx = 0f; var ty = 0f
        for (i in 0 until 5) { mx += p[i * 2] / 5; my += p[i * 2 + 1] / 5; tx += SPOTS[i * 2] / 5; ty += SPOTS[i * 2 + 1] / 5 }
        var d = 0f; var c = 0f; var s = 0f
        for (i in 0 until 5) {
            val ax = p[i * 2] - mx; val ay = p[i * 2 + 1] - my
            val bx = SPOTS[i * 2] - tx; val by = SPOTS[i * 2 + 1] - ty
            d += ax * ax + ay * ay; c += ax * bx + ay * by; s += ax * by - ay * bx
        }
        d = d.coerceAtLeast(1e-3f); c /= d; s /= d
        // made larger at first when it has to shrink a lot, or fine lines would turn into patterns
        var n = 1
        while (hypot(c, s) * n < .5f && n < 16) n *= 2
        val m = Matrix().apply { setValues(floatArrayOf(c * n, -s * n, (tx - c * mx + s * my) * n, s * n, c * n, (ty - s * mx - c * my) * n, 0f, 0f, 1f)) }
        var face = Bitmap.createBitmap(112 * n, 112 * n, Bitmap.Config.ARGB_8888)
        face.eraseColor(0xFF000000.toInt())
        Canvas(face).drawBitmap(b, m, Paint(Paint.FILTER_BITMAP_FLAG))
        if (n > 1) face = shrink(face, 112, 112)
        val v = IntArray(112 * 112).also { face.getPixels(it, 0, 112, 0, 0, 112, 112) }
        val a = FloatArray(112 * 112 * 3)
        for (i in v.indices) { val q = v[i]; a[i * 3] = ((q shr 16 and 255) - 127.5f) / 128; a[i * 3 + 1] = ((q shr 8 and 255) - 127.5f) / 128; a[i * 3 + 2] = ((q and 255) - 127.5f) / 128 }
        net.from.rewind(); net.from.put(a)
        net.go()
        val e = FloatArray(512).also { net.to.rewind(); net.to.get(it) }
        var len = 0f
        for (x in e) len += x * x
        len = sqrt(len).coerceAtLeast(1e-6f)
        val weak = crisp(v) < 1f
        // looking to the side, the nose is no longer between the eyes
        fun x(i: Int) = c * p[i * 2] - s * p[i * 2 + 1]
        val front = 1 - (abs(x(2) - (x(0) + x(1)) / 2) / abs(x(1) - x(0)).coerceAtLeast(1f) * 1.6f).coerceAtMost(.9f)
        val w = small.width.toFloat()
        val h = small.height.toFloat()
        val whole = f.x > -.04f * f.w && f.y > -.04f * f.h && f.x + f.w < w + .04f * f.w && f.y + f.h < h + .04f * f.h
        val fit = minOf(f.w * real, 420f) / 420 * f.sure * f.sure * front * (if (whole) 1f else .5f) * if (weak) .05f else 1f
        return Found((f.x / w).coerceIn(0f, 1f), (f.y / h).coerceIn(0f, 1f), ((f.x + f.w) / w).coerceIn(0f, 1f), ((f.y + f.h) / h).coerceIn(0f, 1f), fit, weak, ByteArray(512) { (e[it] / len * STEP).roundToInt().coerceIn(-127, 127).toByte() })
    }

    companion object {
        /** The photo goes into a square of this size to look for faces, */
        const val N = 448
        private const val ROWS = (N / 8) * (N / 8) + (N / 16) * (N / 16) + (N / 32) * (N / 32)
        /** and is read with this length: a quarter of what most phones take, which is the quickest to read. */
        private const val LONG = 1008
        /** The numbers of a [Found.code] are parts of one, times this. */
        const val STEP = 512f
        /** Where eyes, nose and the corners of the mouth belong in the picture of 112 by 112. */
        private val SPOTS = floatArrayOf(38.2946f, 51.6963f, 73.5318f, 51.5014f, 56.0252f, 71.7366f, 41.5493f, 92.3655f, 70.7299f, 92.2041f)

        /** How much fine detail the face has: below 1 it is a blur. */
        fun crisp(v: IntArray): Float {
            fun g(x: Int, y: Int) = v[y * 112 + x].let { (it shr 16 and 255) * .299f + (it shr 8 and 255) * .587f + (it and 255) * .114f }
            var s = 0.0; var q = 0.0; var a = 0.0; var b = 0.0; var n = 0
            for (y in 17 until 111) for (x in 17 until 95) {
                val m = g(x, y)
                val e = 4 * m - g(x - 1, y) - g(x + 1, y) - g(x, y - 1) - g(x, y + 1)
                s += e; q += e * e; a += m; b += m * m; n++
            }
            return ((q / n - s / n * (s / n)) / maxOf(60.0, b / n - a / n * (a / n)) * 100).toFloat()
        }
    }
}
