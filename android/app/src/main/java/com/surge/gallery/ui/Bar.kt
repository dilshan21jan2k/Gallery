package com.surge.gallery.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.surge.gallery.Model
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.flow.collectLatest

// The bar at the bottom: four icons of our own that move when they are chosen, and the spot behind them.

internal val tabs = listOf("Home", "Photos", "Albums", "More")

/**
 * The spot behind the chosen icon, as if the next icon pulled it over: its front edge is drawn there first, the rest is
 * dragged along behind it, and it wobbles a little before it lies still. Counted in icons from the left.
 */
private class Drop(at: Float) {
    var a by mutableFloatStateOf(at)
    var b by mutableFloatStateOf(at + 1)
    private var va = 0f
    private var vb = 0f

    /** Moves on by [dt] seconds towards [goal]; true when it has come to rest there. */
    fun step(goal: Float, dt: Float): Boolean {
        var left = dt.coerceAtMost(.04f)
        while (left > 0f) {
            val h = minOf(left, .004f)
            left -= h
            val right = goal > (a + b - 1) / 2
            // stiffness and friction of the edge in front, and of the one behind
            val ka = if (right) 210f else 620f
            val kb = if (right) 620f else 210f
            va += ((goal - a) * ka - va * (if (right) 21f else 30f)) * h
            vb += ((goal + 1 - b) * kb - vb * (if (right) 30f else 21f)) * h
            a += va * h
            b += vb * h
            if (b < a + .5f) { val m = (a + b) / 2; a = m - .25f; b = m + .25f }
        }
        val still = abs(goal - a) < .002f && abs(goal + 1 - b) < .002f && abs(va) < .03f && abs(vb) < .03f
        if (still) { a = goal; b = goal + 1; va = 0f; vb = 0f }
        return still
    }
}

/** Icons only; while the finger swipes the pages the spot behind them goes along. */
@Composable
fun TabRow(m: Model, pager: PagerState, go: (Int) -> Unit) {
    val color = scheme.secondaryContainer
    val drop = remember { Drop(m.tab.toFloat()) }
    val held by pager.interactionSource.collectIsDraggedAsState()
    val goal by remember(pager) { derivedStateOf { (if (held) pager.currentPage + pager.currentPageOffsetFraction else pager.targetPage.toFloat()).coerceIn(0f, tabs.lastIndex.toFloat()) } }
    LaunchedEffect(pager) {
        snapshotFlow { goal }.collectLatest {
            var last = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                if (drop.step(goal, (now - last) / 1e9f)) break
                last = now
            }
        }
    }
    val chosen by remember(pager) { derivedStateOf { goal.roundToInt() } }
    Row(Modifier.fillMaxSize().padding(horizontal = 6.dp).drawBehind {
        // as far from the ends of the bar as from its top and bottom, so both have the same curve
        val w = size.width / tabs.size
        val long = drop.b - drop.a
        // what it gains in length it loses in height, and the other way round, like a drop
        val h = (size.height - 12.dp.toPx()) * (if (long > 1) 1 - .2f * (long - 1).coerceAtMost(1.4f) else 1 + .3f * (1 - long)).coerceIn(.68f, 1.09f)
        val l = (drop.a * w).coerceAtLeast(-3.dp.toPx())
        val r = (drop.b * w).coerceAtMost(size.width + 3.dp.toPx())
        drawRoundRect(color, Offset(l, (size.height - h) / 2), Size(r - l, h), CornerRadius(h / 2))
    }) {
        tabs.forEachIndexed { i, name ->
            val on = chosen == i
            Box(
                Modifier.weight(1f).fillMaxHeight().selectable(m.tab == i, remember { MutableInteractionSource() }, null, role = Role.Tab) { go(i) }.semantics { contentDescription = name },
                Alignment.Center
            ) { TabIcon(i, on) }
        }
    }
}

/** How long the movement of an icon takes. */
private const val PLAY = 640

@Composable
private fun TabIcon(i: Int, on: Boolean) {
    // 1 is at rest
    val play = remember { Animatable(1f) }
    var was by remember { mutableFloatStateOf(if (on) 1f else 0f) }
    LaunchedEffect(on) {
        val before = was
        was = if (on) 1f else 0f
        if (on && before == 0f) { play.snapTo(0f); play.animateTo(1f, tween(PLAY, easing = LinearEasing)) } else if (!on) play.snapTo(1f)
    }
    val lit by animateFloatAsState(if (on) 1f else 0f, tween(245), label = "lit")
    val from by rememberUpdatedState(scheme.onSurfaceVariant)
    val to by rememberUpdatedState(scheme.onSecondaryContainer)
    val shapes = remember { Shapes() }
    Canvas(Modifier.size(27.dp)) { tab(i, play.value, lit, androidx.compose.ui.graphics.lerp(from, to, lit), shapes) }
}

private class Shapes {
    val house = Path().apply {
        moveTo(10.1f, 4f); lineTo(5.1f, 8.1f); cubicTo(4.4f, 8.7f, 4f, 9.5f, 4f, 10.4f); lineTo(4f, 16.4f); cubicTo(4f, 18.9f, 5.5f, 20.4f, 8f, 20.4f)
        lineTo(16f, 20.4f); cubicTo(18.5f, 20.4f, 20f, 18.9f, 20f, 16.4f); lineTo(20f, 10.4f); cubicTo(20f, 9.5f, 19.6f, 8.7f, 18.9f, 8.1f); lineTo(13.9f, 4f)
        cubicTo(12.8f, 3.1f, 11.2f, 3.1f, 10.1f, 4f); close()
    }
    val frame = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(3.6f, 3.6f, 20.4f, 20.4f, CornerRadius(5.6f))) }
    val hills = Path().apply {
        moveTo(3f, 18.2f); lineTo(7.7f, 13.6f); cubicTo(8.8f, 12.6f, 10.2f, 12.6f, 11.3f, 13.6f); lineTo(13.2f, 15.5f)
        lineTo(14.3f, 14.5f); cubicTo(15.3f, 13.6f, 16.7f, 13.6f, 17.7f, 14.5f); lineTo(21f, 17.7f)
    }
    val land = Path().apply { addPath(hills); lineTo(21f, 21f); lineTo(3f, 21f); close() }
    val card = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(3.6f, 8.7f, 20.4f, 20.4f, CornerRadius(4.6f))) }
    val some = Path()
}

/** Past the end and back again. */
private fun back(t: Float, s: Float = 1.9f): Float { val x = t.coerceIn(0f, 1f) - 1; return x * x * ((s + 1) * x + s) + 1 }
private fun part(t: Float, a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)
/** How far something is gone: it leaves until [a] and is back at [b], a little too far at first. */
private fun away(t: Float, a: Float, b: Float, s: Float) = if (t < a) (t / a).let { it * it * (3 - 2 * it) } else 1 - back(part(t, a, b), s)
private fun bump(t: Float, a: Float, b: Float) = part(t, a, b).let { sin(it * PI.toFloat()) }

/** One of the icons, drawn on a field of 24 by 24. [t] runs from 0 to 1 while it moves, [on] says how much it is chosen. */
internal fun DrawScope.tab(i: Int, t: Float, on: Float, ink: Color, p: Any) {
    p as Shapes
    val line = Stroke(1.75f + .15f * on, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val soft = ink.copy(alpha = ink.alpha * .24f * on)
    val u = size.minDimension / 24f
    withTransform({ scale(u, u, Offset.Zero) }) {
        when (i) {
            // the house hops, and its door becomes a smile
            0 -> {
                val up = bump(t, .1f, .58f) * 3f
                val flat = bump(t, 0f, .14f) * .1f + bump(t, .56f, .8f) * .13f
                withTransform({ translate(0f, -up); scale(1 + flat * .7f, 1 - flat, Offset(12f, 20.4f)) }) {
                    drawPath(p.house, soft)
                    drawPath(p.house, ink, style = line)
                    val s = on * back(part(t, .3f, .85f), 3f)
                    p.some.rewind()
                    p.some.moveTo(9f, 15.9f - .3f * s); p.some.quadraticTo(12f, 15.9f + 2.9f * s, 15f, 15.9f - .3f * s)
                    drawPath(p.some, ink, style = line)
                }
            }
            // the sun rises behind the hills
            1 -> {
                val tilt = sin(t * 3 * PI.toFloat()) * (1 - t) * 5f
                withTransform({ rotate(tilt, Offset(12f, 12f)) }) {
                    clipPath(p.frame) {
                        val r = 1 - away(t, .18f, .78f, 1.5f)
                        val sun = Offset(8.8f - 2.6f * (1 - r), 8.9f + 10f * (1 - r))
                        drawCircle(ink, 1.75f, sun, alpha = on)
                        drawCircle(ink, 1.6f, sun, style = Stroke(1.6f), alpha = 1 - on)
                        translate(0f, 3.6f * away(t, .14f, .6f, 2.4f)) {
                            drawPath(p.land, soft)
                            drawPath(p.hills, ink, style = line)
                        }
                    }
                    drawPath(p.frame, ink, style = line)
                }
            }
            // more and more albums come out from behind the first one
            2 -> {
                val low = away(t, .16f, .58f, 2.2f)
                val high = away(t, .16f, .8f, 2.2f)
                drawLine(ink, Offset(8.9f, 2.9f + 5.6f * high), Offset(15.1f, 2.9f + 5.6f * high), line.width, StrokeCap.Round)
                drawLine(ink, Offset(6.3f, 5.8f + 2.9f * low), Offset(17.7f, 5.8f + 2.9f * low), line.width, StrokeCap.Round)
                val push = bump(t, .06f, .34f) * .09f - bump(t, .34f, .62f) * .03f
                withTransform({ scale(1 + push * .5f, 1 - push, Offset(12f, 20.4f)) }) {
                    drawPath(p.card, soft)
                    drawPath(p.card, ink, style = line)
                }
            }
            // three bars drop together and spring apart again, one after the other
            else -> {
                val wide = 1.95f + .45f * on
                for (k in 0..2) {
                    val y = 6.6f + 5.4f * k
                    val gone = away(t, .2f, .62f + .1f * k, 2.6f)
                    val far = away(t, .2f, .54f + .14f * k, 2.1f)
                    // the closer they are, the shorter
                    val half = 7.7f * (1 - .5f * far)
                    drawLine(ink, Offset(12f - half, y + (12f - y) * gone), Offset(12f + half, y + (12f - y) * gone), wide, StrokeCap.Round)
                }
            }
        }
    }
}

/** An icon at a certain moment, to look at it. */
@Composable
internal fun TabStill(i: Int, t: Float, on: Boolean) {
    val shapes = remember { Shapes() }
    val ink = if (on) scheme.onSecondaryContainer else scheme.onSurfaceVariant
    Canvas(Modifier.size(27.dp)) { tab(i, t, if (on) 1f else 0f, ink, shapes) }
}
