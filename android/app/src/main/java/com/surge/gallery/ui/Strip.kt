package com.surge.gallery.ui

import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.surge.gallery.Hands
import com.surge.gallery.Model
import com.surge.gallery.data.Item
import com.surge.gallery.image.Cities
import com.surge.gallery.image.Corners
import com.surge.gallery.image.Thumbs
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.flow.collectLatest

/** How wide the photos of the strip are: [many] large ones, a middle one and a small one fill [wide] with [gap] between them. */
class Widths(val wide: Float, val gap: Float, want: Float, val small: Float) {
    val many = ((wide - 1.5f * small - gap) / (want + gap) - .5f).roundToInt().coerceAtLeast(1)
    val large = ((wide - 1.5f * small - (many + 1) * gap) / (many + .5f)).coerceAtLeast(small)
    val middle = (large + small) / 2
    /** How many can be seen at once, with the ones that come and go. */
    val seen = many + 3
    /** One step of the strip in pixels of the finger. */
    val step = large + gap

    /** The width at [u] steps from the left edge. Nothing ever jumps: every photo grows out of nothing at the right and shrinks to nothing at the left. */
    fun at(u: Float): Float = when {
        u <= -1f -> 0f
        u < 0f -> large * (1 + u)
        u <= many - 1f -> large
        u <= many -> large + (middle - large) * (u - many + 1)
        u <= many + 1f -> middle + (small - middle) * (u - many)
        u < many + 2f -> small * (many + 2 - u)
        else -> 0f
    }

    /** Tells for all photos that can be seen how far they are from the first one, where they begin and how wide they are; [f] is how much of the first one is gone. Together they are always as wide as the strip. */
    inline fun each(f: Float, see: (Int, Float, Float) -> Unit) {
        var x = 0f
        for (j in 0 until seen) {
            val w = at(j - f)
            if (w > .5f) see(j, x, w)
            x += w + gap * if (j == 0) 1 - f else if (j == seen - 2) f else 1f
        }
    }
}

/** Where the strip is and where it glides to. Only a finger sets it in motion. It is a ring: after the last photo comes the first one again. */
@Stable
class StripState(private val round: Float) : Nest {
    var items by mutableStateOf<List<Item>>(emptyList()); private set
    /** Counts photos; a whole number has one of them at the left edge. */
    var pos by mutableDoubleStateOf(0.0)
    /** In photos per second. */
    var speed = 0f
    /** Where it comes to rest, always with a whole photo at the left edge. */
    var goal = 0.0; private set
    val moving get() = pos != goal || speed != 0f
    var held by mutableStateOf(false)
    /** Counts how often a finger left. */
    var turns by mutableIntStateOf(0)
    var widths by mutableStateOf<Widths?>(null)
    var place: LayoutCoordinates? = null

    fun index(j: Int) = if (items.isEmpty()) 0 else Math.floorMod(floor(pos).toLong() + j, items.size.toLong()).toInt()

    /** The photos on screen right now, from the left. */
    fun seen(): List<Long> { val w = widths ?: return emptyList(); return if (items.isEmpty()) emptyList() else List(minOf(w.seen, items.size)) { items[index(it)].id } }

    /** New photos: the one at the left edge stays where it is. */
    fun set(l: List<Item>) {
        if (l === items) return
        val first = items.getOrNull(index(0))?.id
        val part = pos - floor(pos)
        items = l
        val i = l.indexOfFirst { it.id == first }
        val way = goal - pos
        pos = if (i >= 0) i + part else 0.0
        if (i >= 0) goal = round(pos + way) else rest()
    }

    private fun rest() { speed = 0f; goal = pos }

    fun drag(px: Float) { pos -= px / (widths ?: return).step }

    /** The finger left with [v] pixels per second: the faster, the farther it glides. A slow one leaves it at the nearest photo. */
    fun let(v: Float) {
        speed = (-v / (widths ?: return).step).coerceIn(-22f, 22f)
        if (abs(speed) < .4f) speed = 0f
        // not farther than its own speed takes it, or it would seem to be pushed
        val end = pos + speed * .55
        goal = if (speed > 0) floor(end) else if (speed < 0) ceil(end) else round(pos)
        // but far enough to come to a rest without turning back
        while (speed != 0f && (goal - pos) * sign(speed) < abs(speed) / PULL) goal += sign(speed)
    }

    /** Glides on for [dt] seconds, like on a spring that never swings over. */
    fun step(dt: Float) {
        Hands.stir()
        val y = pos - goal
        val c = speed + PULL * y
        // the exact way, so that it is the same at any frame rate
        val k = exp(-PULL * dt)
        pos = goal + (y + c * dt) * k
        speed = ((c - PULL * (y + c * dt)) * k).toFloat()
        if (abs(pos - goal) < .0015 && abs(speed) < .02f) { pos = goal; speed = 0f }
        // stays small, or fractions get lost
        val n = items.size
        if (n > 0 && abs(pos) > n * 1000) { val o = floor(pos / n) * n; pos -= o; goal -= o }
    }

    private fun where(key: Any): Rect? {
        val w = widths ?: return null
        val at = place?.takeIf { it.isAttached } ?: return null
        val o = at.positionInRoot()
        val pad = (at.size.width - w.wide) / 2
        w.each((pos - floor(pos)).toFloat()) { j, x, wide -> if (items.getOrNull(index(j))?.id == key) return Rect(o + Offset(pad + x, 0f), Size(wide, at.size.height.toFloat())) }
        return null
    }
    override fun bounds(key: Any): Rect? = where(key)
    override fun reveal(key: Any) {
        val i = items.indexOfFirst { it.id == key }
        if (i < 0 || (where(key)?.width ?: 0f) >= (widths?.large ?: 0f) - 1) return
        // the shorter way around
        val n = items.size
        val d = Math.floorMod(i - index(0), n)
        pos = floor(pos) + if (d > n / 2) d - n else d
        rest()
    }
    override fun corners(key: Any, c: Corners) { c.all(minOf(round, (where(key)?.width ?: round * 2) / 2)) }

    /** The photo below a finger at [x], counted from the left end of the strip. */
    fun hit(x: Float): Item? {
        val w = widths ?: return null
        w.each((pos - floor(pos)).toFloat()) { j, at, wide -> if (x < at + wide + w.gap / 2) return items.getOrNull(index(j)) }
        return null
    }

    companion object {
        /** How hard the photo it comes to rest at pulls; per second. */
        const val PULL = 3.5f
    }
}

/** The strip at the bottom of Home: photos to swipe through, large at the left and smaller to the right. */
@Composable
fun Strip(m: Model, s: StripState, modifier: Modifier = Modifier) {
    val d = LocalDensity.current.density
    val live = LocalLive.current
    val front by rememberUpdatedState(LocalFront.current)
    LaunchedEffect(s) {
        snapshotFlow { (!s.held && live.value && front() && m.viewer == null && !m.locked && s.items.size > 1) to s.turns }.collectLatest { (on) ->
            if (!on || !s.moving) return@collectLatest
            var last = withFrameNanos { it }
            while (s.moving) withFrameNanos { now -> s.step(((now - last) / 1e9f).coerceIn(0f, .1f)); last = now }
        }
    }
    // the next ones are ready before they come in
    LaunchedEffect(s) {
        snapshotFlow { if (live.value && s.items.isNotEmpty() && s.widths != null) floor(s.pos) to s.items else null }.collectLatest { p ->
            if (p != null) for (j in listOf(-1, s.widths!!.seen, s.widths!!.seen + 1)) p.second[s.index(j)].let { m.thumbs.get(it, tier(it)) }
        }
    }
    val open = { it: Item -> m.viewer = ViewerState(m, { s.items.mapNotNull { m.lib?.byId?.get(it.id) } }, it.id, s) }
    val ink = rememberTextMeasurer(0)
    val family = Sans
    val head = Head
    val rev = m.info.rev
    val words = remember(s.items, rev, family, head, d, LocalDensity.current.fontScale) { HashMap<Long, Pair<TextLayoutResult, TextLayoutResult?>>() }
    val empty = scheme.surfaceContainerHigh.toArgb()
    val fill = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    val shade = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    Canvas(
        modifier.fillMaxWidth().preferredFrameRate(FrameRateCategory.High).onSizeChanged { s.widths = Widths(it.width - 28 * d, 8 * d, 216 * d, 40 * d) }.onGloballyPositioned { s.place = it }.semantics {
            contentDescription = "Random photos"
            onClick("Open") { s.items.getOrNull(s.index(0))?.let { open(it) }; true }
        }.pointerInput(s) {
            val slop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val fast = abs(s.speed) > .5f
                s.held = true
                var mine = false
                var left = false
                try {
                    var moved = 0f
                    val track = VelocityTracker()
                    track.addPosition(down.uptimeMillis, down.position)
                    while (true) {
                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        // it scrolls the page
                        if (!mine && c.isConsumed) break
                        track.addPosition(c.uptimeMillis, c.position)
                        val dx = c.position.x - c.previousPosition.x
                        // Android took the finger for a swipe back; the strip just comes to rest
                        if (c.taken()) break
                        if (!c.pressed) {
                            left = true
                            // a flick can be over before a single move was reported
                            val way = c.position - down.position
                            if (!mine && abs(way.x) > slop && abs(way.x) > abs(way.y)) { mine = true; s.drag(way.x - sign(way.x) * slop) }
                            if (mine) { c.consume(); s.let(track.calculateVelocity().x) }
                            else {
                                s.let(0f)
                                // a tap on a strip in full motion only stops it
                                if (!fast && way.getDistance() <= slop && c.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) {
                                    val pad = (size.width - (s.widths?.wide ?: 0f)) / 2
                                    s.hit(c.position.x - pad)?.let { open(it) }
                                }
                            }
                            break
                        }
                        moved += dx
                        if (!mine && abs(moved) > slop && abs(moved) > abs(c.position.y - down.position.y)) { mine = true; s.drag(moved - sign(moved) * slop); c.consume() }
                        else if (mine) { s.drag(dx); c.consume() }
                    }
                } finally {
                    // taken away in the middle of a swipe
                    if (mine && !left) s.let(0f)
                    s.held = false; s.turns++
                }
            }
        }
    ) {
        if (live.value) m.thumbs.tick
        val w = s.widths ?: return@Canvas
        val pad = 14 * d
        val high = size.height
        // room for them while they are picked
        if (s.items.isEmpty()) return@Canvas w.each(0f) { _, x, wide -> drawRoundRect(Color(empty), Offset(pad + x, 0f), Size(wide, high), CornerRadius(minOf(28 * d, wide / 2)), alpha = .6f) }
        val v = m.viewer
        if (shade.shader == null) shade.shader = LinearGradient(0f, high - 92 * d, 0f, high, 0, 0xB0000000.toInt(), Shader.TileMode.CLAMP)
        w.each((s.pos - floor(s.pos)).toFloat()) { j, x, wide ->
            val it = s.items[s.index(j)]
            if (v != null && v.grid === s && v.absent == it.id) return@each
            // the last bit fades, a sliver of a photo looks like a mistake
            val seen = (wide / (22 * d)).coerceAtMost(1f)
            val r = minOf(28 * d, wide / 2)
            val left = pad + x
            val t = m.thumbs.get(it, tier(it)) ?: m.thumbs.near(it)
            // the words are gone before the photo gets too narrow for them
            val told = ((wide / w.large - .5f) / .4f).coerceIn(0f, 1f)
            drawIntoCanvas { c ->
                val n = c.nativeCanvas
                if (t != null) t.slit(n, left, 0f, wide, high, w.large, r, seen)
                else { fill.color = empty; fill.alpha = (seen * 255).toInt(); n.drawRoundRect(left, 0f, left + wide, high, r, r, fill) }
                if (told > 0f) { shade.alpha = (told * 255).toInt(); n.drawRoundRect(left, 0f, left + wide, high, r, r, shade) }
            }
            if (told > 0f) {
                val (a, b) = words.getOrPut(it.id) {
                    val room = Constraints(maxWidth = (w.large - 32 * d).toInt().coerceAtLeast(1))
                    val town = m.info.place(it.id)?.let(Cities::town)?.ifEmpty { null }
                    ink.measure(town ?: Dates.day(it.day), head.merge(TextStyle(Color.White, 18.sp, lineHeight = 23.sp)), TextOverflow.Ellipsis, false, 1, room) to
                        town?.let { _ -> ink.measure(Dates.day(it.day), TextStyle(Color(0xFFE8E8E8), 13.sp, FontWeight(400), fontFamily = family, lineHeight = 17.sp), TextOverflow.Ellipsis, false, 1, room) }
                }
                val foot = high - 14 * d - (b?.size?.height ?: 0)
                drawText(a, topLeft = Offset(left + 16 * d, foot - a.size.height), alpha = told)
                if (b != null) drawText(b, topLeft = Offset(left + 16 * d, foot), alpha = told)
            }
        }
    }
}

/** An upright photo is sharp enough in the middle size, which is quicker to read; a wide one is cut at the sides, so more of it is needed. */
fun tier(it: Item) = if (!it.video && it.h >= it.w * 1.2f && it.h > 0) Thumbs.M else Thumbs.L
