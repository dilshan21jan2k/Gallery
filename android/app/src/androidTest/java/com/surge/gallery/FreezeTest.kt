package com.surge.gallery

import android.os.Handler
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.surge.gallery.image.Maps
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The map's library is loaded by a thread in the background while the main thread wants a map. Only the first try in a
 * process counts, so start this class by itself. With the argument `bare` it loads without the gate, which must hang.
 */
@RunWith(AndroidJUnit4::class)
class FreezeTest {
    @Test fun mapFromBothSides() {
        val a = InstrumentationRegistry.getArguments()
        val bare = a.getString("bare") != null
        val late = a.getString("late")?.toLong() ?: 0
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val go = CyclicBarrier(2)
        val done = CountDownLatch(2)
        thread(isDaemon = true) { go.await(); if (bare) System.loadLibrary("maplibre") else Maps.warm(); done.countDown() }
        Handler(Looper.getMainLooper()).post { go.await(); if (late > 0) Thread.sleep(late); Maps.start(ctx); done.countDown() }
        assertTrue("the main thread hangs", done.await(9, TimeUnit.SECONDS))
    }
}
