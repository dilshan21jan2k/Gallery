package com.surge.gallery.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.surge.gallery.Model
import com.surge.gallery.count
import com.surge.gallery.data.Entry
import com.surge.gallery.data.Every
import com.surge.gallery.data.Label
import com.surge.gallery.data.Rolls
import com.surge.gallery.data.Safe
import com.surge.gallery.data.albumName
import com.surge.gallery.data.line
import java.security.MessageDigest
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import java.util.Locale

/** "Today, 2:32 PM" */
fun whenText(ctx: Context, time: Long): String {
    val t = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
    return Dates.day(t.year * 10000 + t.monthValue * 100 + t.dayOfMonth) + ", " + Dates.time(ctx, time)
}

/** "People from your Pixel 7 Pro" */
fun com.surge.gallery.data.Cloud.Kept.title() = if (own) "People from this phone" else if (label.phone.isEmpty()) "People from another phone" else "People from your ${label.phone}"

fun Label.about(ctx: Context) = "is from ${phone.ifEmpty { "another phone" }}, ${whenText(ctx, time)}."

/** One line about the backup for the list of settings. */
fun backupLine(ctx: Context, m: Model): String {
    val s = m.cloud.safe
    return when {
        !m.cloud.on -> "Photos and people in Google Drive"
        m.roll.going != null -> "${m.roll.going!!.text}…"
        s.snag.isNotEmpty() || s.roll.snag.isNotEmpty() -> "The last backup didn’t work"
        s.other != null -> "A backup is waiting for you"
        maxOf(s.time, s.roll.time) == 0L -> "No backup yet"
        else -> "Last backup: " + whenText(ctx, maxOf(s.time, s.roll.time))
    }
}

/** How the backup stands and what comes next. */
fun backupState(ctx: Context, m: Model): Pair<String, String> {
    val s = m.cloud.safe
    val r = s.roll
    val going = m.roll.going
    val time = maxOf(s.time, r.time)
    val next = nextText(ctx, s)
    return when {
        !m.cloud.on -> "Backup is off" to "Touch here to back up to Google Drive."
        going != null -> "${going.text}…" to if (going.all > 0) line(ctx, going) else "This takes a moment."
        m.cloud.busy != null -> "${m.cloud.busy}…" to "This takes a moment."
        m.roll.waits != null -> "The backup is waiting" to r.snag.ifEmpty { if (s.wifi && !m.roll.any) "It goes on as soon as there is Wi‑Fi." else "It goes on as soon as there is a network." }
        s.snag.isNotEmpty() || r.snag.isNotEmpty() -> "The last backup didn’t work" to s.snag.ifEmpty { r.snag }
        s.other != null -> "A backup is waiting for you" to "Touch here to restore it."
        time == 0L -> "No backup yet" to if (next != null) "The first one comes $next." else "Touch here to start it."
        else -> "Last backup: " + whenText(ctx, time) to listOfNotNull(if (r.count > 0) "${count(r.count, "file")} in Google Drive." else null, next?.let { "Next one $it." }).joinToString(" ").ifEmpty { "Touch here for more." }
    }
}

/** The end of the More tab: a few words on the backup, which lead to its settings. */
@Composable
fun BackupWords(m: Model, modifier: Modifier) {
    val (a, b) = backupState(LocalContext.current, m)
    Column(
        modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(16.dp)).clickable(onClickLabel = "Open the backup settings", role = Role.Button) { m.open(Page.Setting(Setting.BACKUP)) }.padding(horizontal = 6.dp),
        Arrangement.Center
    ) {
        Text(a, color = scheme.onSurface, fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight(600), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(b, color = scheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun bytes(ctx: Context, n: Long) = Formatter.formatShortFileSize(ctx, n)

/** When the next backup is due: "tomorrow at 2:00 AM", "on Sunday at 2:00 AM" */
fun nextText(ctx: Context, s: Safe, now: Long = System.currentTimeMillis()): String? {
    val due = Rolls.due(s) ?: return null
    if (due <= now) return if (s.power) "as soon as the phone is charging" + if (s.wifi) " and on Wi‑Fi" else "" else if (s.wifi) "as soon as there is Wi‑Fi" else "in a moment"
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochMilli(due).atZone(zone).toLocalDate()
    val days = ChronoUnit.DAYS.between(Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), day).toInt()
    return when { days == 0 -> "today"; days == 1 -> "tomorrow"; days < 7 -> "on " + dayName(day.dayOfWeek); else -> "on " + day.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(Locale.getDefault(), "MMMMd"))) } + " at " + Dates.time(ctx, due)
}

private fun dayName(d: DayOfWeek, style: java.time.format.TextStyle = java.time.format.TextStyle.FULL) = d.getDisplayName(style, Locale.getDefault())
private fun clock(ctx: Context, minutes: Int) = Dates.time(ctx, LocalDate.now().atTime(minutes / 60 % 24, minutes % 60).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
/** "1st", "22nd" */
fun nth(n: Int) = "$n" + when { n % 100 in 11..13 -> "th"; n % 10 == 1 -> "st"; n % 10 == 2 -> "nd"; n % 10 == 3 -> "rd"; else -> "th" }

/** "Every Sunday at 2:00 AM" */
fun oftenText(ctx: Context, s: Safe): String {
    val at = clock(ctx, s.at)
    return when (s.every) {
        Every.HAND -> s.every.text
        Every.SIX -> "${s.every.text}, starting at $at"
        Every.TWELVE -> "Every day at ${clock(ctx, s.at % 720)} and ${clock(ctx, s.at % 720 + 720)}"
        Every.WEEK -> "Every ${dayName(DayOfWeek.of(s.weekday))} at $at"
        Every.MONTH -> "On the ${nth(s.date)} of every month at $at"
        else -> "${s.every.text} at $at"
    }
}

fun LazyListScope.backup(m: Model) {
    item(key = "state") { State(m) }
    if (!m.cloud.on) {
        item { Section("What you can back up") }
        item { Entry(Ic.PhotoLibrary, "Photos and videos", "Albums you choose, as original files", 0, 2, end = null) }
        item { Entry(Ic.Groups, "People", "Names and faces, encrypted with your password", 1, 2, end = null) }
        item { Section("Do you have a backup already?") }
        item { Entry(Ic.Smartphone, "From this phone or an older one", "Choose the same Google account, and it shows up", 0, 1, end = null) }
        return
    }
    item { Section("Photos and videos") }
    item {
        val ctx = LocalContext.current
        val s = m.cloud.safe
        val lib = m.lib
        val (n, size) = remember(lib, s.albums) { s.albums.mapNotNull { lib?.albums?.get(it) }.let { l -> l.sumOf { it.size } to l.sumOf { a -> a.sumOf { it.size } } } }
        Entry(Ic.PhotoLibrary, "Albums", if (s.albums.isEmpty()) "None chosen yet" else "${count(s.albums.size, "album")}, ${count(n, "item")}, ${bytes(ctx, size)}", 0, 4, click = { m.open(Page.Chosen(s.albums, s.fresh)) })
    }
    item { val ctx = LocalContext.current; val s = m.cloud.safe; Entry(Ic.EventRepeat, "How often", oftenText(ctx, s), 1, 4, click = { m.open(Page.Often()) }) }
    item { val s = m.cloud.safe; Toggle(Ic.BatteryChargingFull, "Only while charging", "“Back up now” works at any time", s.power, 2, 4) { on -> m.cloud.set { it.copy(power = on) } } }
    item { Entry(Ic.DeleteSweep, "Sync deletions", "Removes what you deleted on the phone", 3, 4, click = { m.compare() }) }
    item { Section("People") }
    item {
        val ctx = LocalContext.current
        val s = m.cloud.safe
        Toggle(Ic.Groups, "Names and faces", if (s.time > 0) "Every day. Last: ${whenText(ctx, s.time)}" else "Every day, encrypted", s.daily && m.cloud.ready, 0, 2) { on -> if (on && !m.cloud.ready) m.backupWord() else m.cloud.set { it.copy(daily = on) } }
    }
    item { Entry(Ic.Key, "Password of this phone", if (!m.cloud.ready) "None yet. Tap to choose one" else if (m.cloud.safe.own) "Your own. Tap to change" else "The one from the start. Tap to choose your own", 1, 2, click = { m.backupWord() }) }
    item { Section("Google Drive") }
    item {
        val ctx = LocalContext.current
        val s = m.cloud.safe
        Entry(Ic.AccountCircle, "Google account", s.mail + if (s.used <= 0) "" else if (s.limit > 0) "\n${bytes(ctx, s.used)} of ${bytes(ctx, s.limit)} used" else "\n${bytes(ctx, s.used)} used", 0, if (s.folder.isEmpty()) 2 else 3) {
            Small("Disconnect", m.cloud.busy == null && m.roll.going == null) { m.disconnect() }
        }
    }
    item { val s = m.cloud.safe; Toggle(Ic.Wifi, "Only on Wi‑Fi", "“Back up now” asks before mobile data", s.wifi, 1, if (s.folder.isEmpty()) 2 else 3) { on -> m.cloud.set { it.copy(wifi = on) } } }
    item {
        val ctx = LocalContext.current
        val folder = m.cloud.safe.folder
        if (folder.isNotEmpty()) Entry(Ic.Folder, "Backups › Gallery backup", "One folder for each album, in Google Drive", 2, 3, click = { m.web(ctx, "https://drive.google.com/drive/folders/$folder") }) { Sym(Ic.OpenInNew, size = 20.dp, tint = scheme.onSurface) }
    }
    item {
        Text(
            "Photos and videos go to Google Drive as they are, without losing quality, and you can open them there. Each one is checked after it arrived. What you delete on this phone stays in the backup until you tap “Sync deletions”; nothing else ever deletes from it. Photos in Private aren’t backed up.\n\nNames, faces, covers and links to contacts are encrypted before they leave this phone. Four digits are quickly guessed by somebody who gets hold of that file, a longer password protects it better.",
            Modifier.padding(start = 8.dp, end = 8.dp, top = 18.dp), scheme.onSurfaceVariant, fontSize = 14.sp, lineHeight = 20.sp
        )
    }
}

/** How things stand, and the two buttons. */
@Composable
private fun State(m: Model) {
    val s = m.cloud.safe
    val r = s.roll
    val busy = m.cloud.busy
    val going = m.roll.going
    val waits = m.roll.waits
    val on = m.cloud.on
    val snag = s.snag.ifEmpty { r.snag }
    val bad = snag.isNotEmpty() && going == null && waits == null
    val time = maxOf(s.time, r.time)
    // albums are chosen, and none of them was backed up so far
    val new = s.albums.isNotEmpty() && r.time == 0L
    val ctx = LocalContext.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(scheme.surfaceContainer).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp).background(if (bad) scheme.errorContainer else scheme.primaryContainer, MaterialShapes.Cookie9Sided.toShape()), Alignment.Center) {
                if (busy != null || going != null) LoadingIndicator(Modifier.size(38.dp), scheme.onPrimaryContainer)
                else Sym(if (waits != null) Ic.HourglassTop else if (bad) Ic.CloudAlert else if (!on) Ic.CloudOff else if (time > 0 && s.other == null && !new && r.left == 0) Ic.CloudDone else Ic.Cloud, true, 27.dp, if (bad) scheme.onErrorContainer else scheme.onPrimaryContainer)
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f).semantics { if (going == null) liveRegion = LiveRegionMode.Polite }) {
                Text(
                    when {
                        going != null -> "${going.text}…"; busy != null -> "$busy…"; waits != null -> if (r.snag.isNotEmpty()) "Trying again soon" else if (s.wifi && !m.roll.any) "Waiting for Wi‑Fi" else "Waiting for a network"; bad -> "That didn’t work"; !on -> "Not connected yet"
                        s.other != null -> "The backup has more people"; r.left > 0 -> "Not finished yet"; new -> "Ready to back up"; time > 0 -> "Backed up"; else -> "No backup yet"
                    }, color = scheme.onSurface, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight(600)
                )
                Text(
                    when {
                        going != null -> if (going.all > 0) line(ctx, going) else "This takes a moment"
                        busy != null -> "This takes a moment"
                        waits != null -> r.snag.ifEmpty { "It starts by itself then" }
                        bad -> snag
                        !on -> "Choose your Google account, and Gallery does the rest"
                        s.other != null -> s.other.run { "${count(people, "name")}, many more than here. Restore them, or replace them with “Back up now”." }
                        r.left > 0 -> "${count(r.left, "file")} still to go" + if (Rolls.due(s) != null) ". It goes on by itself." else ""
                        new -> "Your photos aren’t in Google Drive yet"
                        time > 0 -> whenText(ctx, time) + if (r.bad > 0) ". ${count(r.bad, "file")} couldn’t be saved, they are tried again the next time." else if (s.albums.isEmpty()) ". Choose albums to back up your photos as well." else nextText(ctx, s)?.let { "\nNext: $it" }.orEmpty()
                        else -> if (s.albums.isEmpty() && !s.fresh) "Tap “Back up now” and choose your albums" else "Tap “Back up now” to start"
                    }, Modifier.padding(top = 1.dp), if (bad) scheme.error else scheme.onSurfaceVariant, fontSize = 13.5.sp, lineHeight = 18.sp
                )
            }
        }
        if (going != null && going.all > 0) {
            val part by animateFloatAsState(if (going.size > 0) going.sent.toFloat() / going.size else going.done.toFloat() / going.all.coerceAtLeast(1), tween(300, easing = LinearEasing), label = "part")
            LinearWavyProgressIndicator({ part }, Modifier.padding(top = 16.dp).fillMaxWidth())
        } else AnimatedVisibility(on && time > 0 && s.other == null) {
            Row(Modifier.padding(top = 14.dp).fillMaxWidth(), Arrangement.spacedBy(3.dp)) {
                Fact("%,d".format(r.count), if (r.count == 1) "file" else "files", RoundedCornerShape(18.dp, 6.dp, 6.dp, 18.dp), Modifier.weight(1.25f))
                Fact("%,d".format(s.people), if (s.people == 1) "name" else "names", RoundedCornerShape(6.dp), Modifier.weight(1f))
                Fact(bytes(ctx, r.size + s.size), "size", RoundedCornerShape(6.dp, 18.dp, 18.dp, 6.dp), Modifier.weight(1f))
            }
        }
        Row(Modifier.padding(top = 14.dp).fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            val size = Modifier.weight(1f).heightIn(min = 48.dp)
            if (going != null || waits != null) FilledTonalButton({ m.roll.halt() }, size) { Text("Stop", fontSize = 15.sp) }
            else if (!on) Button({ m.connect() }, size, busy == null) { Text("Connect Google Drive", fontSize = 15.sp, lineHeight = 18.sp, textAlign = TextAlign.Center) }
            else {
                Button({ m.backUp() }, size, busy == null, contentPadding = PaddingValues(horizontal = 10.dp)) { Mark(Ic.CloudUpload, "Back up now") }
                FilledTonalButton({ m.restore() }, size, busy == null, contentPadding = PaddingValues(horizontal = 10.dp)) { Mark(Ic.CloudDownload, "Restore now") }
            }
        }
    }
}

/* ---------- which albums, and how often ---------- */

@Composable
fun ChosenPage(m: Model, p: Page.Chosen) {
    val ctx = LocalContext.current
    val lib = m.lib
    val dirs = lib?.albums?.keys.orEmpty()
    // the chosen ones stand first when the page opens, then the largest
    val list = remember(lib) { dirs.filter { m.roll.path(it) != null }.sortedWith(compareBy({ it !in p.first }, { -(lib?.albums?.get(it)?.size ?: 0) })) }
    val on = p.picked
    val size = remember(lib, on) { on.sumOf { d -> lib?.albums?.get(d)?.sumOf { it.size } ?: 0 } }
    DisposableEffect(p) { onDispose { if (!p.begin) m.choose(p.picked, p.fresh) else if (!p.go) m.savePeople() } }
    val s = m.cloud.safe
    Box(Modifier.fillMaxSize()) { Column(Modifier.fillMaxSize()) {
        Top(m, null, "Albums", if (on.isEmpty()) "Choose what to back up" else "%,d chosen, ".format(on.size) + bytes(ctx, size), p) {
            if (list.isNotEmpty()) AllButton(on.containsAll(list)) { p.picked = if (on.containsAll(list)) emptySet() else list.toSet() }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 6.dp, 16.dp, (if (p.begin) 112.dp else 28.dp) + foot()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            item(key = "new") {
                Box(Modifier.padding(bottom = 15.dp)) { Line(RoundedCornerShape(24.dp), "New albums as well", "Albums that come up later are backed up without asking. Locked ones aren’t.", Ic.AddPhotoAlternate, end = { Switch(p.fresh, { p.fresh = it }) }) { p.fresh = !p.fresh } }
            }
            if (s.limit > 0) item(key = "room") { Text("${bytes(ctx, (s.limit - s.used).coerceAtLeast(0))} free in Google Drive", Modifier.padding(start = 8.dp, bottom = 6.dp), scheme.primary, fontSize = 14.sp, fontWeight = FontWeight(600)) }
            itemsIndexed(list, { _, it -> it }) { i, dir ->
                val all = lib?.albums?.get(dir).orEmpty()
                val lock = m.isLocked(dir)
                Line(
                    ends(i, list.size), albumName(dir), if (lock) "Locked in Gallery, but not in Google Drive" else count(all.size, "item") + ", " + bytes(ctx, remember(all) { all.sumOf { it.size } }),
                    lead = { Face(m, remember(dir) { Entry(album = dir) }, Modifier.size(48.dp), 14.dp) }, end = { Round(dir in on, 26.dp) }
                ) { p.picked = if (dir in on) on - dir else on + dir }
            }
        }
    }
        // before the first backup, this is the last step
        AnimatedVisibility(p.begin && on.isNotEmpty(), Modifier.align(Alignment.BottomCenter), fadeIn(tween(190)) + scaleIn(tween(225, easing = GridState.Ease), .94f), fadeOut(tween(145))) {
            Button({ if (!p.go) { p.go = true; m.choose(p.picked, p.fresh, false); p.leave(); m.backUp() } }, Modifier.footRoom().padding(start = 16.dp, end = 16.dp, bottom = 16.dp).fillMaxWidth().heightIn(min = 58.dp), elevation = ButtonDefaults.buttonElevation(6.dp)) { Mark(Ic.CloudUpload, "Back up now") }
        }
    }
}

private fun ends(i: Int, n: Int): RoundedCornerShape { val a = if (i == 0) 24.dp else 6.dp; val b = if (i == n - 1) 24.dp else 6.dp; return RoundedCornerShape(a, a, b, b) }

@Composable
fun OftenPage(m: Model, p: Page.Often) = Big("How often", p::leave) {
    itemsIndexed(Every.entries) { i, e ->
        val on = m.cloud.safe.every == e
        Card(i, Every.entries.size, on, { m.cloud.set { it.copy(every = e) } }) {
            Row(Modifier.even().padding(horizontal = 18.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(e.text, Modifier.weight(1f), if (on) scheme.onSecondaryContainer else scheme.onSurface, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight(if (on) 600 else 400))
                if (on) Sym(Ic.Check, tint = scheme.onSecondaryContainer)
            }
            if (e != Every.HAND) AnimatedVisibility(on, enter = expandVertically(tween(260, easing = GridState.Ease)) + fadeIn(tween(260)), exit = shrinkVertically(tween(220, easing = GridState.Ease)) + fadeOut(tween(140))) { Moment(m, e) }
        }
    }
    item {
        val ctx = LocalContext.current
        val s = m.cloud.safe
        Column(Modifier.padding(start = 8.dp, end = 8.dp, top = 18.dp)) {
            nextText(ctx, s)?.let { Text("Next backup: $it", Modifier.padding(bottom = 8.dp), scheme.primary, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight(600)) }
            Text(
                "Android starts it at this time, or a little later when the phone is asleep" + (if (s.wifi) ", or once there is Wi‑Fi" else "") + ". Names and faces are saved along with it, and once a day in any case while their switch is on.",
                color = scheme.onSurfaceVariant, fontSize = 14.sp, lineHeight = 20.sp
            )
        }
    }
}

/** The time, and the day where one is needed, for what is chosen in the list. */
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Moment(m: Model, e: Every) {
    val ctx = LocalContext.current
    val s = m.cloud.safe
    var pick by remember { mutableIntStateOf(0) }
    Column(Modifier.padding(start = 18.dp, end = 18.dp, bottom = 18.dp), Arrangement.spacedBy(12.dp)) {
        if (e == Every.WEEK) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            val first = remember { WeekFields.of(Locale.getDefault()).firstDayOfWeek }
            for (k in 0L..6L) {
                val d = first.plus(k)
                val on = s.weekday == d.value
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(if (on) scheme.primary else scheme.surface).selectable(on, role = Role.RadioButton) { m.cloud.set { it.copy(weekday = d.value) } }.semantics { contentDescription = dayName(d) }, Alignment.Center
                ) { Text(dayName(d, java.time.format.TextStyle.SHORT).take(2), Modifier.clearAndSetSemantics { }, if (on) scheme.onPrimary else scheme.onSurface, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight(600), maxLines = 1) }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (e == Every.MONTH) Pill(Ic.CalendarMonth, "On the ${nth(s.date)}", "Choose the day") { pick = 1 }
            Pill(Ic.Schedule, if (e == Every.TWELVE) "${clock(ctx, s.at % 720)} and ${clock(ctx, s.at % 720 + 720)}" else if (e == Every.SIX) "Starting at ${clock(ctx, s.at)}" else "At ${clock(ctx, s.at)}", "Choose the time") { pick = 2 }
        }
    }
    if (pick == 1) AlertDialog({ pick = 0 }, { TextButton({ pick = 0 }) { Text("Cancel") } }, title = { Text("Day of the month") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(2.dp)) {
            for (row in (1..31).chunked(7)) Row(Modifier.fillMaxWidth()) {
                for (n in row) {
                    val on = s.date == n
                    Box(Modifier.weight(1f).height(42.dp).clip(CircleShape).selectable(on, role = Role.RadioButton) { m.cloud.set { it.copy(date = n) }; pick = 0 }, Alignment.Center) {
                        if (on) Box(Modifier.requiredSize(36.dp).background(scheme.primary, CircleShape))
                        Text("$n", color = if (on) scheme.onPrimary else scheme.onSurface, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight(if (on) 600 else 400), maxLines = 1)
                    }
                }
                if (row.size < 7) Spacer(Modifier.weight(7f - row.size))
            }
            Text("In shorter months, the last day counts for the 29th to the 31st.", Modifier.padding(top = 10.dp), fontSize = 14.sp, lineHeight = 19.sp)
        }
    })
    if (pick == 2) {
        val t = rememberTimePickerState(s.at / 60, s.at % 60, DateFormat.is24HourFormat(ctx))
        TimePickerDialog({ pick = 0 }, { TextButton({ m.cloud.set { it.copy(at = t.hour * 60 + t.minute) }; pick = 0 }) { Text("OK") } }, { Text("Time of the backup", Modifier.padding(bottom = 14.dp), fontSize = 14.sp) }, dismissButton = { TextButton({ pick = 0 }) { Text("Cancel") } }) { TimePicker(t) }
    }
}

@Composable
private fun Pill(icon: Icon, text: String, does: String, click: () -> Unit) = Row(
    Modifier.clip(CircleShape).background(scheme.primary).clickable(onClickLabel = does, onClick = click).heightIn(min = 44.dp).padding(start = 14.dp, end = 18.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically
) {
    Sym(icon, true, 20.dp, scheme.onPrimary)
    Text(text, color = scheme.onPrimary, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight(600))
}

/* ---------- what was deleted on the phone ---------- */

/** The only place from which something in the backup can be deleted. Nothing is, before the user has seen what it is and said yes. */
@Composable
fun GonePage(m: Model, p: Page.Gone) {
    val ctx = LocalContext.current
    LaunchedEffect(p, p.round) { m.look(p) }
    val boxes = p.boxes
    val on = p.picked
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Top(m, null, "Sync deletions", "", p) {
                if ((boxes?.size ?: 0) > 1) AllButton(boxes!!.all { it.key in on }) { p.picked = if (boxes.all { it.key in on }) emptySet() else boxes.mapTo(HashSet()) { it.key } }
            }
            if (p.trouble.isNotEmpty()) {
                Empty(Ic.CloudAlert, "That didn’t work", p.trouble) { Next("Try again") { p.trouble = ""; p.round++ } }
            } else if (boxes == null) Waiting("Comparing this phone with Google Drive…")
            else if (boxes.isEmpty()) Empty(Ic.CloudDone, "Everything matches", "Nothing in the backup was deleted on this phone.")
            else LazyColumn(
                Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 6.dp, 16.dp, 112.dp + foot()), verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                item { Text("In the backup, but not on this phone any more:", Modifier.padding(start = 8.dp, end = 8.dp, bottom = 12.dp), scheme.onSurfaceVariant, fontSize = 15.sp, lineHeight = 21.sp) }
                itemsIndexed(boxes, { _, it -> it.key }) { i, b ->
                    val names = b.files.take(2).joinToString(", ") { it.name } + if (b.files.size > 2) " and ${"%,d".format(b.files.size - 2)} more" else ""
                    Line(
                        ends(i, boxes.size), albumName(b.dir), "${count(b.files.size, "file")}, ${bytes(ctx, b.size)}\n" + if (!b.ours) "From another phone" else if (!b.here) "The whole album isn’t on this phone" else if (m.isLocked(b.dir)) "Locked album" else names,
                        if (!b.ours) Ic.Smartphone else if (b.here) Ic.PhotoLibrary else Ic.Folder, end = { Round(b.key in on, 26.dp) }
                    ) { p.picked = if (b.key in on) on - b.key else on + b.key }
                }
                item {
                    Text(
                        "This is the only way anything is deleted from the backup. Photos in this phone’s Trash count as deleted. Photos that you moved to another album or to Private stay in the backup.",
                        Modifier.padding(start = 8.dp, end = 8.dp, top = 15.dp), scheme.onSurfaceVariant, fontSize = 14.sp, lineHeight = 20.sp
                    )
                }
            }
        }
        val go = boxes.orEmpty().filter { it.key in on }
        AnimatedVisibility(go.isNotEmpty(), Modifier.align(Alignment.BottomCenter), fadeIn(tween(210)) + scaleIn(tween(250, easing = GridState.Ease), .94f), fadeOut(tween(160))) {
            Button(
                { m.forget(go) { p.leave() } }, Modifier.footRoom().padding(start = 16.dp, end = 16.dp, bottom = 16.dp).fillMaxWidth().heightIn(min = 58.dp),
                colors = ButtonDefaults.buttonColors(scheme.error, scheme.onError), elevation = ButtonDefaults.buttonElevation(6.dp)
            ) { Mark(Ic.Delete, "Delete ${count(go.sumOf { it.files.size }, "file")} from the backup") }
        }
    }
}

/* ---------- restoring ---------- */

@Composable
fun RestorePage(m: Model, p: Page.Restore) {
    val ctx = LocalContext.current
    LaunchedEffect(p, p.round) { if (p.boxes == null) m.look(p) }
    val boxes = p.boxes
    val some = boxes.orEmpty().filter { it.missing.isNotEmpty() }
    val on = p.picked
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Top(m, null, if (p.found) "Backups found" else "Restore", "", p) {
                if (some.size > 1) AllButton(some.all { it.dir in on }) { p.picked = if (some.all { it.dir in on }) emptySet() else some.mapTo(HashSet()) { it.dir } }
            }
            val none = p.trouble.isEmpty() && boxes != null && boxes.isEmpty() && p.people.isEmpty()
            if (p.trouble.isNotEmpty()) {
                Empty(Ic.CloudAlert, "That didn’t work", p.trouble) { Next("Try again") { p.trouble = ""; p.round++ } }
            } else if (none) Empty(Ic.Cloud, "No backup yet", "What you back up can be brought back from here, on this phone or on a new one.")
            else if (boxes == null) Waiting("Looking into Google Drive…")
            else LazyColumn(
                Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 112.dp + foot()), verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (p.found) item { Text("You have used Gallery with this Google account before. Choose the albums to bring to this phone" + if (p.people.isNotEmpty()) ". Your people are below them." else ".", Modifier.padding(start = 8.dp, end = 8.dp, top = 6.dp), scheme.onSurfaceVariant, fontSize = 15.sp, lineHeight = 21.sp) }
                if (boxes.isNotEmpty()) item { Section("Photos and videos") }
                itemsIndexed(boxes, { _, it -> it.dir }) { i, b ->
                    val gone = b.missing.size
                    Line(
                        ends(i, boxes.size), albumName(b.dir), (m.roll.path(b.dir)?.first?.ifEmpty { null }?.let { "$it\n" } ?: "") + if (gone == 0) "All ${"%,d".format(b.all.size)} are on this phone" else if (gone == b.all.size) "${count(gone, "item")}, ${bytes(ctx, b.size)}" else "%,d of %,d are missing, ".format(gone, b.all.size) + bytes(ctx, b.size),
                        if (gone == 0) Ic.Check else Ic.PhotoLibrary, end = { if (gone > 0) Round(b.dir in on, 26.dp) }
                    ) { if (gone > 0) p.picked = if (b.dir in on) on - b.dir else on + b.dir }
                }
                item {
                    Text(
                        "Every file goes back into the folder it came from, with its date. Nothing on this phone is overwritten.",
                        Modifier.padding(start = 8.dp, end = 8.dp, top = 15.dp), scheme.onSurfaceVariant, fontSize = 14.sp, lineHeight = 20.sp
                    )
                }
                // the albums need nothing but the account; only the people are encrypted, each phone's with its own password
                if (p.people.isNotEmpty()) item { Section("People") }
                itemsIndexed(p.people, { i, _ -> "people $i" }) { i, k ->
                    Line(ends(i, p.people.size), k.title(), "${count(k.label.people, "name")}\n${whenText(ctx, k.label.time)}", Ic.Groups, end = {
                        FilledTonalButton({ m.restorePeople(k) }, enabled = m.cloud.busy == null, contentPadding = PaddingValues(horizontal = 18.dp)) { Text("Restore") }
                    }) { if (m.cloud.busy == null) m.restorePeople(k) }
                }
                if (p.people.isNotEmpty()) item {
                    Text(if (p.people.all { it.own }) "Asks for the password you set on this phone. Albums need no password." else "Asks for the password you set on the phone they are from. Albums need no password.", Modifier.padding(start = 8.dp, end = 8.dp, top = 9.dp), scheme.onSurfaceVariant, fontSize = 14.sp, lineHeight = 20.sp)
                }
            }
        }
        val go = some.filter { it.dir in on }
        // what came up by itself can also be left alone; then it goes on with the backup of this phone
        AnimatedVisibility(go.isNotEmpty() || p.found && boxes != null, Modifier.align(Alignment.BottomCenter), fadeIn(tween(190)) + scaleIn(tween(225, easing = GridState.Ease), .94f), fadeOut(tween(145))) {
            Row(Modifier.footRoom().padding(start = 16.dp, end = 16.dp, bottom = 16.dp).fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                if (p.found) FilledTonalButton({ p.leave(); m.begin() }, Modifier.then(if (go.isEmpty()) Modifier.weight(1f) else Modifier).heightIn(min = 58.dp), elevation = ButtonDefaults.buttonElevation(6.dp)) { Text(if (go.isEmpty()) "Continue" else "Not now", fontSize = 15.sp, lineHeight = 18.sp) }
                if (go.isNotEmpty()) Button({ p.leave(); m.bring(go.mapTo(HashSet()) { it.dir }); if (p.found) m.begin() }, Modifier.weight(1f).heightIn(min = 58.dp), elevation = ButtonDefaults.buttonElevation(6.dp), contentPadding = PaddingValues(horizontal = 14.dp)) {
                    Mark(Ic.CloudDownload, "Restore ${count(go.sumOf { it.missing.size }, "item")}, ${bytes(ctx, go.sumOf { it.size })}")
                }
            }
        }
    }
}

@Composable
private fun Mark(icon: Icon, text: String) {
    Sym(icon, true, 20.dp)
    Spacer(Modifier.width(8.dp))
    Text(text, fontSize = 15.sp, lineHeight = 18.sp, textAlign = TextAlign.Center)
}

@Composable
private fun Fact(value: String, what: String, shape: RoundedCornerShape, modifier: Modifier) {
    Column(modifier.background(scheme.surfaceContainerHighest, shape).padding(vertical = 8.dp, horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = scheme.onSurface, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight(600), maxLines = 1)
        Text(what, color = scheme.onSurfaceVariant, fontSize = 12.5.sp, lineHeight = 16.sp, maxLines = 1)
    }
}

/* ---------- steps elsewhere ---------- */

@Composable
fun Go(m: Model, url: String) {
    val ctx = LocalContext.current
    FilledTonalButton({ m.web(ctx, url) }, Modifier.padding(top = 12.dp).heightIn(min = 48.dp)) { Text("Open the page"); Spacer(Modifier.width(8.dp)); Sym(Ic.OpenInNew, size = 18.dp) }
}

/** One step of what has to be done elsewhere. */
@Composable
fun Step(n: Int, title: String, text: String, more: @Composable () -> Unit) {
    Column(Modifier.padding(bottom = 12.dp).fillMaxWidth().background(scheme.surfaceContainer, RoundedCornerShape(28.dp)).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).background(scheme.primary, MaterialShapes.Cookie9Sided.toShape()), Alignment.Center) { Text("$n", color = scheme.onPrimary, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight(700)) }
            Spacer(Modifier.width(14.dp))
            Text(title, color = scheme.onSurface, fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight(600))
        }
        Text(text, Modifier.padding(top = 10.dp, bottom = 4.dp), scheme.onSurfaceVariant, fontSize = 15.sp, lineHeight = 21.sp)
        more()
    }
}
