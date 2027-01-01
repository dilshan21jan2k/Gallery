package com.surge.gallery

import android.graphics.SurfaceTexture
import android.os.Environment
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.surge.gallery.image.Reel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The player of the videos in a grid, with real videos: one after the other, and past one that is gone. */
@RunWith(AndroidJUnit4::class)
class FilmTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val m = (ins.targetContext.applicationContext as App).model
    private fun until(what: String, f: () -> Boolean) {
        val end = System.currentTimeMillis() + 40_000
        var ok = false
        while (!ok) { check(System.currentTimeMillis() < end) { "waited too long: $what" }; ins.runOnMainSync { ok = f() }; Thread.sleep(50) }
    }
    private fun ui(f: () -> Unit) = ins.runOnMainSync(f)

    @Test fun oneAfterTheOther() {
        ui { m.start() }
        until("library") { m.lib?.items?.count { it.video } ?: 0 >= 2 }
        val (a, b) = m.lib!!.items.filter { it.video && File(it.path).exists() }
        val gone = a.copy(id = 999_999_999, path = Environment.getExternalStorageDirectory().path + "/Pictures/gone.mp4")
        lateinit var r: Reel
        ui { r = Reel(ins.targetContext, m.vault) }
        // held on to until the end, or Android takes it away from under the player
        val under = SurfaceTexture(false)
        val s = Surface(under)
        try {
            ui { r.start(a); assertFalse(r.shown); r.surface(s) }
            until("first") { check(!r.failed); r.shown }
            ui { assertFalse(r.failed); assertEquals(a.aspect, r.aspect, .05f) }
            ui { r.start(gone); assertFalse(r.shown) }
            until("gone") { r.failed }
            ui { assertFalse(r.shown); r.start(b); assertFalse(r.failed) }
            until("second") { check(!r.failed); r.shown }
            // news about a video that was stopped doesn't count any more
            ui { r.start(a); r.stop() }
            Thread.sleep(2500)
            ui { assertFalse(r.shown); assertFalse(r.failed) }
        } finally { ui { r.release() }; Thread.sleep(500); s.release(); under.release() }
        assertTrue(File(a.path).exists())
    }
}
