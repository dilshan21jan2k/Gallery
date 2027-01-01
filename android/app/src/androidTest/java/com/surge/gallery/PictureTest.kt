package com.surge.gallery

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.Gainmap
import android.graphics.ImageDecoder
import android.graphics.RectF
import android.os.Build
import android.os.Environment
import android.util.Log
import android.util.Size
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.surge.gallery.data.Item
import com.surge.gallery.data.Library
import com.surge.gallery.image.Pics
import com.surge.gallery.image.Thumbs
import com.surge.gallery.image.decode
import com.surge.gallery.image.gpu
import com.surge.gallery.image.plain
import com.surge.gallery.image.shrink
import com.surge.gallery.image.source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Do pictures keep their colors and fine lines, in the grid and zoomed? Needs tools/qphotos.py's files in Pictures/Quality. */
@RunWith(AndroidJUnit4::class)
class PictureTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val app = ins.targetContext.applicationContext as App
    private val m get() = app.model
    private val dir = Environment.getExternalStorageDirectory().path + "/Pictures/Quality"
    private val items by lazy { kotlinx.coroutines.runBlocking { Library.load(app) }.items.filter { it.dir == dir }.associateBy { File(it.path).name } }
    private val wide = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
    private val want = listOf(intArrayOf(255, 0, 0), intArrayOf(0, 255, 0), intArrayOf(0, 0, 255), intArrayOf(255, 120, 0), intArrayOf(0, 220, 180), intArrayOf(230, 0, 140), intArrayOf(128, 128, 128), intArrayOf(250, 220, 40))
    private fun say(s: String) = Log.i("PictureTest", s)
    private fun Bitmap.soft() = if (config == Bitmap.Config.HARDWARE) copy(Bitmap.Config.ARGB_8888, false) else this
    private fun <T> ui(f: () -> T): T { var r: T? = null; ins.runOnMainSync { r = f() }; @Suppress("UNCHECKED_CAST") return r as T }
    private fun until(what: String, f: () -> Boolean) { val end = System.currentTimeMillis() + 90_000; while (!ui(f)) { check(System.currentTimeMillis() < end) { "waited too long: $what" }; Thread.sleep(50) } }

    /** The largest difference to the colors that were put in, 0 to 255. */
    private fun off(b: Bitmap): Int {
        val s = b.soft()
        return want.indices.maxOf { i ->
            val c = s.getColor(((i % 4 + .5f) * s.width / 4).toInt(), ((i / 4 + .5f) * s.height / 2).toInt()).convert(wide)
            maxOf(abs(c.red() * 255 - want[i][0]), abs(c.green() * 255 - want[i][1]), abs(c.blue() * 255 - want[i][2])).roundToInt()
        }
    }

    /** False patterns: the rings are far too fine for a small picture, so away from the middle it should be even gray. */
    private fun pattern(b: Bitmap): Int {
        val s = b.soft()
        var n = 0; var sum = 0.0; var sq = 0.0
        for (y in 0 until s.height) for (x in 0 until s.width) {
            val dx = x / s.width.toFloat() - .5f; val dy = y / s.height.toFloat() - .5f
            if (dx * dx + dy * dy < .12f) continue
            val v = Color.green(s.getPixel(x, y)).toDouble(); n++; sum += v; sq += v * v
        }
        return sqrt(sq / n - sum / n * (sum / n)).roundToInt()
    }

    private fun old(it: Item) = app.contentResolver.loadThumbnail(it.uri, Size(540, 540), null)
    private fun save(b: Bitmap, n: String) = File(app.getExternalFilesDir(null), "$n.png").outputStream().use { b.soft().compress(Bitmap.CompressFormat.PNG, 100, it) }

    @Test fun colors() {
        for (n in listOf("p3_plain.jpg", "p3_thumb.jpg")) {
            val it = items[n]!!
            val was = old(it)
            val now = m.thumbs.soft(it)!!
            say("$n: 1.0.0 off by ${off(was)} at ${was.width}x${was.height}; now off by ${off(now)} at ${now.width}x${now.height} in ${now.colorSpace?.name}")
            save(was, "old_$n"); save(now, "new_$n")
            assertTrue("colors of $n", off(now) <= 6)
            for (t in listOf(Thumbs.S, Thumbs.M, Thumbs.L)) {
                ui { m.thumbs.want(it, t) }
                until("$n $t") { m.thumbs.peek(it, t) != null }
                val b = ui { m.thumbs.peek(it, t)!!.bmp }
                if (t != Thumbs.S) assertTrue("colors of $n in size $t: ${off(b)}", off(b) <= 6)
            }
            // and once more from the files that were written
            Thread.sleep(1500)
            val files = File(app.cacheDir, "pics").listFiles()!!.filter { f -> f.name.startsWith("${it.id}-") }
            say(files.joinToString { "${it.name} ${it.length() / 1024} KB" })
            assertEquals(2, files.size)
            val back = m.thumbs.soft(it)!!
            assertTrue("colors of $n from its file: ${off(back)}, ${back.colorSpace?.name}", off(back) <= 8)
        }
    }

    /** On paper: all of the photo, upright, in the middle and as large as fits, with the colors it has. */
    @Test fun printed() {
        val a4 = android.print.PrintAttributes.MediaSize.ISO_A4
        val edge = android.print.PrintAttributes.Margins(250, 250, 250, 250)
        val sheets = HashMap<String, com.surge.gallery.image.Sheet>()
        for (n in listOf("p3_plain.jpg", "lines_shot.png")) for (paper in listOf(a4.asPortrait(), a4.asLandscape())) {
            val it = items[n]!!
            val f = File(app.cacheDir, "print.pdf")
            val how = android.print.PrintAttributes.Builder().setMediaSize(paper).setMinMargins(edge).setResolution(android.print.PrintAttributes.Resolution("r", "r", 300, 300)).setColorMode(android.print.PrintAttributes.COLOR_MODE_COLOR).build()
            val t = System.nanoTime()
            sheets.getOrPut(n) { com.surge.gallery.image.Sheet(app, it, m.vault) { } }.write(how, f.outputStream())
            say("$n on ${paper.widthMils} x ${paper.heightMils}: ${f.length() / 1024} KB in ${(System.nanoTime() - t) / 1_000_000} ms")
            val r = android.graphics.pdf.PdfRenderer(android.os.ParcelFileDescriptor.open(f, android.os.ParcelFileDescriptor.MODE_READ_ONLY))
            assertEquals(1, r.pageCount)
            val p = r.openPage(0)
            assertEquals(paper.widthMils * 72 / 1000f, p.width.toFloat(), 1.5f); assertEquals(paper.heightMils * 72 / 1000f, p.height.toFloat(), 1.5f)
            val b = Bitmap.createBitmap(p.width, p.height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
            // what the photo covers isn't magenta any more
            p.render(b, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
            p.close(); r.close()
            fun bare(x: Int, y: Int) = b.getPixel(x, y) == Color.MAGENTA || b.getPixel(x, y) == Color.WHITE
            val k = minOf((b.width - 36f) / it.w, (b.height - 36f) / it.h)
            val w = it.w * k / 2; val h = it.h * k / 2
            val x = b.width / 2f; val y = b.height / 2f
            for ((dx, dy) in listOf(-1f to 0f, 1f to 0f, 0f to -1f, 0f to 1f)) {
                assertTrue("$n: up to here", !bare((x + dx * (w - 3)).toInt(), (y + dy * (h - 3)).toInt()))
                assertTrue("$n: nothing outside", bare((x + dx * (w + 3)).toInt().coerceIn(0, b.width - 1), (y + dy * (h + 3)).toInt().coerceIn(0, b.height - 1)))
            }
            save(b, "print_${n.substringBefore('.')}_${paper.isPortrait}")
            if (n.startsWith("p3")) {
                // the gray field and the orange one; the strongest greens and reds don't exist on paper
                val left = x - w; val top = y - h
                fun field(i: Int) = Color.valueOf(b.getPixel((left + (i % 4 + .5f) * w / 2).toInt(), (top + (i / 4 + .5f) * h).toInt()))
                val gray = field(6)
                assertTrue("gray stays gray: $gray", abs(gray.red() * 255 - 128) < 6 && abs(gray.green() * 255 - 128) < 6 && abs(gray.blue() * 255 - 128) < 6)
                assertTrue("red stays red: ${field(0)}", field(0).red() > .95f && field(0).green() < .1f)
            }
        }
    }

    @Test fun lines() {
        // skipping pixels gives 90; perfect averaging 9, 3 and 32
        for ((n, most) in listOf("lines12.jpg" to 22, "lines50.jpg" to 12, "lines_shot.png" to 40)) {
            val it = items[n]!!
            val was = old(it)
            val t = System.nanoTime()
            val now = m.thumbs.soft(it)!!
            val ms = (System.nanoTime() - t) / 1_000_000
            val screen = decode(source(it, m.vault), false) { w, h -> minOf(540f / w, 1170f / h) }
            say("$n: 1.0.0 pattern ${pattern(was)} at ${was.width}x${was.height}; now ${pattern(now)} at ${now.width}x${now.height} in $ms ms; screen ${pattern(screen)}")
            save(was, "old_$n"); save(now, "new_$n")
            assertTrue("false patterns in $n: ${pattern(now)}", pattern(now) <= most)
            assertTrue("false patterns on the whole screen in $n: ${pattern(screen)}", pattern(screen) <= most)
        }
    }

    @Test fun zoom() {
        val pics = ui { Pics(m.vault, m.scope) }
        fun open(it: Item) { ui { pics.keep(listOf(it), 540, 1170) }; until("photo") { pics.map[it.id] != null } }
        // a usual photo is there whole before anyone zooms
        var it = items["lines12.jpg"]!!
        open(it)
        ui { pics.limit = 8192; pics.ready(it, 0); pics.ready(it, 0) }
        until("full size") { pics.big != null }
        ui {
            say("12 MP: " + pics.big!!.sizes.joinToString { b -> "${b.width}x${b.height} ${b.config}" })
            assertEquals(it.w, pics.big!!.sizes.last().width)
            assertEquals(pics.map[it.id]!!.bmp, pics.best(it.id, 540f))
            assertEquals(it.w, pics.best(it.id, 3000f)!!.width)
            pics.sharpen(it, RectF(.4f, .4f, .6f, .6f), 540)
        }
        Thread.sleep(500)
        assertEquals("nothing to cut out", null, ui { pics.patch })
        // from 50 MP half the size, and the rest in pieces
        it = items["lines50.jpg"]!!
        ui { pics.leave() }
        open(it)
        ui { pics.ready(it, 0) }
        until("half size") { pics.big?.id == it.id }
        ui { say("50 MP: " + pics.big!!.sizes.joinToString { b -> "${b.width}x${b.height}" }); assertEquals(4080, pics.big!!.sizes.last().width) }
        ui { for (i in 0..9) pics.sharpen(it, RectF(.4f + i * .002f, .4f, .46f + i * .002f, .46f), 540) }
        until("piece") { pics.patch?.at?.contains(RectF(.418f, .4f, .478f, .46f)) == true }
        ui { pics.patch!!.let { p -> val k = p.bmp.width / (p.at.width() * it.w); say("piece ${p.bmp.width}x${p.bmp.height}, detail $k"); assertEquals(1f, k, .02f) } }
        ui { pics.release() }
    }

    @Test fun brightness() {
        if (Build.VERSION.SDK_INT < 34) return
        val b = Bitmap.createBitmap(1200, 800, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF806040.toInt()) }
        val g = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(-1) }
        b.gainmap = Gainmap(g).apply { setRatioMax(4f, 4f, 4f) }
        assertTrue("on its way to the screen", b.gpu().hasGainmap())
        assertTrue("made smaller", shrink(b, 300, 200).gpu().hasGainmap())
        val f = File(app.cacheDir, "glow.jpg")
        f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        assertTrue("read again", decode(ImageDecoder.createSource(f), true) { _, _ -> .5f }.hasGainmap())
        assertTrue("not in the grid", !plain(decode(ImageDecoder.createSource(f), true) { _, _ -> .5f }).hasGainmap())
        f.delete()
    }

    /** What is kept in the size of the screen looks like what is read from the photo itself, and is there much sooner. */
    @Test fun kept() {
        for (n in listOf("p3_plain.jpg", "lines12.jpg", "lines50.jpg")) {
            val it = items[n]!!
            m.views.clear()
            fun load(p: Pics): Long { val t = System.nanoTime(); ui { p.keep(listOf(it), 540, 1170) }; until("photo") { p.map[it.id] != null }; return (System.nanoTime() - t) / 1_000_000 }
            val a = ui { Pics(m.vault, m.scope, m.views) }; val first = load(a)
            until("kept") { m.views.get(it, 540, 1170) != null }
            val b = ui { Pics(m.vault, m.scope, m.views) }; val again = load(b)
            val x = ui { a.map[it.id]!! }; val y = ui { b.map[it.id]!! }
            assertEquals(listOf(x.w, x.h, x.bmp!!.width, x.bmp!!.height, x.bmp!!.colorSpace), listOf(y.w, y.h, y.bmp!!.width, y.bmp!!.height, y.bmp!!.colorSpace))
            val p = x.bmp!!.soft(); val q = y.bmp!!.soft(); var sum = 0L; var most = 0; var c = 0
            for (i in 0 until p.width step 3) for (j in 0 until p.height step 3) { val d = abs(Color.green(p.getPixel(i, j)) - Color.green(q.getPixel(i, j))); sum += d; most = maxOf(most, d); c++ }
            say("$n: read in $first ms, kept one in $again ms; differs by ${"%.2f".format(sum.toDouble() / c)} of 255, at most $most")
            assertTrue("looks the same: $n", sum.toDouble() / c < 2.5)
            ui { a.release(); b.release() }
        }
        if (Build.VERSION.SDK_INT < 34) return
        val b = Bitmap.createBitmap(540, 720, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF806040.toInt()); setHasAlpha(false) }
        b.gainmap = Gainmap(Bitmap.createBitmap(135, 180, Bitmap.Config.ARGB_8888).apply { eraseColor(-1) }).apply { setRatioMax(4f, 4f, 4f) }
        val it = items["lines12.jpg"]!!; m.views.clear(); m.views.put(it, b, 540, 1170, 3000, 4000); until("written") { m.views.get(it, 540, 1170) != null }
        val g = m.views.get(it, 540, 1170)!!.bmp; assertTrue("it still shines", g.hasGainmap()); assertEquals(4f, g.gainmap!!.ratioMax[0], .1f)
        m.views.clear()
    }

    @Test fun clear() {
        val b = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(b).drawCircle(200f, 200f, 90f, android.graphics.Paint().apply { color = Color.BLACK })
        val p = plain(b)
        assertEquals(Color.WHITE, p.getPixel(5, 5)); assertEquals(Color.BLACK, p.getPixel(200, 200))
        assertNotNull(p)
    }
}
