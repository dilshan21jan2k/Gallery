package com.surge.gallery.ui

import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.surge.gallery.Model
import com.surge.gallery.count
import com.surge.gallery.data.Entry
import com.surge.gallery.data.albumName
import com.surge.gallery.image.gpu
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Choosing the cover of an album: first an album, then one of its photos, then the part of it.

@Composable
fun CoverPage(m: Model, p: Page.Cover) {
    val shelf = m.shelf(p.vault)
    val group = remember(shelf.prefs.order) { shelf.prefs.order.filter { it.group != null }.flatMap { e -> e.albums.map { it to e.name } }.toMap() }
    val list = remember(shelf.entries, m.lib, m.hidden) {
        val all = shelf.entries.flatMap { e -> e.album?.let(::listOf) ?: e.albums }.filter { shelf.album(it).isNotEmpty() }
        // the album itself is the most likely one
        all.filter { it == p.dir } + all.filter { it != p.dir }
    }
    val state = rememberLazyListState()
    Column(Modifier.fillMaxSize()) {
        Top(m, null, "Choose a cover", "for ${albumName(p.dir)}", p) {
            // only when a cover was chosen; without one the newest photo is on the album anyway
            if ((p.dir in shelf.prefs.covers || shelf.art(p.dir) != null) && !p.going) FilledTonalButton(
                { shelf.setCover(p.dir, null); p.leave() }, Modifier.padding(end = 8.dp).height(42.dp), contentPadding = PaddingValues(start = 14.dp, end = 18.dp),
                colors = ButtonDefaults.filledTonalButtonColors(scheme.surfaceContainerHigh, scheme.error)
            ) {
                Sym(Ic.HideImage, size = 20.dp, tint = scheme.error)
                Text("Remove", Modifier.padding(start = 8.dp), fontSize = 14.5.sp, fontWeight = FontWeight(600))
            }
        }
        LazyColumn(
            Modifier.fillMaxSize().brow(16.dp, 24.dp) { if (state.firstVisibleItemIndex > 0) 1e5f else state.firstVisibleItemScrollOffset.toFloat() }, state,
            PaddingValues(16.dp, 6.dp, 16.dp, 28.dp + foot()), verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            val own = Arts.of(p.dir)
            if (own.isNotEmpty()) item(key = "arts") {
                Column {
                    Label("Made for ${albumName(p.dir)}")
                    Row(Modifier.padding(top = 2.dp, bottom = 14.dp), Arrangement.spacedBy(12.dp)) {
                        for ((art, says) in own) {
                            val on = shelf.art(p.dir) == art
                            // the one it has got wears a ring, with a little room in between
                            Box(
                                Modifier.weight(1f).aspectRatio(1f).then(if (on) Modifier.border(3.dp, scheme.primary, RoundedCornerShape(24.dp)).padding(6.dp) else Modifier).clip(RoundedCornerShape(if (on) 18.dp else 24.dp))
                                    .clickable(role = Role.Button) { if (!p.going) { if (!on) shelf.setArt(p.dir, art); p.leave() } }.semantics { contentDescription = says; selected = on }
                            ) { Art(art, 0.dp, Modifier.fillMaxSize()) }
                        }
                    }
                    Label("From your photos")
                }
            }
            itemsIndexed(list, { _, it -> it }) { i, dir ->
                val a = if (i == 0) 24.dp else 6.dp
                val b = if (i == list.lastIndex) 24.dp else 6.dp
                val go = { m.open(Page.CoverFrom(m, p.dir, dir, p.vault)) }
                Line(
                    RoundedCornerShape(a, a, b, b), albumName(dir),
                    (if (dir == p.dir) "This album, " else group[dir]?.let { "$it, " } ?: "") + if (shelf.isLocked(dir)) "Locked" else count(shelf.album(dir).size, "item"),
                    lead = { Face(m, remember(dir) { Entry(album = dir) }, Modifier.size(52.dp), 15.dp, shelf) }, end = { Sym(Ic.ChevronRight, tint = scheme.onSurfaceVariant) }
                ) { if (shelf.isLocked(dir)) m.ask?.invoke("${albumName(dir)} is locked") { go() } else go() }
            }
        }
    }
}

@Composable
fun CoverFromPage(m: Model, p: Page.CoverFrom) {
    val list = m.shelf(p.vault).album(p.from)
    LaunchedEffect(list.isEmpty()) { if (list.isEmpty()) p.leave() }
    Column(Modifier.fillMaxSize()) {
        Top(m, null, albumName(p.from), "Choose a photo", p)
        PhotoGrid(m, list, p.grid, Kind.PICK, Modifier.fillMaxSize()) { if (!p.going) m.open(Page.Crop(p.dir, it, p.vault)) }
    }
}

/** Where a picture [w] by [h] lies under a square window with the side 1: [z] is the zoom, [x] and [y] move its middle. */
class Crop(val w: Int, val h: Int) {
    var z by mutableFloatStateOf(1f)
    var x by mutableFloatStateOf(0f)
    var y by mutableFloatStateOf(0f)
    private val fit = 1f / minOf(w, h)
    /** So far that at least 360 pixels are left, but always a bit. */
    var most = (minOf(w, h) / 360f).coerceIn(2f, 10f)
    val wide get() = w * fit * z
    val high get() = h * fit * z

    /** Moves and zooms around the point [cx], [cy], counted from the middle of the window; the window always stays covered. */
    fun move(cx: Float, cy: Float, dx: Float, dy: Float, k: Float) {
        val n = (z * k).coerceIn(1f, most)
        val q = n / z
        z = n
        x = cx + dx - (cx - x) * q
        y = cy + dy - (cy - y) * q
        // rounding makes the side of some pictures (3024 pixels, for example) a hair shorter than the window
        val mx = ((wide - 1) / 2).coerceAtLeast(0f)
        val my = ((high - 1) / 2).coerceAtLeast(0f)
        x = x.coerceIn(-mx, mx)
        y = y.coerceIn(-my, my)
    }

    /** Puts [r] under the window. */
    fun look(r: Rect) {
        // a small face in a large group may be brought closer than what is sharp
        val n = minOf(w, h).toFloat() / r.width().coerceAtLeast(1)
        most = maxOf(most, n * 1.3f)
        z = n.coerceAtLeast(1f)
        x = ((w - r.width()) / 2f - r.left) * fit * z
        y = ((h - r.height()) / 2f - r.top) * fit * z
        move(0f, 0f, 0f, 0f, 1f)
    }

    /** The part under the window, in pixels of the picture. */
    fun part(): Rect {
        val n = (minOf(w, h) / z).roundToInt().coerceIn(1, minOf(w, h))
        val l = ((w - n) / 2f - x / (fit * z)).roundToInt().coerceIn(0, w - n)
        val t = ((h - n) / 2f - y / (fit * z)).roundToInt().coerceIn(0, h - n)
        return Rect(l, t, l + n, t + n)
    }
}

/** The part of a photo that becomes the cover: the photo moves under a square with the corners an album has. */
@Composable
fun CropPage(m: Model, p: Page.Crop) {
    var big by remember { mutableStateOf<Bitmap?>(null) }
    var see by remember { mutableStateOf<Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(p) {
        val b = withContext(Dispatchers.IO) { runCatching { m.thumbs.full(p.item) }.getOrNull() }
        if (b == null) { m.say("This photo can’t be opened"); return@LaunchedEffect p.leave() }
        see = withContext(Dispatchers.IO) { b.gpu() }
        big = b
    }
    val who = p.person
    val crop = remember(big) {
        big?.let { b ->
            Crop(b.width, b.height).apply {
                // the face is what it is about, so that is where it starts
                p.spot?.let { at -> look(com.surge.gallery.image.People.around(at, b.width, b.height)) }
            }
        }
    }
    var held by remember { mutableStateOf(false) }
    val lines by animateFloatAsState(if (held) 1f else 0f, label = "lines")
    Column(Modifier.fillMaxSize().background(Color.Black).clockRoom().footRoom()) {
        Row(Modifier.height(62.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Knob(Ic.ArrowBack, "Back", Color.White) { p.leave() }
            Column(Modifier.weight(1f).padding(start = 6.dp)) {
                Text("Fit the cover", color = Color.White, fontSize = 19.sp, lineHeight = 23.sp, style = Head, maxLines = 1)
                Text("Move and pinch the photo", color = Color(0xFFCCCCCC), fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1)
            }
        }
        var side by remember { mutableFloatStateOf(1f) }
        var mid by remember { mutableStateOf(Offset.Zero) }
        val page = scheme.surface
        Canvas(
            Modifier.weight(1f).fillMaxWidth().clipToBounds().onSizeChanged { side = (minOf(it.width, it.height) * .9f).coerceAtLeast(1f); mid = Offset(it.width / 2f, it.height / 2f) }
                .semantics { contentDescription = "Part of the photo" }
                .pointerInput(crop) {
                    if (crop == null) return@pointerInput
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        held = true
                        try {
                            while (true) {
                                val e = awaitPointerEvent()
                                if (e.changes.none { it.pressed }) break
                                if (e.changes.none { it.positionChanged() }) continue
                                // a finger that has just come down has not moved yet, and without one there is no middle
                                val at = e.calculateCentroid(false)
                                if (at == Offset.Unspecified) continue
                                val c = (at - mid) / side
                                val d = e.calculatePan() / side
                                crop.move(c.x, c.y, d.x, d.y, e.calculateZoom())
                                e.changes.forEach { it.consume() }
                            }
                        } finally { held = false }
                    }
                }
        ) {
            val c = crop ?: return@Canvas
            val bmp = see ?: return@Canvas
            val w = c.wide * side
            val h = c.high * side
            val at = Offset(mid.x + c.x * side, mid.y + c.y * side)
            // what is see-through has the color of the page behind the albums
            if (bmp.hasAlpha()) drawRect(page, Offset(at.x - w / 2, at.y - h / 2), Size(w, h))
            drawIntoCanvas { it.nativeCanvas.drawBitmap(bmp, null, RectF(at.x - w / 2, at.y - h / 2, at.x + w / 2, at.y + h / 2), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)) }
            val o = Offset(mid.x - side / 2, mid.y - side / 2)
            val r = CornerRadius(side * if (who != null) .5f else .14f)
            drawPath(Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(androidx.compose.ui.geometry.Rect(-side * 9, -side * 9, side * 9, side * 9))
                addRoundRect(RoundRect(androidx.compose.ui.geometry.Rect(o, Size(side, side)), r))
            }, Color.Black, alpha = .78f - .2f * lines)
            if (lines > 0f && who == null) for (i in 1..2) {
                drawLine(Color.White, o + Offset(side * i / 3, 0f), o + Offset(side * i / 3, side), density, alpha = .55f * lines)
                drawLine(Color.White, o + Offset(0f, side * i / 3), o + Offset(side, side * i / 3), density, alpha = .55f * lines)
            }
            drawRoundRect(Color.White, o, Size(side, side), r, Stroke(2 * density))
        }
        Box(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 14.dp), Alignment.CenterEnd) {
            Button({
                val b = big ?: return@Button
                val part = crop?.part() ?: return@Button
                busy = true
                if (who != null) m.cutFace(who, p.item, b, part) else m.shelf(p.vault).cutCover(p.dir, p.item, b, part)
            }, Modifier.height(52.dp), enabled = crop != null && !busy && !p.going) { Text(if (who != null) "Set cover" else "Set album cover", Modifier.padding(horizontal = 6.dp), fontSize = 16.sp, fontWeight = FontWeight(600)) }
        }
    }
}
