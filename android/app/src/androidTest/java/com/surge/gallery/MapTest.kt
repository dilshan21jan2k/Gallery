package com.surge.gallery

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.surge.gallery.image.Maps
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.snapshotter.MapSnapshotter

/** The still map that is shown first has to lie exactly like the live one that takes its place, or the map seems to turn by itself. */
@RunWith(AndroidJUnit4::class)
class MapTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** By how many pixels a line that runs exactly from west to east is lower at the right end of the picture. */
    private fun slope(at: CameraPosition): Int {
        val style = """{"version":8,"sources":{"l":{"type":"geojson","data":{"type":"LineString","coordinates":[[79.0,6.9],[80.7,6.9]]}}},"layers":[{"id":"b","type":"background","paint":{"background-color":"#ffffff"}},{"id":"l","type":"line","source":"l","paint":{"line-color":"#000000","line-width":4}}]}"""
        val done = CountDownLatch(1); var b: Bitmap? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Maps.start(ctx)
            MapSnapshotter(ctx, MapSnapshotter.Options(600, 600).withPixelRatio(1f).withLogo(false).withAttribution(false).withCameraPosition(at).withStyleBuilder(Style.Builder().fromJson(style))).start({ b = it.bitmap; done.countDown() }, { Log.e("MapTest", "$it"); done.countDown() })
        }
        assertTrue(done.await(120, TimeUnit.SECONDS)); val p = b!!.copy(Bitmap.Config.ARGB_8888, false)
        fun line(x: Int): Int { val l = (0 until p.height).filter { Color.red(p.getPixel(x, it)) < 100 }; return l.sum() / l.size }
        return line(p.width - 5) - line(4)
    }

    @Test fun northIsUp() {
        val old = slope(CameraPosition.Builder().target(LatLng(6.9, 79.86)).zoom(12.0).build())
        val new = slope(Maps.north(6.9, 79.86, 12.0))
        Log.i("MapTest", "without a direction: $old pixels, with north: $new pixels")
        assertEquals("level", 0, new)
        assertTrue("this is what made it turn: $old", abs(old) > 4)
    }
}
