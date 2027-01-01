package com.surge.gallery.ui

import android.graphics.Paint
import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.surge.gallery.Model
import com.surge.gallery.data.Item
import com.surge.gallery.image.Cities
import com.surge.gallery.image.Corners
import com.surge.gallery.image.Thumbs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private val steps = listOf(Triple(1, 22f, 10f), Triple(3, 14f, 4f), Triple(4, 10f, 3f), Triple(7, 8f, 2f), Triple(12, 6f, 1.5f))
val InLevels = steps.map { (n, r, g) -> Level(n, g, r) }
val TimeLevels = steps.map { (n, r, g) -> Level(n, g, r, when (n) { 7 -> Level.MONTH; 12 -> Level.YEAR; else -> Level.DAY }) }

/** More fit across when the phone lies on its side or is a tablet. */
fun across(n: Int, width: Float, d: Float) = (n * (width / d / 440).coerceAtLeast(1f)).roundToInt()

/** Places every photo for one step, under its date where the step has headings. The photos of a date form one block with round corners. */
fun photoLay(items: List<Item>, v: Level, width: Float, d: Float, dates: Boolean = true): Lay {
    val n = across(v.n, width, d)
    val pad = (if (v.n == 1) 12 else 6) * d
    val gap = v.gap * d
    val w = (width - 2 * pad - gap * (n - 1)) / n
    val l = Lay(items.size, w, v.round * d)
    var y = 2 * d
    var col = 0
    var last = -1
    var row = 0f
    for (i in items.indices) {
        val p = items[i]
        val k = if (!dates) -1 else when (v.by) { Level.DAY -> p.day; Level.MONTH -> p.day / 100; Level.YEAR -> p.day / 10000; else -> -1 }
        if (k != last) {
            if (col > 0) y += row + gap
            col = 0
            if (last != -1) y += 10 * d
            l.heads += HeadLine(y, k, i, i)
            y += 42 * d
            last = k
        }
        if (l.heads.isNotEmpty()) l.heads.last().last = i
        row = if (n == 1) w / p.aspect.coerceIn(.8f, 1.52f) else if (v.n == 1) w * .75f else w
        l.x[i] = pad + col * (w + gap)
        l.y[i] = y
        l.h[i] = row
        if (row > l.tall) l.tall = row
        if (++col == n) { col = 0; y += row + gap }
    }
    if (col > 0) y += row + gap
    if (l.heads.isEmpty()) l.block(0, items.lastIndex, n) else for (h in l.heads) l.block(h.first, h.last, n)
    l.height = y + 24 * d
    return l
}

/** Tools for drawing straight onto the canvas, made once per density. */
private class Ink(ctx: android.content.Context, val d: Float, face: Face) {
    val bold = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face.draw(ctx, 600); textSize = 16 * d }
    val plain = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face.draw(ctx, 400); textSize = 14 * d }
    val badge = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face.draw(ctx, 600); textSize = 12.5f * d; color = -1 }
    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * d; color = -1 }
    val pic = Paint(Paint.FILTER_BITMAP_FLAG)
    val edge = Corners()
    private fun icon(i: Icon, fill: Boolean, size: Float, color: Int, shade: Boolean): android.graphics.Bitmap {
        val px = (size * d).toInt()
        val b = android.graphics.Bitmap.createBitmap(px + (4 * d).toInt(), px + (4 * d).toInt(), android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b)
        val path = androidx.core.graphics.PathParser.createPathFromPathData(i.path(fill))
        val m = android.graphics.Matrix().apply { setTranslate(0f, 960f); postScale(px / 960f, px / 960f); postTranslate(2 * d, 2 * d) }
        path.transform(m)
        c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; if (shade) setShadowLayer(1.6f * d, 0f, 0f, 0x99000000.toInt()) })
        return b
    }
    val heart = icon(Ic.Favorite, true, 17f, -1, true)
    val play = icon(Ic.PlayArrow, true, 17f, -1, false)
    val motion = icon(Ic.MotionPhotosOn, false, 16f, -1, false)
    val check = icon(Ic.Check, true, 18f, -1, false)
    val expand = icon(Ic.OpenInFull, false, 20f, -1, false)
}

/** PICK is for choosing just one, a cover for example; ADD for choosing what goes into an album. */
enum class Kind { PHOTO, TRASH, PRIVATE, ALBUM, GROUP, PICK, ADD }

/** What is picked, on which grid. */
class Selection(
    val kind: Kind, val grid: GridState, start: Set<Any>, val group: String? = null,
    /** In Private. */
    val vault: Boolean = kind == Kind.PRIVATE
) {
    var ids by mutableStateOf(start)
    /** When each changed, so the tick can move in smoothly. */
    val since = HashMap<Any, Long>()
    var turned by mutableIntStateOf(0)
    fun pick(new: Set<Any>) {
        val now = SystemClock.uptimeMillis()
        (new - ids).forEach { since[it] = now }
        (ids - new).forEach { since[it] = now }
        ids = new
        turned++
    }
    fun flip(id: Any) = pick(if (id in ids) ids - id else ids + id)
}

private const val FADE = 140L

/** While choosing, every photo has a button to see it large, except in the smallest layout. */
private fun expands(n: Int) = n < 12
/** How far the touch area of that button goes into a photo [w] wide. */
private fun reach(w: Float, d: Float) = minOf(48 * d, w * .5f)

/**
 * Photos in a pinch grid. Everything is drawn on one canvas instead of one element per photo, which keeps it smooth with
 * hundreds of them on screen. [dates] is for lists in the order of their dates; others go without headings.
 */
@Composable
fun PhotoGrid(
    m: Model, items: List<Item>, s: GridState, kind: Kind, modifier: Modifier = Modifier, dates: Boolean = true,
    label: (Item) -> String = { Dates.month(it.day / 100) }, open: (Item) -> Unit
) {
    val opens by rememberUpdatedState(open)
    val d = LocalDensity.current.density
    val ctx = LocalContext.current
    val face = LocalFace.current
    val ink = remember(d, face) { Ink(ctx, d, face) }
    val c = MaterialTheme.colorScheme
    val data = remember { mutableStateOf(items) }
    SideEffect {
        if (data.value !== items || s.count != items.size) {
            data.value = items
            s.set(items.map { it.id }) { v, w -> photoLay(items, v, w, d, dates) }
        }
    }
    val haptic = LocalHapticFeedback.current
    // where the text of a date ends on screen
    val ends = remember(s) { HashMap<HeadLine, Float>() }
    val touch = remember(s, kind) {
        object : GridTouch {
            var from = -1
            var base: Set<Any> = emptySet()
            var was = -1
            override fun tap(i: Int, p: Offset) {
                val it = data.value.getOrNull(i) ?: return
                val sel = m.sel
                val n = s.levels[s.level].n
                when {
                    // the corner with the arrows shows the photo large, without ending the selection
                    sel != null && expands(n) && p.x > s.x(i) + s.w() - reach(s.w(), d) && p.y + s.scroll > s.y(i) + s.h(i) - reach(s.w(), d) -> m.viewer = ViewerState(m, { data.value }, it.id, s, sel)
                    sel != null -> sel.flip(it.id)
                    kind == Kind.TRASH || kind == Kind.ADD -> m.sel = Selection(kind, s, setOf(it.id))
                    else -> opens(it)
                }
            }

            override fun hold(i: Int, p: Offset): Boolean {
                if (kind == Kind.PICK) return false
                val id = data.value.getOrNull(i)?.id ?: return false
                val sel = m.sel ?: Selection(kind, s, emptySet()).also { m.sel = it }
                sel.pick(sel.ids + id)
                from = i; was = i; base = sel.ids
                return true
            }

            override fun drag(p: Offset) {
                val to = s.nearest(p)
                if (to < 0 || to == was) return
                was = to
                m.sel?.pick(base + data.value.subList(minOf(from, to), maxOf(from, to) + 1).map { it.id })
            }

            override fun drop(moved: Boolean, taken: Boolean) = Unit

            /** The round button at a date picks everything of that date, or leaves all of it out again. */
            override fun beside(p: Offset) {
                val sel = m.sel?.takeIf { it.grid === s && s.to < 0 } ?: return
                val y = p.y + s.scroll
                val h = s.lay().heads.firstOrNull { y >= it.y && y < it.y + 42 * d } ?: return
                if (p.x > (ends[h] ?: return) + 16 * d) return
                val all = data.value.subList(h.first, minOf(h.last + 1, data.value.size)).mapTo(HashSet<Any>()) { it.id }
                haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                sel.pick(if (sel.ids.containsAll(all)) sel.ids - all else sel.ids + all)
            }
        }
    }
    val pick by animateFloatAsState(if (m.sel?.grid === s) 1f else 0f, tween(225, easing = GridState.Ease), label = "dates")
    // which dates are picked completely; looked up again only when something was picked
    val whole = remember(items) { HashMap<HeadLine, Boolean>() }
    val turn = remember { arrayOfNulls<Any>(1) }
    val over = rememberOverscrollEffect()
    val live = LocalLive.current
    var frame by remember { mutableLongStateOf(0L) }
    val moving = remember { mutableStateOf(0L) }
    LaunchedEffect(Unit) { snapshotFlow { moving.value }.collect { end -> while (SystemClock.uptimeMillis() < end) withFrameNanos { frame = it } ; frame++ } }
    val names = remember(items) { HashMap<HeadLine, String>() }
    val seenRev = remember { intArrayOf(-1) }

    Box(modifier) {
      Box(Modifier.fillMaxSize().clipToBounds().brow({ s.edge() }, 20.dp) { s.scroll }.preferredFrameRate(FrameRateCategory.High).gridTouch(s, over, touch).semantics { contentDescription = "Photos" }) {
        Canvas(Modifier.fillMaxSize()) {
            s.rev; frame
            if (live.value) m.thumbs.tick
            val list = data.value
            if (s.width <= 0 || list.isEmpty() || s.count != list.size) return@Canvas
            val now = SystemClock.uptimeMillis()
            val sel = m.sel?.takeIf { it.grid === s }
            sel?.turned
            val going = if (s.to >= 0 && s.t > .5f) s.to else s.level
            val n = s.levels[going].n
            val tier = when { n == 1 -> Thumbs.L; n <= 4 -> Thumbs.M; else -> Thumbs.S }
            val tags = s.of { l -> if (s.levels.getOrNull(if (l === s.lay()) s.level else s.to)?.n ?: 9 <= 4) 1f else 0f }
            val arrows = s.of { l -> if (expands(s.levels.getOrNull(if (l === s.lay()) s.level else s.to)?.n ?: 99)) 1f else 0f }
            val w = s.w()
            var busyUntil = 0L
            drawIntoCanvas { cv ->
                val k = cv.nativeCanvas
                k.save()
                k.clipRect(0f, 0f, size.width, size.height)
                val empty = c.surfaceContainerHigh.toArgb()
                s.visible { i ->
                    val it = list[i]
                    if (it.id == m.viewer?.absent) return@visible
                    val x = s.x(i)
                    val y = s.y(i) - s.scroll
                    val h = s.h(i)
                    val edge = s.corners(i, ink.edge)
                    val t = m.thumbs.get(it, tier) ?: m.thumbs.near(it, tier)
                    val picked = if (sel == null) 0f else {
                        val since = sel.since[it.id]
                        val f = if (since == null) 1f else ((now - since) / 180f).coerceIn(0f, 1f)
                        if (f < 1f) busyUntil = maxOf(busyUntil, now + 200)
                        if (it.id in sel.ids) f else if (since == null) 0f else 1 - f
                    }
                    val a = if (t == null || t.born == 0L) 1f else ((now - t.born) / FADE.toFloat()).coerceIn(0f, 1f)
                    if (t == null || a < 1f || picked > 0f) {
                        ink.fill.color = if (picked > 0f) c.primaryContainer.toArgb() else empty
                        edge.draw(k, x, y, w, h, ink.fill)
                        if (t != null && a < 1f) busyUntil = maxOf(busyUntil, now + FADE)
                    }
                    if (t != null) {
                        if (picked > 0f) {
                            val z = 1 - .14f * picked
                            t.draw(k, x + w * (1 - z) / 2, y + h * (1 - z) / 2, w * z, h * z, edge.toward(maxOf(minOf(14 * d, w / 5), s.round()), picked), a)
                        } else t.draw(k, x, y, w, h, edge, a)
                    }
                    if (tags > 0f) tags(k, ink, it, x, y, w, h, tags, kind, if (arrows > 0f) pick else 0f)
                    if (sel != null) {
                        val small = n > 4
                        val r = (if (small) 7 else 12) * d
                        val cx = x + r + (if (small) 3 else 7) * d
                        val cy = y + r + (if (small) 3 else 7) * d
                        ink.fill.color = 0x44000000
                        k.drawCircle(cx, cy, r, ink.fill)
                        ink.line.alpha = ((1 - picked) * 255).toInt()
                        k.drawCircle(cx, cy, r - d, ink.line)
                        if (picked > 0f) {
                            ink.fill.color = c.primary.toArgb()
                            ink.fill.alpha = (picked * 255).toInt()
                            k.drawCircle(cx, cy, r * (.6f + .4f * picked), ink.fill)
                            ink.pic.colorFilter = android.graphics.PorterDuffColorFilter(c.onPrimary.toArgb(), android.graphics.PorterDuff.Mode.SRC_IN)
                            ink.pic.alpha = (picked * 255).toInt()
                            val q = r * .92f
                            k.drawBitmap(ink.check, null, android.graphics.RectF(cx - q, cy - q, cx + q, cy + q), ink.pic)
                            ink.pic.colorFilter = null
                            ink.pic.alpha = 255
                        }
                        if (arrows > 0f) {
                            val q = (if (small) 9 else 14) * d
                            val ex = x + w - q - (if (small) 3 else 6) * d
                            val ey = y + h - q - (if (small) 3 else 6) * d
                            ink.fill.color = 0xFF000000.toInt(); ink.fill.alpha = (arrows * 110).toInt()
                            k.drawCircle(ex, ey, q, ink.fill)
                            ink.pic.alpha = (arrows * 255).toInt()
                            val z = q * .74f
                            k.drawBitmap(ink.expand, null, android.graphics.RectF(ex - z, ey - z, ex + z, ey + z), ink.pic)
                            ink.pic.alpha = 255
                        }
                    }
                }
                if (seenRev[0] != m.info.rev) { names.clear(); seenRev[0] = m.info.rev }
                if (turn[0] !== sel?.ids) { whole.clear(); turn[0] = sel?.ids }
                fun heads(l: Lay, by: Int, alpha: Float) {
                    if (alpha <= 0f || l.heads.isEmpty()) return
                    var a = 0
                    var z = l.heads.size
                    val top = s.scroll - 60 * d
                    while (a < z) { val q = (a + z) ushr 1; if (l.heads[q].y < top) a = q + 1 else z = q }
                    ink.bold.color = c.onSurface.toArgb(); ink.bold.alpha = (alpha * 255).toInt()
                    ink.plain.color = c.onSurfaceVariant.toArgb(); ink.plain.alpha = (alpha * 255).toInt()
                    while (a < l.heads.size && l.heads[a].y < s.scroll + size.height) {
                        val h = l.heads[a++]
                        val text = Dates.head(h.key, by)
                        val y = h.y - s.scroll + 26 * d
                        val x = (20 + 28 * pick) * d
                        k.drawText(text, x, y, ink.bold)
                        var end = x + ink.bold.measureText(text)
                        if (pick > 0f) {
                            val full = sel != null && whole.getOrPut(h) { (h.first..minOf(h.last, list.lastIndex)).all { i -> list[i].id in sel.ids } }
                            ring(k, ink, 27 * d, y - 5.5f * d, 11 * d * (.6f + .4f * pick), alpha * pick, full, c.onSurfaceVariant.toArgb(), c.primary.toArgb(), c.onPrimary.toArgb())
                        }
                        if (by == Level.DAY) {
                            val where = names.getOrPut(h) { town(m, list, h) }
                            if (where.isNotEmpty()) { k.drawText(where, end + 8 * d, y, ink.plain); end += 8 * d + ink.plain.measureText(where) }
                        }
                        ends[h] = end
                    }
                }
                heads(s.lay(), s.levels[s.level].by, if (s.to < 0) 1f else 1 - 3 * s.t)
                if (s.to >= 0) heads(s.lay(s.to), s.levels[s.to].by, 3 * s.t - 2)
                k.restore()
            }
            if (busyUntil > moving.value) moving.value = busyUntil
        }
        if (kind == Kind.PHOTO || kind == Kind.PRIVATE) Films(m, s, { data.value }) { k, it, w, h -> tags(k, ink, it, 0f, 0f, w, h, 1f, kind, 0f) }
      }
        FastScroll(s) { i -> data.value.getOrNull(i)?.let(label).orEmpty() }
    }
}

/** The round button next to a date. */
private fun ring(k: android.graphics.Canvas, ink: Ink, x: Float, y: Float, r: Float, alpha: Float, on: Boolean, line: Int, full: Int, mark: Int) {
    val a = (alpha * 255).toInt().coerceIn(0, 255)
    if (!on) {
        val was = ink.line.color
        ink.line.color = line; ink.line.alpha = a
        k.drawCircle(x, y, r - ink.d, ink.line)
        ink.line.color = was
        return
    }
    ink.fill.color = full; ink.fill.alpha = a
    k.drawCircle(x, y, r, ink.fill)
    ink.pic.colorFilter = android.graphics.PorterDuffColorFilter(mark, android.graphics.PorterDuff.Mode.SRC_IN)
    ink.pic.alpha = a
    val q = r * .92f
    k.drawBitmap(ink.check, null, android.graphics.RectF(x - q, y - q, x + q, y + q), ink.pic)
    ink.pic.colorFilter = null
    ink.pic.alpha = 255
}

/** The town most of the day's photos were taken in. */
private fun town(m: Model, list: List<Item>, h: HeadLine): String {
    val n = HashMap<String, Int>()
    for (i in h.first..minOf(h.last, list.lastIndex)) m.info.place(list[i].id)?.let { n[it] = (n[it] ?: 0) + 1 }
    return n.maxByOrNull { it.value }?.key?.let(Cities::town).orEmpty()
}

/** The heart and what kind of thing it is. While choosing ([up] is 1) the button to see it large needs the corner, so the kind goes to the top. */
private fun tags(k: android.graphics.Canvas, ink: Ink, it: Item, x: Float, y: Float, w: Float, h: Float, alpha: Float, kind: Kind, up: Float) {
    if (up > 0f && up < 1f) { tag(k, ink, it, x, y, w, h, alpha * (1 - up), kind, false); tag(k, ink, it, x, y, w, h, alpha * up, kind, true) }
    else tag(k, ink, it, x, y, w, h, alpha, kind, up > 0f)
    if (it.fav) { ink.pic.alpha = (alpha * 255).toInt(); k.drawBitmap(ink.heart, x + 4 * ink.d, y + h - ink.heart.height - 3 * ink.d, ink.pic); ink.pic.alpha = 255 }
}

private fun tag(k: android.graphics.Canvas, ink: Ink, it: Item, x: Float, y: Float, w: Float, h: Float, alpha: Float, kind: Kind, up: Boolean) {
    val d = ink.d
    val a = (alpha * 255).toInt()
    val text = when {
        kind == Kind.TRASH -> count(Dates.daysLeft(it.expires))
        it.video -> Dates.length(it.dur)
        it.gif -> "GIF"
        it.raw -> "RAW"
        else -> ""
    }
    val icon = when { it.video && kind != Kind.TRASH -> ink.play; it.motion && kind != Kind.TRASH -> ink.motion; else -> null }
    if (text.isEmpty() && icon == null) return
    val tw = if (text.isEmpty()) 0f else ink.badge.measureText(text)
    val iw = if (icon == null) 0f else icon.width - 4 * d
    val bw = tw + iw + (if (text.isEmpty()) 6 else if (icon == null) 14 else 11) * d
    val bh = 21 * d
    val r = x + w - 6 * d
    val b = if (up) y + 6 * d + bh else y + h - 6 * d
    if (bw > w - 8 * d) return
    ink.fill.color = 0x99000000.toInt()
    ink.fill.alpha = (alpha * 153).toInt()
    k.drawRoundRect(r - bw, b - bh, r, b, bh / 2, bh / 2, ink.fill)
    ink.pic.alpha = a
    if (icon != null) k.drawBitmap(icon, r - bw + (if (text.isEmpty()) 1 else 2) * d, b - bh / 2 - icon.height / 2f, ink.pic)
    ink.pic.alpha = 255
    ink.badge.alpha = a
    if (text.isNotEmpty()) k.drawText(text, r - tw - 7 * d, b - 6 * d, ink.badge)
}

private fun count(days: Int) = if (days == 1) "1 day" else "$days days"

/** A handle at the edge for long lists, with the month next to it. */
@Composable
private fun BoxScope.FastScroll(s: GridState, label: (Int) -> String) {
    val d = LocalDensity.current.density
    var held by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf(false) }
    val long by remember(s) { derivedStateOf { s.rev; s.width > 0 && s.max() > s.height * 3 } }
    val roll = s.scroller.isScrollInProgress
    LaunchedEffect(roll, held, long) { if (long && (roll || held)) shown = true else { delay(1300); shown = false } }
    val a by animateFloatAsState(if (shown && long) 1f else 0f, label = "handle")
    if (a == 0f) return
    val room = { (s.height - s.bottom - 64 * d).coerceAtLeast(1f) }
    fun Modifier.at() = offset { IntOffset(0, (6 * d + room() * (s.scroll / s.max().coerceAtLeast(1f))).toInt()) }
    if (held) Box(
        Modifier.align(Alignment.TopEnd).at().padding(end = 58.dp).alpha(a)
            .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(24.dp)).padding(horizontal = 18.dp, vertical = 12.dp)
    ) {
        val text by remember(s) { derivedStateOf { s.rev; label(s.first()) } }
        Text(text, color = MaterialTheme.colorScheme.onPrimaryContainer, fontSize = 17.sp, fontWeight = FontWeight(600))
    }
    Box(
        Modifier.align(Alignment.TopEnd).at().size(40.dp, 52.dp).alpha(a).pointerInput(s) {
            detectVerticalDragGestures(onDragStart = { held = true }, onDragEnd = { held = false }, onDragCancel = { held = false }) { ch, dy ->
                ch.consume()
                s.scroll = (s.scroll + dy / room() * s.max()).coerceIn(0f, s.max())
            }
        }, Alignment.CenterEnd
    ) {
        Box(Modifier.padding(end = 5.dp).size(if (held) 10.dp else 7.dp, 46.dp).background(if (held) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape))
    }
}
