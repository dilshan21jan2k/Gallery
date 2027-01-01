package com.surge.gallery.ui

import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.surge.gallery.Hands
import com.surge.gallery.Model
import com.surge.gallery.data.Item
import com.surge.gallery.data.albumName
import com.surge.gallery.image.Cities
import com.surge.gallery.image.Coordinates
import com.surge.gallery.image.Details
import com.surge.gallery.image.Flat
import com.surge.gallery.image.Meta
import com.surge.gallery.image.Spot
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** The lower half of the screen with everything about the photo. It moves together with the photo, see [ViewerState.info]. */
@Composable
fun BoxScope.Panel(m: Model, v: ViewerState, lift: (Boolean, Float) -> Unit) {
    val den = LocalDensity.current
    val d = den.density
    val go by rememberUpdatedState(lift)
    var seen by remember(v) { mutableStateOf(v.told) }
    // set up in a quiet moment, so that it is there at once when a finger pulls, but never in the way of the next swipe
    LaunchedEffect(v) { snapshotFlow { v.told to (v.info > 0f) }.collectLatest { (it, open) -> if (it != null && it != seen) { if (!open) { delay(200); Hands.rest(); snapshotFlow { v.still || v.info > 0f }.first { x -> x } }; seen = it } } }
    val it = seen ?: return
    val up by remember(v) { derivedStateOf { v.info > 0f } }
    val keys = WindowInsets.ime
    val pull = remember(v) {
        object : NestedScrollConnection {
            private fun move(dy: Float) { v.still = false; v.info = (v.info - dy / (v.size.height / 2)).coerceIn(0f, 1f) }
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (v.edit || v.info >= 1f || source != NestedScrollSource.UserInput) return Offset.Zero
                move(available.y)
                return Offset(0f, available.y)
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (v.edit || available.y <= 0 || source != NestedScrollSource.UserInput) return Offset.Zero
                move(available.y)
                return Offset(0f, available.y)
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                if (v.edit || v.info >= 1f) return Velocity.Zero
                go(if (abs(available.y) > 380 * d) available.y < 0 else v.info > .6f, available.y)
                return available
            }
        }
    }
    val wide = v.wide
    val shape = if (wide) RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    Box(
        Modifier.align(if (wide) Alignment.CenterEnd else Alignment.BottomCenter)
            .size((v.size.width / d / if (wide) 2 else 1).dp, (v.size.height / d / if (wide) 1 else 2).dp)
            .graphicsLayer {
                val gone = 1 - v.info
                if (wide) translationX = gone * size.width else translationY = gone * size.height - keys.getBottom(den) * v.info
                this.shape = shape; clip = true
            }.background(scheme.surfaceContainerLow).then(if (up) Modifier.pointerInput(Unit) { } else Modifier.silent(true)).nestedScroll(pull)
    ) {
        Column(Modifier.fillMaxSize().then(if (wide) Modifier.clockRoom() else Modifier)) {
            Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 9.dp, bottom = 5.dp).size(34.dp, 4.dp).background(scheme.outlineVariant, CircleShape))
            val more by produceState<Details?>(null, it) { value = withContext(Dispatchers.IO) { runCatching { Meta.details(it, m.vault) }.getOrNull() } }
            if (v.edit && it.id != 0L) key(it.id) { Edit(m, v, it, more) } else Facts(m, v, it, more)
        }
    }
}

/** Shares the height there is among its parts. When that is less than they [need], it can be scrolled instead. */
@Composable
private fun Fill(need: Dp, modifier: Modifier, gap: Dp = 8.dp, content: @Composable ColumnScope.() -> Unit) = BoxWithConstraints(modifier) {
    val h = maxOf(maxHeight, need * LocalDensity.current.fontScale.coerceAtLeast(1f))
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).height(h), Arrangement.spacedBy(gap), content = content)
}

/** Where this photo was taken; what was changed a moment ago counts more than what was read from the file before. */
@Composable
private fun spot(m: Model, it: Item, x: Details?): DoubleArray? {
    m.info.rev
    return if (m.info.knows(it.id)) m.info.at(it.id) else x?.lat?.let { a -> doubleArrayOf(a, x.lon!!) }
}

/** Where the file is, the way a file manager says it: "Internal storage/DCIM/Camera". */
fun folder(dir: String): String {
    val own = if (dir.startsWith("/storage/emulated/")) dir.split('/').take(4).joinToString("/") else Environment.getExternalStorageDirectory().path
    if (dir == own || dir.startsWith("$own/")) return "Internal storage" + dir.removePrefix(own)
    val card = dir.removePrefix("/storage/")
    return if (card == dir) dir else "SD card" + card.removePrefix(card.substringBefore('/'))
}

@Composable
private fun Facts(m: Model, v: ViewerState, it: Item, x: Details?) {
    val ctx = LocalContext.current
    val at = spot(m, it, x)
    val own = it.id != 0L
    val can = own && Meta.can(it)
    // maps are only asked for when someone looks at them, and not while the window still comes up
    var up by remember(v) { mutableStateOf(false) }
    LaunchedEffect(v) { snapshotFlow { v.info > .02f && v.still }.collect { x -> if (x) up = true else if (v.info <= .02f) up = false } }
    val kind = when { it.video -> "Video, ${Dates.length(it.dur)}"; it.motion -> "Motion photo"; it.gif -> "GIF"; it.svg -> "SVG drawing"; it.raw -> "RAW photo"; it.w.toLong() * it.h >= 1_000_000 -> "Photo, %.0f MP".format(it.w.toLong() * it.h / 1e6); else -> "Photo" }
    val size = if (it.w > 0) "${it.w} × ${it.h}" else null
    // all of the same height, so the card looks like one thing
    val h = 56.dp * LocalDensity.current.fontScale.coerceIn(1f, 2f)
    val rows = if (own) 4 else 3
    // a pull anywhere on it moves the window
    Column(Modifier.fillMaxSize().scrollable(rememberScrollableState { 0f }, Orientation.Vertical).footRoom().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
        Fill((h * rows + 3.dp * (rows - 1) + 114.dp) / LocalDensity.current.fontScale.coerceAtLeast(1f), Modifier.weight(1f), 8.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val row = Modifier.fillMaxWidth().height(h)
                Fact(Ic.Event, "${Dates.name(it.day)}, ${Dates.time(ctx, it.date)}", Dates.full(it.day), row, first = true)
                Fact(if (it.video) Ic.Videocam else Ic.Photo, it.name, listOfNotNull(kind, size, Formatter.formatShortFileSize(ctx, it.size)).joinToString(", "), row)
                when {
                    // still reading
                    x == null -> Fact(Ic.PhotoCamera, "", null, row, last = !own)
                    x.camera == null && x.shot == null -> Fact(Ic.PhotoCamera, "Unknown camera", "Not stored in this file", row, last = !own)
                    else -> Fact(Ic.PhotoCamera, x.camera ?: "Camera", x.shot, row, last = !own)
                }
                if (own) Fact(if (it.vault != null) Ic.ShieldLock else Ic.Folder, albumName(it.dir), if (it.vault != null) "In Private, encrypted" else folder(it.dir), row, last = true, start = true)
            }
            Place(m, v, it, at, own, can, up, Modifier.weight(1f).fillMaxWidth())
        }
    }
}

/** The outline of a map that makes room for something [cut] large at its bottom right: all corners are [r], and the one that goes inwards is [q]. */
class Bay(private val cut: IntSize, private val r: Float, private val q: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = Outline.Generic(path(size))

    fun path(size: Size) = Path().apply {
        val w = size.width
        val h = size.height
        val x = w - cut.width
        val y = h - cut.height
        fun turn(cx: Float, cy: Float, r: Float, from: Float, by: Float) = arcTo(Rect(cx - r, cy - r, cx + r, cy + r), from, by, false)
        moveTo(0f, r)
        turn(r, r, r, 180f, 90f)
        turn(w - r, r, r, 270f, 90f)
        if (cut.width <= 0 || cut.height <= 0) turn(w - r, h - r, r, 0f, 90f)
        else {
            // out of the way downwards, in at the bay, and out again at the bottom
            val a = r.coerceAtMost(cut.height / 2f)
            turn(w - a, y - a, a, 0f, 90f)
            val i = q.coerceAtMost(cut.height - a)
            turn(x + i, y + i, i, 270f, -90f)
            turn(x - a, h - a, a, 0f, 90f)
        }
        turn(r, h - r, r, 90f, 90f)
        close()
    }
}

/** The map below the facts, down to the bottom of the window. The button to edit sits in a bay of it. */
@Composable
private fun Place(m: Model, v: ViewerState, it: Item, at: DoubleArray?, own: Boolean, can: Boolean, up: Boolean, modifier: Modifier) = Box(modifier) {
    val ctx = LocalContext.current
    val d = LocalDensity.current.density
    val gap = 8.dp
    var button by remember { mutableStateOf(IntSize((108 * d).toInt(), (46 * d).toInt())) }
    val shape = remember(button, own, d) {
        val g = (gap.value * d).toInt()
        if (own) Bay(IntSize(button.width + g, button.height + g), 22 * d, button.height / 2f + g) else Bay(IntSize.Zero, 22 * d, 0f)
    }
    val line = scheme.surfaceContainerHigh
    Box(Modifier.fillMaxSize().drawWithCache {
        val p = shape.path(size)
        val s = Stroke(2.dp.toPx())
        onDrawWithContent { drawContent(); drawPath(p, line, style = s) }
    }.clip(shape).then(
        if (at != null) Modifier.clickable(onClickLabel = "Open the map") { m.open(Page.Map(at)) } else if (can) Modifier.clickable(onClickLabel = "Choose a location") { m.open(Page.Where(it.id, null)) } else Modifier
    )) {
        if (at != null) PlaceMap(m, it, at, up, Modifier.fillMaxSize())
        else {
            Nowhere(m)
            Row(Modifier.align(Alignment.Center).padding(bottom = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Sym(Ic.LocationOff, true, 20.dp, scheme.onSurfaceVariant)
                Text("No location", color = scheme.onSurfaceVariant, fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight(600), maxLines = 1)
            }
        }
    }
    if (at != null) {
        Row(
            Modifier.align(Alignment.BottomStart).padding(start = 9.dp, bottom = 9.dp, end = if (own) with(LocalDensity.current) { button.width.toDp() } + gap + 9.dp else 9.dp).height(25.dp).clip(CircleShape).background(scheme.primary)
                .then(if (can) Modifier.clickable(onClickLabel = "Change the location") { m.open(Page.Where(it.id, at)) } else Modifier).padding(start = 7.dp, end = 10.dp),
            Arrangement.spacedBy(4.dp), Alignment.CenterVertically
        ) {
            Sym(Ic.LocationOn, true, 13.dp, scheme.onPrimary)
            Text(m.info.place(it.id)?.let(Cities::full)?.ifEmpty { null } ?: Coordinates.text(at[0], at[1], 4), Modifier.weight(1f, false), scheme.onPrimary, fontSize = 11.5.sp, lineHeight = 15.sp, fontWeight = FontWeight(600), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.align(Alignment.TopEnd).padding(9.dp).size(34.dp).clip(CircleShape).background(scheme.primary).clickable {
            val p = "%.6f,%.6f".format(Locale.US, at[0], at[1])
            try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$p?q=$p"))) } catch (e: Exception) { m.say("No maps app found") }
        }, Alignment.Center) { Sym(Ic.OpenInNew, size = 18.dp, tint = scheme.onPrimary, label = "Open in Maps") }
    }
    if (own) Box(Modifier.align(Alignment.BottomEnd).onSizeChanged { button = it }) { Act("Edit", Ic.Edit) { v.edit = true } }
}

/** The part of the map around a photo, with the photo in a pin. */
@Composable
private fun PlaceMap(m: Model, it: Item, at: DoubleArray, load: Boolean, modifier: Modifier, zoom: Double = 13.0, photo: Boolean = true) {
    // the pin stands above its spot, so the spot goes below the middle
    val aim = remember(at[0], at[1], zoom, photo) { { _: Float, _: Float -> Triple(Flat.lat((Flat.y(at[0]) - (if (photo) 26 else 12) / Flat.size(zoom)).coerceIn(0.0, 1.0)), at[1], zoom) } }
    StillMap(m, modifier, load, keep = it.vault == null, aim = aim) { lie ->
        if (photo) StillPin(m, it, 1, lie.at(at[0], at[1]))
        else lie.at(at[0], at[1]).let { o -> Sym(Ic.LocationOn, true, 36.dp, scheme.primary, modifier = Modifier.align(Alignment.TopStart).offset((o.x - 18).dp, (o.y - 33).dp)) }
    }
}

/** One piece of the card with the facts, round where the card begins or ends. [start] cuts a long second line at its start, as the end of a path says more. */
@Composable
private fun Fact(icon: Icon, title: String, sub: String?, modifier: Modifier, first: Boolean = false, last: Boolean = false, start: Boolean = false) {
    val a = if (first) 22.dp else 5.dp
    val b = if (last) 22.dp else 5.dp
    Row(modifier.background(scheme.surfaceContainerHigh, RoundedCornerShape(a, a, b, b)).padding(horizontal = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Sym(icon, true, 22.dp, scheme.primary)
        Column(Modifier.weight(1f)) {
            Text(title, color = scheme.onSurface, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight(600), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            if (!sub.isNullOrEmpty()) Text(sub, color = scheme.onSurfaceVariant, fontSize = 12.5.sp, lineHeight = 16.sp, maxLines = 1, overflow = if (start) TextOverflow.StartEllipsis else TextOverflow.Ellipsis)
        }
    }
}

/* ---------- editing ---------- */

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Edit(m: Model, v: ViewerState, it: Item, x: Details?) {
    val ctx = LocalContext.current
    val zone = ZoneId.systemDefault()
    val base = it.name.substringBeforeLast('.')
    val ext = it.name.removePrefix(base)
    val old = remember { LocalDateTime.ofInstant(Instant.ofEpochMilli(it.date), zone) }
    var name by remember { mutableStateOf(base) }
    var at by remember { mutableStateOf(old) }
    var pick by remember { mutableStateOf(0) }
    val spot = spot(m, it, x)
    var none by remember(spot?.get(0), spot?.get(1)) { mutableStateOf(false) }
    val can = Meta.can(it)
    val dates = can || Meta.byFile(it)
    val bad = if (name.trim() != base) m.badName(it, name.trim()) else null
    val changed = name.trim() != base || at != old || none
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxSize().footRoom().padding(start = 16.dp, end = 16.dp, bottom = 10.dp)) {
        Box(Modifier.padding(start = 4.dp, bottom = 8.dp)) { Title("Edit details", 17) }
        Fill(if (can) 226.dp else 132.dp, Modifier.weight(1f)) {
            val row = (if (can) Modifier.weight(.86f) else Modifier.weight(1f, false).heightIn(max = 96.dp).fillMaxHeight()).fillMaxWidth()
            Field(Ic.TextFields, "Name", row) {
                BasicTextField(
                    name, { n -> name = n.replace("\n", "") }, Modifier.weight(1f), singleLine = true, cursorBrush = SolidColor(scheme.primary), textStyle = TextStyle(scheme.onSurface, fontSize = 15.5.sp, fontFamily = Sans, fontWeight = FontWeight(500)),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions { focus.clearFocus() }
                )
                Text(ext, color = scheme.onSurfaceVariant, fontSize = 15.sp)
            }
            Row(row, Arrangement.spacedBy(8.dp)) {
                Field(Ic.Event, "Date", Modifier.weight(1f).fillMaxHeight(), dates, { focus.clearFocus(); pick = 1 }) { Value(Dates.long(at.toLocalDate())) }
                Field(Ic.Schedule, "Time", Modifier.weight(1f).fillMaxHeight(), dates, { focus.clearFocus(); pick = 2 }) { Value(Dates.time(ctx, at.atZone(zone).toInstant().toEpochMilli())) }
            }
            if (can) {
                val here = spot?.takeIf { !none }
                Row(
                    Modifier.weight(1.8f).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(scheme.surfaceContainerHigh).clickable(onClickLabel = "Choose on the map") { focus.clearFocus(); m.open(Page.Where(it.id, here)) }.padding(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f).fillMaxHeight().padding(start = 9.dp, top = 6.dp, bottom = 2.dp, end = 6.dp), Arrangement.SpaceBetween) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Sym(if (here == null) Ic.AddLocationAlt else Ic.LocationOn, size = 21.dp, tint = scheme.primary, modifier = Modifier.padding(top = 7.dp))
                            Column {
                                Text("Location", color = scheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 16.sp)
                                Value(if (here == null) "Not set" else m.info.place(it.id)?.let(Cities::full)?.ifEmpty { null } ?: "Unnamed place")
                                Text(if (here == null) "Tap to choose it on a map" else Coordinates.text(here[0], here[1], 4), color = scheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1)
                            }
                        }
                        if (here != null) Text("Remove", Modifier.padding(start = 21.dp).clip(CircleShape).clickable { none = true }.padding(horizontal = 12.dp, vertical = 6.dp), scheme.primary, fontSize = 13.5.sp, lineHeight = 17.sp, fontWeight = FontWeight(600))
                    }
                    Box(Modifier.weight(.86f).fillMaxHeight().clip(RoundedCornerShape(15.dp)), Alignment.Center) {
                        if (here != null) PlaceMap(m, it, here, true, Modifier.fillMaxSize(), 12.5, false)
                        else {
                            StillMap(m, Modifier.fillMaxSize(), false, aim = { _, _ -> Triple(0.0, 0.0, 1.0) })
                            Box(Modifier.size(42.dp).background(scheme.secondaryContainer, CircleShape), Alignment.Center) { Sym(Ic.AddLocationAlt, true, 22.dp, scheme.onSecondaryContainer) }
                        }
                    }
                }
            } else Text(
                if (dates) "This kind of file can’t hold a location. The date is changed on the file itself." else "Only the name can be changed for this kind of file.",
                Modifier.padding(horizontal = 6.dp), scheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp
            )
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 46.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ v.edit = false }, Modifier.height(46.dp)) { Text("Cancel", fontSize = 15.sp, fontWeight = FontWeight(600)) }
            Text(bad.orEmpty(), Modifier.weight(1f).padding(horizontal = 8.dp), scheme.error, fontSize = 12.5.sp, lineHeight = 16.sp, maxLines = 2)
            Act("Save", null, changed && bad == null) {
                v.edit = false
                m.edit(it, name.trim().takeIf { n -> n != base }, at.takeIf { t -> t != old }?.atZone(zone)?.toInstant()?.toEpochMilli(), null, none)
            }
        }
    }
    if (pick == 1) {
        val s = rememberDatePickerState(at.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog({ pick = 0 }, {
            TextButton({
                s.selectedDateMillis?.let { ms -> at = LocalDateTime.of(Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate(), at.toLocalTime()) }
                pick = 0
            }) { Text("OK") }
        }, dismissButton = { TextButton({ pick = 0 }) { Text("Cancel") } }) { DatePicker(s) }
    }
    if (pick == 2) {
        val s = rememberTimePickerState(at.hour, at.minute, DateFormat.is24HourFormat(ctx))
        TimePickerDialog({ pick = 0 }, {
            TextButton({
                if (s.hour != at.hour || s.minute != at.minute) at = at.withHour(s.hour).withMinute(s.minute).withSecond(0).withNano(0)
                pick = 0
            }) { Text("OK") }
        }, { Text("Time", Modifier.padding(bottom = 14.dp), fontSize = 14.sp) }, dismissButton = { TextButton({ pick = 0 }) { Text("Cancel") } }) { TimePicker(s) }
    }
}

@Composable
private fun Value(text: String, modifier: Modifier = Modifier) = Text(text, modifier, scheme.onSurface, fontSize = 15.5.sp, lineHeight = 20.sp, fontWeight = FontWeight(500), maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
private fun Field(icon: Icon, label: String, modifier: Modifier = Modifier, on: Boolean = true, click: (() -> Unit)? = null, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.clip(RoundedCornerShape(20.dp)).background(scheme.surfaceContainerHigh).then(if (click != null) Modifier.clickable(on, onClick = click) else Modifier)
            .graphicsLayer { alpha = if (on) 1f else .4f }.padding(start = 15.dp, end = 12.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically
    ) {
        Sym(icon, size = 21.dp, tint = scheme.primary)
        Column(Modifier.weight(1f)) {
            Text(label, color = scheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 16.sp)
            Row(verticalAlignment = Alignment.CenterVertically) { content() }
        }
    }
}
