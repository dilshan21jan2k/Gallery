package com.surge.gallery.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.overscroll
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.util.lerp
import com.surge.gallery.Hands
import com.surge.gallery.image.Corners
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** One step of the pinch: [n] across, the gap and corner in dp, and what headings group by. */
class Level(val n: Int, val gap: Float, val round: Float, val by: Int = NONE, val list: Boolean = false) {
    companion object { const val NONE = 0; const val DAY = 1; const val MONTH = 2; const val YEAR = 3 }
}

class HeadLine(val y: Float, val key: Int, val first: Int, var last: Int)

/** Where everything sits at one step, in pixels. */
class Lay(val size: Int, val w: Float, val round: Float) {
    val x = FloatArray(size)
    val y = FloatArray(size)
    val h = FloatArray(size)
    /** Which corners of a tile are round, as a sum of [TL], [TR], [BR] and [BL]. */
    val round4 = ByteArray(size) { ALL }
    val heads = ArrayList<HeadLine>()
    var height = 0f
    /** The tallest cell. */
    var tall = 0f
    // albums only: the cover's size and the label's place
    var cover = 0f
    var lx = 0f
    var ly = 0f
    var lw = 0f

    /**
     * The tiles from [a] to [z] are one block, [n] across, and only the block has round corners. When the last row isn't
     * full the block still counts as a whole rectangle: its missing corner is on an empty place, so no tile gets it.
     * A block of just one row is only as wide as its tiles, so its last one is round at the end.
     */
    fun block(a: Int, z: Int, n: Int) {
        if (a >= z) return
        round4.fill(0, a, z + 1)
        fun add(i: Int, corner: Byte) { round4[i] = (round4[i] + corner).toByte() }
        if (z - a < n) { add(a, TL); add(a, BL); add(z, TR); add(z, BR); return }
        val foot = z - (z - a) % n
        add(a, TL)
        if (a + n - 1 <= z) add(a + n - 1, TR)
        if (foot + n - 1 == z) add(z, BR)
        add(foot, BL)
    }

    companion object { const val TL: Byte = 1; const val TR: Byte = 2; const val BR: Byte = 4; const val BL: Byte = 8; const val ALL: Byte = 15 }
}

/** Where an opened photo comes from and flies back to. */
interface Nest {
    /** In window coordinates, or null when it isn't on screen. */
    fun bounds(key: Any): Rect?
    fun reveal(key: Any)
    fun corners(key: Any, c: Corners)
}

/**
 * Scrolling and pinching for a grid. Every step is a full layout, and a pinch moves each tile between the two nearest
 * ones while the photo under the fingers stays there.
 */
@Stable
class GridState(val levels: List<Level>, level: Int, private val onLevel: (Int) -> Unit = {}) : Nest {
    var level by mutableIntStateOf(level.coerceIn(levels.indices)); private set
    /** The step a pinch is heading to, or -1. */
    var to by mutableIntStateOf(-1); private set
    var t by mutableFloatStateOf(0f); private set
    var scroll by mutableFloatStateOf(0f)
    var width by mutableFloatStateOf(0f); private set
    var height by mutableFloatStateOf(0f); private set
    /** Changes when the items or their order do. */
    var rev by mutableIntStateOf(0); private set
    /** Something is held or a finger pair is down. */
    var busy by mutableStateOf(false)
    var keys: List<Any> = emptyList(); private set
    var origin = Offset.Zero
    /** Room at the end for bars that lie over the grid. */
    var bottom by mutableFloatStateOf(0f)

    private var build: (Level, Float) -> Lay = { _, _ -> Lay(0, 0f, 0f) }
    private val lays = arrayOfNulls<Lay>(levels.size)
    private var anchor = -1
    private var hold = 0f
    private var settling: Job? = null
    private var goal = -1

    val scroller = ScrollableState { d ->
        val old = scroll
        scroll = (old - d).coerceIn(0f, max())
        Hands.stir()
        old - scroll
    }

    fun lay(l: Int = level): Lay = lays[l] ?: build(levels[l], width).also { lays[l] = it }
    val count get() = keys.size
    private fun mix(a: Float, b: FloatArray?, i: Int) = if (b == null) a else lerp(a, b[i], t)
    private fun other() = if (to >= 0) lay(to) else null
    fun x(i: Int) = mix(lay().x[i], other()?.x, i)
    fun y(i: Int) = mix(lay().y[i], other()?.y, i)
    fun h(i: Int) = mix(lay().h[i], other()?.h, i)
    fun w() = other().let { if (it == null) lay().w else lerp(lay().w, it.w, t) }
    fun round() = other().let { if (it == null) lay().round else lerp(lay().round, it.round, t) }
    /** The corners of one tile; in a pinch each goes from what it was to what it will be. */
    fun corners(i: Int, c: Corners): Corners {
        val a = lay()
        val b = other()
        fun one(k: Byte): Float {
            val r = if (a.round4[i].toInt() and k.toInt() != 0) a.round else 0f
            return if (b == null) r else lerp(r, if (b.round4[i].toInt() and k.toInt() != 0) b.round else 0f, t)
        }
        return c.set(one(Lay.TL), one(Lay.TR), one(Lay.BR), one(Lay.BL))
    }
    override fun corners(key: Any, c: Corners) { val i = keys.indexOf(key); if (i >= 0 && width > 0) corners(i, c) else c.all(0f) }
    fun of(f: (Lay) -> Float) = other().let { if (it == null) f(lay()) else lerp(f(lay()), f(it), t) }
    fun max() = (of { maxOf(0f, it.height + bottom - height) })

    /** New items. What was at the top of the screen stays there, unless the list was at its start. */
    fun set(keys: List<Any>, build: (Level, Float) -> Lay) {
        val top = if (scroll > 8 && count > 0 && width > 0) first() else -1
        val key = this.keys.getOrNull(top)
        val off = if (key != null) scroll - y(top) else 0f
        this.keys = keys
        this.build = build
        lays.fill(null)
        rev++
        if (width > 0) {
            val at = if (key != null) keys.indexOf(key) else -1
            scroll = (if (at >= 0) y(at) + off else scroll).coerceIn(0f, max())
        }
    }

    fun size(w: Float, h: Float) {
        height = h
        if (w != width) {
            val top = if (width > 0 && count > 0 && scroll > 8) first() else -1
            width = w
            lays.fill(null)
            if (top >= 0) scroll = y(top)
        }
        if (width > 0) scroll = scroll.coerceIn(0f, max())
    }

    /** The first cell that reaches below the top edge. */
    fun first(above: Float = 0f): Int {
        var a = 0
        var z = count
        val from = scroll - above - of { it.tall }
        while (a < z) { val m = (a + z) ushr 1; if (y(m) < from) a = m + 1 else z = m }
        while (a < count - 1 && y(a) + h(a) < scroll - above) a++
        return a
    }

    inline fun visible(extra: Float = 0f, f: (Int) -> Unit) {
        if (count == 0 || width <= 0) return
        var i = first(extra)
        while (i < count && y(i) < scroll + height + extra) { f(i); i++ }
    }

    /** Where the pictures begin, from the side of the screen. */
    fun edge(): Float = if (width <= 0) 0f else of { if (it.x.isEmpty()) 0f else it.x[0] }

    fun hit(p: Offset): Int {
        val py = p.y + scroll
        visible { i -> if (p.x >= x(i) && p.x < x(i) + w() && py >= y(i) && py < y(i) + h(i)) return i }
        return -1
    }

    fun nearest(p: Offset): Int {
        val py = p.y + scroll
        var best = -1
        var bd = Float.MAX_VALUE
        visible { i ->
            val dx = maxOf(x(i) - p.x, 0f, p.x - x(i) - w())
            val dy = maxOf(y(i) - py, 0f, py - y(i) - h(i))
            val d = dx * dx + dy * dy
            if (d < bd) { bd = d; best = i }
        }
        return best
    }

    override fun bounds(key: Any): Rect? {
        val i = keys.indexOf(key)
        if (i < 0 || width <= 0) return null
        val top = y(i) - scroll
        if (top + h(i) < 0 || top > height) return null
        return Rect(origin + Offset(x(i), top), androidx.compose.ui.geometry.Size(w(), h(i)))
    }

    /** Scrolls just enough to show this item, for coming back from another photo. */
    override fun reveal(key: Any) {
        val i = keys.indexOf(key)
        if (i < 0 || width <= 0) return
        val top = y(i) - scroll
        if (top < 0 || top + h(i) > height - bottom) scroll = (y(i) + h(i) / 2 - (height - bottom) / 2).coerceIn(0f, max())
    }

    private fun grab(p: Offset) {
        anchor = nearest(p)
        if (anchor >= 0) hold = ((p.y + scroll - y(anchor)) / h(anchor)).coerceIn(0f, 1f)
    }

    private fun follow(py: Float) {
        if (anchor in 0 until count) scroll = y(anchor) + hold * h(anchor) - py
        scroll = scroll.coerceIn(0f, max())
    }

    private fun ratio(j: Int): Float {
        val a = levels[level].n
        val b = levels[j].n
        return (maxOf(a, b) / minOf(a, b).toFloat()).coerceIn(1.35f, 1.8f)
    }

    private fun commit(j: Int) {
        level = j
        to = -1
        t = 0f
        scroll = scroll.coerceIn(0f, max())
        onLevel(j)
    }

    // a pinch, in finger distance
    private var d0 = 1f

    fun pinchStart(p: Offset, d: Float) {
        settling?.cancel()
        settling = null
        d0 = d
        if (to >= 0) d0 = if (to > level) d * exp(t * ln(ratio(to))) else d / exp(t * ln(ratio(to)))
        grab(p)
        busy = true
    }

    /** Returns true when a step was passed. */
    fun pinch(p: Offset, d: Float): Boolean {
        val k = d / d0
        val j = level + if (k < 1) 1 else -1
        if (j !in levels.indices) { to = -1; t = 0f; d0 = d; follow(p.y); return false }
        val f = abs(ln(k)) / ln(ratio(j))
        if (f >= 1f) {
            to = j; t = 1f
            follow(p.y)
            commit(j)
            d0 = d
            grab(p)
            return true
        }
        to = j; t = f
        follow(p.y)
        return false
    }

    fun pinchEnd(scope: CoroutineScope, p: Offset) {
        busy = false
        if (to >= 0) settle(scope, p.y, if (t > .3f) 1f else 0f)
    }

    private fun settle(scope: CoroutineScope, py: Float, end: Float) {
        goal = if (end == 1f) to else level
        settling = scope.launch {
            Animatable(t).animateTo(end, tween(275, easing = Ease)) { t = value; follow(py) }
            commit(goal)
            settling = null
        }
    }

    /** To another step without a pinch, for people who can't do one. */
    fun step(scope: CoroutineScope, j: Int) {
        if (to >= 0 || count == 0 || j == level || j !in levels.indices) return
        val p = Offset(width / 2, height / 3)
        grab(p)
        if (scroll < 8) anchor = -1
        to = j
        settle(scope, p.y, 1f)
    }

    suspend fun toTop() { scroller.animateScrollBy(scroll, tween(460, easing = Ease)) }

    companion object { val Ease = CubicBezierEasing(.2f, 0f, 0f, 1f) }
}

interface GridTouch {
    fun tap(i: Int, p: Offset)
    /** A long press; true starts a drag. */
    fun hold(i: Int, p: Offset): Boolean
    fun drag(p: Offset)
    /** [taken]: not let go, but ended by Android; nothing is put together then. */
    fun drop(moved: Boolean, taken: Boolean = false)
    /** A tap where there is no picture: a date, or nothing at all. */
    fun beside(p: Offset) = Unit
}

/** The next event, or null once the finger has rested for [wait] milliseconds since [down]. */
suspend fun AwaitPointerEventScope.orHold(down: PointerInputChange, wait: Long, pass: PointerEventPass = PointerEventPass.Main): PointerEvent? {
    fun since() = android.os.SystemClock.uptimeMillis() - down.uptimeMillis
    withTimeoutOrNull((wait - since()).coerceIn(1, wait)) { awaitPointerEvent(pass) }?.let { return it }
    // later than planned: the phone was busy, and the finger may have moved or lifted long ago. That news comes first
    return if (since() > wait + 40) withTimeoutOrNull(60) { awaitPointerEvent(pass) } else null
}

/** Android took the finger away for itself, for a swipe back from the edge or the notifications. The touch ends like one that lifts, but nobody tapped. */
fun PointerEvent.taken() = changes.any { it.taken() }
fun PointerInputChange.taken() = !pressed && previousPressed && isConsumed

/** Scroll, tap, hold and drag, and pinch, on one surface. */
fun Modifier.gridTouch(s: GridState, over: OverscrollEffect?, touch: GridTouch): Modifier = composed {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    this
        .onGloballyPositioned { s.origin = it.positionInRoot() }
        .onSizeChanged { s.size(it.width.toFloat(), it.height.toFloat()) }
        .pointerInput(s, touch) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val start = down.position
                val rolling = s.scroller.isScrollInProgress
                // 0 undecided, 1 scrolling, 2 pinching, 3 dragging, 4 waiting for the last finger to lift
                var mode = if (rolling) 1 else 0
                var last = start
                var moved = false
                var taken = false
                var auto: Job? = null
                val wait = 380L
                try {
                    while (true) {
                        val e = if (mode == 0) orHold(down, wait, PointerEventPass.Initial) else awaitPointerEvent(PointerEventPass.Initial)
                        if (e == null) {
                            val i = s.hit(start)
                            if (i >= 0 && s.to < 0 && touch.hold(i, start)) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                mode = 3
                                s.busy = true
                                // near an edge the grid scrolls by itself
                                auto = scope.launch {
                                    while (true) {
                                        withFrameNanos { }
                                        val edge = 64.dpx(density)
                                        val v = when {
                                            last.y < edge -> last.y - edge
                                            last.y > s.height - s.bottom - edge -> last.y - (s.height - s.bottom - edge)
                                            else -> 0f
                                        }
                                        if (moved && v != 0f) {
                                            val old = s.scroll
                                            s.scroll = (old + v.coerceIn(-edge, edge) / 5).coerceIn(0f, s.max())
                                            if (s.scroll != old) touch.drag(last)
                                        }
                                    }
                                }
                            } else mode = 1
                            continue
                        }
                        val on = e.changes.filter { it.pressed }
                        if (on.isEmpty()) {
                            // when the phone was too busy to notice in time, a long press still counts as one
                            taken = e.taken()
                            if (mode == 0 && !taken) s.hit(start).let {
                                if (it < 0) touch.beside(start)
                                else if ((e.changes.firstOrNull()?.uptimeMillis ?: 0) - down.uptimeMillis < wait) touch.tap(it, start)
                                else if (touch.hold(it, start)) touch.drop(false)
                            }
                            if (mode >= 2) e.changes.forEach { it.consume() }
                            break
                        }
                        if (on.size > 1 && mode < 2) {
                            mode = 2
                            s.pinchStart((on[0].position + on[1].position) / 2f, (on[0].position - on[1].position).getDistance().coerceAtLeast(1f))
                        } else if (mode == 2) {
                            if (on.size < 2) { s.pinchEnd(scope, last); mode = 4 }
                            else {
                                last = (on[0].position + on[1].position) / 2f
                                if (s.pinch(last, (on[0].position - on[1].position).getDistance().coerceAtLeast(1f)))
                                    haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            }
                        } else if (mode == 3) {
                            last = on[0].position
                            if (!moved && (last - start).getDistance() > viewConfiguration.touchSlop) moved = true
                            if (moved) touch.drag(last)
                        } else if (mode == 0 && (on[0].position - start).getDistance() > viewConfiguration.touchSlop) mode = 1
                        if (mode >= 2) e.changes.forEach { it.consume() }
                    }
                } finally {
                    auto?.cancel()
                    if (mode == 2) s.pinchEnd(scope, last)
                    if (mode == 3) touch.drop(moved, taken)
                    s.busy = false
                }
            }
        }
        .scrollable(s.scroller, Orientation.Vertical, overscrollEffect = over)
        .overscroll(over)
}

fun Int.dpx(density: Float) = this * density
