package com.surge.gallery.image

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.hardware.DataSpace
import android.os.Build
import com.surge.gallery.data.Item
import com.surge.gallery.data.Vault
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Semaphore
import kotlin.math.roundToInt

// How pictures are read so that they look right: their own colors are kept, and nothing is skipped when they get smaller.

private val P3 = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
private val SRGB = ColorSpace.get(ColorSpace.Named.SRGB)

/** For these the phone only picks every second or third pixel when asked for a smaller picture, which makes text and fine lines ragged. */
private val SKIPS = setOf("image/png", "image/heif", "image/heic", "image/avif", "image/gif", "image/bmp", "image/x-ms-bmp", "image/vnd.wap.wbmp", "image/x-icon")
/** Very large ones of that kind need a lot of memory for a moment, so only one at a time. */
private val huge = Semaphore(1)

fun source(item: Item, vault: Vault): ImageDecoder.Source =
    if (item.vault != null) ImageDecoder.createSource(ByteBuffer.wrap(vault.open(item).use { it.readBytes() }))
    else ImageDecoder.createSource(File(item.path))

/** Reads a picture smaller by the factor that [scale] gives for its size, whatever kind of file it is in. */
fun read(item: Item, vault: Vault, soft: Boolean, scale: (Int, Int) -> Float): Bitmap {
    if (!item.svg) return decode(source(item, vault), soft, scale)
    val b = Drawing.of(item, vault).run { val k = scale(w, h).coerceAtMost(1f); draw((w * k).roundToInt(), (h * k).roundToInt()) }
    return if (soft) b else b.gpu()
}

/** Reads a picture smaller by the factor that [scale] gives for its size. */
class Fit(private val soft: Boolean, private val scale: (Int, Int) -> Float) : ImageDecoder.OnHeaderDecodedListener {
    /** The size of the picture itself. */
    var w = 0; private set
    var h = 0; private set
    private var tw = 0
    private var th = 0
    private var held = false

    override fun onHeaderDecoded(d: ImageDecoder, info: ImageDecoder.ImageInfo, s: ImageDecoder.Source) {
        w = info.size.width; h = info.size.height
        val k = scale(w, h).coerceAtMost(1f)
        tw = (w * k).roundToInt().coerceAtLeast(1); th = (h * k).roundToInt().coerceAtLeast(1)
        // a photo that is cut off at the end still shows what is there
        d.setOnPartialImageListener { true }
        d.allocator = if (soft) ImageDecoder.ALLOCATOR_SOFTWARE else ImageDecoder.ALLOCATOR_DEFAULT
        if (k >= 1f) return
        // finish() does the last step
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        if (info.isAnimated || info.mimeType in SKIPS) {
            if (w.toLong() * h > 20_000_000) { huge.acquire(); held = true }
            if (w.toLong() * h > 60_000_000 && tw * 2 <= w) d.setTargetSampleSize(2)
        } else {
            // a JPEG is averaged for halves, quarters and eighths only; for any other size pixels would be skipped here as well
            var n = 1
            while (n < 8 && w / (n * 2) >= tw && h / (n * 2) >= th) n *= 2
            if (n > 1) d.setTargetSampleSize(n)
        }
    }

    fun finish(b: Bitmap): Bitmap = when {
        b.width <= tw || b.height <= th -> if (soft) b else b.gpu()
        soft -> shrink(b, tw, th)
        else -> shrink(b, tw, th).gpu()
    }

    fun free() { if (held) { held = false; huge.release() } }
}

fun decode(src: ImageDecoder.Source, soft: Boolean, scale: (Int, Int) -> Float): Bitmap {
    val f = Fit(soft, scale)
    return try { f.finish(ImageDecoder.decodeBitmap(src, f)) } finally { f.free() }
}

fun Bitmap.gpu(): Bitmap {
    if (config == Bitmap.Config.HARDWARE) return this
    val b = copy(Bitmap.Config.HARDWARE, false) ?: return this
    if (Build.VERSION.SDK_INT >= 34 && hasGainmap() && !b.hasGainmap()) b.gainmap = gainmap
    return b
}

/** Makes it smaller in halves, every new pixel the average of four, so that fine lines don't turn into patterns. */
fun shrink(b: Bitmap, w: Int, h: Int, from: Rect = Rect(0, 0, b.width, b.height)): Bitmap {
    var s = b
    var r = from
    while (r.width() >= 2 * w && r.height() >= 2 * h) {
        s = redraw(s, r, maxOf(w, (r.width() + 1) / 2), maxOf(h, (r.height() + 1) / 2))
        r = Rect(0, 0, s.width, s.height)
    }
    if (r.width() != w || r.height() != h || s === b && r.width() * r.height() != b.width * b.height) s = redraw(s, r, w, h)
    if (Build.VERSION.SDK_INT >= 34 && s !== b && from.width() == b.width && from.height() == b.height) b.gainmap?.let { s.gainmap = it }
    return s
}

private fun redraw(b: Bitmap, from: Rect, w: Int, h: Int, back: Int = 0, space: ColorSpace = b.space()): Bitmap {
    val config = if (b.config == Bitmap.Config.RGBA_F16 && back == 0) Bitmap.Config.RGBA_F16 else Bitmap.Config.ARGB_8888
    val out = Bitmap.createBitmap(w, h, config, back == 0 && b.hasAlpha(), space)
    Canvas(out).apply {
        if (back != 0) drawColor(back)
        drawBitmap(b, from, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
    }
    return out
}

/** Its own colors, or the closest kind a picture in memory can have. */
private fun Bitmap.space(): ColorSpace {
    val c = colorSpace as? ColorSpace.Rgb ?: return SRGB
    return if (c.transferParameters != null) c else if (c.isWideGamut) P3 else SRGB
}

/** Recorded in one of the HDR formats, which only the screen itself can turn into normal brightness. */
fun Bitmap.glows(): Boolean {
    val c = colorSpace ?: return false
    if (Build.VERSION.SDK_INT < 33) return false
    val t = DataSpace.getTransfer(c.dataSpace)
    return t == DataSpace.TRANSFER_ST2084 || t == DataSpace.TRANSFER_HLG
}

/** Ready to be kept as a small JPEG: solid, without extra brightness, and in Display P3 when its colors go beyond sRGB. */
fun plain(b: Bitmap): Bitmap {
    val space = if (b.colorSpace?.isWideGamut == true) P3 else SRGB
    val out = if (!b.hasAlpha() && b.config == Bitmap.Config.ARGB_8888 && b.colorSpace == space) b
    else redraw(b, Rect(0, 0, b.width, b.height), b.width, b.height, backing(b).takeIf { it != 0 } ?: Color.WHITE, space)
    if (Build.VERSION.SDK_INT >= 34 && out.hasGainmap()) out.gainmap = null
    return out
}

/** Something behind the picture shows through it somewhere. Many could be see-through without being it, so every pixel is looked at, or every third row of a large one. */
fun Bitmap.clear(): Boolean {
    if (!hasAlpha()) return false
    val b = if (config == Bitmap.Config.HARDWARE) copy(Bitmap.Config.ARGB_8888, false) ?: return true else this
    val row = IntArray(b.width)
    for (y in 0 until b.height step if (b.height > 1500) 3 else 1) {
        b.getPixels(row, 0, b.width, 0, y, b.width, 1)
        for (p in row) if (p ushr 24 < 250) return true
    }
    return false
}

/** Like [plain], but what is see-through stays like that. It fits into a PNG then, and all others into a JPEG. */
fun neat(b: Bitmap): Bitmap {
    if (!b.clear()) return plain(b)
    val space = if (b.colorSpace?.isWideGamut == true) P3 else SRGB
    return if (b.config == Bitmap.Config.ARGB_8888 && b.colorSpace == space) b else redraw(b, Rect(0, 0, b.width, b.height), b.width, b.height, 0, space)
}

/** Writes a picture that is [neat]. */
fun Bitmap.pack(o: java.io.OutputStream, quality: Int) = if (hasAlpha()) compress(Bitmap.CompressFormat.PNG, 100, o) else compress(Bitmap.CompressFormat.JPEG, quality, o)

/** What belongs behind a see-through picture on paper, or where it has to become solid: white, or dark gray when the picture itself is light. 0 when it isn't see-through. */
fun backing(b: Bitmap): Int {
    if (!b.hasAlpha()) return 0
    var clear = false
    var light = 0.0
    var sum = 0.0
    for (y in 0 until 48) for (x in 0 until 48) {
        val p = b.getPixel((x * 2 + 1) * b.width / 96, (y * 2 + 1) * b.height / 96)
        val a = Color.alpha(p)
        if (a < 250) clear = true
        light += a * (.3 * Color.red(p) + .59 * Color.green(p) + .11 * Color.blue(p)); sum += a
    }
    return if (!clear) 0 else if (sum > 0 && light / sum > 190) 0xFF2B2B2B.toInt() else Color.WHITE
}
