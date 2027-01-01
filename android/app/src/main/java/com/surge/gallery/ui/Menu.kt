package com.surge.gallery.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.surge.gallery.Model
import kotlin.math.roundToInt

/** One row of a menu; [on] is for the ones that switch something. */
class Pick(val icon: Icon, val text: String, val on: Boolean = false, val click: () -> Unit)

/** A small window next to the button it belongs to: below it, or above it for the bar at the bottom. */
class Menu(
    val owner: Any, val at: Rect, val up: Boolean, val rows: List<Pick>,
    /** In the middle of what it belongs to, and above it where there is no room below. */
    val mid: Boolean = false
)

/** The ⋮ button, or another [icon] that opens a small window. It keeps a round spot behind it as long as that is open. */
@Composable
fun Dots(m: Model, label: String, tint: Color = scheme.onSurfaceVariant, icon: Icon = Ic.MoreVert, rows: () -> List<Pick?>) {
    val me = remember { Any() }
    var at by remember { mutableStateOf(Rect.Zero) }
    val on by animateFloatAsState(if (m.menu?.owner === me) 1f else 0f, label = "spot")
    val back = scheme.secondaryContainer
    val ink = scheme.onSecondaryContainer
    Box(
        Modifier.size(46.dp).onGloballyPositioned { at = it.boundsInRoot() }.clip(CircleShape).drawBehind { if (on > 0f) drawCircle(back, size.minDimension / 2 * (.7f + .3f * on), alpha = on) }
            .clickable { m.menu = Menu(me, at, false, rows().filterNotNull()) }, Alignment.Center
    ) { Sym(icon, tint = if (on > .5f) ink else tint, label = label) }
}

/** The rows of a window to sort with; the one in use has a check. */
fun orders(now: String, vararg all: Triple<String, String, Icon>, set: (String) -> Unit) = all.map { (key, text, icon) -> Pick(icon, text, key == now) { if (key != now) set(key) } }

@Composable
fun Menus(m: Model) {
    val now = m.menu
    var last by remember { mutableStateOf(now) }
    SideEffect { if (now != null) last = now }
    val a by animateFloatAsState(if (now != null) 1f else 0f, spring(.85f, 460f, .002f), label = "menu")
    val menu = now ?: last ?: return
    if (now == null && a < .02f) return
    // where it grows from
    var ox by remember { mutableFloatStateOf(.92f) }
    var oy by remember { mutableFloatStateOf(0f) }
    Box(Modifier.fillMaxSize().then(if (now != null) Modifier.pointerInput(Unit) { detectTapGestures { m.menu = null } } else Modifier)) {
        Column(
            Modifier.layout { p, c ->
                val edge = 12.dp.roundToPx()
                val gap = 4.dp.roundToPx()
                val q = p.measure(c.copy(minWidth = 0, minHeight = 0))
                layout(c.maxWidth, c.maxHeight) {
                    val x = (if (menu.mid) (menu.at.center.x - q.width / 2f).roundToInt() else menu.at.right.roundToInt() - q.width).coerceIn(edge, maxOf(edge, c.maxWidth - q.width - edge))
                    val up = menu.up || menu.mid && menu.at.bottom + gap + q.height > c.maxHeight - edge * 4
                    ox = if (menu.mid) ((menu.at.center.x - x) / q.width).coerceIn(0f, 1f) else .92f
                    oy = if (up) 1f else 0f
                    q.place(x, if (up) (menu.at.top.roundToInt() - gap * 2 - q.height).coerceAtLeast(edge) else menu.at.bottom.roundToInt() + gap)
                }
            }.graphicsLayer {
                val z = .8f + .2f * a
                scaleX = z; scaleY = z
                alpha = (a * 1.4f).coerceIn(0f, 1f)
                transformOrigin = TransformOrigin(ox, oy)
                shadowElevation = 5.dp.toPx() * a.coerceIn(0f, 1f)
                shape = RoundedCornerShape(28.dp); clip = true
            }.background(scheme.surfaceContainerHigh).pointerInput(Unit) { detectTapGestures { } }.width(IntrinsicSize.Max).widthIn(196.dp, 300.dp).padding(vertical = 10.dp)
        ) {
            for (r in menu.rows) Row(
                Modifier.fillMaxWidth().clickable(now != null) { m.menu = null; r.click() }.heightIn(min = 48.dp).padding(start = 18.dp, end = 22.dp),
                Arrangement.spacedBy(16.dp), Alignment.CenterVertically
            ) {
                Sym(r.icon, true, tint = scheme.onSurfaceVariant)
                Text(r.text, Modifier.weight(1f), scheme.onSurface, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight(500), maxLines = 1)
                if (r.on) Sym(Ic.Check, true, 20.dp, scheme.primary)
            }
        }
    }
}
