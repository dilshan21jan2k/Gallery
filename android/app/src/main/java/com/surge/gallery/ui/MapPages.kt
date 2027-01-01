package com.surge.gallery.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.surge.gallery.Model
import com.surge.gallery.count
import com.surge.gallery.image.Cities
import com.surge.gallery.image.Coordinates
import com.surge.gallery.image.Maps
import com.surge.gallery.image.Places
import com.surge.gallery.image.Plus
import com.surge.gallery.image.Shot
import com.surge.gallery.image.Spot
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/** The photos that know where they were taken, null before what is known about them was read. While Gallery still reads new ones, another answer comes only after a [rest]. */
@Composable
fun places(m: Model, rest: Long): Places? = produceState<Places?>(null, m.shown, m.info.rev, m.info.known && m.lib != null) {
    if (!m.info.known || m.lib == null) return@produceState
    if (value != null) delay(rest)
    val all = m.shown
    value = withContext(Dispatchers.Default) {
        val some = all.mapNotNull { i -> m.info.at(i.id)?.let { i to it } }
        val last = some.indices.maxByOrNull { some[it].first.date } ?: 0
        Places(LongArray(some.size) { some[it].first.id }, DoubleArray(some.size) { some[it].second[0] }, DoubleArray(some.size) { some[it].second[1] }, last)
    }
}.value

/** The map on the More tab: where the last photo that knows its place was taken. */
@Composable
fun MapCard(m: Model, all: Places?, modifier: Modifier) {
    // asked only as long as something has to be loaded: otherwise the card would be set up anew each time a photo opens or closes above it
    val live = LocalLive.current
    val n = all?.n ?: 0
    val ctx = LocalContext.current
    val d = LocalDensity.current.density
    val root = LocalView.current.rootView
    // a while after the start the picture gets ready by itself, so it is there when somebody comes to this tab
    val soon by produceState(false) { delay(4000); if (m.prefs.online) withContext(Dispatchers.IO) { Maps.warm() }; value = true }
    val p = paper(m)
    // nothing is written on it (the user asked for that); only somebody who can't see it is told what it is
    val says = if (all == null || n == 0) "Map" else "Map, ${count(n, "item")}"
    BoxWithConstraints(modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).clickable(role = Role.Button) { m.open(Page.Map()) }.semantics { contentDescription = says }.rim(RoundedCornerShape(28.dp))) {
        val at = remember(all) { all?.run { home() ?: Triple(20.0, 40.0, .4) }?.also { m.spot = it } ?: m.spot }
        if (at == null) Box(Modifier.fillMaxSize().background(Color(p.land)))
        else {
            var done by remember(at, p) { mutableStateOf(false) }
            StillMap(m, Modifier.fillMaxSize(), (soon || live.value) && all != null, aim = remember(at) { { _, _ -> at } }, hold = true, calm = true, ready = { done = true }) { lie -> if (all != null) StillPins(m, all, lie, 14) }
            // the large map opens at the same place; its first view is made ready next, so that nobody has to wait for it
            var ahead by remember(at, p) { mutableStateOf(false) }
            if (done && !ahead && live.value && all != null && m.prefs.online && Maps.fake == null) LaunchedEffect(at, p) {
                delay(500)
                ahead = true
                if (root.width > 0) Maps.still(ctx, Shot(at.first, at.second, at.third, (root.width / d).toInt() + 2, (root.height / d).toInt() + 2, d, p), true, true)
            }
        }
    }
}

@Composable
private fun Round(icon: Icon, label: String, click: () -> Unit) =
    Box(Modifier.size(48.dp).shadow(3.dp, CircleShape).background(scheme.surfaceContainerLow, CircleShape).clip(CircleShape).clickable(onClickLabel = label, onClick = click), Alignment.Center) { Sym(icon, tint = scheme.onSurface, label = label) }

/** Shown in place of a map while the user wants nothing from the internet. */
@Composable
private fun Off(m: Model, p: Page) = Column(Modifier.fillMaxSize()) {
    Top(m, null, "Map", "", p)
    Empty(Ic.Public, "Maps are off", "Maps and town names come from the internet. No photo is sent for that.") { Next("Turn on maps") { m.change { it.copy(online = true) } } }
}

/** Who made the map. Its makers ask for this; it is there when the map opens and then goes away. */
@Composable
private fun Credit(dark: Boolean, modifier: Modifier) {
    var on by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { delay(3500); on = false }
    AnimatedVisibility(on, modifier, fadeIn(), fadeOut(tween(700))) { Words(dark) }
}

@Composable
private fun Words(dark: Boolean) =
    Text(Maps.CREDITS, Modifier.background((if (dark) Color.Black else Color.White).copy(alpha = .45f), CircleShape).padding(horizontal = 7.dp, vertical = 1.dp), if (dark) Color(0xFFDDDDDD) else Color(0xFF333333), fontSize = 9.sp, lineHeight = 12.sp)

/** All photos on the map. A tap on one opens it, a tap on several shows them. */
@Composable
fun MapPage(m: Model, p: Page.Map) {
    if (!m.prefs.online) return Off(m, p)
    val all = places(m, 600)
    val look = p.look ?: remember(all != null) {
        val s = p.at?.let { Triple(it[0], it[1], 14.5) } ?: m.spot ?: all?.let { a -> a.home() ?: Triple(20.0, 40.0, 1.0) }
        s?.let { Look(it.first, it.second, it.third) }.also { p.look = it }
    } ?: return
    var looks by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        LiveMap(m, look, all, Modifier.fillMaxSize()) { c ->
            if (p.going) return@LiveMap
            val ids = c.list.map { all!!.ids[it] }
            if (ids.size == 1) m.viewer = ViewerState(m, { m.shown.filter { it.id == ids[0] } }, ids[0], null)
            else m.open(Page.Photos(m, "set", title(m, ids), ids))
        }
        Box(Modifier.clockRoom().padding(12.dp)) { Round(Ic.ArrowBack, "Back") { p.leave() } }
        Box(Modifier.align(Alignment.BottomCenter).footRoom().padding(start = 12.dp, end = 12.dp, bottom = 22.dp).fillMaxWidth(), Alignment.Center) {
            // counted when the map rests, not on every step of the way
            val here by produceState<List<Long>?>(null, all, look) {
                snapshotFlow { if (look.moving || look.width == 0.0) null else listOf(look.lat, look.lon, look.zoom, look.width) }.collectLatest { s ->
                    if (s != null && all != null) value = withContext(Dispatchers.Default) { (0 until all.n).filter { look.sees(all.x[it], all.y[it]) }.map { all.ids[it] } }
                }
            }
            val some = here
            if (some != null) Row(
                Modifier.shadow(4.dp, CircleShape).height(46.dp).background(scheme.surfaceContainerLow, CircleShape).clip(CircleShape)
                    .clickable(some.isNotEmpty()) { if (!p.going) m.open(Page.Photos(m, "set", title(m, some), some)) }.padding(start = 18.dp, end = 20.dp),
                Arrangement.spacedBy(9.dp), Alignment.CenterVertically
            ) {
                Sym(if (some.isEmpty()) Ic.LocationOn else Ic.PhotoLibrary, true, 20.dp, scheme.primary)
                Text(when { look.failed -> "The map can’t load right now"; all?.n == 0 -> "No photo knows its place yet"; some.isEmpty() -> "Nothing here"; else -> "${count(some.size, "item")} here" }, color = scheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight(600))
            }
            Box(Modifier.align(Alignment.CenterEnd)) { Round(Ic.Palette, "Map look") { looks = true } }
        }
        Credit(paper(m).dark, Modifier.align(Alignment.BottomCenter).footRoom().padding(bottom = 4.dp))
    }
    // nothing gets darker behind it, so the map shows its new look at once
    if (looks) ModalBottomSheet({ looks = false }, sheetState = rememberModalBottomSheetState(true), scrimColor = Color.Transparent) {
        Text("Map look", Modifier.padding(start = 24.dp, bottom = 14.dp), scheme.onSurface, fontSize = 20.sp, fontWeight = FontWeight(650))
        Looks(m, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 20.dp))
    }
}

/** The town most of these photos were taken in. */
private fun title(m: Model, ids: List<Long>): String =
    ids.mapNotNull { m.info.place(it) }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.let { Cities.town(it.key) }?.ifEmpty { null } ?: "On the map"

/** Choosing where a photo was taken: the map moves under a pin that stays in the middle, or a search takes it there. */
@Composable
fun WherePage(m: Model, p: Page.Where) {
    if (!m.prefs.online) return Off(m, p)
    val it = m.item(p.id)
    LaunchedEffect(it == null) { if (it == null) p.leave() }
    if (it == null) return
    // photos taken around the same time are a good guess for one without a place
    val near by produceState<List<Spot>?>(null, p) {
        value = withContext(Dispatchers.Default) {
            val seen = LinkedHashMap<String, Spot>()
            for (o in m.shown.asSequence().filter { o -> o.id != p.id }.sortedBy { o -> abs(o.date - it.date) }) {
                val at = m.info.at(o.id) ?: continue
                val name = m.info.place(o.id) ?: continue
                seen.getOrPut(name) { Spot(name, at[0], at[1], "Taken ${Dates.day(o.day)}") }
                if (seen.size == 6) break
            }
            seen.values.toList()
        }
    }
    val look = p.look ?: remember(near != null) {
        val s = p.at?.let { Triple(it[0], it[1], 15.5) } ?: near?.let { n -> n.firstOrNull()?.let { Triple(it.lat, it.lon, 12.0) } ?: Triple(20.0, 40.0, 1.0) }
        s?.let { Look(it.first, it.second, it.third) }.also { p.look = it }
    } ?: return
    var text by remember { mutableStateOf("") }
    var typing by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val field = remember { FocusRequester() }
    val hits by produceState<List<Spot>?>(null, text) {
        value = if (text.isBlank()) null else { delay(if (value == null) 60 else 260); m.info.find(text, doubleArrayOf(look.lat, look.lon)) }
    }
    fun fly(s: Spot) {
        focus.clearFocus()
        // a whole town needs less zoom than a street or a spot
        look.go(s.lat, s.lon, if (s.line == null) 12.5 else 16.5)
        p.spot = null
    }
    // the address is asked for when the map has come to rest
    LaunchedEffect(look) {
        snapshotFlow { if (look.moving) null else look.lat to look.lon }.collectLatest { at ->
            if (at == null) return@collectLatest
            if (p.spot?.let { s -> abs(s.lat - at.first) < 1e-6 && abs(s.lon - at.second) < 1e-6 } == true) return@collectLatest
            delay(260)
            p.spot = m.info.address(at.first, at.second)
        }
    }
    Box(Modifier.fillMaxSize()) {
        LiveMap(m, look, null, Modifier.fillMaxSize())
        // the pin: its tip is the middle of the map, and it lifts while the map moves
        val lift by animateDpAsState(if (look.moving) 9.dp else 0.dp, label = "lift")
        Box(Modifier.align(Alignment.Center).size(8.dp, 4.dp).background(Color(0x55000000), CircleShape))
        Sym(Ic.LocationOn, true, 52.dp, scheme.primary, "Location", Modifier.align(Alignment.Center).offset(y = (-22).dp - lift))
        Column(Modifier.clockRoom().padding(12.dp).widthIn(max = 560.dp).align(Alignment.TopCenter)) {
            Row(Modifier.shadow(4.dp, CircleShape).fillMaxWidth().height(54.dp).background(scheme.surfaceContainerLow, CircleShape).padding(start = 4.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Knob(Ic.ArrowBack, "Back") { if (typing) { focus.clearFocus(); text = "" } else p.leave() }
                BasicTextField(
                    text, { t -> text = t.replace("\n", " ") }, Modifier.weight(1f).padding(start = 4.dp).focusRequester(field).onFocusChanged { f -> typing = f.isFocused }, singleLine = true, cursorBrush = SolidColor(scheme.primary),
                    textStyle = TextStyle(scheme.onSurface, fontSize = 15.5.sp, fontFamily = Sans), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions { hits?.firstOrNull()?.let(::fly) },
                    decorationBox = { f -> Box(contentAlignment = Alignment.CenterStart) { if (text.isEmpty()) Text("Place, coordinates or plus code", color = scheme.onSurfaceVariant, fontSize = 15.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis); f() } }
                )
                if (text.isNotEmpty()) Knob(Ic.Close, "Clear") { text = ""; field.requestFocus() }
            }
            val list = hits ?: near.orEmpty().takeIf { text.isBlank() }
            AnimatedVisibility(typing && list != null, enter = fadeIn(), exit = fadeOut()) {
                LazyColumn(Modifier.padding(top = 8.dp).shadow(4.dp, RoundedCornerShape(26.dp)).fillMaxWidth().heightIn(max = 300.dp).background(scheme.surfaceContainerLow, RoundedCornerShape(26.dp)).clip(RoundedCornerShape(26.dp)).padding(vertical = 8.dp)) {
                    if (hits == null && !near.isNullOrEmpty()) item { Text("Taken around then", Modifier.padding(start = 20.dp, top = 6.dp, bottom = 4.dp), scheme.primary, fontSize = 13.sp, fontWeight = FontWeight(600)) }
                    if (list.isNullOrEmpty()) item { Text(if (hits == null) "Type a town, an address, “6.0245, 80.2194” or “26F9+RQ Galle”." else "Nothing found", Modifier.padding(horizontal = 20.dp, vertical = 10.dp), scheme.onSurfaceVariant, fontSize = 14.5.sp, lineHeight = 20.sp) }
                    items(list.orEmpty()) { s ->
                        Row(Modifier.fillMaxWidth().clickable { fly(s) }.heightIn(min = 54.dp).padding(horizontal = 20.dp, vertical = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                            Sym(Ic.LocationOn, size = 21.dp, tint = scheme.primary)
                            Column {
                                val town = Cities.town(s.name)
                                Text(town.ifEmpty { "Coordinates" }, color = scheme.onSurface, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight(600), maxLines = 1)
                                Text(s.line ?: Cities.country(s.name).ifEmpty { Coordinates.text(s.lat, s.lon) }, color = scheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).footRoom().padding(12.dp).widthIn(max = 560.dp).fillMaxWidth()) {
            Credit(paper(m).dark, Modifier.padding(start = 10.dp, bottom = 8.dp))
            Column(Modifier.shadow(6.dp, RoundedCornerShape(28.dp)).fillMaxWidth().background(scheme.surfaceContainerLow, RoundedCornerShape(28.dp)).padding(start = 18.dp, end = 12.dp, top = 14.dp, bottom = 12.dp)) {
                val s = p.spot?.takeIf { !look.moving }
                Text(s?.let { Cities.full(it.name).ifEmpty { "No town near here" } } ?: "Finding the place…", Modifier.padding(end = 6.dp), if (s == null) scheme.onSurfaceVariant else scheme.onSurface, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight(650), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(s?.line ?: "Move the map to put the pin in the right place", Modifier.padding(end = 6.dp, top = 1.dp), scheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        val a by remember(look) { derivedStateOf { Coordinates.text(look.lat, look.lon) } }
                        val b by remember(look) { derivedStateOf { Plus.encode(look.lat, look.lon) } }
                        Text(a, color = scheme.onSurface, fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight(500), maxLines = 1)
                        Text(b, color = scheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1)
                    }
                    Act("Save", null, !look.moving && !p.going) {
                        m.edit(it, place = doubleArrayOf(look.lat, look.lon))
                        p.leave()
                    }
                }
            }
        }
        if (look.failed) Text("The map can’t load right now", Modifier.align(Alignment.Center).offset(y = 60.dp).background(scheme.inverseSurface, CircleShape).padding(horizontal = 16.dp, vertical = 8.dp), scheme.inverseOnSurface, fontSize = 13.5.sp)
    }
}

/** The one button of a window, always at its bottom right: "Edit" first, "Save" in the same place later. */
@Composable
fun Act(text: String, icon: Icon?, on: Boolean = true, click: () -> Unit) =
    Button(click, Modifier.height(46.dp).widthIn(min = 108.dp), on, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp)) {
        if (icon != null) { Sym(icon, true, 19.dp, scheme.onPrimary); Box(Modifier.size(8.dp)) }
        Text(text, fontSize = 15.5.sp, fontWeight = FontWeight(600))
    }
