package com.surge.gallery.ui

import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.AndroidExternalSurface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.indication
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.graphics.lerp as mix
import com.surge.gallery.Hands
import com.surge.gallery.Model
import com.surge.gallery.data.Item
import com.surge.gallery.image.Cities
import com.surge.gallery.image.Corners
import com.surge.gallery.image.Pics
import com.surge.gallery.image.Play
import com.surge.gallery.image.Thumb
import com.surge.gallery.image.Thumbs
import com.surge.gallery.image.print
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** The full-screen viewer over a list that may change while it is open. */
@Stable
class ViewerState(
    val m: Model, private val source: () -> List<Item>, start: Long, val grid: Nest?,
    /** Opened while choosing in a grid: every photo can be picked or left out here as well. */
    val sel: Selection? = null
) {
    val items by derivedStateOf(source)
    var id by mutableLongStateOf(start)
    /** Which photo is in the middle, with fractions while swiping. */
    var pos by mutableFloatStateOf(items.indexOfFirst { it.id == start }.coerceAtLeast(0).toFloat())
    /** Where the filmstrip is while it moves by itself; the big photo then changes with it. */
    var film by mutableStateOf<Float?>(null)
    /** Nothing moves. Heavy work waits for this, so that it can't disturb a swipe. */
    var still by mutableStateOf(true)
    /** 0 is in the grid, 1 on the whole screen. It starts a little on its way, so that the first picture after the tap shows something already. */
    val open = Animatable(.08f)
    var chrome by mutableStateOf(true)
    /** The grid leaves this photo out while it flies. */
    var flying by mutableStateOf<Long?>(start)
    var zoom by mutableFloatStateOf(1f)
    var tx by mutableFloatStateOf(0f)
    var ty by mutableFloatStateOf(0f)
    /** Dragging the photo away. Two fingers can turn it at the same time, by [turn] degrees, and make it [grow] or shrink. */
    var away by mutableStateOf(Offset.Zero)
    var turn by mutableFloatStateOf(0f)
    var grow by mutableFloatStateOf(1f)
    /** How far the grid shows through because of a second finger. With one finger it does so the farther the photo is dragged. */
    var free by mutableFloatStateOf(0f)
    /** What a video showed when it was dragged away. */
    var frame by mutableStateOf<Thumb?>(null)
    /** How far the window with the details is up: 0 is gone, 1 is half the screen. */
    var info by mutableFloatStateOf(0f)
    /** Where [info] should go; changing it moves the window. */
    var ask by mutableStateOf<Boolean?>(null)
    var edit by mutableStateOf(false)
    /** Looking for a town while editing. */
    var closing by mutableStateOf(false)
    var play by mutableStateOf<Play?>(null)
    /** Goes on to the next photo by itself. */
    var show by mutableStateOf(false)
    var size by mutableStateOf(Size.Zero)
    /** The photo has the extra brightness of Ultra HDR. */
    var hdr by mutableStateOf(false)
    /** Without that brightness for a moment, to compare. */
    var flat by mutableStateOf(false)
    /** The sound was turned on or off for a video; it stays like that for the next ones. */
    var loud by mutableStateOf<Boolean?>(null)
    /** The names at the faces are on, also in the photos next to this one. */
    var names by mutableStateOf(false)
    /** The faces in the open photo and in the ones beside it. */
    val faces = androidx.compose.runtime.mutableStateMapOf<Long, List<com.surge.gallery.image.Seen>>()
    /** The photo that the bars, the names and the details belong to. It follows [id] once a turn has come to its end: setting them up anew in the middle of it would make it stutter. */
    var shown by mutableLongStateOf(start)
    /** This video doesn't start by itself (any more). */
    var mute by mutableStateOf<Long?>(null)
    /** Opened by another app: what to do after closing, which is going back there. */
    var after: (() -> Unit)? = null
    private var hint = 0
    /** Usually the same place as last time, so the list isn't searched for every frame. */
    val index: Int get() = if (items.getOrNull(hint)?.id == id) hint else items.indexOfFirst { it.id == id }.also { hint = it }
    val item get() = items.getOrNull(index)
    /** What [shown] is; when that is gone, the photo that took its place. */
    val told by derivedStateOf { item?.takeIf { it.id == shown } ?: items.firstOrNull { it.id == shown } ?: item }
    /** It and the ones beside it, with their places in the list. What lies over them is set up while nothing moves, and then only glides along. */
    val near by derivedStateOf { val i = told?.let { t -> index.takeIf { items.getOrNull(it)?.id == t.id } ?: items.indexOfFirst { it.id == t.id } } ?: -1; if (i < 0) emptyList() else (i - 1..i + 1).mapNotNull { n -> items.getOrNull(n)?.let { n to it } } }
    val who: Pair<Long, List<com.surge.gallery.image.Seen>>? get() = faces[shown]?.let { shown to it }
    val wide get() = size.width > size.height
    /** Not dragged anywhere. A photo that came back from the left is at -0, which isn't the same as [Offset.Zero]; the tools then never showed up again. */
    val placed get() = away.x == 0f && away.y == 0f && turn == 0f && grow == 1f
    /** The photo that isn't in the grid at the moment, because it flies or is dragged around above it. */
    val absent by derivedStateOf { flying ?: if (placed) null else id }
    /** The header and footer are there, or would be if nothing moved. They come and go at once, in the same moment as the black around the photo. */
    val tools get() = chrome && !show
    /** How far the header and the footer have come up. */
    val upper = Animatable(0f)
    val lower = Animatable(0f)
    /** The finger that is on the photo itself, and not on a button or anything else that lies over it. */
    var hand: Any? = null
    /** Nothing of what lies behind the photo can be seen. */
    val covers by derivedStateOf { open.value == 1f && !closing && placed }
    fun close() { closing = true }
    /** One step back: out of editing, then the details away, then the photo. */
    fun back() { if (edit) edit = false else if (info > 0f) ask = false else close() }
    fun stop() { play?.release(); play = null }
}

/** The colors of an open photo: [bar] is the header, the footer and all that is around the photo, so that nothing shows where one ends, and [ink] is written on it. */
class Tone(val bar: Color, val ink: Color, val soft: Color, val chip: Color) {
    companion object { val Night = Tone(Color(0xFF1B1B1F), Color.White, Color(0xFFDDDDDD), Color(0x33FFFFFF)) }
}
val LocalTone = androidx.compose.runtime.staticCompositionLocalOf { Tone.Night }

/**
 * From [a] to [b] in [ms], going on from the finger's [speed] (a second) and coming softly to rest. A spring would need longer for its last bit
 * than for all the rest, and never the same time as the photo that opens.
 */
suspend fun glide(a: Float, b: Float, speed: Float, ms: Int, put: (Float) -> Unit) {
    val way = b - a
    if (abs(way) < .0005f) return put(b)
    // what is nearly there already doesn't take as long
    var time = ms * kotlin.math.sqrt(abs(way).coerceIn(.25f, 1f))
    val steep = speed * time / 1000 / way
    // steeper than 3 would swing past the end, so a quick finger gets there sooner instead
    if (steep > 3f) time = (time * 3 / steep).coerceAtLeast(130f)
    val s = steep.coerceIn(2.2f, 3f)
    animate(0f, 1f, animationSpec = tween(time.roundToInt(), easing = androidx.compose.animation.core.LinearEasing)) { t, _ -> put(a + way * (s * t * (1 - t) * (1 - t) + t * t * (3 - 2 * t))) }
}


/**
 * A pull upwards brings up the details wherever it begins, also on the header, the footer or a button over the photo, which would keep the finger for themselves:
 * many a pull begins down there, most of all on a video with its controls. One on the photo itself is none of its business.
 */
private fun Modifier.pull(v: ViewerState, begin: () -> Unit, end: (Boolean, Float) -> Unit) = pointerInput(v) {
    awaitEachGesture {
        v.hand = null
        val down = awaitFirstDown(false, PointerEventPass.Initial)
        if (v.sel != null || v.edit || v.closing || v.info > 0f || !v.tools || v.open.value < 1f || v.zoom > 1.01f) return@awaitEachGesture
        val fly = Finger(down)
        var on = false
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            val c = e.changes.firstOrNull { it.id == down.id } ?: break
            if (!on && (e.changes.size > 1 || v.hand == down.id)) break
            fly.add(c)
            val way = c.position - down.position
            if (!on && way.getDistance() > viewConfiguration.touchSlop) {
                if (way.y > 0 || abs(way.y) < abs(way.x) * 1.2f) break
                on = true
                begin()
            }
            if (c.taken()) { if (on) end(false, 0f); break }
            if (on) {
                c.consume()
                v.still = false
                v.info = ((-way.y - viewConfiguration.touchSlop) / (v.size.height / 2)).coerceIn(0f, 1f)
            }
            if (!c.pressed) { if (on) { val y = fly.speed().y; end(if (abs(y) > 380 * density) y < 0 else v.info > .4f, y) }; break }
        }
    }
}

/** How long a photo needs from the grid to the whole screen and back. The window with the details takes the same time. */
const val COME = 250
const val LEAVE = 220

private fun lerp(a: Rect, b: Rect, t: Float) = Rect(lerp(a.left, b.left, t), lerp(a.top, b.top, t), lerp(a.right, b.right, t), lerp(a.bottom, b.bottom, t))

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
fun Viewer(m: Model, v: ViewerState) {
    val scope = rememberCoroutineScope()
    val pics = remember(v) { Pics(m.vault, scope, m.views) }
    val den = LocalDensity.current
    val d = den.density
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val gap = 16 * d
    val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG) }
    val shape = remember { android.graphics.Path() }
    var tick by remember { mutableIntStateOf(0) }
    var anim by remember { mutableStateOf<Job?>(null) }
    var slide by remember { mutableStateOf<Job?>(null) }
    var freeing by remember { mutableStateOf<Job?>(null) }
    val bar = WindowInsets.statusBarsIgnoringVisibility
    val keys = WindowInsets.ime
    val items = v.items

    fun aspect(it: Item) = pics.map[it.id]?.aspect ?: m.thumbs.peek(it, Thumbs.M)?.bmp?.run { width / height.toFloat() } ?: it.aspect
    fun into(a: Float, box: Rect): Rect {
        val w = minOf(box.width, box.height * a)
        val h = w / a
        return Rect(Offset(box.center.x - w / 2, box.center.y - h / 2), Size(w, h))
    }
    /** Fills all of [box]; what is too much is cut at the sides, or more at the bottom than at the top, as heads are further up. Of a very wide photo at least a part as wide as [least] stays, and it may leave some of the box empty. */
    fun over(a: Float, box: Rect, least: Float = .4f): Rect {
        val w = maxOf(box.width, box.height * a).coerceAtMost(box.width / least)
        val h = w / a
        return Rect(Offset(box.center.x - w / 2, if (h > box.height) box.top - (h - box.height) * .4f else box.center.y - h / 2), Size(w, h))
    }
    /** The photo on the whole screen. While the details come up it moves to the top and fills everything there is above them, right up to the edges of the display. */
    fun fit(it: Item, t: Float = v.info): Rect {
        val a = aspect(it)
        val full = into(a, Rect(Offset.Zero, v.size))
        if (t <= 0f) return full
        // the window lies over it, so there is a photo behind its round corners as well
        val round = 28 * d
        val part = if (v.wide) Rect(0f, 0f, v.size.width / 2 + round, v.size.height)
        else Rect(0f, 0f, v.size.width, (v.size.height / 2 - keys.getBottom(den)).coerceAtLeast(bar.getTop(den) + 60 * d) + round)
        return lerp(full, over(a, part), t)
    }

    /** How far it is from filling the screen (0) to hanging loose above the grid (1). */
    fun loose() = maxOf(v.free, (v.away.getDistance() / d / 170).coerceIn(0f, 1f))

    /** Where the photo is, not counting that it may be turned, which is around the middle of this. */
    fun whole(it: Item): Rect {
        val f = fit(it)
        val k = v.zoom * v.grow
        val c = f.center + Offset(v.tx + v.away.x, v.ty + v.away.y)
        return Rect(c.x - f.width * k / 2, c.y - f.height * k / 2, c.x + f.width * k / 2, c.y + f.height * k / 2)
    }

    /** Where a photo is that lies [off] beside the middle. */
    fun spot(it: Item, off: Float) = (if (it.id == v.id) whole(it) else fit(it)).translate(off, 0f)

    // the list changed: stay on this photo, or on the one that took its place
    LaunchedEffect(items) {
        if (items.isEmpty()) { v.flying = null; m.viewer = null; return@LaunchedEffect }
        val at = v.index
        if (at >= 0) { if (at != v.pos.roundToInt() && anim?.isActive != true && v.film == null) v.pos = at.toFloat() }
        else {
            v.stop(); v.zoom = 1f; v.tx = 0f; v.ty = 0f; pics.leave(); v.edit = false
            val n = v.pos.roundToInt().coerceIn(items.indices)
            v.pos = n.toFloat(); v.id = items[n].id
        }
    }
    // the open photo at once, its neighbors only when nothing moves
    LaunchedEffect(v, items, v.size) { var was = -1; snapshotFlow { v.id }.collectLatest {
        val i = v.index
        // the one that comes next in the direction somebody swipes
        val on = if (was > i) -1 else 1
        was = i
        if (i < 0 || v.size == Size.Zero) return@collectLatest
        val near = listOf(i, i + on, i - on, i + 2 * on, i - 2 * on, i + 3 * on, i - 3 * on).mapNotNull { items.getOrNull(it) }
        if (v.film != null) m.thumbs.want(items[i], Thumbs.M)
        else {
            near.asReversed().forEach { m.thumbs.want(it, Thumbs.M) }
            pics.keep(near, v.size.width.toInt(), v.size.height.toInt(), 2)
        }
        // nor while the photo still flies in from the grid
        snapshotFlow { v.still && v.open.value == 1f }.first { it }
        near.asReversed().forEach { m.thumbs.want(it, Thumbs.M) }
        pics.keep(near, v.size.width.toInt(), v.size.height.toInt())
    } }
    // everything over the photo follows once the turn is over, which is when the last few pixels of it are left
    LaunchedEffect(v) {
        snapshotFlow { Triple(v.id, v.film != null, v.still || abs(v.pos - v.index) < .002f) }.collectLatest { (id, rolls, rests) ->
            if (rolls) delay(160) else if (!rests) return@collectLatest
            // a finger that is there again already wants to go on: then this can wait as well
            else while (Hands.held && !v.closing) delay(16)
            v.shown = id
        }
    }
    LaunchedEffect(Unit) {
        val it = v.item ?: return@LaunchedEffect
        // any small picture will do to start with; the sharp one comes in on the way
        if (m.thumbs.near(it) == null) withTimeoutOrNull(60) { suspendCancellableCoroutine { c -> m.thumbs.await(it, Thumbs.M) { if (c.isActive) c.resume(Unit) } } }
        v.open.animateTo(1f, tween(COME, easing = Quick))
        v.flying = null
    }
    LaunchedEffect(v.closing) {
        if (!v.closing) return@LaunchedEffect
        anim?.cancel()
        v.show = false
        v.stop()
        pics.flat()
        v.grid?.reveal(v.id)
        v.flying = v.id
        v.open.animateTo(0f, tween(LEAVE, easing = Quick))
        v.flying = null
        m.viewer = null
        v.after?.invoke()
    }
    // once the photo stands still its full size gets ready, before anyone zooms
    LaunchedEffect(v) {
        snapshotFlow { if (v.still && v.flying == null) v.item?.let { it to pics.map[it.id] } else null }.collectLatest { p -> if (p?.second != null) pics.ready(p.first, 500) }
    }
    // the screen needs a moment to change to the extra brightness and back, so that happens as seldom as possible, and never while somebody goes from photo to photo
    LaunchedEffect(v) {
        snapshotFlow { if (v.still && v.flying == null) (pics.map[v.id]?.hdr ?: if (v.item?.video == true) false else null)?.let { it && m.prefs.hdr && !v.flat } else null }.collectLatest { on ->
            if (on == null || on == v.hdr) return@collectLatest
            delay(if (on) 450 else if (v.flat) 0 else 9_000)
            // the whole window is set up anew for it, which nobody sees as long as nothing moves
            if (!v.flat) while (Hands.busy) delay(50)
            v.hdr = on
        }
    }
    // who is in it, unless it may only be seen behind a lock
    LaunchedEffect(v) {
        snapshotFlow { v.near to m.people.crowd }.collectLatest { (near, _) ->
            // the open one first, then the ones beside it
            for ((_, it) in near.sortedBy { (_, it) -> it.id != v.shown }) {
                val l = if (it.id == 0L || it.vault != null || it.video || it.dir in m.prefs.locked || it.dir in m.prefs.tucked) emptyList() else m.people.faces(it.id).filter { f -> !f.off }
                if (v.faces[it.id]?.let { o -> o.size == l.size && o.indices.all { i -> o[i].who == l[i].who && o[i].spot == l[i].spot } } != true) v.faces[it.id] = l
            }
            if (v.faces.size > 40) v.faces.keys.retainAll(near.mapTo(HashSet()) { it.second.id })
        }
    }
    DisposableEffect(v) { onDispose { pics.release(); v.stop() } }
    // moving pictures ask for the next frame themselves
    val callback = remember {
        object : Drawable.Callback {
            private val h = Handler(Looper.getMainLooper())
            override fun invalidateDrawable(who: Drawable) { tick++ }
            override fun scheduleDrawable(who: Drawable, what: Runnable, at: Long) { h.postAtTime(what, who, at) }
            override fun unscheduleDrawable(who: Drawable, what: Runnable) { h.removeCallbacks(what, who) }
        }
    }

    fun clampPan(it: Item) {
        val f = fit(it, 0f)
        val mx = ((f.width * v.zoom - v.size.width) / 2).coerceAtLeast(0f)
        val my = ((f.height * v.zoom - v.size.height) / 2).coerceAtLeast(0f)
        v.tx = v.tx.coerceIn(-mx, mx)
        v.ty = v.ty.coerceIn(-my, my)
    }

    fun sharpen() {
        val it = v.item ?: return
        if (v.zoom <= 1.05f || it.video || v.info > 0f) return pics.flat()
        val r = whole(it)
        val see = RectF(
            ((0 - r.left) / r.width).coerceIn(0f, 1f), ((0 - r.top) / r.height).coerceIn(0f, 1f),
            ((v.size.width - r.left) / r.width).coerceIn(0f, 1f), ((v.size.height - r.top) / r.height).coerceIn(0f, 1f)
        )
        pics.sharpen(it, see, (see.width() * r.width).toInt())
    }

    /** Animates to this zoom and place, inside the edges. */
    fun rest(z: Float, x: Float, y: Float) {
        val it = v.item ?: return
        val z0 = v.zoom; val x0 = v.tx; val y0 = v.ty
        v.zoom = z; v.tx = x; v.ty = y
        clampPan(it)
        val x1 = v.tx; val y1 = v.ty
        // already load what will be on screen at the end
        sharpen()
        v.zoom = z0; v.tx = x0; v.ty = y0
        anim?.cancel()
        anim = scope.launch {
            animate(0f, 1f, animationSpec = tween(255, easing = GridState.Ease)) { t, _ -> v.zoom = lerp(z0, z, t); v.tx = lerp(x0, x1, t); v.ty = lerp(y0, y1, t) }
            sharpen()
        }
    }

    /** Moves to this photo. [speed] is the finger's, in pixels a second. */
    fun go(n: Int, speed: Float = 0f, soft: Float = 380f) {
        // read here, not from the composition: finger handlers live longer than one of those
        val list = v.items.ifEmpty { return }
        val to = n.coerceIn(list.indices)
        if (list[to].id != v.id) { v.stop(); v.frame = null; v.zoom = 1f; v.tx = 0f; v.ty = 0f; pics.leave() }
        v.id = list[to].id
        v.still = false
        anim?.cancel()
        anim = scope.launch {
            val page = (v.size.width + gap).coerceAtLeast(1f)
            // never faster than what still ends without swinging past the photo
            val most = abs(to - v.pos) * kotlin.math.sqrt(soft)
            // down to half a pixel: the usual end of a spring would jump the last ten
            animate(v.pos, to.toFloat(), (-speed / page).coerceIn(-most, most), spring(stiffness = soft, visibilityThreshold = .5f / page)) { p, _ -> v.pos = p }
            v.still = true
        }
    }

    /** The photo goes back to where it was dragged away from. */
    fun home() {
        if (v.placed) return
        val a = v.away; val r = v.turn; val g = v.grow; val f = v.free
        anim?.cancel()
        freeing?.cancel()
        fun put(t: Float) { v.away = if (t == 0f) Offset.Zero else a * t; v.turn = r * t; v.grow = 1 + (g - 1) * t; v.free = f * t }
        anim = scope.launch { animate(1f, 0f, animationSpec = tween(240, easing = GridState.Ease)) { t, _ -> put(t) }; put(0f) }
    }

    /** The photo is about to leave its place: the grid behind it shows where it came from. */
    fun loosen() {
        if (v.frame != null) return
        v.grid?.reveal(v.id)
        // a video lies on a layer of its own that can't be turned, so a picture of what it shows right now is dragged instead
        val p = v.play ?: return
        val it = v.item ?: return
        val f = fit(it, 0f)
        if (p.shown) p.still(f.width.toInt(), f.height.toInt()) { b ->
            if (v.play === p && !v.placed && v.frame == null) { v.frame = b?.let { x -> Thumb(x, Thumbs.L, it.modified) } ?: m.thumbs.near(it); p.hold(true) }
        }
    }

    /** It goes wherever the fingers take it: their middle moved from [c0] to [c], they are [k] times as far apart, and turned by [a] degrees. */
    fun carry(it: Item, c0: Offset, c: Offset, k: Float, a: Float) {
        val mid = whole(it).center
        val g = (v.grow * k).coerceIn(.18f, 5f)
        val o = (mid - c0) * (g / v.grow)
        val r = Math.toRadians(a.toDouble())
        val cos = kotlin.math.cos(r).toFloat(); val sin = kotlin.math.sin(r).toFloat()
        v.away += c + Offset(o.x * cos - o.y * sin, o.x * sin + o.y * cos) - mid
        v.grow = g
        v.turn += a
    }

    /** The last bit of a turn, while the finger does something else already. */
    fun settle() { if (v.pos != v.index.toFloat()) slide = scope.launch { animate(v.pos, v.index.toFloat(), animationSpec = tween(120)) { p, _ -> v.pos = p } } }
    fun arrive() { v.still = true; settle() }

    /** Moves the window with the details up or away, together with the photo. */
    fun lift(up: Boolean, speed: Float = 0f) {
        if (up) v.show = false else v.edit = false
        v.still = false
        anim?.cancel()
        slide?.cancel()
        anim = scope.launch {
            val half = (v.size.height / 2).coerceAtLeast(1f)
            val to = if (up) 1f else 0f
            // turning pages may have been interrupted
            if (v.pos != v.index.toFloat()) launch { animate(v.pos, v.index.toFloat(), animationSpec = tween(225)) { p, _ -> v.pos = p } }
            if (v.zoom != 1f || v.tx != 0f || v.ty != 0f) launch {
                val z = v.zoom; val x = v.tx; val y = v.ty
                animate(1f, 0f, animationSpec = tween(225)) { t, _ -> v.zoom = 1 + (z - 1) * t; v.tx = x * t; v.ty = y * t }
            }
            glide(v.info, to, -speed / half, if (up) COME else LEAVE) { v.info = it.coerceIn(0f, 1f) }
            v.still = true
        }
    }
    LaunchedEffect(v.ask) { v.ask?.let { lift(it); v.ask = null } }
    // back at its place a video goes on
    LaunchedEffect(v) { snapshotFlow { v.placed }.collect { if (it && v.frame != null && !v.closing) { v.frame = null; v.play?.hold(false) } } }
    val quick by rememberUpdatedState(::lift)

    fun start(clip: Boolean, auto: Boolean = false) {
        val it = v.item ?: return
        v.stop()
        if (!clip && m.prefs.otherPlayer && it.vault == null && it.id != 0L) return elsewhere(m, ctx, it)
        v.play = Play(ctx, it, m.vault, if (clip) pics.clips[it.id] ?: return else null, if (clip) auto else !(v.loud ?: !m.prefs.muted)) { msg -> v.mute = it.id; v.stop(); m.say(msg) }
    }
    // a video starts as soon as it stands still
    val selfs = { it: Item -> it.video && m.prefs.autoPlay && !m.prefs.otherPlayer && it.id != v.mute }
    LaunchedEffect(v) {
        snapshotFlow { if (v.still && v.film == null && v.flying == null && v.open.value > .99f && !v.show && !v.closing && v.item?.let(selfs) == true) v.id else null }.collectLatest { id ->
            if (id == null || v.play != null) return@collectLatest
            // getting the player ready takes a moment, and a finger that is there again already would have to wait for it
            while (Hands.held) delay(16)
            start(false, true)
        }
    }
    LaunchedEffect(v) {
        snapshotFlow { if (m.prefs.playMotion && v.still && v.flying == null && v.info == 0f && !v.show && pics.clips[v.id] != null) v.id else null }.collectLatest { id -> if (id != null) { delay(120); start(true, true) } }
    }
    LaunchedEffect(v.show) {
        while (v.show) {
            snapshotFlow { v.still && v.flying == null }.first { it }
            delay(3400)
            val n = v.index + 1
            if (n <= v.items.lastIndex) go(n, soft = 60f) else { v.pos = 0f; go(0) }
        }
    }

    val day = !dark(m.prefs.theme)
    val tone = if (day) scheme.run { remember(surfaceContainer, onSurface, onSurfaceVariant) { Tone(surfaceContainer, onSurface, onSurfaceVariant, onSurface.copy(alpha = .09f)) } } else Tone.Night

    androidx.compose.runtime.CompositionLocalProvider(LocalTone provides tone) { Box(Modifier.fillMaxSize().onSizeChanged { v.size = Size(it.width.toFloat(), it.height.toFloat()) }.pull(v, { anim?.cancel(); v.show = false; settle() }) { up, speed -> quick(up, speed) }) {
        Canvas(Modifier.fillMaxSize().preferredFrameRate(FrameRateCategory.High).semantics { contentDescription = "Photo" }) {
            tick; m.thumbs.tick
            val o = v.open.value
            val loose = loose()
            val dim = 1 - loose
            /** The photo hangs loose: it may be turned, and its corners are round. */
            fun tilt(r: Rect, k: android.graphics.Canvas, t: Float = 1f) { if (v.turn != 0f) k.rotate(v.turn * t, r.center.x, r.center.y) }
            val round = 22 * d * loose
            // all around the photo is one with the header and the footer; without them there is nothing but the photo, and black, also behind what is see-through
            drawRect(if (v.tools) tone.bar else mix(Color.Black, tone.bar, (v.info * 6).coerceIn(0f, 1f)), alpha = o * dim)
            if (v.size == Size.Zero || items.isEmpty()) return@Canvas
            drawIntoCanvas { cv ->
                val k = cv.nativeCanvas
                val cur = v.item ?: return@drawIntoCanvas
                if (k.isHardwareAccelerated) pics.limit = minOf(k.maximumBitmapWidth, k.maximumBitmapHeight)
                if (o < 1f) {
                    // on its way between the grid and the screen
                    val cell = v.grid?.bounds(cur.id)
                    val t = v.frame ?: pics.map[cur.id]?.flight ?: m.thumbs.near(cur, Thumbs.S) ?: m.thumbs.near(cur) ?: return@drawIntoCanvas
                    val r = if (cell == null) whole(cur) else lerp(cell, whole(cur), o)
                    val edge = Corners()
                    if (cell != null) { v.grid.corners(cur.id, edge); edge.toward(round, o) } else edge.all(round)
                    k.save()
                    tilt(r, k, if (cell == null) 1f else o)
                    t.draw(k, r.left, r.top, r.width, r.height, edge, if (cell == null) o else 1f)
                    k.restore()
                    return@drawIntoCanvas
                }
                for (i in kotlin.math.floor(v.pos).toInt()..kotlin.math.ceil(v.pos).toInt()) {
                    val it = items.getOrNull(i) ?: continue
                    val off = (i - v.pos) * (v.size.width + gap)
                    val r = spot(it, off)
                    val box = RectF(r.left, r.top, r.right, r.bottom)
                    // one that fills its place reaches beyond the sides, but not into the photo beside it
                    val cut = v.info > 0f && r.width > v.size.width
                    if (cut) { k.save(); k.clipRect(off, 0f, off + v.size.width, v.size.height) }
                    val hangs = it.id == v.id && !v.placed
                    if (hangs) {
                        k.save()
                        tilt(r, k)
                        if (v.frame == null) { shape.rewind(); shape.addRoundRect(box, round, round, android.graphics.Path.Direction.CW); k.clipPath(shape) }
                    }
                    val p = pics.map[it.id]
                    if (hangs && v.frame != null) v.frame?.draw(k, r.left, r.top, r.width, r.height, round)
                    else if (p?.moving != null) {
                        p.moving.callback = callback
                        p.moving.setBounds(0, 0, p.w, p.h)
                        k.save(); k.translate(box.left, box.top); k.scale(box.width() / p.w, box.height() / p.h)
                        p.moving.draw(k)
                        k.restore()
                    } else if (p?.bmp != null) {
                        // a sharp piece takes the place of what is under it, or half of it would shine through what is see-through
                        val s = pics.patch?.takeIf { s -> p.clear && s.id == it.id && v.zoom > 1.05f }
                        if (s != null) { k.save(); k.clipOutRect(box.left + s.at.left * box.width(), box.top + s.at.top * box.height(), box.left + s.at.right * box.width(), box.top + s.at.bottom * box.height()) }
                        k.drawBitmap(pics.best(it.id, r.width) ?: p.bmp, null, box, paint)
                        if (s != null) k.restore()
                    }
                    else (m.thumbs.near(it, Thumbs.S) ?: m.thumbs.near(it))?.draw(k, r.left, r.top, r.width, r.height, 0f)
                    val s = pics.patch
                    if (s != null && s.id == it.id && v.zoom > 1.05f) s.draw(k, box, paint)
                    if (hangs) k.restore()
                    if (cut) k.restore()
                }
            }
        }

        val cur = v.told
        val play = v.play
        if (play != null && cur != null && play.item.id == cur.id) {
            val f = fit(cur, 0f)
            val at = v.items.indexOfFirst { it.id == cur.id }
            val spot = Modifier.offset { IntOffset(f.left.toInt(), f.top.toInt()) }.size((f.width / d).dp, (f.height / d).dp).graphicsLayer {
                val r = whole(cur)
                scaleX = r.width / f.width; scaleY = scaleX
                translationX = r.center.x - f.center.x
                translationY = r.center.y - f.center.y
            }
            // above the details it fills its place and reaches beyond the sides, but not into the photo beside it
            key(play) { Box(Modifier.fillMaxSize().graphicsLayer { translationX = if (v.frame != null) v.size.width * 4 else (at - v.pos) * (v.size.width + gap); clip = v.info > 0f }) {
                AndroidExternalSurface(spot) {
                    onSurface { surface, _, _ ->
                        play.show(surface)
                        surface.onDestroyed { play.hide(surface) }
                    }
                }
                if (!play.shown) Canvas(spot) {
                    m.thumbs.tick
                    drawIntoCanvas { c -> (m.thumbs.near(cur, Thumbs.S) ?: m.thumbs.near(cur))?.draw(c.nativeCanvas, 0f, 0f, size.width, size.height, 0f) }
                }
            } }
        }
        // It lies above the photo and the video, and is the only thing there that fingers find. A video plays on a layer of its own that would find them, too, and that
        // one steps aside while the video is dragged: a second finger then came in by another way than the first, and the two never got here together.
        Box(Modifier.fillMaxSize().pointerInput(v) {
            var lastTap = 0L
            var lastAt = Offset.Zero
            // whether the tools were there before the last tap, and before somebody zoomed
            var had = false
            var before = false
            awaitEachGesture {
                val down = awaitFirstDown()
                v.hand = down.id
                if (v.closing || v.edit || v.open.value < .9f) return@awaitEachGesture
                val turning = anim?.isActive == true && v.zoom == 1f && v.pos != kotlin.math.round(v.pos)
                // the last bit of a turn takes a while, and somebody who touches the photo by then doesn't want to hold on to it
                val sliding = turning && abs(v.pos - v.index) > .04f
                val nearly = turning && !sliding
                val lifting = anim?.isActive == true && v.info > 0f && v.info < 1f
                if (!nearly) anim?.cancel()
                val ran = v.show
                v.show = false
                if (!turning && !lifting) v.still = true
                val list = v.items
                val it = v.item ?: return@awaitEachGesture
                val slop = viewConfiguration.touchSlop
                val fly = Finger(down)
                val from = v.pos
                val was = v.info
                // 0 undecided, 1 turning pages, 2 dragging away, 3 pulling up, 4 moving a zoomed photo, 5 zooming, 6 done, 7 motion
                // and one that is still on its way back to its place is caught again
                var mode = if (!v.placed) 2 else if (sliding) 1 else if (lifting) 3 else 0
                var sum = Offset.Zero
                // two fingers have it: from then on it only gets smaller and larger with them
                var both = v.free > 0f
                // it had its normal size, and nobody has made it larger since
                var small = v.zoom <= 1.01f
                // a finger that came down in the middle of a turn may still want to go up or down
                var open = sliding
                /** One touch shows or hides the tools at once, two zoom; true when it was the second one. */
                fun tap(): Boolean {
                    val now = down.uptimeMillis
                    if (now - lastTap < 320 && (down.position - lastAt).getDistance() < 60 * d) {
                        lastTap = 0
                        if (v.zoom > 1.01f) { rest(1f, 0f, 0f); v.chrome = had || before; before = false }
                        else {
                            val z = 2.5f
                            pics.ready(it, 0)
                            rest(z, -(down.position.x - v.size.width / 2) * (z - 1), -(down.position.y - v.size.height / 2) * (z - 1))
                            before = had
                            v.chrome = false
                        }
                        // zooming took the place of the rest of a turn
                        arrive()
                        return true
                    }
                    lastTap = now; lastAt = down.position; had = v.chrome
                    // the first touch in a slideshow brings them back
                    v.chrome = ran || !v.chrome
                    if (!v.chrome) before = false
                    return false
                }
                while (true) {
                    val e = if (mode == 0 && was == 0f && pics.clips[it.id] != null) orHold(down, 420) else awaitPointerEvent()
                    if (e == null) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        start(true)
                        mode = 7
                        continue
                    }
                    val on = e.changes.filter { c -> c.pressed }
                    if (on.isEmpty()) {
                        e.changes.firstOrNull()?.let(fly::add)
                        val vel = fly.speed()
                        // on a busy phone a flick can be over before a single step of it was reported
                        val way = (e.changes.firstOrNull()?.position ?: down.position) - down.position
                        // a swipe back from the edge: everything goes to where it was before this touch
                        if (e.taken()) {
                            when (mode) {
                                1 -> go(if (sliding) v.index else from.roundToInt(), 0f)
                                2 -> { v.turn = around(v.turn); home() }
                                3 -> quick(was > .5f, 0f)
                                4 -> rest(v.zoom, v.tx, v.ty)
                                5, 6 -> rest(v.zoom.coerceIn(1f, 8f), v.tx, v.ty)
                                7 -> v.stop()
                            }
                            break
                        }
                        when (mode) {
                            0 -> if (was > 0f) quick(false, 0f) else if (way.getDistance() > slop && v.zoom <= 1.01f) {
                                if (abs(way.x) > abs(way.y)) go(from.roundToInt() - kotlin.math.sign(way.x).toInt(), vel.x)
                                else if (way.y > 0) { if (vel.y > 900 * d) v.close() } else if (v.sel == null) quick(true, vel.y)
                            } else {
                                // a finger may have stopped it on its way back to its place or its size
                                if (!v.placed) home() else if (v.zoom < 1f || v.zoom > 1f && v.zoom < 1.04f) rest(1f, 0f, 0f)
                                tap()
                            }
                            1 -> {
                                if (way.getDistance() <= slop && sum.getDistance() <= slop && abs(v.pos - v.index) < .5f && tap()) break
                                val fast = abs(vel.x) > 420 * d
                                val base = from.roundToInt()
                                // flicks in quick succession: each one counts, also when the page before is still settling
                                val aim = v.index
                                val on1 = sliding && vel.x < 0 && v.pos > from && from < aim + 1
                                val back1 = sliding && vel.x > 0 && v.pos < from && from > aim - 1
                                go(when {
                                    !fast -> v.pos.roundToInt().coerceIn(base - 1, base + 1)
                                    on1 -> maxOf(kotlin.math.floor(v.pos).toInt(), aim) + 1
                                    back1 -> minOf(kotlin.math.ceil(v.pos).toInt(), aim) - 1
                                    vel.x < 0 -> kotlin.math.floor(v.pos).toInt() + 1
                                    else -> kotlin.math.ceil(v.pos).toInt() - 1
                                }, vel.x)
                            }
                            2 -> {
                                v.turn = around(v.turn)
                                val far = v.away.getDistance()
                                val close = when {
                                    // only touched on its way back
                                    sum == Offset.Zero && !both -> false
                                    both -> far > 40 * d || abs(v.turn) > 10 || v.grow !in .88f..1.15f
                                    else -> vel.y > 900 * d || far > 90 * d && vel.y > -900 * d
                                }
                                if (close) v.close() else home()
                            }
                            3 -> quick(if (abs(vel.y) > 380 * d) vel.y < 0 else v.info > .4f, vel.y)
                            4 -> {
                                val f = fit(it, 0f)
                                val mx = ((f.width * v.zoom - v.size.width) / 2).coerceAtLeast(0f)
                                val my = ((f.height * v.zoom - v.size.height) / 2).coerceAtLeast(0f)
                                anim = scope.launch {
                                    val decay = splineBasedDecay<Float>(this@pointerInput)
                                    val a = launch { AnimationState(v.tx, vel.x).animateDecay(decay) { v.tx = value.coerceIn(-mx, mx); sharpen(); if (v.tx != value) cancelAnimation() } }
                                    val b = launch { AnimationState(v.ty, vel.y).animateDecay(decay) { v.ty = value.coerceIn(-my, my); sharpen(); if (v.ty != value) cancelAnimation() } }
                                    a.join(); b.join()
                                    sharpen()
                                }
                            }
                            5, 6 -> if (v.zoom < 1.04f) { rest(1f, 0f, 0f); if (before) v.chrome = true; before = false } else if (v.zoom > 8f) rest(8f, v.tx * 8 / v.zoom, v.ty * 8 / v.zoom) else rest(v.zoom, v.tx, v.ty)
                            7 -> v.stop()
                        }
                        break
                    }
                    if (on.size > 1 && mode == 2) {
                        val a = on[0].position; val b = on[1].position
                        val a0 = on[0].previousPosition; val b0 = on[1].previousPosition
                        val k = (a - b).getDistance() / (a0 - b0).getDistance().coerceAtLeast(1f)
                        if (!both) { both = true; freeing = scope.launch { animate(loose(), 1f, animationSpec = tween(180)) { t, _ -> v.free = t } } }
                        carry(it, (a0 + b0) / 2f, (a + b) / 2f, k, around(angle(a - b) - angle(a0 - b0)))
                        on.forEach { ch -> ch.consume() }
                        continue
                    }
                    if (on.size > 1 && mode != 7 && mode != 3 && was == 0f) {
                        if (mode == 0 && nearly) { anim?.cancel(); arrive() }
                        if (mode < 5) pics.ready(it, 0)
                        if (mode == 1) { v.pos = kotlin.math.round(from); v.still = true }
                        mode = 5
                        val a = on[0].position; val b = on[1].position
                        val a0 = on[0].previousPosition; val b0 = on[1].previousPosition
                        val c = (a + b) / 2f; val c0 = (a0 + b0) / 2f
                        val k0 = (a - b).getDistance() / (a0 - b0).getDistance().coerceAtLeast(1f)
                        val z = (v.zoom * k0).coerceIn(.7f, 12f)
                        val k = z / v.zoom
                        val mid = Offset(v.size.width / 2, v.size.height / 2)
                        v.tx = c.x - mid.x - (c0.x - mid.x - v.tx) * k
                        v.ty = c.y - mid.y - (c0.y - mid.y - v.ty) * k
                        v.zoom = z
                        if (z > 1.02f) small = false
                        // pinched smaller than the screen it comes off as well, and can be put back into the grid
                        if (small && z < .93f) {
                            loosen()
                            v.away = Offset(v.tx, v.ty); v.grow = z
                            v.zoom = 1f; v.tx = 0f; v.ty = 0f
                            pics.flat()
                            mode = 2
                            on.forEach { ch -> ch.consume() }
                            continue
                        }
                        if (v.zoom > 1.1f && v.chrome) { before = true; v.chrome = false }
                        sharpen()
                        on.forEach { ch -> ch.consume() }
                        continue
                    }
                    if (mode == 5) mode = 6
                    val ch = on[0]
                    fly.add(ch)
                    val dp = ch.positionChange()
                    sum += dp
                    // on the way to the next photo already, and now up or down: the turn comes to its end by itself
                    if (open && sum.getDistance() > slop) {
                        open = false
                        if (abs(sum.y) > abs(sum.x) * 1.2f) { mode = if (sum.y > 0) 2 else if (v.sel == null) 3 else 6; if (mode == 3) settle() else arrive() }
                    }
                    if (mode == 0 && sum.getDistance() > slop) {
                        val side = abs(sum.x) > abs(sum.y)
                        mode = when {
                            v.zoom > 1.01f -> {
                                // at the edge of a zoomed photo, going on turns the page
                                val mx = ((fit(it, 0f).width * v.zoom - v.size.width) / 2).coerceAtLeast(0f)
                                if (side && abs(sum.x) > 2 * abs(sum.y) && (sum.x > 0 && v.tx >= mx - 1 || sum.x < 0 && v.tx <= -mx + 1)) 1 else 4
                            }
                            side -> 1
                            was > 0f -> 3
                            sum.y > 0 -> 2
                            // no details while choosing
                            else -> if (v.sel == null) 3 else 6
                        }
                        if (nearly) { anim?.cancel(); if (mode != 1) { if (mode != 3) arrive() else v.still = true } }
                    }
                    when (mode) {
                        1 -> {
                            v.still = false
                            val p = v.pos - dp.x / (v.size.width + gap)
                            v.pos = if (p < 0 || p > list.lastIndex) v.pos - dp.x / (v.size.width + gap) / 3 else p
                        }
                        2 -> {
                            if (v.placed) loosen()
                            // with one finger it gets a little smaller the farther it goes, but stays under that finger
                            fun size(o: Offset) = 1 - (o.getDistance() / d / 1400).coerceIn(0f, .5f)
                            carry(it, ch.position - dp, ch.position, if (both) 1f else size(sum) / size(sum - dp), 0f)
                        }
                        3 -> {
                            v.still = false
                            v.info = (v.info - dp.y / (v.size.height / 2)).coerceIn(0f, 1f)
                        }
                        4 -> { v.tx += dp.x; v.ty += dp.y; clampPan(it); sharpen() }
                    }
                    ch.consume()
                }
            }
        })
        // what lies over photos and videos alike while the details are up
        Canvas(Modifier.fillMaxSize()) {
            if (v.info <= 0f || v.size == Size.Zero || v.open.value < 1f) return@Canvas
            // the clock stays readable on a bright photo
            val top = bar.getTop(den) * 1.7f
            if (top > 0f) drawRect(Brush.verticalGradient(listOf(Color(0x80000000), Color.Transparent), endY = top), size = Size(v.size.width, top), alpha = v.info)
            // a soft shadow under the edge of the window, or a white photo would run into it
            val r = 28.dp.toPx()
            val dark = listOf(Color.Transparent, Color(0x30000000))
            if (v.wide) { val x = size.width * (1 - v.info / 2); drawRect(Brush.horizontalGradient(dark, x - r * .7f, x + r), Offset(x - r * .7f, 0f), Size(r * 1.7f, size.height)) }
            else { val y = size.height * (1 - v.info / 2); drawRect(Brush.verticalGradient(dark, y - r * .7f, y + r), Offset(0f, y - r * .7f), Size(size.width, r * 1.7f)) }
        }
        if (play != null) {
            val view = LocalView.current
            DisposableEffect(play, play.playing) { view.keepScreenOn = play.playing; onDispose { view.keepScreenOn = false } }
            LaunchedEffect(play.ended) { if (play.ended && play.clip != null) v.stop() }
        }
        if (cur == null) return@Box
        // set up piece by piece as soon as the photo has arrived; all of it in one go would hold up the end of its flight
        var step by remember(v) { mutableIntStateOf(0) }
        LaunchedEffect(v) {
            snapshotFlow { v.open.value == 1f && !v.closing }.first { it }
            withFrameNanos { }
            step = 1
            repeat(2) { withFrameNanos { } }
            step = 2
            delay(90)
            snapshotFlow { v.still || v.info > 0f }.first { it }
            step = 3
        }
        val pulled by remember(v) { derivedStateOf { v.info > 0f } }
        // the same ones all the time, or the names would be set up anew with every photo
        val flat by rememberUpdatedState { x: Item -> fit(x, 0f) }
        val live by rememberUpdatedState { x: Item -> if (x.id == v.shown) whole(x) else fit(x, 0f) }
        val plain = remember(v) { { x: Item -> flat(x) } }
        val place = remember(v) { { x: Item -> live(x) } }
        val page = remember(v, gap) { { v.size.width + gap } }
        if (step == 0) return@Box
        if (cur.video && play == null && !v.show && !selfs(cur)) {
            val rests by remember(v) { derivedStateOf { !v.closing && v.placed && v.film == null && v.info < .02f && abs(v.pos - v.index) < .02f } }
            if (rests) Box(
                Modifier.align(Alignment.Center).size(76.dp).clip(CircleShape).background(Color(0xAA000000)).clickable { start(false); if (v.play != null) v.chrome = false }, Alignment.Center
            ) { Sym(Ic.PlayArrow, true, 44.dp, Color.White, "Play") }
        }
        if (v.sel != null) Choosing(m, v, v.sel, cur, play, { start(false) }, { go(it) }) { anim?.cancel() }
        else {
            if (step > 2) Mentions(
                m, v, bar.getTop(den) + 66 * d, WindowInsets.navigationBarsIgnoringVisibility.getBottom(den) + (if (v.items.size > 1 && m.prefs.strip) 142 else 86) * d,
                page, plain, place
            )
            Chrome(m, v, cur, pics, play, step > 1, { start(it) }, { go(it) }) { anim?.cancel() }
            if (step > 2 || pulled) Panel(m, v) { up, speed -> quick(up, speed) }
        }
    } }
}

/**
 * Shows [content] softly and takes it away again, but keeps it ready all the time: setting it up anew in the middle of a movement would make that stutter.
 * While it is away it isn't placed anywhere, so no finger finds it, and nothing is read out. [a] is how much of it there is; what [here] says counts at once.
 */
@Composable
fun Veil(on: () -> Boolean, modifier: Modifier = Modifier, a: Animatable<Float, androidx.compose.animation.core.AnimationVector1D> = remember { Animatable(0f) }, here: () -> Boolean = { true }, content: @Composable () -> Unit) {
    var out by remember { mutableStateOf(true) }
    val now by rememberUpdatedState(on)
    val there by rememberUpdatedState(here)
    val gone by remember { derivedStateOf { out || !there() } }
    LaunchedEffect(Unit) {
        snapshotFlow { now() }.collectLatest { if (it) out = false; a.animateTo(if (it) 1f else 0f, tween(if (it) 200 else 170)); if (!it) out = true }
    }
    Box(modifier.layout { c, room -> val p = c.measure(room); layout(p.width, p.height) { if (!gone) p.placeWithLayer(0, 0) { alpha = a.value } } }.silent(gone), propagateMinConstraints = true) { content() }
}

/**
 * When and where the open photo was taken. The words of the photos beside it are there as well, and halfway through a turn one takes the place of the other in a
 * single moment: fading out and in again looked like a flicker, most of all when both are from the same day.
 */
@Composable
private fun Titles(m: Model, v: ViewerState, modifier: Modifier) {
    // farther away than the ones that are ready: after some quick turns, or while the filmstrip rolls
    val far by remember(v) { derivedStateOf { if (v.film != null) v.item else v.pos.roundToInt().let { n -> if (v.near.any { it.first == n }) null else v.items.getOrNull(n) } } }
    Box(modifier) {
        val fast = far
        if (fast != null) Taken(m, fast)
        else for ((i, it) in v.near) key(it.id) { Box(Modifier.graphicsLayer { alpha = if (v.pos.roundToInt() == i) 1f else 0f }.silent(it.id != v.shown)) { Taken(m, it) } }
    }
}

@Composable
private fun Taken(m: Model, it: Item) = Column {
    val t = LocalTone.current
    val ctx = LocalContext.current
    val town by remember(it.id) { derivedStateOf { m.info.rev; m.info.place(it.id)?.let(Cities::town) } }
    Text(Dates.day(it.day), color = t.ink, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight(600), maxLines = 1)
    Text(Dates.time(ctx, it.date) + (town?.let { n -> ", $n" } ?: ""), color = t.soft, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1)
}

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun androidx.compose.foundation.layout.BoxScope.Chrome(
    m: Model, v: ViewerState, it: Item, pics: Pics, play: Play?, all: Boolean, start: (Boolean) -> Unit, go: (Int) -> Unit, hold: () -> Unit
) {
    val ctx = LocalContext.current
    val on = { !v.closing && v.placed && v.info < .02f }
    val t = LocalTone.current
    Veil(on, Modifier.align(Alignment.TopCenter), v.upper, { v.tools }) {
        Column {
            Row(
                Modifier.fillMaxWidth().background(t.bar).clockRoom().padding(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Knob(Ic.ArrowBack, "Back", t.ink) { v.close() }
                Titles(m, v, Modifier.weight(1f).padding(start = 6.dp))
                Marks(m, v, pics, it)
                if (!v.who?.second.isNullOrEmpty()) WhoKnob(v)
                Dots(m, "More options", t.ink) { v.item?.let { extras(m, v, ctx, it) }.orEmpty() }
            }
            if (all && it.video) key(it.id) { Left(v, it, play) { start(false) } }
        }
    }
    if (all) Veil(on, Modifier.align(Alignment.BottomCenter), v.lower, { v.tools }) { Column {
        // these float over the photo or the video, so the footer has the same height for all of them, and nothing moves when they show up
        Box(Modifier.fillMaxWidth(), Alignment.BottomCenter) {
            androidx.compose.animation.AnimatedVisibility(pics.clips[it.id] != null, enter = fadeIn(tween(160)), exit = fadeOut(tween(100))) {
                Row(
                    Modifier.padding(bottom = 14.dp).clip(CircleShape).background(GLASS).clickable { if (play != null) v.stop() else start(true) }.padding(start = 12.dp, end = 16.dp, top = 9.dp, bottom = 9.dp),
                    Arrangement.spacedBy(8.dp), Alignment.CenterVertically
                ) {
                    Sym(Ic.MotionPhotosOn, play != null, 20.dp, Color.White)
                    Text(if (play != null) "Stop" else "Play motion", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight(500))
                }
            }
            // there from the moment the video is, also while it still gets ready, and until the next photo has arrived
            if (it.video) key(it.id) { Keys(m, v, it, play, Modifier.align(Alignment.BottomEnd)) { start(false) } }
        }
        Column(
            Modifier.fillMaxWidth().background(t.bar).padding(top = 10.dp).footRoom(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (v.items.size > 1 && m.prefs.strip) Strip(m, v, go, hold)
            // they always mean the photo that is on screen at the moment of the tap, also while it still glides
            val one = { f: (Item) -> Unit -> v.item?.let(f); Unit }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), Arrangement.SpaceAround) {
                when {
                    it.id == 0L -> Act(Ic.Share, "Share") { one { x -> m.share(ctx, listOf(x)) } }
                    it.vault != null -> {
                        Act(Ic.Favorite, "Favorite", it.fav) { one { x -> m.favorite(listOf(x), !x.fav, true) } }
                        Act(Ic.LockOpen, "Move out") { one { x -> m.unhide(listOf(x)) } }
                        Act(Ic.Share, "Share") { one { x -> m.share(ctx, listOf(x)) } }
                        Act(Ic.DriveFileMove, "Move") { one { x -> m.sheet = Sheet.Move(listOf(x), false) } }
                        Act(Ic.Delete, "Delete") { one { x -> m.sheet = Sheet.Ask("Delete this forever?", "Private files don’t go to the Trash. It can’t be restored after this.", "Delete") { m.deletePrivate(listOf(x)) } } }
                    }
                    else -> {
                        Act(Ic.Favorite, "Favorite", it.fav) { one { x -> m.favorite(listOf(x), !x.fav, true) } }
                        Act(Ic.Edit, "Edit") { one { x -> edit(m, ctx, x) } }
                        Act(Ic.Share, "Share") { one { x -> m.share(ctx, listOf(x)) } }
                        Act(Ic.DriveFileMove, "Move") { one { x -> m.sheet = Sheet.Move(listOf(x), false) } }
                        Act(Ic.Delete, "Delete") { one { x -> m.bin(listOf(x)) } }
                    }
                }
            }
        }
    } }
}

/** Reads the loaded photo on its own, so that its arrival doesn't set the whole screen up again. */
@Composable
private fun Marks(m: Model, v: ViewerState, pics: Pics, it: Item) = Tags(m, v, it, pics.map[it.id]?.hdr == true, it.motion || pics.clips[it.id] != null, pics.notes[it.id])

/** What lies over an open photo while choosing: how many there are, and a button to pick this one or leave it out. */
@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun androidx.compose.foundation.layout.BoxScope.Choosing(m: Model, v: ViewerState, sel: Selection, it: Item, play: Play?, start: () -> Unit, go: (Int) -> Unit, hold: () -> Unit) {
    val on = { !v.closing && v.placed }
    val t = LocalTone.current
    val haptic = LocalHapticFeedback.current
    Veil(on, Modifier.align(Alignment.TopCenter), v.upper, { v.tools }) {
        Column {
            Row(
                Modifier.fillMaxWidth().background(t.bar).clockRoom().padding(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Knob(Ic.ArrowBack, "Back to the pictures", t.ink) { v.close() }
                Text("%,d selected".format(sel.ids.size), Modifier.weight(1f).padding(start = 6.dp), t.ink, fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight(600), maxLines = 1)
                Text("%,d of %,d".format((v.near.firstOrNull { n -> n.second.id == it.id }?.first ?: v.index) + 1, v.items.size), Modifier.padding(end = 12.dp), t.soft, fontSize = 13.sp, maxLines = 1)
            }
            if (it.video) key(it.id) { Left(v, it, play, start) }
        }
    }
    Veil(on, Modifier.align(Alignment.BottomCenter), v.lower, { v.tools }) { Column {
        if (it.video) key(it.id) { Keys(m, v, it, play, Modifier.align(Alignment.End), start) }
        Column(
            Modifier.fillMaxWidth().background(t.bar).padding(top = 10.dp).footRoom(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (v.items.size > 1) Strip(m, v, go, hold)
            val picked = it.id in sel.ids
            val back by androidx.compose.animation.animateColorAsState(if (picked) scheme.primary else t.chip, label = "pick")
            val ink = if (picked) scheme.onPrimary else t.ink
            Row(
                Modifier.padding(top = 2.dp, bottom = 12.dp).height(50.dp).clip(CircleShape).background(back).clickable { haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); sel.flip(v.id) }.padding(start = 18.dp, end = 24.dp),
                Arrangement.spacedBy(10.dp), Alignment.CenterVertically
            ) {
                Box(Modifier.size(24.dp).then(if (picked) Modifier else Modifier.border(2.dp, t.ink, CircleShape)), Alignment.Center) { if (picked) Sym(Ic.Check, true, 24.dp, ink) }
                Text(if (picked) "Selected" else "Select", color = ink, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight(600))
            }
        }
    } }
}

private fun extras(m: Model, v: ViewerState, ctx: android.content.Context, it: Item): List<Pick?> {
    val own = it.vault == null && it.id != 0L
    return listOf(
        if (v.items.size > 1) Pick(Ic.PlayArrow, "Slideshow") { v.show = true } else null,
        if (it.id != 0L) Pick(Ic.ContentCopy, "Copy to album") { m.sheet = Sheet.Move(listOf(it), true) } else null,
        if (it.id != 0L) Pick(Ic.PhotoAlbum, "Set as album cover") { (it.vault != null).let { x -> m.open(Page.Crop(m.shelf(x).mates(it.dir)[0], it, x)) } } else null,
        if (own && !it.video) Pick(Ic.Wallpaper, "Use as wallpaper") { useAs(m, ctx, it) } else null,
        if (!it.video) Pick(Ic.Print, "Print") { print(m, ctx, it) } else null,
        if (own) Pick(Ic.OpenInNew, "Open in another app") { elsewhere(m, ctx, it) } else null,
        Pick(Ic.Info, "Details") { v.ask = true }
    )
}

@Composable
private fun Act(icon: Icon, text: String, on: Boolean = false, click: () -> Unit) {
    val t = LocalTone.current
    Column(Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = click).padding(horizontal = 10.dp, vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Sym(icon, on, tint = t.ink)
        Text(text, Modifier.padding(top = 2.dp), t.ink, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1)
    }
}

fun edit(m: Model, ctx: android.content.Context, it: Item) {
    val i = android.content.Intent(android.content.Intent.ACTION_EDIT).setDataAndType(it.uri, it.mime)
        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    try { ctx.startActivity(android.content.Intent.createChooser(i, null)) } catch (e: Exception) { m.say("No editor app found") }
}

/** What floats over a photo. */
private val GLASS = Color(0x99000000)

/** It belongs to its video, so it is gone before the next photo gets there. */
@Composable
private fun Modifier.stays(v: ViewerState, it: Item): Modifier {
    val come = remember { Animatable(0f) }
    LaunchedEffect(Unit) { come.animateTo(1f, tween(160)) }
    val n = remember(v.items) { v.items.indexOfFirst { x -> x.id == it.id } }
    return graphicsLayer { alpha = come.value * (1 - abs(v.pos - n) * 3).coerceIn(0f, 1f) }
}

/**
 * What floats over a video has the color of the header and the footer, and all of it is equally high. The space around the video has that color too, so there is a
 * fine line around it. It is lower than a finger needs, so the empty space around it (7 above and below, 4 beside it) belongs to it as well.
 */
@Composable
private fun Modifier.float(says: String, click: () -> Unit): Modifier {
    val t = LocalTone.current
    val on = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    return clickable(on, null, role = androidx.compose.ui.semantics.Role.Button, onClickLabel = says, onClick = click).padding(horizontal = 4.dp, vertical = 7.dp)
        .clip(CircleShape).background(t.bar).border(1.dp, t.ink.copy(alpha = .16f), CircleShape).indication(on, androidx.compose.material3.ripple()).heightIn(min = 34.dp)
}

/** How much of the video is left. A touch stops it and lets it go on. The player [p] comes a moment after the video has arrived. */
@Composable
private fun Left(v: ViewerState, it: Item, p: Play?, start: () -> Unit) {
    val t = LocalTone.current
    var at by remember { mutableLongStateOf(0L) }
    if (p != null) LaunchedEffect(p, p.playing) { while (true) { snapshotFlow { v.tools }.first { it }; at = p.player.currentPosition; delay(100) } }
    val text by remember(p) { derivedStateOf { Dates.length(((p?.length ?: it.dur) - if (p == null) 0 else at).coerceAtLeast(0)) } }
    val rests = p != null && !p.playing
    Row(
        Modifier.padding(start = 8.dp, top = 5.dp).stays(v, it).float(if (rests) "Play" else "Pause") { if (p != null) p.toggle() else start() }.padding(horizontal = 14.dp),
        Arrangement.spacedBy(5.dp), Alignment.CenterVertically
    ) {
        if (rests) Sym(if (p?.ended == true) Ic.Replay else Ic.PlayArrow, true, 18.dp, t.ink)
        // digits of the same width, or it would wobble every second
        Text(text, Modifier.semantics { contentDescription = "$text left" }, t.ink, fontSize = 14.5.sp, lineHeight = 18.sp, fontWeight = FontWeight(600), maxLines = 1, style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"))
    }
}

/**
 * To the player in the middle, and at the right again from the start and the sound. They float above the footer, which would have to be higher for a video otherwise.
 * Where there is little room, the one in the middle gives way to the left.
 */
@Composable
private fun Keys(m: Model, v: ViewerState, it: Item, p: Play?, modifier: Modifier, start: () -> Unit) {
    val t = LocalTone.current
    val ctx = LocalContext.current
    // other apps can neither get at a private video nor at one that came from another app itself
    val own = it.vault == null && it.id != 0L
    androidx.compose.ui.layout.Layout({
        Box { if (own) Row(Modifier.float("Open video") { watch(m, ctx, it) }.padding(start = 11.dp, end = 14.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            Sym(Ic.PlayArrow, true, 18.dp, t.ink)
            Text("Open video", color = t.ink, fontSize = 14.5.sp, lineHeight = 18.sp, fontWeight = FontWeight(600), maxLines = 1)
        } }
        // a touch between the two isn't one on the photo
        Row(Modifier.pointerInput(Unit) { awaitEachGesture { awaitFirstDown().consume() } }, verticalAlignment = Alignment.CenterVertically) {
            // with the setting for another app nothing plays in here
            if (own && m.prefs.otherPlayer) return@Row
            Box(Modifier.float("Play from the start") { if (p != null) p.again() else start() }.size(34.dp), Alignment.Center) { Sym(Ic.Replay, true, 18.dp, t.ink, "Play from the start") }
            val still = p?.muted ?: !(v.loud ?: !m.prefs.muted)
            val says = if (still) "Sound on" else "Mute"
            Box(Modifier.float(says) { p?.mute(!still); v.loud = still }.size(34.dp), Alignment.Center) { Sym(if (still) Ic.VolumeOff else Ic.VolumeUp, true, 18.dp, t.ink, says) }
        }
    }, modifier.stays(v, it).fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp)) { l, room ->
        val free = room.copy(minWidth = 0, minHeight = 0)
        val two = l[1].measure(free)
        val open = l[0].measure(free.copy(maxWidth = (room.maxWidth - two.width).coerceAtLeast(0)))
        val h = maxOf(two.height, open.height)
        layout(room.maxWidth, h) {
            open.place(((room.maxWidth - open.width) / 2).coerceAtMost(room.maxWidth - two.width - open.width), (h - open.height) / 2)
            two.place(room.maxWidth - two.width, (h - two.height) / 2)
        }
    }
}

/** Opens the player for videos. Gallery gets one of its own later, and this is where it comes in; until then it is one of the phone's. */
private fun watch(m: Model, ctx: android.content.Context, it: Item) = elsewhere(m, ctx, it)

/** The way from one finger to the other, in degrees. */
private fun angle(o: Offset) = Math.toDegrees(kotlin.math.atan2(o.y, o.x).toDouble()).toFloat()
/** The same angle, but the shorter way around. */
private fun around(a: Float) = ((a % 360) + 540) % 360 - 180

/**
 * The row of small pictures; the middle one is on screen. It follows the finger, and after a fling rolls on as far as the
 * speed takes it, always coming to rest on a photo. The big photo changes along with it.
 */
@Composable
private fun Strip(m: Model, v: ViewerState, go: (Int) -> Unit, hold: () -> Unit) {
    val d = LocalDensity.current.density
    val step = 31 * d
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var roll by remember { mutableStateOf<Job?>(null) }
    val far by rememberUpdatedState(go)
    val tint = scheme.primary
    val ink = scheme.onPrimary
    val tickMark = androidx.compose.ui.graphics.vector.rememberVectorPainter(Ic.Check.filled)
    fun put(p: Float) {
        val list = v.items.ifEmpty { return }
        val x = p.coerceIn(0f, list.lastIndex.toFloat())
        v.film = x
        val n = x.roundToInt()
        v.pos = n.toFloat()
        if (list[n].id != v.id) { v.id = list[n].id; tock(haptic) }
    }
    fun rest(speed: Float) {
        roll = scope.launch {
            val from = v.film ?: return@launch
            // nothing is left when the last photo was deleted meanwhile
            val last = v.items.ifEmpty { return@launch }.lastIndex.toFloat()
            val decay = splineBasedDecay<Float>(androidx.compose.ui.unit.Density(d))
            val end = roll(decay, from * step, speed, step)
            val n = end.first
            if (end.second == 0f) {
                val to = n.coerceIn(0f, last)
                val most = abs(to - from) * 17
                animate(from, to, (speed / step).coerceIn(-most, most), spring(stiffness = 300f, visibilityThreshold = .5f / step)) { p, _ -> put(p) }
            } else AnimationState(from * step, end.second).animateDecay(decay) {
                put(value / step)
                if (value < 0 || value > last * step) cancelAnimation()
            }
            val at = (v.film ?: n).roundToInt()
            put(at.toFloat())
            v.film = null
            v.still = true
        }
    }
    DisposableEffect(v) { onDispose { if (v.film != null) { v.film = null; v.still = true } } }
    Canvas(Modifier.fillMaxWidth().height(56.dp).padding(bottom = 8.dp).preferredFrameRate(FrameRateCategory.High).semantics { contentDescription = "Filmstrip" }
        .pointerInput(v) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                var on = roll?.isActive == true
                roll?.cancel()
                val fly = Finger(down)
                var sum = 0f
                var taken = false
                while (true) {
                    val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    taken = ch.taken()
                    fly.add(ch)
                    if (!ch.pressed) break
                    val dx = ch.positionChange().x
                    sum += dx
                    if (!on && abs(sum) > viewConfiguration.touchSlop) {
                        on = true
                        hold()
                        v.stop(); v.show = false; v.zoom = 1f; v.tx = 0f; v.ty = 0f; v.still = false
                        v.film = v.pos
                        // on a busy phone the first step can be a long one
                        put(v.pos - (sum - sum.coerceIn(-viewConfiguration.touchSlop, viewConfiguration.touchSlop)) / step)
                    } else if (on) put((v.film ?: v.pos) - dx / step)
                    ch.consume()
                }
                if (on) rest(if (taken) 0f else -fly.speed().x) else if (!taken) far((v.pos + (down.position.x - size.width / 2) / step).roundToInt())
            }
        }) {
        m.thumbs.tick
        val list = v.items
        val at = v.film ?: v.pos
        val half = (size.width / step / 2).toInt() + 2
        v.sel?.turned
        drawIntoCanvas { c ->
            for (i in (at - half).toInt().coerceAtLeast(0)..(at + half).toInt().coerceAtMost(list.lastIndex)) {
                val off = i - at
                val near = (1 - abs(off)).coerceAtLeast(0f)
                val w = (28 + 16 * near) * d
                // the middle one is wider, so the others step aside
                val x = size.width / 2 + off * step + off.coerceIn(-1f, 1f) * 9 * d - w / 2
                val it = list[i]
                val t = m.thumbs.get(it, Thumbs.S) ?: m.thumbs.near(it) ?: continue
                t.draw(c.nativeCanvas, x, 0f, w, size.height, 7 * d, .6f + .4f * near)
                if (v.sel != null && it.id in v.sel.ids) {
                    val r = 8 * d
                    val at0 = Offset(x + w / 2, size.height - r - 4 * d)
                    drawCircle(tint, r, at0)
                    translate(at0.x - 6 * d, at0.y - 6 * d) { with(tickMark) { draw(Size(12 * d, 12 * d), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(ink)) } }
                }
            }
        }
    }
}

/** How fast a finger moves when it lifts, from every step of the glass and not just the ones that were drawn. */
private class Finger(down: PointerInputChange) {
    private val fly = VelocityTracker()
    private var n = 0
    private var t = -1L
    private var p = Offset.Zero
    private val t0 = down.uptimeMillis
    private val p0 = down.position
    init { put(t0, p0) }

    private fun put(time: Long, at: Offset) {
        if (time <= t) return
        t = time; p = at; n++
        fly.addPosition(time, at)
    }
    fun add(c: PointerInputChange) {
        c.historical.forEach { put(it.uptimeMillis, it.position) }
        put(c.uptimeMillis, c.position)
    }
    /** Pixels a second. With only a few steps to go by, as when the phone was busy, it is the average. */
    fun speed(): Offset {
        if (n > 4) return fly.calculateVelocity().let { Offset(it.x, it.y) }
        return if (t <= t0) Offset.Zero else (p - p0) * (1000f / (t - t0))
    }
}

private var ticked = 0L
/** A light tick for each photo, but not a buzz when many fly by. */
private fun tock(h: androidx.compose.ui.hapticfeedback.HapticFeedback) {
    val now = android.os.SystemClock.uptimeMillis()
    if (now - ticked < 45) return
    ticked = now
    h.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
}

/**
 * Where a fling from [from] with [speed] (pixels, pixels a second) comes to rest, counted in cells of [step], and the speed
 * that ends exactly there. A speed of 0 means it is too slow to roll: then it just moves to the nearest cell.
 */
fun roll(decay: androidx.compose.animation.core.DecayAnimationSpec<Float>, from: Float, speed: Float, step: Float): Pair<Float, Float> {
    val end = decay.calculateTargetValue(from, speed)
    val n = kotlin.math.round(end / step)
    val want = n * step - from
    if (abs(end - from) < step * 1.5f || want * speed <= 0) return n to 0f
    var a = 0f
    var b = 2 * speed
    repeat(24) {
        val c = (a + b) / 2
        if (abs(decay.calculateTargetValue(from, c) - from) < abs(want)) a = c else b = c
    }
    return n to (a + b) / 2
}

private fun give(action: String, it: Item) = android.content.Intent(action).setDataAndType(it.uri, it.mime).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
private fun open(m: Model, ctx: android.content.Context, i: android.content.Intent) = try { ctx.startActivity(i) } catch (e: android.content.ActivityNotFoundException) { m.say("Nothing found for that") }

fun useAs(m: Model, ctx: android.content.Context, it: Item) = open(m, ctx, android.content.Intent.createChooser(give(android.content.Intent.ACTION_ATTACH_DATA, it).putExtra("mimeType", it.mime), null))

/** Opens it in any app but this one. */
fun elsewhere(m: Model, ctx: android.content.Context, it: Item) = open(
    m, ctx, android.content.Intent.createChooser(give(android.content.Intent.ACTION_VIEW, it), null)
        .putExtra(android.content.Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(android.content.ComponentName(ctx, com.surge.gallery.MainActivity::class.java)))
)
