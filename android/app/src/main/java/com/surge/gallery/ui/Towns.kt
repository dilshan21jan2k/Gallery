package com.surge.gallery.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.surge.gallery.Model
import com.surge.gallery.count
import com.surge.gallery.data.Item
import com.surge.gallery.image.Cities
import com.surge.gallery.image.Flat
import com.surge.gallery.image.Thumbs
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToInt

// Where the photos were taken: the row on Home, and the page with all places.

/** A town and what was taken there, the newest first. [cover] is its newest favorite, or else its newest photo. */
@Immutable
class Town(val place: String, val list: List<Item>, spots: List<DoubleArray> = emptyList()) {
    val name = Cities.town(place)
    val cover = list.firstOrNull { it.fav && !it.video } ?: list.firstOrNull { !it.video } ?: list[0]
    val says = count(list.size, if (list.any { it.video }) "item" else "photo")

    /** What a small map of it shows: where most of the photos are, as latitude, longitude and zoom. It only takes certain steps, so that one more photo there doesn't mean another map. */
    val view: Triple<Double, Double, Double>? = if (spots.isEmpty()) null else {
        val x = DoubleArray(spots.size) { Flat.x(spots[it][1]) }.apply { sort() }
        val y = DoubleArray(spots.size) { Flat.y(spots[it][0]) }.apply { sort() }
        // the few that were taken far out don't count
        fun DoubleArray.at(part: Double) = this[((size - 1) * part).roundToInt()]
        val wide = maxOf(x.at(.85) - x.at(.15), (y.at(.85) - y.at(.15)) * 1.6)
        val zoom = if (wide <= 0) NEAR else floor(ln(110 / (512 * wide)) / ln(2.0)).coerceIn(FAR, NEAR)
        val step = 20 / Flat.size(zoom)
        fun snap(v: Double) = (Math.round(v / step) * step).coerceIn(0.0, 1.0)
        // the middle one, and the name covers the lower part of the map
        Triple(Flat.lat(snap(y.at(.5) + 22 / Flat.size(zoom))), Flat.lon(snap(x.at(.5))), zoom)
    }

    companion object {
        private const val NEAR = 13.0
        private const val FAR = 10.0

        /** The ones with the most photos first. [all] has to be sorted, the newest first. */
        fun of(all: List<Item>, at: (Long) -> DoubleArray? = { null }, place: (Long) -> String?): List<Town> {
            val by = LinkedHashMap<String, ArrayList<Item>>()
            for (it in all) { val p = place(it.id) ?: continue; if (Cities.town(p).isNotBlank()) by.getOrPut(p) { ArrayList() } += it }
            return by.map { (p, l) -> Town(p, l, l.mapNotNull { at(it.id) }) }.sortedByDescending { it.list.size }
        }
    }
}

private fun open(m: Model, t: Town) = m.open(Page.Photos(m, "town", t.place, t.list.map { it.id }))

private val shade = Brush.verticalGradient(.45f to Color.Transparent, 1f to Color.Black.copy(alpha = .68f))

/** The photo of a town with its name in it. */
@Composable
private fun TownCard(m: Model, t: Town, modifier: Modifier, says: String = t.says) {
    val live = LocalLive.current
    val back = scheme.surfaceContainerHigh
    val it = t.cover
    Box(
        modifier.clip(RoundedCornerShape(28.dp)).drawBehind {
            if (live.value) m.thumbs.tick
            // a wide photo is cut at the sides, so more of it is needed
            val p = m.thumbs.get(it, if (!it.video && it.h >= it.w) Thumbs.M else Thumbs.L) ?: m.thumbs.near(it)
            if (p != null) drawIntoCanvas { c -> p.draw(c.nativeCanvas, 0f, 0f, size.width, size.height, 0f) } else drawRoundRect(back, cornerRadius = CornerRadius.Zero)
            drawRect(shade)
        }.clickable(role = Role.Button) { open(m, t) }.semantics(true) { contentDescription = "${t.name}, $says" },
        Alignment.BottomStart
    ) {
        Column(Modifier.padding(start = 16.dp, end = 12.dp, bottom = 13.dp)) {
            Text(t.name, color = Color.White, fontSize = 17.sp, lineHeight = 21.sp, style = Head, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(says, color = Color(0xFFE8E8E8), fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The map around a town with its name on it. */
@Composable
private fun TownMap(m: Model, t: Town, modifier: Modifier) {
    val at = t.view
    // without the internet there are no maps
    if (at == null || !m.prefs.online) return TownCard(m, t, modifier)
    val live = LocalLive.current
    val shape = RoundedCornerShape(28.dp)
    val p = paper(m)
    val land = Color(p.land)
    Box(modifier.clip(shape).clickable(role = Role.Button) { open(m, t) }.rim(shape).semantics(true) { contentDescription = "${t.name}, ${t.says}" }, Alignment.BottomStart) {
        // once it is there nobody has to ask any more whether it can be seen
        var got by remember(at, p) { mutableStateOf(false) }
        StillMap(m, Modifier.fillMaxSize(), got || live.value, aim = remember(at) { { _, _ -> at } }, hold = true, calm = true, words = false, ready = { got = true })
        // the paper of the map comes up behind the name, whatever streets there are. The town isn't written on the map as well
        Box(Modifier.fillMaxSize().drawBehind { drawRect(Brush.verticalGradient(.44f to land.copy(alpha = 0f), .7f to land.copy(alpha = .88f), 1f to land)) })
        Column(Modifier.padding(start = 16.dp, end = 12.dp, bottom = 11.dp)) {
            Text(t.name, color = Color(p.text), fontSize = 16.sp, lineHeight = 20.sp, style = Head, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(t.says, color = Color(p.text).copy(alpha = .8f), fontSize = 13.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The row on Home, below the people: small maps, [high] each. */
@Composable
fun TownRow(m: Model, high: Dp) {
    val l = m.towns
    Shelf("Places", if (l.isNullOrEmpty()) null else ({ m.open(Page.Towns()) })) {
        val row = rememberLazyListState()
        // a town that gets ahead of the first one comes in at the left, and isn't hidden there
        remember(l) { Snapshot.withoutReadObservation { if (row.firstVisibleItemIndex == 0 && row.firstVisibleItemScrollOffset == 0) row.requestScrollToItem(0) } }
        if (!l.isNullOrEmpty()) LazyRow(state = row, contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(if (l.size > 40) l.subList(0, 40) else l, { it.place }) { TownMap(m, it, Modifier.animateItem().size(156.dp, high)) }
        } else Column {
            Row(Modifier.padding(horizontal = 14.dp), Arrangement.spacedBy(8.dp)) {
                for (i in 0..2) Box(Modifier.weight(1f, false).size(156.dp, high).background(scheme.surfaceContainer, RoundedCornerShape(28.dp)), Alignment.Center) { Sym(Ic.LocationOn, true, 34.dp, scheme.outlineVariant) }
            }
            if (l != null && m.nowhere) Text(
                "Nothing yet. Photos show up here when the camera has saved where they were taken.",
                Modifier.padding(start = 18.dp, end = 18.dp, top = 12.dp), scheme.onSurfaceVariant, fontSize = 13.5.sp, lineHeight = 18.sp
            )
        }
    }
}

/** All places. */
@Composable
fun TownsPage(m: Model, p: Page.Towns) {
    val l = m.towns.orEmpty()
    val lands = remember(l) { l.mapTo(HashSet()) { it.place.substringAfter('|') }.size }
    val s = rememberLazyGridState()
    remember(l) { Snapshot.withoutReadObservation { if (s.firstVisibleItemIndex == 0 && s.firstVisibleItemScrollOffset == 0) s.requestScrollToItem(0) } }
    Column(Modifier.fillMaxSize()) {
        Top(m, null, "Places", count(l.size, "place") + if (lands > 1) " in ${count(lands, "country", "countries")}" else "", p) { Knob(Ic.Map, "Show on the map") { m.open(Page.Map()) } }
        if (l.isEmpty()) Empty(Ic.LocationOn, "No places yet", "Photos show up here when the camera has saved where they were taken.", UNDER)
        else LazyVerticalGrid(
            GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), s, PaddingValues(14.dp, 8.dp, 14.dp, 28.dp + foot()),
            verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(l, { it.place }) { t -> TownCard(m, t, Modifier.animateItem().fillMaxWidth().aspectRatio(.92f), if (lands > 1) Cities.country(t.place).let { c -> if (c.isEmpty()) t.says else "$c, ${"%,d".format(t.list.size)}" } else t.says) }
        }
    }
}
