package com.surge.gallery

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.surge.gallery.ui.ViewerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** A real video on the whole screen: every pull brings up the details, and it plays on meanwhile. */
@RunWith(AndroidJUnit4::class)
class WatchTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val m = (ins.targetContext.applicationContext as App).model
    private fun <T> ui(f: () -> T): T { var r: T? = null; ins.runOnMainSync { r = f() }; @Suppress("UNCHECKED_CAST") return r as T }
    private fun until(what: String, ms: Long = 40_000, f: () -> Boolean) { val end = SystemClock.uptimeMillis() + ms; while (!ui(f)) { check(SystemClock.uptimeMillis() < end) { "waited too long: $what" }; Thread.sleep(40) } }

    private fun swipe(x0: Float, y0: Float, x1: Float, y1: Float, ms: Long) {
        val t = SystemClock.uptimeMillis()
        fun send(what: Int, part: Float) {
            val e = MotionEvent.obtain(t, t + (ms * part).toLong(), what, x0 + (x1 - x0) * part, y0 + (y1 - y0) * part, 0)
            e.source = InputDevice.SOURCE_TOUCHSCREEN
            SystemClock.sleep((t + (ms * part).toLong() - SystemClock.uptimeMillis()).coerceAtLeast(0))
            ins.uiAutomation.injectInputEvent(e, true); e.recycle()
        }
        send(MotionEvent.ACTION_DOWN, 0f); for (i in 1..12) send(MotionEvent.ACTION_MOVE, i / 12f); send(MotionEvent.ACTION_UP, 1f)
    }
    private fun save(n: String) = ins.uiAutomation.takeScreenshot()?.let { b -> File(ins.targetContext.getExternalFilesDir(null), "$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }

    @Test fun detailsOverAVideo() {
        ui { m.start() }
        until("library") { m.lib?.items?.any { it.video } == true }
        // not startActivitySync: that one waits for a moment without anything to do, and a slow test phone has none
        ins.uiAutomation.executeShellCommand("am start -n ${ins.targetContext.packageName}/${MainActivity::class.java.name}").close()
        // the start has settled when the main thread answers quickly a few times in a row
        val calm = SystemClock.uptimeMillis() + 150_000
        var quick = 0
        while (quick < 6 && SystemClock.uptimeMillis() < calm) { val t = SystemClock.uptimeMillis(); ui { }; if (SystemClock.uptimeMillis() - t < 250) quick++ else quick = 0; Thread.sleep(500) }
        Log.i("WatchTest", "calm: $quick")
        val film = ui { m.shown.filter { it.video && File(it.path).exists() }.maxBy { it.dur } }
        try {
            ui { m.viewer = ViewerState(m, { m.shown }, film.id, null) }
            val v = ui { m.viewer!! }
            until("first picture", 90_000) { v.size.width > 0 && v.play?.shown == true }
            Log.i("WatchTest", "plays")
            val w = ui { v.size.width }; val h = ui { v.size.height }
            var ok = 0
            // from the middle, low on the picture, from the row with the time, the filmstrip and the buttons
            for ((y, ms) in listOf(.5f to 120L, .66f to 350L, .79f to 120L, .85f to 350L, .94f to 120L)) {
                val p = ui { v.play!! }
                until("plays") { if (p.ended) p.toggle(); p.player.isPlaying }
                val at = ui { p.player.currentPosition }
                swipe(w * .42f, h * y, w * .44f, h * (y - .3f), ms)
                until("details from $y in $ms", 15_000) { v.info == 1f && v.still }
                ui { assertSame("the same player", p, v.play); assertNotNull(p.player.videoSize) }
                until("goes on", 10_000) { p.ended || p.player.currentPosition > at }
                if (ok == 0) { Thread.sleep(700); save("watch_details") }
                ui { assertTrue("not paused", p.ended || p.player.playWhenReady); v.back() }
                until("details away", 15_000) { v.info == 0f && v.still }
                ui { assertSame(p, v.play); assertEquals(film.id, v.id) }
                ok++
                Log.i("WatchTest", "from $y in $ms ms: ok")
            }
            save("watch_plain")
            // it waits while Gallery isn't on screen
            ui { val p = v.play!!; if (p.ended) p.toggle(); m.onLeave(); assertTrue(!p.player.playWhenReady); m.onReturn(); assertEquals(p.muted, p.player.playWhenReady) }
            // to the next one and back: the one before is given back, and the video starts anew
            val old = ui { v.play!! }
            swipe(w * .8f, h * .5f, w * .2f, h * .5f, 160)
            until("next") { v.still && v.id != film.id && v.play !== old }
            swipe(w * .2f, h * .5f, w * .8f, h * .5f, 160)
            until("back again") { v.still && v.id == film.id && v.play?.shown == true && v.play !== old }
        } finally { ui { m.viewer = null } }
    }
}
