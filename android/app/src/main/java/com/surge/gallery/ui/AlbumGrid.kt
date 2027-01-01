package com.surge.gallery.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.surge.gallery.Model
import com.surge.gallery.count
import com.surge.gallery.data.Entry
import com.surge.gallery.data.Item
import com.surge.gallery.image.Thumbs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

val AlbumLevels = listOf(Level(2, 9f, 26f), Level(3, 7f, 20f), Level(4, 4f, 18f, list = true))

fun albumLay(n: Int, v: Level, width: Float, d: Float): Lay {
    val pad = 12 * d
    if (v.list) return Lay(n, width - 2 * pad, v.round * d).apply {
        for (i in 0 until n) { x[i] = pad; y[i] = (4 + 70 * i) * d; h[i] = 64 * d }
        tall = 64 * d; cover = 64 * d; lx = 78 * d; ly = 12 * d; lw = w - 84 * d
        height = (4 + 70 * n + 12) * d
    }
    val gap = v.gap * d
    val k = across(v.n, width, d)
    val w = (width - 2 * pad - gap * (k - 1)) / k
    val cell = w + 43 * d
    return Lay(n, w, v.round * d).apply {
        for (i in 0 until n) { x[i] = pad + i % k * (w + gap); y[i] = 4 * d + i / k * (cell + 4 * d); h[i] = cell }
        tall = cell; cover = w; lx = 4 * d; ly = w + 4 * d; lw = w - 6 * d
        height = 4 * d + (n + k - 1) / k * (cell + 4 * d) + 12 * d
    }
}

/**
 * Albums that can be held and dragged: over the middle of another one to group, or to its edge to sort.
 * The others only move aside when the finger rests at an edge, so a slow finger can cross it to reach the middle.
 */
@Stable
class AlbumDrag(private val m: Model, val shelf: Model.Shelf, val s: GridState, private val scope: CoroutineScope, private val group: String?) : GridTouch {
    var list by mutableStateOf<List<Entry>>(emptyList())
    var key by mutableStateOf<String?>(null); private set
    var target by mutableStateOf<String?>(null); private set
    var pos by mutableStateOf(Offset.Zero); private set
    var grip = Offset.Zero; private set
    val shifts = mutableStateMapOf<String, Animatable<Offset, *>>()
    var d = 1f
    lateinit var open: (Entry) -> Unit
    lateinit var hint: (String?) -> Unit
    var tick: () -> Unit = {}
    private var slot: String? = null
    private var rest = Offset.Zero
    private var wait: Job? = null

    fun set(l: List<Entry>) { if (key == null && (l != list || s.count != l.size)) { list = l; push() } }
    private fun push() { val n = list.size; s.set(list.map { it.key }) { v, w -> albumLay(n, v, w, d) } }

    override fun tap(i: Int, p: Offset) {
        val e = list.getOrNull(i) ?: return
        m.sel?.let { return it.flip(e.key) }
        open(e)
    }

    override fun hold(i: Int, p: Offset): Boolean {
        val e = list.getOrNull(i) ?: return false
        m.sel?.let { it.flip(e.key); return true }
        grip = Offset(p.x - s.x(i), p.y + s.scroll - s.y(i))
        pos = Offset(s.x(i), s.y(i))
        key = e.key
        target = null
        slot = null
        hint("Drop on an album to group, or move to sort")
        return true
    }

    override fun drag(p: Offset) {
        val k = key ?: return
        val y = p.y + s.scroll
        pos = Offset(p.x - grip.x, y - grip.y)
        val v = s.levels[s.level]
        val over = s.hit(p).takeIf { it >= 0 && list[it].key != k } ?: -1
        val me = list.first { it.key == k }
        var into: String? = null
        if (over >= 0 && over < list.size && group == null && me.group == null) {
            val a = (p.x - s.x(over)) / s.w()
            val b = (y - s.y(over)) / s.h(over)
            if (if (v.list) b > .24f && b < .76f else a > .2f && a < .8f && b > .06f && b < .86f) into = list[over].key
        }
        if (into != target) {
            target = into
            if (into != null) {
                tick()
                val e = list.first { it.key == into }
                hint(if (e.group != null) "Release to add to ${e.name}" else "Release to group with ${shelf.title(e)}")
            } else hint("Drop on an album to group, or move to sort")
        }
        val end = y > s.lay().height - 40 * d
        val at = if (into != null) null else if (over >= 0) list[over].key else if (end) "" else null
        val here = Offset(p.x, y)
        val joins = group == null && me.group == null
        if (at != slot || (joins && (here - rest).getDistance() > 7 * d)) {
            slot = at
            rest = here
            wait?.cancel()
            if (at != null) wait = scope.launch { delay(if (joins) 260 else 170); sort(k, at); slot = null }
        }
    }

    private fun sort(k: String, at: String) {
        val was = list.indexOfFirst { it.key == k }
        val to = if (at.isEmpty()) list.lastIndex else list.indexOfFirst { it.key == at }
        if (was < 0 || to < 0 || was == to) return
        val before = HashMap<String, Offset>()
        s.visible(200 * d) { i -> before[list[i].key] = Offset(s.x(i), s.y(i)) + (shifts[list[i].key]?.value ?: Offset.Zero) }
        list = list.toMutableList().apply { add(to, removeAt(was)) }
        val keep = s.scroll
        push()
        s.scroll = keep.coerceIn(0f, s.max())
        list.forEachIndexed { i, e ->
            val old = before[e.key]
            if (e.key != k && old != null) slide(e.key, old - Offset(s.x(i), s.y(i)))
        }
    }

    private fun slide(k: String, from: Offset) {
        if (from.getDistance() < 1) return
        val a = Animatable(from, Offset.VectorConverter)
        shifts[k] = a
        scope.launch { a.animateTo(Offset.Zero, tween(290, easing = GridState.Ease)); if (shifts[k] === a) shifts.remove(k) }
    }

    override fun drop(moved: Boolean, taken: Boolean) {
        val k = key ?: return
        wait?.cancel()
        val into = if (taken) null else target
        // let go at an edge before the others had moved aside
        if (moved && into == null) slot?.let { sort(k, it) }
        slot = null
        val at = list.indexOfFirst { it.key == k }
        key = null
        target = null
        hint(null)
        if (!moved) { m.sel = Selection(if (group != null) Kind.GROUP else Kind.ALBUM, s, setOf(k), group, shelf.vault); return }
        if (into != null) { shelf.merge(k, into); return }
        slide(k, pos - Offset(s.x(at), s.y(at)))
        if (group != null) shelf.arrangeGroup(group, list.mapNotNull { it.album }) else if (list.map { it.key } != shelf.entries.map { it.key }) shelf.arrange(list)
    }
}

private class Paints(val lock: VectorPainter, val none: VectorPainter, val check: VectorPainter)

@Composable
fun AlbumGrid(
    m: Model, entries: List<Entry>, s: GridState, modifier: Modifier = Modifier, group: String? = null, shelf: Model.Shelf = m.shelf,
    hint: (String?) -> Unit = {}, open: (Entry) -> Unit
) {
    val d = LocalDensity.current.density
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val g = remember(s) { AlbumDrag(m, shelf, s, scope, group) }
    g.d = d; g.open = open; g.hint = hint
    g.tick = { haptic.performHapticFeedback(HapticFeedbackType.SegmentTick) }
    SideEffect { g.set(entries) }
    val paints = Paints(rememberVectorPainter(Ic.Lock.filled), rememberVectorPainter(Ic.PhotoLibrary.outline), rememberVectorPainter(Ic.Check.filled))
    val over = rememberOverscrollEffect()
    val range by remember(s) {
        derivedStateOf {
            s.rev
            var a = -1
            var b = -1
            s.visible(80 * d) { i -> if (a < 0) a = i; b = i }
            if (a < 0) IntRange.EMPTY else a..b
        }
    }
    Layout(
        modifier = modifier.fillMaxSize().brow({ s.edge() }, s.levels[s.level].round.dp) { s.scroll }.clipToBounds().preferredFrameRate(FrameRateCategory.High).gridTouch(s, over, g),
        content = {
            val l = g.list
            val held = g.key?.let { k -> l.indexOfFirst { it.key == k } } ?: -1
            for (i in l.indices) if (i in range || i == held) key(l[i].key) { AlbumCell(m, g, l[i], paints) }
        }
    ) { cells, c ->
        s.rev
        val at = HashMap<Any, Int>()
        g.list.forEachIndexed { i, e -> at[e.key] = i }
        val w = s.w().toInt().coerceAtLeast(0)
        val put = cells.mapNotNull { cell ->
            val i = at[cell.layoutId] ?: return@mapNotNull null
            if (i >= s.count) return@mapNotNull null
            i to cell.measure(Constraints.fixed(w, s.h(i).toInt().coerceAtLeast(0)))
        }
        layout(c.maxWidth, c.maxHeight) {
            for ((i, p) in put) {
                val k = g.list.getOrNull(i)?.key ?: continue
                val o = if (k == g.key) g.pos else Offset(s.x(i), s.y(i)) + (g.shifts[k]?.value ?: Offset.Zero)
                p.place(o.x.toInt(), (o.y - s.scroll).toInt(), if (k == g.key) 1f else 0f)
            }
        }
    }
}

@Composable
private fun AlbumCell(m: Model, g: AlbumDrag, e: Entry, paints: Paints) {
    val s = g.s
    val c = MaterialTheme.colorScheme
    val lift = g.key == e.key
    val goal = g.target == e.key
    val sel = m.sel?.takeIf { it.grid === s }
    val on = sel != null && e.key in sel.ids
    val zoom by animateFloatAsState(if (lift) if (g.target != null) .62f else 1.05f else if (goal) .92f else if (on) .9f else 1f, tween(205), label = "zoom")
    val ring by animateFloatAsState(if (goal) 1f else 0f, tween(200), label = "ring")
    val tick by animateFloatAsState(if (on) 1f else 0f, tween(180), label = "tick")
    val name = g.shelf.title(e)
    val live = LocalLive.current
    val path = remember { Path() }
    val locked = e.album != null && g.shelf.isLocked(e.album)
    val small = when {
        e.group != null -> count(e.albums.size, "album")
        locked -> "Locked"
        else -> "%,d".format(g.shelf.album(e.album!!).size)
    }
    Layout(
        modifier = Modifier.layoutId(e.key).zIndex(if (lift) 1f else 0f).semantics(mergeDescendants = true) { contentDescription = "$name, $small" },
        content = {
            Box(
                Modifier.graphicsLayer {
                    scaleX = zoom; scaleY = zoom
                    if (lift && size.width > 0) transformOrigin = TransformOrigin((g.grip.x / size.width).coerceIn(0f, 1f), (g.grip.y / size.height).coerceIn(0f, 1f))
                }.drawBehind {
                    if (live.value) m.thumbs.tick
                    val r = s.round()
                    if (lift) drawIntoCanvas {
                        it.nativeCanvas.drawRoundRect(0f, 0f, size.width, size.height, r, r, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                            color = 0xFF000000.toInt(); setShadowLayer(18 * density, 0f, 8 * density, 0x66000000)
                        })
                    }
                    face(m, g.shelf, e, r, c, paints, path)
                    if (tick > 0f) ring(c.primary, r, 2.5f * density, 1.5f * density, tick)
                    if (ring > 0f) ring(c.primary, r, 4 * density, 3 * density, ring)
                    if (sel != null) {
                        val q = 12 * density
                        val o = Offset(9 * density + q, 9 * density + q)
                        drawCircle(Color(0x44000000), q, o)
                        drawCircle(Color.White, q - density, o, style = Stroke(2 * density))
                        if (tick > 0f) {
                            drawCircle(c.primary, q * tick, o)
                            translate(o.x - 9 * density, o.y - 9 * density) { with(paints.check) { draw(Size(18 * density, 18 * density), tick, ColorFilter.tint(c.onPrimary)) } }
                        }
                    }
                }
            )
            Column(Modifier.graphicsLayer { alpha = if (lift) 0f else 1f }) {
                Text(name, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight(600), color = c.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(small, fontSize = 12.5.sp, lineHeight = 16.sp, color = c.onSurfaceVariant, maxLines = 1)
            }
        }
    ) { (a, b), k ->
        val side = s.of { it.cover }.toInt()
        val cover = a.measure(Constraints.fixed(side, side))
        val label = b.measure(Constraints(maxWidth = s.of { it.lw }.toInt().coerceAtLeast(0)))
        layout(k.maxWidth, k.maxHeight) {
            cover.place(0, 0)
            label.place(s.of { it.lx }.toInt(), s.of { it.ly }.toInt())
        }
    }
}

private fun DrawScope.ring(color: Color, r: Float, thick: Float, out: Float, a: Float) {
    val o = out + thick / 2
    drawRoundRect(color, Offset(-o, -o), Size(size.width + 2 * o, size.height + 2 * o), CornerRadius(r + o), Stroke(thick), alpha = a)
}

/** What stands for an album: its cover. A group is one such tile, cut into its first four albums. */
private fun DrawScope.face(m: Model, shelf: Model.Shelf, e: Entry, r: Float, c: ColorScheme, paints: Paints, path: Path) {
    val lock = lerp(c.secondaryContainer, c.onSecondaryContainer, .1f)
    fun one(dir: String, x: Float, y: Float, w: Float, h: Float, r: Float, part: Float) {
        val locked = shelf.isLocked(dir)
        if (!locked) shelf.art(dir)?.let { return art(it, x, y, w, h, r, c) }
        val it = if (locked) null else shelf.cover(dir)
        cover(m, it, locked, x, y, w, h, r, if (locked) lock else c.surfaceContainerHigh, c.onSecondaryContainer, paints, part)
    }
    if (e.group == null) return one(e.album!!, 0f, 0f, size.width, size.height, r, .34f)
    val l = e.albums.take(4)
    val cut = 3 * density
    val hw = (size.width - cut) / 2
    val hh = (size.height - cut) / 2
    path.rewind()
    path.addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(r)))
    clipPath(path) {
        // what shows between the pieces is the page behind the tile
        drawRect(c.surface)
        l.forEachIndexed { i, a ->
            val right = if (l.size == 3) i > 0 else i % 2 == 1
            val low = if (l.size == 3) i == 2 else i > 1
            one(a, if (right) hw + cut else 0f, if (low) hh + cut else 0f, if (l.size == 1) size.width else hw, if (l.size < 3 || l.size == 3 && i == 0) size.height else hh, 0f, .4f)
        }
    }
}

/** The same picture of an album or a group, for other pages. */
@Composable
fun Face(m: Model, e: Entry, modifier: Modifier, round: Dp, shelf: Model.Shelf = m.shelf) {
    val c = MaterialTheme.colorScheme
    val live = LocalLive.current
    val path = remember { Path() }
    val paints = Paints(rememberVectorPainter(Ic.Lock.filled), rememberVectorPainter(Ic.PhotoLibrary.outline), rememberVectorPainter(Ic.Check.filled))
    Box(modifier.drawBehind { if (live.value) m.thumbs.tick; face(m, shelf, e, round.toPx(), c, paints, path) })
}

/** One photo, a lock, or an empty frame. */
private fun DrawScope.cover(m: Model, it: Item?, locked: Boolean, x: Float, y: Float, w: Float, h: Float, r: Float, back: Color, ink: Color, paints: Paints, part: Float) {
    if (it != null) {
        val t = m.thumbs.get(it, Thumbs.M) ?: m.thumbs.near(it, Thumbs.M)
        if (t != null) return drawIntoCanvas { c -> t.draw(c.nativeCanvas, x, y, w, h, r) }
    }
    drawRoundRect(back, Offset(x, y), Size(w, h), CornerRadius(r))
    if (it != null) return
    val q = (minOf(w, h) * part).coerceAtMost(52 * density)
    translate(x + (w - q) / 2, y + (h - q) / 2) { with(if (locked) paints.lock else paints.none) { draw(Size(q, q), colorFilter = ColorFilter.tint(ink)) } }
}
