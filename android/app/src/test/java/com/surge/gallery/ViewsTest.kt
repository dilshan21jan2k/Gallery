package com.surge.gallery

import android.graphics.Bitmap
import android.graphics.Color
import com.surge.gallery.data.Item
import com.surge.gallery.data.Vault
import com.surge.gallery.image.Thumbs
import com.surge.gallery.image.Views
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The photos that are kept as large as the screen, so that swiping doesn't have to read the whole ones. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class ViewsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val dir get() = File(app.cacheDir, "views")
    private lateinit var views: Views

    @Before fun start() { dir.deleteRecursively(); views = Views(app, Thumbs(app, Vault(app)).apply { awake = true }) }

    private fun item(id: Long, f: File, mime: String = "image/jpeg", vault: String? = null) = Item(id, f.path, f.parent!!, 0, f.lastModified(), f.length(), 1200, 1600, 0, mime, mime.startsWith("video"), false, vault = vault)
    private fun photo(name: String, w: Int = 1200, h: Int = 1600): File {
        val b = Bitmap.createBitmap(IntArray(w * h) { i -> Color.rgb(i % w * 255 / w, i / w * 255 / h, 90) }, w, h, Bitmap.Config.ARGB_8888)
        return File(app.filesDir, name).apply { outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) } }
    }
    private fun until(what: () -> Boolean): Boolean { val end = System.nanoTime() + 6_000_000_000; while (!what() && System.nanoTime() < end) Thread.sleep(20); return what() }
    private fun small(w: Int = 300, h: Int = 400) = Bitmap.createBitmap(IntArray(w * h) { i -> Color.rgb(i % w * 255 / w, i / w * 255 / h, 90) }, w, h, Bitmap.Config.ARGB_8888).apply { setHasAlpha(false) }

    @Test fun keptAndFoundAgain() {
        val it = item(1, photo("1.jpg"))
        assertNull(views.get(it, 300, 650))
        views.put(it, small(), 300, 650, 1200, 1600)
        assertTrue(until { views.get(it, 300, 650) != null })
        val v = views.get(it, 300, 650)!!
        assertEquals(listOf(1200, 1600, 300, 400), listOf(v.w, v.h, v.bmp.width, v.bmp.height))
        val c = v.bmp.copy(Bitmap.Config.ARGB_8888, false).getPixel(150, 200)
        assertTrue("the colors stay", abs(Color.red(c) - 127) < 4 && abs(Color.green(c) - 127) < 4 && abs(Color.blue(c) - 90) < 4)
        // edited meanwhile, or for a screen of another size
        assertNull(views.get(it.copy(modified = it.modified + 5000), 300, 650))
        assertNull(views.get(it, 650, 300)); assertNotNull(views.get(it, 300, 650))
        assertNull(views.get(it, 320, 650)); assertNull("that one is of no use any more", views.get(it, 300, 650))
    }

    @Test fun someAreNeverKept() {
        val f = photo("2.jpg"); val it = item(2, f)
        views.put(item(3, f, vault = "x"), small(), 300, 650, 1200, 1600)
        views.put(item(4, f, "image/gif"), small(), 300, 650, 1200, 1600)
        views.put(item(5, f, "video/mp4"), small(), 300, 650, 1200, 1600)
        views.put(item(6, f), small(), 650, 300, 1200, 1600)
        views.put(item(7, f), small(), 300, 650, 310, 410)
        // one that goes into Private while it is still being written leaves nothing behind
        views.forget(it); views.put(it, small(), 300, 650, 1200, 1600)
        views.put(item(8, f), small(), 300, 650, 1200, 1600)
        assertTrue(until { views.get(item(8, f), 300, 650) != null })
        assertEquals(1, dir.list()!!.size)
        // nor one of a photo that is gone
        views.sweep(emptyList()); assertEquals(0, dir.list()!!.size)
    }

    @Test fun madeAheadOfTime() {
        val l = (10L..14L).map { item(it, photo("$it.jpg")) } + item(15, File(app.filesDir, "nothing.jpg"))
        views.screen(650, 300); views.prepare(l)
        assertTrue("$dir: ${dir.list()?.toList()}", until { dir.list()!!.count { !it.endsWith(".part") } == 5 })
        val v = views.get(l[0], 300, 650)!!; assertEquals(1200 to 1600, v.w to v.h); assertEquals(300, v.bmp.width)
        assertTrue(views.room() > 1000); views.clear(); assertEquals(0L, views.room())
    }
}
