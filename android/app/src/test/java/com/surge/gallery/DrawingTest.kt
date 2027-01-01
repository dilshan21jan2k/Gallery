package com.surge.gallery

import android.graphics.Bitmap
import android.graphics.Color
import com.surge.gallery.data.Item
import com.surge.gallery.data.Vault
import com.surge.gallery.image.Drawing
import com.surge.gallery.image.Thumbs
import com.surge.gallery.image.clear
import com.surge.gallery.image.neat
import com.surge.gallery.image.pack
import com.surge.gallery.image.plain
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** SVG drawings, and pictures with nothing behind them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class DrawingTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun svg(head: String, body: String = "<circle cx='50' cy='25' r='20' fill='#ff0000'/>") = "<svg xmlns='http://www.w3.org/2000/svg' $head>$body</svg>".toByteArray()
    private fun item(f: File, mime: String, w: Int = 0, h: Int = 0) = Item(1, f.path, f.parent!!, 0, f.lastModified(), f.length(), w, h, 0, mime, false, false, day = 20261230)

    private fun small(t: Thumbs, it: Item): Bitmap {
        val end = System.nanoTime() + 8_000_000_000
        while (true) { t.get(it, 1)?.bmp?.let { return it }; check(System.nanoTime() < end) { "no small picture" }; Thread.sleep(20); org.robolectric.shadows.ShadowLooper.idleMainLooper() }
    }

    @Test fun sizesAndShapes() {
        Drawing.of(svg("viewBox='0 0 100 50'")).run {
            assertEquals(4096 to 2048, w to h)
            val b = draw(200, 100)
            assertEquals("the middle is red", Color.RED, b.getPixel(100, 50)); assertEquals("nothing is behind it", 0, b.getPixel(2, 2)); assertTrue(b.clear())
            // as sharp as it is large
            assertEquals(Color.RED, draw(2000, 1000).getPixel(1000, 500))
        }
        // a size but no view box, a size in other units, and none at all
        Drawing.of(svg("width='100' height='200'")).run { assertEquals(2048 to 4096, w to h); assertEquals(Color.RED, draw(100, 200).getPixel(50, 25)) }
        Drawing.of(svg("width='2in' height='1in' viewBox='0 0 100 50'")).run { assertEquals(4096 to 2048, w to h) }
        Drawing.of(svg("")).run { assertEquals(w, h) }
        // packed
        val zip = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(svg("viewBox='0 0 100 50'")) } }.toByteArray()
        assertEquals(Color.RED, Drawing.of(zip).draw(200, 100).getPixel(100, 50))
    }

    @Test fun harmfulOnesAreRefused() {
        fun no(b: ByteArray) { try { Drawing.of(b) } catch (e: Exception) { return }; fail("was drawn") }
        fun with(e: String) = "<!DOCTYPE svg [$e]><svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 9 9'><text>&b;</text></svg>".toByteArray()
        no(with("<!ENTITY a 'haha'><!ENTITY b '&a;&a;&a;&a;'>"))
        no(with("<!ENTITY b SYSTEM 'file:///etc/hosts'>"))
        no("no drawing".toByteArray()); no(ByteArray(0))
        Drawing.of(with("<!ENTITY b 'short'>")).draw(20, 20)
        // a packed one that grows without end
        no(ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { z -> val p = ByteArray(1 shl 20) { ' '.code.toByte() }; repeat(40) { z.write(p) } } }.toByteArray())
    }

    @Test fun seeThroughStaysSeeThrough() {
        val half = Bitmap.createBitmap(IntArray(80 * 80) { if (it % 80 < 40) Color.BLUE else 0 }, 80, 80, Bitmap.Config.ARGB_8888)
        val full = Bitmap.createBitmap(IntArray(80 * 80) { Color.BLUE }, 80, 80, Bitmap.Config.ARGB_8888)
        assertTrue(half.clear()); assertFalse("it only could be", full.clear())
        assertTrue(neat(half).clear()); assertFalse(neat(full).hasAlpha()); assertFalse(plain(half).hasAlpha())
        fun kind(b: Bitmap) = ByteArrayOutputStream().also { neat(b).pack(it, 90) }.toByteArray().let { if (it[0] == 0x89.toByte()) "png" else if (it[0] == 0xFF.toByte()) "jpeg" else "?" }
        assertEquals("png", kind(half)); assertEquals("jpeg", kind(full))
        // the small pictures of the grid, also when they come from the file they are kept in
        val f = File(app.filesDir, "half.png").apply { outputStream().use { half.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        val it = item(f, "image/png", 80, 80)
        repeat(2) { n ->
            val t = Thumbs(app, Vault(app)).apply { awake = true }
            val b = small(t, it).let { b -> if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b }
            assertTrue("look $n", b.clear()); assertEquals(0, b.getPixel(b.width - 3, b.height / 2)); assertTrue(abs(Color.blue(b.getPixel(3, b.height / 2)) - 255) < 4)
        }
    }

    @Test fun bothKindsOpen() {
        val f = File(app.filesDir, "a.svg").apply { writeBytes(svg("viewBox='0 0 100 50'")) }
        val it = item(f, "image/svg+xml")
        assertTrue(it.svg && it.glass)
        val t = Thumbs(app, Vault(app)).apply { awake = true }
        val b = small(t, it)
        assertTrue("${b.width} ${b.height}", b.hasAlpha() && abs(b.width / b.height.toFloat() - 2f) < .1f)
    }
}
