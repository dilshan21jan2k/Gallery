package com.surge.gallery.ui

import android.os.PowerManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.AndroidEmbeddedExternalSurface
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.surge.gallery.Model
import com.surge.gallery.data.Item
import com.surge.gallery.image.Corners
import com.surge.gallery.image.Film
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** How long each video in a grid plays before it is the next one's turn. */
private const val TURN = 7000L
/** After the finger is off, the grid rests this long before a video starts. */
private const val REST = 450L

/** The video whose turn it is after the one at [last], from the top to the end of the screen and then from the top again. */
fun turn(on: List<Int>, last: Int): Int? = on.firstOrNull { it > last } ?: on.firstOrNull()

/** How much of tile [i] can be seen, from 0 to 1. */
private fun GridState.seen(i: Int): Float {
    if (i !in 0 until count || width <= 0) return 0f
    val a = y(i) - scroll
    return ((minOf(a + h(i), height - bottom) - maxOf(a, 0f)) / h(i).coerceAtLeast(1f)).coerceIn(0f, 1f)
}

/**
 * Plays the videos on screen one after the other, without sound, right where their pictures are. Only while the grid is what
 * somebody looks at: not while choosing or pinching, under an open photo, or when the phone saves power. [over] draws the tags.
 */
@Composable
fun Films(m: Model, s: GridState, items: () -> List<Item>, over: (android.graphics.Canvas, Item, Float, Float) -> Unit) {
    val ctx = LocalContext.current
    val d = LocalDensity.current.density
    val live = LocalLive.current
    val front = LocalFront.current
    val phase by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val may by remember(s) {
        derivedStateOf {
            phase.isAtLeast(Lifecycle.State.RESUMED) && m.prefs.gridPlay && live.value && front() && m.viewer == null && m.sel == null && m.sheet == null && !m.locked && s.to < 0 && s.levels[s.level].n <= 4
        }
    }
    val film = remember { arrayOfNulls<Film>(1) }
    var now by remember(s) { mutableStateOf<Item?>(null) }
    val fade = remember { Animatable(0f) }
    // how often a video didn't start; after the second time the others don't wait for it any more
    val bad = remember { HashMap<Long, Int>() }
    fun skip(it: Item) { bad[it.id] = (bad[it.id] ?: 0) + 1 }
    val last = remember(s) { intArrayOf(-1) }
    DisposableEffect(Unit) { onDispose { film[0]?.release(); film[0] = null } }

    LaunchedEffect(may, s) {
        now = null
        film[0]?.stop()
        fade.snapTo(0f)
        if (!may) return@LaunchedEffect
        fun rests() = !s.scroller.isScrollInProgress && !s.busy
        fun on(): List<Int> { val l = items(); val out = ArrayList<Int>(); s.visible { i -> l.getOrNull(i)?.let { if (it.video && (bad[it.id] ?: 0) < 2 && s.seen(i) > .7f) out += i } }; return out }
        val power = ctx.getSystemService(PowerManager::class.java)
        // from one video to the next there is no pause, only after the finger moved the grid
        var calm = false
        val ready = snapshotFlow { s.rev; rests() && on().isNotEmpty() }
        while (true) {
            if (!calm || !ready.first()) { ready.first { it }; delay(REST) }
            calm = false
            if (!rests()) continue
            if (power?.isPowerSaveMode == true) { delay(20_000); continue }
            val i = turn(on(), last[0]) ?: continue
            val it = items().getOrNull(i) ?: continue
            val f = film[0] ?: Film.make(ctx.applicationContext, m.vault).also { film[0] = it }
            now = it
            f.start(it)
            if (withTimeoutOrNull(5000) { snapshotFlow { f.shown || f.failed }.first { it } } != true || f.failed) { skip(it); last[0] = i; f.stop(); now = null; continue }
            fade.animateTo(1f, tween(220))
            last[0] = i
            // the only one here just goes on, for as long as it can be seen
            var ended: Boolean?
            do {
                ended = withTimeoutOrNull(TURN) { snapshotFlow { !f.failed && s.keys.getOrNull(i) == it.id && s.seen(i) > .35f }.first { !it } }
            } while (ended == null && on().none { x -> x != i })
            if (f.failed) skip(it)
            // new photos came in above, and this one has another place now
            if (s.keys.getOrNull(i) != it.id) last[0] = s.keys.indexOf(it.id)
            fade.animateTo(0f, tween(180))
            f.stop()
            now = null
            calm = ended == null
        }
    }

    val it = now ?: return
    val f = film[0] ?: return
    s.rev
    val i = s.keys.indexOf(it.id)
    if (i < 0 || !may) return
    val w = s.w()
    val h = s.h(i)
    val c = s.corners(i, Corners())
    Box(
        Modifier.offset { IntOffset(s.x(i).roundToInt(), (s.y(i) - s.scroll).roundToInt()) }.size((w / d).dp(), (h / d).dp())
            .graphicsLayer { alpha = fade.value }.drawWithContent { drawContent(); drawIntoCanvas { k -> over(k.nativeCanvas, it, size.width, size.height) } }.clearAndSetSemantics { }
    ) {
        Box(Modifier.fillMaxSize().graphicsLayer { shape = AbsoluteRoundedCornerShape(c.tl, c.tr, c.br, c.bl); clip = true }, Alignment.Center) {
            // as large as it has to be to fill the tile, like the picture under it
            val a = if (f.aspect > 0f) f.aspect else it.aspect
            val vw = maxOf(w, h * a)
            AndroidEmbeddedExternalSurface(Modifier.requiredSize((vw / d).dp(), (vw / a / d).dp())) {
                onSurface { surface, _, _ ->
                    f.surface(surface)
                    surface.onDestroyed { f.surface(null) }
                }
            }
        }
    }
}

private fun Float.dp() = androidx.compose.ui.unit.Dp(this)
