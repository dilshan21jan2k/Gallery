package com.surge.gallery.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.surge.gallery.Model
import com.surge.gallery.data.Item
import com.surge.gallery.image.Flat
import com.surge.gallery.image.Maps
import com.surge.gallery.image.Paper
import com.surge.gallery.image.Pin
import com.surge.gallery.image.Places
import com.surge.gallery.image.Shot
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

/** The looks a map can have. Some follow the dark mode, some are always the same. */
enum class Skin(val id: String, val title: String) {
    OWN("", "Dynamic"), FRESH("fresh", "Fresh"), MONO("mono", "Mono"), NIGHT("night", "Midnight"), OLD("old", "Vintage"), CLASSIC("classic", "Classic");

    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } ?: OWN }

    /** Whether it is a dark map in the light or the [dark] theme. */
    fun dark(dark: Boolean) = when (this) { NIGHT -> true; OLD -> false; else -> dark }

    fun paper(s: ColorScheme): Paper {
        val dark = s.surface.luminance() < .5f
        fun Color.i() = copy(alpha = 1f).toArgb()
        fun flat(dark: Boolean, vararg c: Long) = c.map { (it or 0xFF000000).toInt() }.let { Paper(dark, it[0], it[1], it[2], it[3], it[4], it[5], it[6], it[7], it[8], it[9], it[10], it[11], true) }
        val w = Color.White
        val k = Color.Black
        return when (this) {
            // the colors of the wallpaper or of the chosen palette; but water stays bluish and parks greenish with every one of them
            OWN -> if (dark) {
                val land = lerp(s.surfaceContainerHigh, s.primaryContainer, .1f)
                Paper(
                    true, land.i(), lerp(Color(0xFF2B4766), s.primaryContainer, .3f).i(), lerp(land, Color(0xFF2F6B4C), .3f).i(), lerp(land, w, .02f).i(), lerp(land, s.primary, .09f).i(), lerp(land, s.primary, .2f).i(),
                    lerp(land, k, .3f).i(), lerp(land, s.primary, .4f).i(), lerp(land, s.primary, .5f).i(), lerp(s.onSurface, s.primary, .2f).i(), lerp(land, s.onSurface, .62f).i(), lerp(Color(0xFF7FA6D0), s.primary, .4f).i(), true
                )
            } else {
                val land = lerp(s.surfaceContainer, s.primaryContainer, .1f)
                Paper(
                    false, land.i(), lerp(Color(0xFF96C3F2), s.primaryContainer, .32f).i(), lerp(land, Color(0xFF8FD6A4), .38f).i(), lerp(land, s.onSurface, .02f).i(), lerp(land, s.primary, .1f).i(), w.i(),
                    lerp(land, s.onSurface, .15f).i(), w.i(), lerp(land, s.primary, .55f).i(), lerp(s.primary, s.onSurface, .65f).i(), lerp(land, s.onSurface, .66f).i(), lerp(Color(0xFF2F679F), s.primary, .4f).i(), true
                )
            }
            FRESH -> if (dark) flat(true, 0x1F2A37, 0x0B1624, 0x1B3D39, 0x222E3C, 0x2A3747, 0x3A4A5E, 0x141C26, 0x5B7290, 0x6B7F96, 0xE8EEF5, 0x9FB0C2, 0x4F86AE)
            else flat(false, 0xF3F5F7, 0x8FDAEE, 0xC3F0D0, 0xEEF1F4, 0xE4E8ED, 0xFFFFFF, 0xD5DBE2, 0xB9C6D6, 0x9AA7B5, 0x26323E, 0x64727F, 0x23809B)
            MONO -> if (dark) flat(true, 0x202020, 0x0D0E0F, 0x272927, 0x232323, 0x2C2C2C, 0x3B3B3B, 0x141414, 0x606060, 0x707070, 0xEDEDED, 0x9C9C9C, 0x5E666D)
            else flat(false, 0xF4F4F4, 0xD4D7DA, 0xE8EAE6, 0xF0F0F0, 0xE6E6E6, 0xFFFFFF, 0xDDDDDD, 0xC4C4C4, 0xA8A8A8, 0x2B2B2B, 0x767676, 0x8B9197)
            NIGHT -> flat(true, 0x161E45, 0x080B1F, 0x15304A, 0x19224D, 0x222D63, 0x33448F, 0x0E1330, 0x7B6CFF, 0x4B5AA8, 0xE6E9FF, 0x98A4E0, 0x4C62C4)
            OLD -> flat(false, 0xF4E9D3, 0xA9CBC4, 0xD6D9A6, 0xF0E3CA, 0xE7D6B7, 0xFFFAF0, 0xDCC9A6, 0xE0A870, 0xB79A74, 0x4F3A28, 0x86694C, 0x4F7F7C)
            // yellow main roads and all streets with edges, as printed maps have them
            CLASSIC -> if (dark) {
                val land = lerp(Color(0xFF22262B), s.surfaceContainerHigh, .5f)
                Paper(
                    true, land.i(), lerp(Color(0xFF10314F), s.primaryContainer, .22f).i(), lerp(Color(0xFF1F3A2C), land, .35f).i(), lerp(land, w, .025f).i(), lerp(land, w, .06f).i(),
                    lerp(land, w, .17f).i(), lerp(land, k, .3f).i(), lerp(land, Color(0xFFE0B765), .42f).i(), lerp(land, w, .42f).i(), lerp(land, w, .88f).i(), lerp(land, w, .62f).i(), Color(0xFF7FB0DA).i()
                )
            } else {
                val land = lerp(Color(0xFFF4F3EF), s.surfaceContainerLow, .5f)
                Paper(
                    false, land.i(), lerp(Color(0xFFA3D0F2), s.primaryContainer, .25f).i(), lerp(Color(0xFFC6E6BE), land, .3f).i(), lerp(land, s.onSurface, .03f).i(), lerp(land, s.onSurface, .075f).i(),
                    w.i(), lerp(land, s.onSurface, .17f).i(), Color(0xFFFFDD94).i(), lerp(land, s.onSurface, .42f).i(), lerp(land, s.onSurface, .88f).i(), lerp(land, s.onSurface, .64f).i(), Color(0xFF3F7CAE).i()
                )
            }
        }
    }
}

/** The colors of the maps, in the look the user chose. */
@Composable
fun paper(m: Model): Paper {
    val s = scheme
    val skin = Skin.of(m.prefs.skin)
    return remember(s, skin) { skin.paper(s) }
}

/** All looks to choose from, each as a small map. */
@Composable
fun Looks(m: Model, modifier: Modifier) = Column(modifier.selectableGroup(), Arrangement.spacedBy(16.dp)) {
    val now = Skin.of(m.prefs.skin)
    for (row in Skin.entries.chunked(3)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        for (k in row) {
            val on = k == now
            val s = scheme
            val p = remember(s, k) { k.paper(s) }
            Column(Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).selectable(on, role = Role.RadioButton) { m.change { it.copy(skin = k.id) } }, horizontalAlignment = Alignment.CenterHorizontally) {
                val edge by animateDpAsState(if (on) 3.dp else 0.dp, label = "edge")
                Box(Modifier.fillMaxWidth().aspectRatio(1.2f).background(scheme.primary, RoundedCornerShape(20.dp)).padding(edge).clip(RoundedCornerShape(20.dp - edge)).drawBehind { town(p) }, Alignment.Center) {
                    if (on) Box(Modifier.size(28.dp).background(scheme.primary, CircleShape), Alignment.Center) { Sym(Ic.Check, size = 19.dp, tint = scheme.onPrimary) }
                }
                Text(k.title, Modifier.padding(top = 6.dp, bottom = 4.dp), if (on) scheme.primary else scheme.onSurface, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight(if (on) 650 else 500), maxLines = 1)
            }
        }
    }
}

/** A made-up town with a river, a park and streets. */
private fun DrawScope.town(p: Paper) {
    val w = size.width
    val h = size.height
    val u = w / 100
    fun line(c: Int, wide: Float, a: Float, b: Float, x: Float, y: Float) {
        if (!p.flat) drawLine(Color(p.edge), Offset(w * a, h * b), Offset(w * x, h * y), (wide + 1.8f) * u)
        drawLine(Color(c), Offset(w * a, h * b), Offset(w * x, h * y), wide * u)
    }
    drawRect(Color(p.land))
    drawRoundRect(Color(p.green), Offset(w * .6f, h * .08f), Size(w * .28f, h * .3f), CornerRadius(6 * u))
    drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(w * -.05f, h * .3f); cubicTo(w * .3f, h * .34f, w * .18f, h * .78f, w * .52f, h * 1.08f) }, Color(p.water), style = Stroke(17 * u))
    for (x in listOf(.38f, .66f, .84f)) line(p.road, 3f, x + .06f, -.05f, x - .06f, 1.05f)
    line(p.road, 3f, -.05f, .16f, 1.05f, .02f)
    line(p.road, 3f, .3f, .86f, 1.05f, .74f)
    line(p.main, 5.5f, -.05f, .62f, 1.05f, .44f)
}

/** Turns spots into places on a still map. */
class Lie(val lat: Double, val lon: Double, val zoom: Double, val w: Float, val h: Float) {
    private val size = Flat.size(zoom)
    fun at(la: Double, lo: Double) = Offset((w / 2 + (Flat.x(lo) - Flat.x(lon)) * size).toFloat(), (h / 2 + (Flat.y(la) - Flat.y(lat)) * size).toFloat())
}

/** A piece of the map that doesn't move. [load] says whether it may come from the internet yet; [aim] picks the part for the space there is; [ready] is told when the picture is there. */
@Composable
fun StillMap(m: Model, modifier: Modifier, load: Boolean, keep: Boolean = true, aim: (Float, Float) -> Triple<Double, Double, Double>?, hold: Boolean = false, calm: Boolean = false, words: Boolean = true, ready: () -> Unit = {}, content: @Composable BoxScope.(Lie) -> Unit = {}) {
    val p = paper(m)
    val ctx = LocalContext.current
    val d = LocalDensity.current.density
    BoxWithConstraints(modifier.background(Color(p.land)), propagateMinConstraints = false) {
        val w = maxWidth.value
        val h = maxHeight.value
        if (w < 8 || h < 8) return@BoxWithConstraints
        val (lat, lon, zoom) = remember(w, h, aim) { aim(w, h) } ?: return@BoxWithConstraints
        // a little larger than the space, so that half pixels never leave a line at the edge
        val shot = remember(lat, lon, zoom, w, h, d, p, words) { Shot(lat, lon, zoom, w.toInt() + 2, h.toInt() + 2, d, p, words) }
        val got by produceState(Maps.had(shot)?.let { shot to it }, shot, load, m.prefs.online) {
            if (value?.first == shot) return@produceState
            if (!hold) value = null
            Maps.still(ctx, shot, keep, load && m.prefs.online, calm)?.let { value = shot to it }
        }
        val whole = got?.first == shot
        LaunchedEffect(whole) { if (whole) ready() }
        // never the picture of another place, not even for a moment; with [hold] the old one stays, and everything on it
        val on = got?.takeIf { it.first == shot || hold && it.first.w == shot.w && it.first.h == shot.h && it.first.paper == p }
        val pic = on?.second
        val show by animateFloatAsState(if (pic != null) 1f else 0f, if (m.settled) spring() else snap(), label = "map")
        if (pic == null) Lines(p)
        pic?.let { Image(it.asImageBitmap(), null, Modifier.align(Alignment.Center).fillMaxSize().alpha(show), contentScale = ContentScale.None) }
        content(on?.first?.let { Lie(it.lat, it.lon, it.zoom, w, h) } ?: Lie(lat, lon, zoom, w, h))
    }
}

/** What there is before a map has loaded, or without one: a few quiet streets. */
@Composable
private fun Lines(p: Paper) = Box(Modifier.fillMaxSize().drawBehind {
    val c = Color(p.edge).copy(alpha = .55f)
    val w = 5 * density
    drawLine(c, Offset(-w, size.height * .72f), Offset(size.width + w, size.height * .3f), w * 1.4f)
    drawLine(c, Offset(size.width * .22f, -w), Offset(size.width * .4f, size.height + w), w)
    drawLine(c, Offset(size.width * .74f, -w), Offset(size.width * .66f, size.height + w), w)
    drawLine(c, Offset(-w, size.height * .2f), Offset(size.width * .3f, size.height * .24f), w * .7f)
})

/** A map of no place at all, for a photo without one: streets, a river and a park, all very faint. */
@Composable
fun Nowhere(m: Model) {
    val p = paper(m)
    Box(Modifier.fillMaxSize().background(Color(p.land)).drawBehind {
        val w = size.width
        val h = size.height
        val u = density
        fun way(c: Int, wide: Float, vararg at: Float) = drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(w * at[0], h * at[1]); cubicTo(w * at[2], h * at[3], w * at[4], h * at[5], w * at[6], h * at[7]) }, Color(c), .5f, Stroke(wide * u))
        drawRoundRect(Color(p.green), Offset(w * .67f, h * -.1f), Size(w * .2f, h * .42f), CornerRadius(12 * u), alpha = .5f)
        way(p.water, 22f, -.05f, .25f, .2f, .3f, .1f, .8f, .42f, 1.1f)
        for (x in listOf(.18f, .36f, .55f, .93f)) way(p.edge, 2.5f, x + .05f, -.1f, x + .02f, .4f, x, .6f, x - .05f, 1.1f)
        way(p.edge, 2.5f, -.05f, .12f, .4f, .1f, .6f, .2f, 1.05f, .1f)
        way(p.edge, 2.5f, -.05f, .36f, .3f, .34f, .7f, .26f, 1.05f, .34f)
        way(p.main, 5f, -.05f, .84f, .35f, .78f, .6f, .72f, 1.05f, .6f)
    })
}

/* ---------- pins ---------- */

/** How large a pin is, in dp; its foot is at the bottom in the middle. */
const val PIN_W = 60
const val PIN_H = 68

/** A photo in a round frame with a foot, and a number when it stands for more than one. */
fun pin(photo: Bitmap?, n: Int, density: Float, frame: Int, back: Int, badge: Int, ink: Int): Bitmap {
    val d = density
    val b = Bitmap.createBitmap((PIN_W * d).roundToInt(), (PIN_H * d).roundToInt(), Bitmap.Config.ARGB_8888)
    val c = Canvas(b)
    val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val cx = PIN_W / 2 * d
    val cy = 31 * d
    val r = 25 * d
    val body = android.graphics.Path().apply {
        addCircle(cx, cy, r, android.graphics.Path.Direction.CW)
        op(android.graphics.Path().apply { moveTo(cx - 9 * d, cy + r * .9f); quadTo(cx - 3 * d, cy + r * 1.02f, cx, cy + r + 9 * d); quadTo(cx + 3 * d, cy + r * 1.02f, cx + 9 * d, cy + r * .9f); close() }, android.graphics.Path.Op.UNION)
    }
    p.color = frame
    p.setShadowLayer(3 * d, 0f, 1.2f * d, 0x66000000)
    c.drawPath(body, p)
    p.clearShadowLayer()
    val i = r - 2.8f * d
    p.color = back
    c.drawCircle(cx, cy, i, p)
    if (photo != null) {
        val s = 2 * i / minOf(photo.width, photo.height)
        p.shader = BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setScale(s, s); postTranslate(cx - photo.width * s / 2, cy - photo.height * s / 2) }) }
        c.drawCircle(cx, cy, i, p)
        p.shader = null
    }
    if (n > 1) {
        val t = if (n > 9999) "${n / 1000}k" else "%,d".format(n)
        p.textSize = 11.5f * d
        p.typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 700, false)
        val w = maxOf(p.measureText(t) + 11 * d, 19 * d)
        val right = minOf(cx + 11 * d + w / 2 + 6 * d, PIN_W * d - .5f * d)
        val box = RectF(right - w, 1 * d, right, 20 * d)
        p.color = frame
        c.drawRoundRect(RectF(box).apply { inset(-1.6f * d, -1.6f * d); offset(0f, .6f * d) }, 12 * d, 12 * d, p)
        p.color = badge
        c.drawRoundRect(box, 10 * d, 10 * d, p)
        p.color = ink
        p.textAlign = Paint.Align.CENTER
        c.drawText(t, box.centerX(), box.centerY() + 4.1f * d, p)
    }
    return b
}

/** A pin over a [StillMap]. */
@Composable
fun BoxScope.StillPin(m: Model, it: Item, n: Int, at: Offset) {
    val d = LocalDensity.current.density
    val s = scheme
    val pic by produceState<Bitmap?>(null, it.id, n, s, d) { value = withContext(Dispatchers.IO) { pin(m.thumbs.soft(it), n, d, android.graphics.Color.WHITE, s.surfaceContainerHighest.toArgb(), s.primary.toArgb(), s.onPrimary.toArgb()) } }
    pic?.let { b -> Image(b.asImageBitmap(), null, Modifier.align(Alignment.TopStart).offset((at.x - PIN_W / 2).dp, (at.y - PIN_H + 3).dp)) }
}

/** All pins that can be seen on a [StillMap]. */
@Composable
fun BoxScope.StillPins(m: Model, all: Places, lie: Lie, most: Int = 40) {
    all.pins(lie.zoom).filter { lie.at(all.lat[it.first], all.lon[it.first]).run { x > -10 && x < lie.w + 10 && y > 0 && y < lie.h + 40 } }.take(most).reversed()
        .forEach { c -> m.lib?.byId?.get(all.ids[c.first])?.let { StillPin(m, it, c.n, lie.at(all.lat[c.first], all.lon[c.first])) } }
}

/* ---------- the map that moves ---------- */

/** Where a moving map looks. It stays while the map itself comes and goes. */
@Stable
class Look(lat: Double, lon: Double, zoom: Double) {
    var lat by mutableDoubleStateOf(lat)
    var lon by mutableDoubleStateOf(lon)
    var zoom by mutableDoubleStateOf(zoom)
    var moving by mutableStateOf(false)
    /** Moved by a finger, not by a search. */
    var touched by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var width by mutableDoubleStateOf(0.0)
    var height by mutableDoubleStateOf(0.0)
    /** Watched: the look of the map is set as soon as it is there. */
    internal var map by mutableStateOf<MapLibreMap?>(null)

    fun go(lat: Double, lon: Double, zoom: Double, ms: Int = 700) {
        val k = map
        if (k == null) { this.lat = lat; this.lon = lon; this.zoom = zoom; return }
        val far = abs(Flat.x(lon) - Flat.x(this.lon)) * Flat.size(this.zoom) > 4000 || abs(Flat.y(lat) - Flat.y(this.lat)) * Flat.size(this.zoom) > 4000
        val to = CameraUpdateFactory.newCameraPosition(Maps.north(lat, lon, zoom))
        if (far) k.animateCamera(to, 1100) else k.easeCamera(to, ms)
    }

    /** True for spots that can be seen now. */
    fun sees(x: Double, y: Double, more: Double = 0.0): Boolean {
        val s = Flat.size(zoom)
        return abs(x - Flat.x(lon)) * s <= width / 2 + more && abs(y - Flat.y(lat)) * s <= height / 2 + more
    }
}

private class Kept(var names: List<String> = emptyList(), var pins: FeatureCollection? = null, var tone: ColorScheme? = null)

@Composable
fun LiveMap(m: Model, look: Look, places: Places?, modifier: Modifier = Modifier, open: (Pin) -> Unit = {}) {
    val p = paper(m)
    val d = LocalDensity.current.density
    val ctx = LocalContext.current
    val s = scheme
    val tap by rememberUpdatedState(open)
    Maps.fake?.let { f ->
        BoxWithConstraints(modifier) {
            val w = maxWidth.value; val h = maxHeight.value
            androidx.compose.runtime.SideEffect { look.width = w.toDouble(); look.height = h.toDouble() }
            Image(remember(look.lat, look.lon, look.zoom, w, h, p) { f(Shot(look.lat, look.lon, look.zoom, w.toInt(), h.toInt(), d, p)) }.asImageBitmap(), null, Modifier.fillMaxSize())
            val lie = Lie(look.lat, look.lon, look.zoom, w, h)
            places?.pins(look.zoom)?.filter { look.sees(places.x[it.first], places.y[it.first], 40.0) }?.reversed()?.forEach { c -> m.lib?.byId?.get(places.ids[c.first])?.let { StillPin(m, it, c.n, lie.at(places.lat[c.first], places.lon[c.first])) } }
        }
        return
    }
    var style by remember { mutableStateOf<Style?>(null) }
    var turn by remember { mutableIntStateOf(0) }
    // whether the map has drawn itself with its pins; until then the same view lies over it as a still picture, if there is one
    var pinned by remember { mutableStateOf(places == null) }
    var drawn by remember { mutableStateOf(false) }
    val begin = remember { Triple(look.lat, look.lon, look.zoom) }
    val shown = remember { HashMap<String, Pin>() }
    // what a new look of the map takes over from the old one, so that the pins don't go away for a moment
    val over = remember { Kept() }
    val view = remember {
        Maps.start(ctx)
        val o = MapLibreMapOptions.createFromAttributes(ctx).textureMode(true).attributionEnabled(false).logoEnabled(false).compassEnabled(false).rotateGesturesEnabled(false).tiltGesturesEnabled(false)
            .foregroundLoadColor(p.land).camera(Maps.north(look.lat, look.lon, look.zoom))
        MapView(ctx, o).apply { onCreate(null as Bundle?) }
    }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(view, owner) {
        val see = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(see)
        onDispose {
            owner.lifecycle.removeObserver(see)
            look.map = null
            style = null
            if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.onPause()
            if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) view.onStop()
            view.onDestroy()
        }
    }
    LaunchedEffect(view) {
        view.addOnDidFailLoadingMapListener { look.failed = true }
        view.addOnDidFinishLoadingMapListener { look.failed = false }
        view.addOnDidBecomeIdleListener { if (style != null && pinned) drawn = true }
        view.getMapAsync { k ->
            look.map = k
            k.setMinZoomPreference(.5)
            k.setMaxZoomPreference(19.0)
            fun read() { k.cameraPosition.let { c -> c.target?.let { look.lat = it.latitude; look.lon = it.longitude }; look.zoom = c.zoom } }
            k.addOnCameraMoveStartedListener { why -> look.moving = true; if (why == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) look.touched = true }
            k.addOnCameraMoveListener { read() }
            k.addOnCameraIdleListener { read(); look.moving = false }
            k.addOnMapClickListener { at ->
                val q = k.projection.toScreenLocation(at)
                // the pin that lies on top, or one right next to the finger
                val hit = k.queryRenderedFeatures(q, "pins").ifEmpty { k.queryRenderedFeatures(RectF(q.x - 8 * d, q.y - 8 * d, q.x + 8 * d, q.y + 8 * d), "pins") }
                hit.firstOrNull()?.getStringProperty("i")?.let(shown::get)?.let { tap(it); true } ?: false
            }
        }
    }
    LaunchedEffect(view, p, look.map, turn) {
        val k = look.map ?: return@LaunchedEffect
        val pics = style?.takeIf { over.tone === s }?.let { o -> shown.keys.mapNotNull { n -> runCatching { o.getImage(n) }.getOrNull()?.let { n to it } } }.orEmpty()
        style = null
        k.setStyle(Style.Builder().fromJson(Maps.style(p))) { st ->
            for ((n, b) in pics) st.addImage(n, b)
            over.names = pics.map { it.first }
            st.addSource(GeoJsonSource("pins", over.pins.takeIf { pics.isNotEmpty() } ?: FeatureCollection.fromFeatures(emptyList<Feature>())))
            st.addLayer(SymbolLayer("pins", "pins").withProperties(
                PropertyFactory.iconImage(Expression.get("i")), PropertyFactory.iconAnchor("bottom"), PropertyFactory.iconAllowOverlap(true), PropertyFactory.iconIgnorePlacement(true),
                PropertyFactory.symbolSortKey(Expression.get("o")), PropertyFactory.iconOffset(arrayOf(0f, 3f))
            ))
            style = st
        }
    }
    // the pins of what can be seen, again whenever the map has moved a bit
    LaunchedEffect(style, places, s) {
        val st = style ?: return@LaunchedEffect
        val all = places ?: return@LaunchedEffect
        val have = HashSet(over.names)
        over.names = emptyList()
        val source = st.getSourceAs<GeoJsonSource>("pins") ?: return@LaunchedEffect
        snapshotFlow { listOf((look.zoom * 4).toInt(), (Flat.x(look.lon) * Flat.size(look.zoom) / 90).toInt(), (Flat.y(look.lat) * Flat.size(look.zoom) / 90).toInt(), look.width.toInt(), look.height.toInt()) }.collectLatest {
            val pins = withContext(Dispatchers.Default) { all.pins(look.zoom).filter { look.sees(all.x[it.first], all.y[it.first], 160.0) }.take(160) }
            val got = HashMap<String, Pin>()
            fun name(c: Pin) = "${all.ids[c.first]}-${c.n}"
            // names first come with what is there already, then the rest as their pictures are made
            fun put() {
                val fs = pins.filter { name(it) in have }.map { c ->
                    got[name(c)] = c
                    Feature.fromGeometry(Point.fromLngLat(all.lon[c.first], all.lat[c.first])).apply { addStringProperty("i", name(c)); addNumberProperty("o", all.y[c.first]) }
                }
                shown.clear(); shown.putAll(got)
                over.pins = FeatureCollection.fromFeatures(fs)
                over.tone = s
                source.setGeoJson(over.pins)
                pinned = true
            }
            val missing = pins.filter { name(it) !in have }
            if (missing.isEmpty()) put()
            else for (some in missing.chunked(12)) {
                val made = withContext(Dispatchers.IO) { some.map { c -> name(c) to pin(m.lib?.byId?.get(all.ids[c.first])?.let(m.thumbs::soft), c.n, d, android.graphics.Color.WHITE, s.surfaceContainerHighest.toArgb(), s.primary.toArgb(), s.onPrimary.toArgb()) } }
                if (!st.isFullyLoaded && st !== style) return@collectLatest
                for ((n, b) in made) { st.addImage(n, b); have += n }
                put()
            }
            if (have.size > 500) { val now = pins.map(::name).toSet(); (have - now).forEach { st.removeImage(it) }; have.retainAll(now) }
        }
    }
    BoxWithConstraints(modifier) {
        val w = maxWidth.value; val h = maxHeight.value
        androidx.compose.runtime.SideEffect { look.width = w.toDouble(); look.height = h.toDouble() }
        AndroidView({ view }, Modifier.fillMaxSize())
        val cover by animateFloatAsState(if (drawn || look.moving) 0f else 1f, tween(if (look.moving) 90 else 180), label = "cover")
        LaunchedEffect(look.moving) { if (look.moving) drawn = true }
        if (cover > 0f) {
            val shot = remember(p) { Shot(begin.first, begin.second, begin.third, w.toInt() + 2, h.toInt() + 2, d, p) }
            val pic by produceState<Bitmap?>(null, shot) { value = Maps.still(ctx, shot, false, false) }
            pic?.let { b ->
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = cover }) {
                    Image(b.asImageBitmap(), null, Modifier.align(Alignment.Center).fillMaxSize(), contentScale = ContentScale.None)
                    if (places != null) StillPins(m, places, Lie(shot.lat, shot.lon, shot.zoom, w, h))
                }
            }
        }
    }
    // a new try after the connection came back
    LaunchedEffect(look.failed) { if (look.failed) { kotlinx.coroutines.delay(6000); turn++ } }
}
