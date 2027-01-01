package com.surge.gallery.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.surge.gallery.Model
import com.surge.gallery.data.Item
import com.surge.gallery.image.Person
import com.surge.gallery.image.Seen
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest

// The names at the faces of an open photo, each in a small bubble that points at its face.

/** Where a name goes, seen from its face: [dx] and [dy] away from the usual place, which is right below the face or, when not [below], right above it. */
class Aside(val dx: Float, val dy: Float, val below: Boolean)

/** Finds a place for every name so that they cover neither each other nor another face, and stay in the [room] there is. */
fun aside(faces: List<Rect>, sizes: List<Size>, room: Rect, gap: Float): List<Aside> {
    fun cover(a: Rect, b: Rect) = maxOf(0f, minOf(a.right, b.right) - maxOf(a.left, b.left)) * maxOf(0f, minOf(a.bottom, b.bottom) - maxOf(a.top, b.top))
    val out = arrayOfNulls<Aside>(faces.size)
    val taken = ArrayList<Rect>()
    // the ones further up first, so that the others move down out of their way
    for (i in faces.indices.sortedBy { faces[it].bottom }) {
        val f = faces[i]
        val s = sizes[i]
        var best: Aside? = null
        var least = Float.MAX_VALUE
        var where = Rect.Zero
        for (below in listOf(true, false)) for (row in 0..3) for (side in listOf(0f, -.34f, .34f)) {
            val dx = side * s.width
            val dy = row * (s.height + gap * .4f)
            val x = (f.center.x + dx - s.width / 2).coerceIn(room.left, maxOf(room.left, room.right - s.width))
            val y = if (below) f.bottom + gap + dy else f.top - gap - s.height - dy
            val r = Rect(Offset(x, y), s)
            var bad = taken.sumOf { cover(r, it).toDouble() }.toFloat() * 6
            for (k in faces.indices) if (k != i) bad += cover(r, faces[k]) * 2
            // outside of the room
            bad += (s.width * s.height - cover(r, room)) * 5
            // and not farther away than it has to be
            bad += s.width * s.height * ((if (below) 0f else .12f) + row * .2f + if (side == 0f) 0f else .06f)
            if (bad < least) { least = bad; best = Aside(dx, dy, below); where = r }
        }
        out[i] = best
        taken += where
    }
    return out.map { it!! }
}

/**
 * Whoever is in the open photo: the name leads to their page, and somebody without one can get it here. The names of the photos beside it are ready as well,
 * so a turn of the page only has to move them. [place] is where a photo is on screen, [plain] where it would be without zoom, and [page] how far one is from the next.
 */
@Composable
fun Mentions(m: Model, v: ViewerState, top: Float, bottom: Float, page: () -> Float, plain: (Item) -> Rect, place: (Item) -> Rect) {
    val t = remember(v) { Animatable(0f, .002f) }
    var gone by remember(v) { mutableStateOf(true) }
    LaunchedEffect(v) {
        var tools = v.tools
        snapshotFlow { (v.names && v.film == null && !v.closing && v.info < .02f && !v.show && v.placed && (v.chrome || v.zoom > 1.01f)) to v.tools }.collectLatest { (on, now) ->
            if (on) gone = false
            // together with the header and the footer they come and go at once
            if (now != tools) { tools = now; t.snapTo(if (on) 1f else 0f) }
            t.animateTo(if (on) 1f else 0f, if (on) spring(.74f, 380f, .002f) else tween(150))
            if (!on) gone = true
        }
    }
    if (!v.names && gone) return
    // with the bars gone, which is the case while it is zoomed, there is more room
    val bars = animateFloatAsState(if (v.chrome) 1f else 0f, tween(230), label = "bars")
    for ((i, it) in v.near) key(it.id) {
        val list = v.faces[it.id]
        if (!list.isNullOrEmpty()) Named(m, v, i, it, list, { t.value }, { gone }, { bars.value }, top, bottom, page, plain, place)
    }
}

/** What was decided for a photo, and for which place of it. */
private class Ways { var photo = Rect.Zero; var room = Rect.Zero; var sizes = emptyList<Size>(); var l = emptyList<Aside>() }

/** The names in the photo [it], which is number [n] of the list. */
@Composable
private fun Named(m: Model, v: ViewerState, n: Int, it: Item, list: List<Seen>, t: () -> Float, gone: () -> Boolean, bars: () -> Float, top: Float, bottom: Float, page: () -> Float, plain: (Item) -> Rect, place: (Item) -> Rect) {
    // in a group the first name has to do, unless there are two of it, and a sign for those without one, or the words would fill the photo
    val short = list.size > 3
    val names by remember(list) {
        derivedStateOf {
            val all = list.map { f -> m.people.crowd.firstOrNull { it.id == f.who }?.takeIf { it.first.isNotEmpty() || it.last.isNotEmpty() } }
            all.map { c -> if (c == null) "" else if (short && c.first.isNotEmpty() && all.count { it?.first == c.first } == 1) c.first else "${c.first} ${c.last}".trim() }
        }
    }
    val tips = remember(list) { List(list.size) { mutableFloatStateOf(0f) } }
    val under = remember(list) { List(list.size) { mutableStateOf(true) } }
    val ways = remember(list) { Ways() }
    // after some quick turns the photo may be here before its names are: then they fade in
    val own = remember { Animatable(if (kotlin.math.abs(v.pos - n) < .9f) 0f else 1f) }
    LaunchedEffect(Unit) { own.animateTo(1f, tween(200)) }
    Layout({
        list.forEachIndexed { i, f ->
            val name = names[i]
            Bubble(name.ifEmpty { if (short) null else "Add name" }, name.isEmpty(), { tips[i].floatValue }, { under[i].value }) {
                if (!v.names) return@Bubble
                if (name.isNotEmpty() && m.person(f.who) != null) m.open(Page.Someone(m, f.who))
                else m.open(Page.Naming(m.person(f.who) ?: Person(f.who, "", "", listOf(it.id), it.id, f.spot, null)))
            }
        }
    }, Modifier.fillMaxSize().graphicsLayer { translationX = (n - v.pos) * page() }.silent(gone() || it.id != v.shown)) { l, c ->
        val d = density
        val gap = 9 * d
        val q = l.map { x -> x.measure(Constraints(maxWidth = (190 * d).toInt())) }
        val sizes = q.map { p -> Size(p.width.toFloat(), p.height.toFloat()) }
        layout(c.maxWidth, c.maxHeight) {
            // what isn't placed can be neither seen nor touched
            if (gone()) return@layout
            // a face ends at the forehead, and the hair above it isn't to be covered either
            fun on(r: Rect, s: android.graphics.RectF) = Rect(r.left + s.left * r.width, r.top + (s.top - .26f * (s.bottom - s.top)) * r.height, r.left + s.right * r.width, r.top + s.bottom * r.height)
            val still = plain(it)
            val now = place(it)
            val room = Rect(8 * d, top, c.maxWidth - 8 * d, c.maxHeight - bottom)
            // decided once for the whole photo, so that nothing jumps while it is zoomed
            if (ways.photo != still || ways.room != room || ways.sizes != sizes) { ways.photo = still; ways.room = room; ways.sizes = sizes; ways.l = aside(list.map { f -> on(still, f.spot) }, sizes, room, gap) }
            val b = bars()
            val wide = Rect(room.left, 36 * d + (room.top - 36 * d) * b, room.right, c.maxHeight - 40 * d + (room.bottom - c.maxHeight + 40 * d) * b)
            q.forEachIndexed { i, p ->
                val f = on(now, list[i].spot)
                if (f.center.x < 0 || f.center.x > c.maxWidth || f.center.y < 0 || f.center.y > c.maxHeight) return@forEachIndexed
                val a = ways.l[i]
                val x = (f.center.x + a.dx - p.width / 2f).coerceIn(room.left, maxOf(room.left, room.right - p.width))
                val y = (if (a.below) f.bottom + gap + a.dy else f.top - gap - p.height - a.dy).coerceIn(wide.top, maxOf(wide.top, wide.bottom - p.height))
                val tip = (f.center.x - x).coerceIn(minOf(15 * d, p.width / 2f), maxOf(p.width - 15 * d, p.width / 2f))
                tips[i].floatValue = tip
                under[i].value = a.below
                p.placeWithLayer(x.roundToInt(), y.roundToInt()) {
                    val s = t()
                    alpha = (s * 1.5f).coerceIn(0f, 1f) * own.value
                    scaleX = .6f + .4f * s; scaleY = scaleX
                    transformOrigin = TransformOrigin(tip / p.width, if (a.below) -.2f else 1.2f)
                }
            }
        }
    }
}

@Composable
private fun Bubble(text: String?, open: Boolean, tip: () -> Float, below: () -> Boolean, click: () -> Unit) {
    val back = Color(0xD0181818)
    val arrow = remember { Path() }
    Row(
        Modifier.drawBehind {
            val x = tip()
            val a = 6.5f * density
            arrow.rewind()
            if (below()) { arrow.moveTo(x - a, .5f); arrow.lineTo(x, -a); arrow.lineTo(x + a, .5f) }
            else { arrow.moveTo(x - a, size.height - .5f); arrow.lineTo(x, size.height + a); arrow.lineTo(x + a, size.height - .5f) }
            arrow.close()
            drawPath(arrow, back)
        }.clip(RoundedCornerShape(11.dp)).background(back).clickable(role = Role.Button, onClick = click).heightIn(min = 34.dp).padding(horizontal = if (text == null) 8.dp else 12.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically
    ) {
        if (open) Sym(Ic.PersonAdd, true, 17.dp, Color.White, if (text == null) "Add name" else null)
        if (text != null) Text(text, color = Color.White, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight(if (open) 500 else 650), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The button at the top of an open photo that shows who is in it. */
@Composable
fun WhoKnob(v: ViewerState) {
    val on by animateFloatAsState(if (v.names) 1f else 0f, label = "who")
    val t = LocalTone.current
    val body = remember { Path().apply { moveTo(4.9f, 20.1f); cubicTo(5.3f, 16.5f, 8.2f, 14.2f, 12f, 14.2f); cubicTo(15.8f, 14.2f, 18.7f, 16.5f, 19.1f, 20.1f) } }
    IconButton({ v.names = !v.names }, Modifier.size(46.dp).drawBehind { if (on > 0f) drawCircle(t.ink, size.minDimension / 2 * (.62f + .2f * on), alpha = on) }.semantics { contentDescription = if (v.names) "Hide names" else "Show names" }) {
        // a head and shoulders in one thin line; the head fills when the names are there
        Canvas(Modifier.size(24.dp)) {
            val ink = androidx.compose.ui.graphics.lerp(t.ink, t.bar, on)
            val u = size.minDimension / 24f
            val line = Stroke(1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            withTransform({ scale(u, u, Offset.Zero) }) {
                drawCircle(ink, 3.75f, Offset(12f, 7.6f), alpha = on)
                drawCircle(ink, 3.75f, Offset(12f, 7.6f), style = line)
                drawPath(body, ink, style = line)
            }
        }
    }
}
