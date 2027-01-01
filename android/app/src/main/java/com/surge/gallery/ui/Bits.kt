@file:kotlin.OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.surge.gallery.ui

import android.view.RoundedCorner
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val scheme @Composable get() = MaterialTheme.colorScheme

// The room for the phone's own bars. It stays the same while an open photo hides them: whatever lies behind the photo would otherwise be arranged anew
// with every step of their way out and back in, four tabs and all open pages of it, and that is what made the photo stand still.
@Composable
fun Modifier.clockRoom() = windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)
@Composable
fun Modifier.footRoom() = windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
@Composable
fun foot() = WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues().calculateBottomPadding()

/** The thin line around a map, in the color of the cards beside it. */
@Composable
fun Modifier.rim(shape: androidx.compose.ui.graphics.Shape) = border(2.dp, scheme.surfaceContainerHigh, shape)

/**
 * Rounds the top corners of what scrolls away under a header, right where the pictures begin: [edge] is how far they are from
 * the side of the screen. The corners grow with the first bit of [scroll], so nothing is cut off at the start of the list.
 */
fun Modifier.brow(edge: Density.() -> Float, round: Dp, scroll: () -> Float): Modifier = composed {
    val back = scheme.surface
    val far by rememberUpdatedState(scroll)
    val from by rememberUpdatedState(edge)
    drawWithCache {
        val r = round.toPx()
        val corner = Path()
        onDrawWithContent {
            drawContent()
            val h = far().coerceIn(0f, r)
            if (h > 0f) {
                val x = from()
                // one shape with the strip beside the pictures, where otherwise a shadow or the ring of a picked album would peek out
                corner.rewind()
                corner.moveTo(-1f, 0f); corner.lineTo(x + h, 0f)
                corner.arcTo(Rect(x, 0f, x + 2 * h, 2 * h), 270f, -90f, false)
                corner.lineTo(-1f, h); corner.close()
                drawPath(corner, back)
                scale(-1f, 1f) { drawPath(corner, back) }
            }
        }
    }
}

/** A list with [side] on its left and right. */
fun Modifier.brow(side: Dp, round: Dp, scroll: () -> Float) = brow({ side.toPx() }, round, scroll)

/** A round button with its text: picks everything there is, or nothing again. */
@Composable
fun AllButton(on: Boolean, click: () -> Unit) {
    Row(
        Modifier.height(46.dp).clip(CircleShape).toggleable(on, role = Role.Checkbox) { click() }.padding(start = 10.dp, end = 12.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically
    ) {
        Round(on, 22.dp)
        Text("Select all", color = scheme.onSurface, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight(600), maxLines = 1)
    }
}

/** An empty ring that fills up with a check. */
@Composable
fun Round(on: Boolean, size: Dp) {
    val t by animateFloatAsState(if (on) 1f else 0f, tween(190), label = "round")
    val line = scheme.onSurfaceVariant
    val full = scheme.primary
    Box(Modifier.size(size).drawBehind {
        if (t < 1f) drawCircle(line, this.size.minDimension / 2 - 1.dp.toPx(), style = Stroke(2.dp.toPx()), alpha = 1 - t)
        if (t > 0f) drawCircle(full, this.size.minDimension / 2 * (.5f + .5f * t), alpha = t)
    }, Alignment.Center) { if (t > 0f) Sym(Ic.Check, true, size * .8f, scheme.onPrimary, modifier = Modifier.graphicsLayer { alpha = t; scaleX = .5f + .5f * t; scaleY = scaleX }) }
}

@Composable
fun Knob(icon: Icon, label: String, tint: Color = scheme.onSurfaceVariant, fill: Boolean = false, enabled: Boolean = true, modifier: Modifier = Modifier, click: () -> Unit) =
    IconButton(click, modifier.size(46.dp), enabled) { Sym(icon, fill, tint = tint, label = label) }

/** Rows that belong together: round outside, nearly square where they meet. */
@Composable
fun Group(modifier: Modifier = Modifier, vararg rows: (@Composable (RoundedCornerShape) -> Unit)?) {
    val l = rows.filterNotNull()
    Column(modifier.padding(bottom = 18.dp), Arrangement.spacedBy(3.dp)) {
        l.forEachIndexed { i, r ->
            val a = if (i == 0) 24.dp else 6.dp
            val b = if (i == l.lastIndex) 24.dp else 6.dp
            r(RoundedCornerShape(a, a, b, b))
        }
    }
}

@Composable
fun Line(
    shape: RoundedCornerShape, title: String, sub: String? = null, icon: Icon? = null, color: Color = scheme.surfaceContainer, back: Color = scheme.secondaryContainer, ink: Color = scheme.onSecondaryContainer,
    lead: (@Composable () -> Unit)? = null, end: (@Composable RowScope.() -> Unit)? = null, click: (() -> Unit)? = null
) {
    Row(
        Modifier.fillMaxWidth().clip(shape).background(color).then(if (click != null) Modifier.clickable(onClick = click) else Modifier).heightIn(min = 68.dp).padding(16.dp, 11.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically
    ) {
        if (lead != null) lead() else if (icon != null) Box(Modifier.size(42.dp).background(back, CircleShape), Alignment.Center) { Sym(icon, true, tint = ink) }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight(600), color = scheme.onSurface)
            if (!sub.isNullOrEmpty()) Text(sub, fontSize = 14.sp, lineHeight = 19.sp, color = scheme.onSurfaceVariant)
        }
        end?.invoke(this)
    }
}

@Composable
fun Label(text: String) = Text(text, Modifier.padding(start = 6.dp, top = 4.dp, bottom = 8.dp), scheme.primary, fontSize = 14.sp, fontWeight = FontWeight(600))

/** What a header with a second line leaves free below itself; one without leaves a little more. */
val UNDER = 15.dp

/**
 * For a page with nothing else on it: right in the middle between what can be seen above and what can be seen below. Below, that is the floating bar of the tabs (with [bar]),
 * the keyboard, the line for the gestures, or the end of the screen. [above] is the room that is left already under the lowest thing above; so much is kept free below as well.
 */
@Composable
fun Middle(above: Dp = 22.dp, bar: Boolean = false, content: @Composable ColumnScope.() -> Unit) = Column(
    // the line for the gestures stands about 10 dp below the upper end of its room
    Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility.add(WindowInsets(bottom = if (bar) BAR + above else above - 10.dp)).union(WindowInsets.ime.add(WindowInsets(bottom = above))))
        // only on a very low screen there isn't enough room for it
        .verticalScroll(rememberScrollState()).padding(horizontal = 32.dp),
    Arrangement.Center, Alignment.CenterHorizontally, content
)

/** What a page says when it is empty, with a button below the words in [more]. */
@Composable
fun Empty(icon: Icon, title: String, text: String, above: Dp = 22.dp, bar: Boolean = false, more: (@Composable () -> Unit)? = null) = Middle(above, bar) {
    Sym(icon, size = 56.dp, tint = scheme.primary)
    Text(title, Modifier.padding(top = 14.dp, bottom = 6.dp), scheme.onSurface, fontSize = 20.sp, fontWeight = FontWeight(600), textAlign = TextAlign.Center)
    Text(text, color = scheme.onSurfaceVariant, fontSize = 16.sp, lineHeight = 22.sp, textAlign = TextAlign.Center)
    // the icon has a little room of its own above it, and what stands at the end hasn't
    if (more != null) Box(Modifier.padding(top = 22.dp, bottom = 7.dp)) { more() } else Spacer(Modifier.height(5.dp))
}

/** The button below such words. */
@Composable
fun Next(text: String, click: () -> Unit) = Button(click, Modifier.heightIn(min = 50.dp)) { Text(text, fontSize = 16.sp, fontWeight = FontWeight(600)) }

/** Something is on its way, and there is nothing to see yet. */
@Composable
fun Waiting(text: String) = Middle {
    LoadingIndicator(Modifier.size(64.dp))
    Text(text, Modifier.padding(top = 18.dp), scheme.onSurfaceVariant, fontSize = 16.sp, textAlign = TextAlign.Center)
}

@Composable
fun Title(text: String, size: Int = 22) = Text(text, color = scheme.onSurface, fontSize = size.sp, lineHeight = (size * 1.2f).sp, style = Head, maxLines = 1, overflow = TextOverflow.Ellipsis)
