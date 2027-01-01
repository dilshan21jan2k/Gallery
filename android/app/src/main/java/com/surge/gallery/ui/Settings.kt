package com.surge.gallery.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.surge.gallery.BuildConfig
import com.surge.gallery.Model
import com.surge.gallery.R
import com.surge.gallery.count
import com.surge.gallery.data.albumName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// The settings, arranged like those of Surge: the same page, cards, sections, search and About page.

enum class Setting(val title: String, val icon: Icon, val summary: String, val section: String) {
    GENERAL("General", Ic.Tune, "Start page, Home, tabs and albums", "Interface"),
    LOOK("Appearance", Ic.Palette, "Theme, colors and font", "Interface"),
    VIEW("Viewing", Ic.Image, "Motion photos, filmstrip and videos", "Photos & videos"),
    PRIVACY("Privacy", Ic.Shield, "App lock, Private and sharing", "Security"),
    STORAGE("Storage", Ic.SdCard, "Free space, Trash and small pictures", "Storage & files"),
    BACKUP("Backup", Ic.CloudUpload, "Photos and people in Google Drive", "Storage & files"),
    UPDATES("Updates", Ic.SystemUpdateAlt, "New versions of Gallery", "About"),
    ABOUT("About", Ic.Info, "Version and licenses", "About"),
}

/** Everything that can be found with "Search settings". */
private val found = listOf(
    "Open Gallery with" to Setting.GENERAL, "Moments on Home" to Setting.GENERAL, "Start page" to Setting.GENERAL, "Swipe between tabs" to Setting.GENERAL, "Maps and town names" to Setting.GENERAL, "Map look" to Setting.GENERAL, "Merge same‑name albums" to Setting.GENERAL, "Dates inside albums" to Setting.GENERAL, "Hide albums" to Setting.GENERAL, "Ask before deleting" to Setting.GENERAL,
    "Theme" to Setting.LOOK, "Dark mode" to Setting.LOOK, "Dynamic color" to Setting.LOOK, "Pure black" to Setting.LOOK, "App font" to Setting.LOOK,
    "Extra brightness (HDR)" to Setting.VIEW, "Play motion photos" to Setting.VIEW, "Filmstrip" to Setting.VIEW, "Play videos in the grid" to Setting.VIEW, "Play videos when opened" to Setting.VIEW, "Start videos without sound" to Setting.VIEW, "Open videos in another app" to Setting.VIEW,
    "App lock" to Setting.PRIVACY, "Fingerprint and PIN" to Setting.PRIVACY, "Private" to Setting.PRIVACY, "Remove location when sharing" to Setting.PRIVACY,
    "Free space" to Setting.STORAGE, "Trash" to Setting.STORAGE, "Similar shots" to Setting.STORAGE, "Small pictures" to Setting.STORAGE,
    "Backup" to Setting.BACKUP, "Back up now" to Setting.BACKUP, "Restore photos and people" to Setting.BACKUP, "Back up albums" to Setting.BACKUP, "How often to back up" to Setting.BACKUP, "Time of the backup" to Setting.BACKUP, "Sync deletions" to Setting.BACKUP, "Google Drive" to Setting.BACKUP, "Backup password" to Setting.BACKUP,
    "Check for updates" to Setting.UPDATES, "Download updates automatically" to Setting.UPDATES, "What’s new" to Setting.UPDATES, "Key for GitHub" to Setting.UPDATES, "Report a problem" to Setting.ABOUT, "Suggest an idea" to Setting.ABOUT,
    "Version" to Setting.ABOUT, "Licenses" to Setting.ABOUT, "Creator" to Setting.ABOUT,
)

@Composable
fun SettingsHome(m: Model, p: Page) {
    var query by rememberSaveable { mutableStateOf("") }
    val ctx = LocalContext.current
    val none = query.isNotBlank() && query.trim().let { q -> found.none { (name, page) -> name.contains(q, true) || page.title.contains(q, true) } }
    Big("Settings", p::leave, if (none) ({ Empty(Ic.Search, "No results", "Try another word.", 0.dp) }) else null) {
        item { SearchPill(query, { query = it }, "Search settings") }
        if (query.isNotBlank()) {
            val q = query.trim()
            val hits = found.filter { (name, page) -> name.contains(q, true) || page.title.contains(q, true) }
            if (!none) item { Section("Results") }
            items(hits.size) { i -> val (name, page) = hits[i]; Entry(page.icon, name, page.title, i, hits.size, click = { m.open(Page.Setting(page)) }) }
        } else Setting.entries.groupBy { it.section }.forEach { (section, pages) ->
            item { Section(section) }
            items(pages.size) { i ->
                val s = pages[i]
                Entry(s.icon, s.title, when (s) { Setting.STORAGE -> "${size(ctx, ctx.filesDir.usableSpace)} free"; Setting.BACKUP -> backupLine(ctx, m); Setting.UPDATES -> updatesLine(m); else -> s.summary }, i, pages.size, click = { m.open(Page.Setting(s)) })
            }
        }
    }
}

@Composable
fun SettingPage(m: Model, p: Page.Setting) {
    // About is laid out to fit the screen as it is, without scrolling
    if (p.what == Setting.ABOUT) return About(p::leave)
    Big(p.what.title, p::leave) {
        when (p.what) {
            Setting.GENERAL -> general(m)
            Setting.LOOK -> look(m)
            Setting.VIEW -> view(m)
            Setting.PRIVACY -> privacy(m)
            Setting.BACKUP -> backup(m)
            Setting.UPDATES -> updates(m)
            else -> storage(m)
        }
    }
}

private fun size(ctx: Context, n: Long) = Formatter.formatShortFileSize(ctx, n)

/* ---------- the pages ---------- */

private fun LazyListScope.general(m: Model) {
    item { Section("Start") }
    item { Entry(Ic.Start, "Open Gallery with", tabs.getOrNull(m.prefs.start) ?: "The tab used last", 0, 1, click = { m.open(Page.Start()) }) }
    item { Section("Home") }
    item { Entry(Ic.ViewCarousel, "Moments on Home", m.homeDir?.let { "A random choice from ${albumName(it)}" } ?: "A random choice from all photos", 0, 1, click = { m.open(Page.From()) }) }
    item { Section("Tabs") }
    item { Toggle(Ic.Swipe, "Swipe between tabs", "Swipe left or right to change the tab", m.prefs.swipeTabs, 0, 1) { on -> m.change { it.copy(swipeTabs = on) } } }
    item { Section("Albums") }
    item { Toggle(Ic.Merge, "Merge same‑name albums", "Shown together as one album", m.prefs.merge, 0, 3) { on -> m.change { it.copy(merge = on) } } }
    item { Toggle(Ic.CalendarMonth, "Dates inside albums", "Photos are grouped by date", m.prefs.dates, 1, 3) { on -> m.change { it.copy(dates = on) } } }
    item {
        val n = m.prefs.tucked.size
        Entry(Ic.VisibilityOff, "Hide albums", if (n == 0) "Choose albums that shouldn’t show up" else "${count(n, "album")} hidden", 2, 3, click = { m.open(Page.Hide()) })
    }
    item { Section("Places") }
    item { Toggle(Ic.Public, "Maps and town names", "From the internet. No photo is sent.", m.prefs.online, 0, 2) { on -> m.change { it.copy(online = on) }; if (on) m.learn() } }
    item { Entry(Ic.Map, "Map look", Skin.of(m.prefs.skin).title, 1, 2, click = { m.open(Page.Skins()) }) }
    item { Section("Deleting") }
    item { Toggle(Ic.Delete, "Ask before deleting", "The Trash keeps photos for 30 days", m.prefs.askTrash, 0, 1) { on -> m.change { it.copy(askTrash = on) } } }
}

/** The tabs, below each other; the one Gallery opens with has a check mark. */
/** Where the random photos on Home come from. */
@Composable
fun FromPage(m: Model, p: Page) {
    val lib = m.lib
    val now = m.homeDir
    // locked and hidden albums don't show up on Home, so they can't be chosen; the largest ones come first
    val list = remember(lib) { lib?.albums.orEmpty().filter { (dir, l) -> dir !in m.prefs.tucked && !m.isLocked(dir) && l.any { !it.video } }.keys.distinctBy { m.mates(it).first() }.sortedByDescending { m.album(it).size } }
    val same = now != null && list.any { it == now || now in m.mates(it) }
    Big("Moments on Home", p::leave) {
        item { Text("Up to 60 random photos from here are the moments on Home, others every time you open Gallery.", Modifier.padding(start = 6.dp, end = 6.dp, bottom = 16.dp), scheme.onSurfaceVariant, fontSize = 14.sp, lineHeight = 19.sp) }
        items(list.size + 1) { i ->
            val dir = list.getOrNull(i - 1)
            val on = if (dir == null) !same else dir == now || now in m.mates(dir)
            Card(i, list.size + 1, on, { m.dice = System.nanoTime(); m.change { it.copy(homeFrom = dir ?: "*") } }) {
                Row(Modifier.even().padding(start = 13.dp, end = 20.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (dir != null) Face(m, remember(dir) { com.surge.gallery.data.Entry(album = dir) }, Modifier.size(50.dp), 15.dp)
                    else Box(Modifier.size(50.dp).background(scheme.primaryContainer, RoundedCornerShape(15.dp)), Alignment.Center) { Sym(Ic.PhotoLibrary, true, tint = scheme.onPrimaryContainer) }
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (dir == null) "All photos" else albumName(dir), color = if (on) scheme.onSecondaryContainer else scheme.onSurface, fontSize = 16.5.sp, lineHeight = 21.sp, fontWeight = FontWeight(if (on) 650 else 500), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(count(if (dir == null) m.shown.size else m.album(dir).size, "item"), color = if (on) scheme.onSecondaryContainer else scheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 17.sp)
                    }
                    if (on) Sym(Ic.Check, tint = scheme.onSecondaryContainer)
                }
            }
        }
    }
}

@Composable
fun StartPage(m: Model, p: Page) = Big("Open Gallery with", p::leave) {
    items(tabs.size) { i ->
        val on = m.prefs.start == i
        Card(i, tabs.size, on, { m.change { it.copy(start = i) } }) {
            Row(Modifier.even().padding(horizontal = 21.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                TabStill(i, 1f, on)
                Spacer(Modifier.width(21.dp))
                Text(tabs[i], Modifier.weight(1f), if (on) scheme.onSecondaryContainer else scheme.onSurface, style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.5.sp, lineHeight = 23.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal))
                if (on) Sym(Ic.Check, tint = scheme.onSecondaryContainer)
            }
        }
    }
}

@Composable
fun SkinPage(m: Model, p: Page) = Big("Map look", p::leave) {
    item { Looks(m, Modifier.padding(top = 4.dp)) }
}

private fun LazyListScope.look(m: Model) {
    item { Section("Theme") }
    item {
        Card(0, 1) {
            Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 14.dp)) {
                Head(Ic.BrightnessMedium, "Dark mode")
                Spacer(Modifier.height(12.dp))
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf("" to "System", "light" to "Light", "dark" to "Dark").forEachIndexed { i, (v, t) ->
                        SegmentedButton(m.prefs.theme == v, { m.change { it.copy(theme = v) } }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(t) }
                    }
                }
            }
        }
    }
    item { Section("Colors") }
    item {
        val own = m.prefs.colors.isNotEmpty()
        val n = if (own) 3 else 2
        Column {
            Toggle(Ic.Palette, "Dynamic color", "Match the colors of your wallpaper", !own, 0, n) { on -> m.change { it.copy(colors = if (on) "" else "sea") } }
            if (own) Card(1, n) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp), Arrangement.spacedBy(14.dp)) {
                    val dark = dark(m.prefs.theme)
                    for ((id, name) in listOf("sea" to "Blue", "leaf" to "Green", "clay" to "Orange", "orchid" to "Purple")) Swatch(palette(id, dark).primary, name, m.prefs.colors == id) { m.change { it.copy(colors = id) } }
                }
            }
            Toggle(Ic.Contrast, "Pure black", "Black background in dark mode", m.prefs.black, n - 1, n) { on -> m.change { it.copy(black = on) } }
        }
    }
    item { Section("Font") }
    item {
        Card(0, 1) {
            Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 14.dp)) {
                Head(Ic.TextFields, "App font")
                Spacer(Modifier.height(12.dp))
                val now = Face.of(m.prefs.font)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf(Face.GOOGLE to "Google Sans Flex", Face.PHONE to "System").forEachIndexed { i, (f, t) ->
                        SegmentedButton(now == f, { m.change { it.copy(font = f.id) } }, SegmentedButtonDefaults.itemShape(i, 2)) { Text(t, fontFamily = f.text, maxLines = 1) }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.view(m: Model) {
    item { Section("Photos") }
    item { Toggle(Ic.LightMode, "Extra brightness (HDR)", "HDR photos shine brighter", m.prefs.hdr, 0, 3) { on -> m.change { it.copy(hdr = on) } } }
    item { Toggle(Ic.MotionPhotosAuto, "Play motion photos", "They move when you open them", m.prefs.playMotion, 1, 3) { on -> m.change { it.copy(playMotion = on) } } }
    item { Toggle(Ic.ViewCarousel, "Filmstrip", "Small pictures below an open photo", m.prefs.strip, 2, 3) { on -> m.change { it.copy(strip = on) } } }
    item { Section("Videos") }
    item { Toggle(Ic.GridView, "Play in the grid", "One after the other, without sound", m.prefs.gridPlay, 0, 4) { on -> m.change { it.copy(gridPlay = on) } } }
    item { Toggle(Ic.PlayCircle, "Play when opened", "Videos start by themselves", m.prefs.autoPlay, 1, 4) { on -> m.change { it.copy(autoPlay = on) } } }
    item { Toggle(Ic.VolumeOff, "Start without sound", "Silent until you turn the sound on", m.prefs.muted, 2, 4) { on -> m.change { it.copy(muted = on) } } }
    item { Toggle(Ic.SmartDisplay, "Open videos in another app", "The play button starts that app", m.prefs.otherPlayer, 3, 4) { on -> m.change { it.copy(otherPlayer = on) } } }
}

private fun LazyListScope.privacy(m: Model) {
    item { Section("Lock") }
    item {
        val flip = { if (m.prefs.appLock || m.secure()) m.ask?.invoke(if (m.prefs.appLock) "Turn off app lock" else "Turn on app lock") { m.change { it.copy(appLock = !it.appLock) } } }
        Toggle(Ic.Fingerprint, "App lock", "Asks for fingerprint, face or PIN", m.prefs.appLock, 0, 2) { flip() }
    }
    item {
        val n = m.hidden.size
        Entry(Ic.ShieldLock, "Private", if (n == 0) "Encrypted, hidden from other apps" else "${count(n, "item")}, encrypted", 1, 2, click = { m.enter() })
    }
    item { Section("Sharing") }
    item { Toggle(Ic.WrongLocation, "Remove location when sharing", "Shared photos don’t tell the place", m.prefs.shareNoPlace, 0, 1) { on -> m.change { it.copy(shareNoPlace = on) } } }
}

private fun LazyListScope.storage(m: Model) {
    item { Section("Space") }
    item {
        val ctx = LocalContext.current
        Entry(Ic.SdCard, "Free space", "${size(ctx, ctx.filesDir.usableSpace)} of ${size(ctx, ctx.filesDir.totalSpace)}", 0, 3, end = null)
    }
    item {
        val ctx = LocalContext.current
        val l = m.lib?.trashed.orEmpty()
        Entry(Ic.Delete, "Trash", if (l.isEmpty()) "Empty" else "${count(l.size, "item")}, ${size(ctx, l.sumOf { it.size })}", 1, 3, click = { m.open(Page.Photos(m, "trash")) })
    }
    item {
        val n = m.info.spare
        Entry(Ic.CleaningServices, "Similar shots", when (n) { null -> "Still looking"; 0 -> "None found"; else -> "${count(n, "similar shot")} found" }, 2, 3, click = { m.open(Page.Clean()) })
    }
    item { Section("Gallery itself") }
    item {
        val ctx = LocalContext.current
        var n by remember { mutableLongStateOf(-1) }
        var round by remember { mutableStateOf(0) }
        val scope = rememberCoroutineScope()
        LaunchedEffect(round) { n = withContext(Dispatchers.IO) { m.thumbs.room() + m.views.room() } }
        Entry(Ic.Cached, "Small pictures", if (n <= 0) "Make Gallery fast" else "${size(ctx, n)}, they make Gallery fast", 0, 1) {
            Small("Clear") { scope.launch(Dispatchers.IO) { m.thumbs.clear(); m.views.clear(); round++ }; m.say("Cleared. They are made again as you scroll.") }
        }
    }
}

/* ---------- pieces ---------- */

/** A page with a big title that scrolls away; then the small one in the bar fades in. */
@Composable
fun Big(title: String, back: () -> Unit, empty: (@Composable () -> Unit)? = null, content: LazyListScope.() -> Unit) {
    val list = rememberLazyListState()
    val away by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    Scaffold(
        containerColor = scheme.background,
        topBar = {
            TopAppBar(
                { AnimatedVisibility(away, enter = fadeIn(), exit = fadeOut()) { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                navigationIcon = { IconButton(back) { Sym(Ic.ArrowBack, label = "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = if (away) scheme.surfaceContainer else scheme.background)
            )
        }
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(top = pad.calculateTopPadding()), list,
            PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp + pad.calculateBottomPadding())
        ) {
            item(key = "title") { Title(title) }
            content()
        }
        // when there is nothing to list: in the room below what is there
        if (empty != null) Box(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding()).layout { it, c ->
            val top = list.layoutInfo.visibleItemsInfo.lastOrNull()?.let { l -> l.offset + l.size }?.coerceIn(0, c.maxHeight) ?: 0
            val one = it.measure(c.copy(minHeight = 0, maxHeight = c.maxHeight - top))
            layout(c.maxWidth, c.maxHeight) { one.place(0, top) }
        }) { empty() }
    }
}

@Composable
private fun Title(text: String) = Text(text, Modifier.padding(start = 8.dp, top = 10.dp, bottom = 20.dp), style = MaterialTheme.typography.displaySmall.copy(fontSize = 34.sp, lineHeight = 41.sp))

@Composable
private fun SearchPill(query: String, change: (String) -> Unit, hint: String) {
    Surface(Modifier.fillMaxWidth().height(57.dp), CircleShape, scheme.surfaceContainerHigh) {
        Row(Modifier.padding(start = 21.dp, end = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Sym(Ic.Search, tint = scheme.onSurfaceVariant)
            Spacer(Modifier.width(18.dp))
            val style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.5.sp)
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Text(hint, style = style, color = scheme.onSurfaceVariant)
                BasicTextField(query, change, Modifier.fillMaxWidth(), singleLine = true, textStyle = style.copy(color = scheme.onSurface), cursorBrush = SolidColor(scheme.primary))
            }
            if (query.isNotEmpty()) IconButton({ change("") }) { Sym(Ic.Close, label = "Clear") }
        }
    }
}

@Composable
fun Section(text: String) = Text(
    text, Modifier.fillMaxWidth().padding(start = 8.dp, top = 21.dp, bottom = 11.dp), color = scheme.onBackground, style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, lineHeight = 22.sp), fontWeight = FontWeight.SemiBold
)

/** Every row of the settings has the same height; only one with more than a line below its title gets higher. */
@Composable
fun Modifier.even() = heightIn(min = 77.dp * LocalDensity.current.fontScale.coerceIn(1f, 2f))

/** One card of a group: big corners at the ends of the group, small ones between. */
@Composable
private fun Card(i: Int, n: Int, click: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) = Card(i, n, null, click, content)

/** [on] is for a card that is one of several to choose from. */
@Composable
fun Card(i: Int, n: Int, on: Boolean?, click: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    val a = if (i == 0) 26.dp else 6.dp
    val b = if (i == n - 1) 26.dp else 6.dp
    Column(
        Modifier.padding(bottom = if (i == n - 1) 0.dp else 3.dp).fillMaxWidth().clip(RoundedCornerShape(a, a, b, b)).background(if (on == true) scheme.secondaryContainer else scheme.surfaceContainer)
            .then(if (click == null) Modifier else if (on != null) Modifier.selectable(on, onClick = click) else Modifier.clickable(onClick = click)), content = content
    )
}

@Composable
private fun Head(icon: Icon, title: String, modifier: Modifier = Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    Sym(icon, true, 24.dp, scheme.onSurfaceVariant)
    Spacer(Modifier.width(21.dp))
    Text(title, color = scheme.onSurface, style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.5.sp, lineHeight = 23.sp, fontWeight = FontWeight.Normal))
}

@Composable
fun Entry(icon: Icon, title: String, sub: String?, i: Int, n: Int, click: (() -> Unit)? = null, end: (@Composable () -> Unit)? = { Sym(Ic.ChevronRight, size = 24.dp, tint = scheme.onSurface) }) {
    Card(i, n, click) {
        Row(Modifier.even().padding(start = 21.dp, end = 19.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Sym(icon, true, 24.dp, scheme.onSurfaceVariant)
            Spacer(Modifier.width(21.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = scheme.onSurface, style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.5.sp, lineHeight = 23.sp, fontWeight = FontWeight.Normal))
                if (sub != null) Text(sub, color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 14.5.sp, lineHeight = 19.sp), maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            if (end != null) { Spacer(Modifier.width(12.dp)); end() }
        }
    }
}

@Composable
fun Toggle(icon: Icon, title: String, sub: String, on: Boolean, i: Int, n: Int, change: (Boolean) -> Unit) =
    Entry(icon, title, sub, i, n, { change(!on) }) { Switch(on, change, Modifier.graphicsLayer { scaleX = .94f; scaleY = .94f; transformOrigin = TransformOrigin(1f, .5f) }) }

/** The small button at the end of a row. */
@Composable
fun Small(text: String, on: Boolean = true, click: () -> Unit) =
    FilledTonalButton(click, Modifier.height(38.dp * LocalDensity.current.fontScale.coerceIn(1f, 2f)), on, contentPadding = PaddingValues(horizontal = 16.dp)) { Text(text, fontSize = 14.sp, lineHeight = 19.sp) }

@Composable
private fun Swatch(color: Color, name: String, on: Boolean, click: () -> Unit) {
    Box(Modifier.size(50.dp).clip(CircleShape).background(if (on) scheme.primary else Color.Transparent).selectable(on, role = Role.RadioButton, onClick = click), Alignment.Center) {
        Box(Modifier.size(if (on) 44.dp else 50.dp).background(scheme.surfaceContainer, CircleShape), Alignment.Center) {
            Box(Modifier.size(38.dp).background(color, CircleShape), Alignment.Center) { if (on) Sym(Ic.Check, tint = if (color.luminance() > .5f) Color.Black else Color.White, label = name) }
        }
    }
}

/* ---------- About ---------- */

// This page alone has the full sizes of Surge; the other settings pages are a little smaller. The user wants it so.

private const val CREATOR = "Dilshan Karunarathne"
private const val PROFILE = "https://github.com/dilshan21jan2k"

@Composable
private fun About(back: () -> Unit) {
    var creator by remember { mutableStateOf(false) }
    var window by remember { mutableStateOf("") }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // short screens put the title in the top bar, so everything still fits
        val tight = maxHeight < 700.dp
        Scaffold(
            containerColor = scheme.background,
            topBar = {
                TopAppBar({ if (tight) Text("About") }, navigationIcon = { IconButton(back) { Sym(Ic.ArrowBack, label = "Back") } }, colors = TopAppBarDefaults.topAppBarColors(containerColor = scheme.background))
            }
        ) { pad ->
            BoxWithConstraints(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
                FitPage(
                    constraints.maxHeight, 250.dp, Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    top = { if (!tight) Text("About", Modifier.padding(start = 8.dp, top = 12.dp, bottom = 24.dp), style = MaterialTheme.typography.displaySmall) },
                    middle = { AboutCard() },
                    bottom = {
                        Column(Modifier.padding(bottom = pad.calculateBottomPadding() + 16.dp)) {
                            Spacer(Modifier.height(10.dp))
                            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(3.dp)) {
                                // the app has no public page yet: the tile is shown, but does nothing
                                Tile(painterResource(R.drawable.ic_github), "GitHub", tileShape(0), Modifier.weight(1f), tight, null)
                                Tile(rememberVectorPainter(Ic.Shield.filled), "Privacy", tileShape(1), Modifier.weight(1f), tight) { window = "Privacy" }
                                Tile(rememberVectorPainter(Ic.Code.filled), "Licenses", tileShape(2), Modifier.weight(1f), tight) { window = "Licenses" }
                            }
                            Text(
                                "Creator", Modifier.fillMaxWidth().padding(start = 8.dp, top = 22.dp, bottom = 12.dp), color = scheme.onBackground, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold
                            )
                            Card(0, 1, { creator = true }) {
                                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = if (tight) 12.dp else 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Avatar(if (tight) 56.dp else 68.dp)
                                    Spacer(Modifier.width(18.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(CREATOR, color = scheme.onSurface, style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp), fontWeight = FontWeight.SemiBold)
                                        Spacer(Modifier.height(2.dp))
                                        Text("Creator of Gallery", style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp), color = scheme.onSurfaceVariant)
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Sym(Ic.ChevronRight, tint = scheme.onSurfaceVariant, label = "Open")
                                }
                            }
                        }
                    }
                )
            }
        }
    }
    if (creator) ModalBottomSheet({ creator = false }, sheetState = rememberModalBottomSheetState(true)) { CreatorSheet() }
    if (window.isNotEmpty()) InfoWindow(window) { window = "" }
}

/** [top], [middle] and [bottom] below each other, the middle as tall as fills [view] pixels exactly but at least [least]. */
@Composable
private fun FitPage(view: Int, least: Dp, modifier: Modifier, top: @Composable () -> Unit, middle: @Composable () -> Unit, bottom: @Composable () -> Unit) {
    Layout(contents = listOf(top, middle, bottom), modifier = modifier) { (t, m, b), c ->
        val loose = Constraints(maxWidth = c.maxWidth)
        val tops = t.map { it.measure(loose) }
        val ends = b.map { it.measure(loose) }
        val th = tops.sumOf { it.height }
        val eh = ends.sumOf { it.height }
        val mh = maxOf(view - th - eh, least.roundToPx())
        val mid = m.map { it.measure(Constraints.fixed(c.maxWidth, mh)) }
        layout(c.maxWidth, th + mh + eh) {
            var y = 0
            tops.forEach { it.place(0, y); y += it.height }
            mid.forEach { it.place(0, y) }
            y += mh
            ends.forEach { it.place(0, y); y += it.height }
        }
    }
}

private const val LONG = "Your photos and videos the way you like them: group albums by dragging, pinch between layouts, see them on a map, lock what is yours alone. No ads, no tracking."
private const val SHORT = "Your photos, your way. No ads, no tracking."

/** The app's icon and name, a few words about it and the build, in whatever height is left; the words that don't fit whole stay out. */
@Composable
private fun AboutCard() {
    val glyph = painterResource(R.drawable.glyph)
    BoxWithConstraints(Modifier.fillMaxSize().clip(RoundedCornerShape(32.dp)).background(scheme.surfaceContainer).padding(horizontal = 20.dp, vertical = 22.dp), Alignment.Center) {
        val roomy = maxHeight >= 400.dp
        val icon = if (roomy) 104.dp else 80.dp
        val words = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp)
        Layout({
            Box(Modifier.size(icon).clip(RoundedCornerShape(icon * .29f)).background(scheme.primary), Alignment.Center) { Icon(glyph, null, Modifier.size(icon * .6f), scheme.onPrimary) }
            Text("Gallery", color = scheme.onSurface, style = if (roomy) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text("Photos and albums", style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Text(LONG, Modifier.padding(horizontal = 12.dp), style = words, color = scheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Text(SHORT, Modifier.padding(horizontal = 12.dp), style = words, color = scheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(BuildConfig.VERSION_NAME)
                Build.SUPPORTED_ABIS.firstOrNull()?.let { Chip(it.uppercase()) }
                Chip(if (BuildConfig.DEBUG) "Debug" else "Release", true)
            }
        }) { l, c ->
            val loose = c.copy(minWidth = 0, minHeight = 0)
            val logo = l[0].measure(loose)
            val name = l[1].measure(loose)
            val line = l[2].measure(loose)
            val chips = l[5].measure(loose)
            val gap = (if (roomy) 18.dp else 12.dp).roundToPx()
            val under = (if (roomy) 16.dp else 12.dp).roundToPx()
            val fixed = logo.height + under + name.height + 4.dp.roundToPx() + line.height + gap + chips.height
            val text = listOf(l[3], l[4]).map { it.measure(loose) }.firstOrNull { it.height <= c.maxHeight - fixed - gap }
            layout(c.maxWidth, c.maxHeight) {
                var y = ((c.maxHeight - fixed - (text?.let { it.height + gap } ?: 0)) / 2).coerceAtLeast(0)
                fun put(p: Placeable, after: Int) { p.place((c.maxWidth - p.width) / 2, y); y += p.height + after }
                put(logo, under); put(name, 4.dp.roundToPx()); put(line, gap)
                if (text != null) put(text, gap)
                put(chips, 0)
            }
        }
    }
}

@Composable
private fun Chip(text: String, strong: Boolean = false) = Surface(shape = CircleShape, color = if (strong) scheme.primaryContainer else scheme.surfaceContainerHighest) {
    Text(text, Modifier.padding(horizontal = 14.dp, vertical = 7.dp), if (strong) scheme.onPrimaryContainer else scheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp), maxLines = 1)
}

private fun tileShape(i: Int) = (if (i == 0) 26.dp else 8.dp).let { a -> (if (i == 2) 26.dp else 8.dp).let { b -> RoundedCornerShape(a, b, b, a) } }

@Composable
private fun Tile(icon: Painter, label: String, shape: Shape, modifier: Modifier, tight: Boolean, click: (() -> Unit)?) {
    Column(
        modifier.fillMaxHeight().clip(shape).background(scheme.surfaceContainerHigh).then(if (click != null) Modifier.clickable(onClick = click) else Modifier)
            .padding(vertical = if (tight) 12.dp else 18.dp, horizontal = 8.dp), Arrangement.Center, Alignment.CenterHorizontally
    ) {
        Icon(icon, null, Modifier.size(28.dp), scheme.onSurface)
        Spacer(Modifier.height(8.dp))
        Text(label, color = scheme.onSurface, style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp), maxLines = 1)
    }
}

/** Black and white with a little more contrast, as in Surge. */
private val gray = ColorFilter.colorMatrix(ColorMatrix(FloatArray(20).also { m ->
    val c = 1.15f
    for (y in 0..2) { m[y * 5] = .2126f * c; m[y * 5 + 1] = .7152f * c; m[y * 5 + 2] = .0722f * c; m[y * 5 + 4] = 127.5f * (1 - c) }
    m[18] = 1f
}))

/** The creator's portrait on plain light grey. */
@Composable
private fun Avatar(size: Dp) {
    val dark = scheme.background.luminance() < .5f
    Image(painterResource(R.drawable.creator), null, Modifier.size(size).clip(MaterialShapes.Cookie9Sided.toShape()).background(if (dark) Color(0xFFC6C6C6) else Color(0xFFE3E3E3)), contentScale = ContentScale.Crop, colorFilter = gray)
}

/** What the creator window shows: picture, name and role, then the GitHub profile and the two forms. */
@Composable
internal fun CreatorSheet() {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(92.dp)
            Spacer(Modifier.width(20.dp))
            Column(Modifier.weight(1f)) {
                Text(CREATOR, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(2.dp))
                Text("Creator of Gallery", style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(26.dp))
        Button({ visit(ctx, PROFILE) }, Modifier.fillMaxWidth().height(56.dp)) {
            Icon(painterResource(R.drawable.ic_github), null, Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Text("Open GitHub profile", style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(10.dp))
        FilledTonalButton({ visit(ctx, form("problem")) }, Modifier.fillMaxWidth().height(56.dp)) {
            Sym(Ic.BugReport, size = 20.dp)
            Spacer(Modifier.width(12.dp))
            Text("Report a problem", style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(10.dp))
        FilledTonalButton({ visit(ctx, form("idea")) }, Modifier.fillMaxWidth().height(56.dp)) {
            Sym(Ic.Lightbulb, size = 20.dp)
            Spacer(Modifier.width(12.dp))
            Text("Suggest an idea", style = MaterialTheme.typography.titleMedium)
        }
    }
}

private val LICENSES = listOf(
    "YuNet, finds faces" to "BSD 3-Clause, © Shiqi Yu", "GhostFaceNets, tells faces apart" to "MIT, © HamadYA", "LiteRT, runs both on the phone" to "Apache 2.0",
    "Jetpack Compose, Material 3 and AndroidX" to "Apache 2.0", "Kotlin and kotlinx libraries" to "Apache 2.0", "Media3 ExoPlayer, plays videos" to "Apache 2.0",
    "AndroidSVG, draws SVG files" to "Apache 2.0, © Paul LeBeau", "Tink, encrypts Private" to "Apache 2.0", "OkHttp, for the internet" to "Apache 2.0", "Google Play services, signs in to Google Drive" to "Android Software Development Kit License", "Material Symbols" to "Apache 2.0", "Octicons (GitHub mark)" to "MIT", "GeoNames, names of towns" to "Creative Commons Attribution 4.0",
    "OpenStreetMap, the data of the maps" to "Open Database License, © OpenStreetMap contributors", "OpenFreeMap and OpenMapTiles, serve the maps" to "Creative Commons Attribution 4.0", "MapLibre Native, draws the maps" to "BSD 2-Clause", "OkHttp and Gson" to "Apache 2.0", "Timber" to "Apache 2.0",
    "Google Sans Flex" to "SIL Open Font License 1.1", "Noto Sans, the letters on the maps" to "SIL Open Font License 1.1",
)

@Composable
private fun InfoWindow(which: String, close: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(
        close, icon = { Sym(if (which == "Privacy") Ic.Shield else Ic.Code, true) }, title = { Text(which) },
        text = {
            // both windows have the same height, however long their text is
            val size = Modifier.height((LocalConfiguration.current.screenHeightDp * .42f).dp)
            if (which == "Privacy") Scrolling(size) {
                Text("Your photos leave this phone only when you want it: when you share them, or when you choose albums for the backup. There are no ads and no tracking.\n\nGallery uses the internet for maps, for the backup if you turn it on, and once a day to ask GitHub for a new version of itself. Maps come from OpenFreeMap, which gets to know which part of the map is shown. Town names and addresses come from this phone’s own map service, on most phones Google’s; it is asked about the spots where photos were taken, but not about photos in Private or in locked albums. You can turn maps and names off in Settings, General.\n\nWho is in your photos is found out on this phone, and what Gallery remembers about faces stays in the app. Only if you connect Google Drive in Settings, Backup, an encrypted copy of it goes there, into your own account. The albums you choose go there as well, as normal files that aren’t encrypted by Gallery, so you can open them in Google Drive. Gallery sees nothing in your Google Drive but the files it made itself.\n\nWhat you put into Private is encrypted on this phone, and the key never leaves it. Uninstalling Gallery deletes Private, so move things out first.\n\nWhen you share a photo, its location is left out unless you turn that off. In the backup it stays in the file.")
            } else Scrolling(size) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Gallery is built with these open-source parts:")
                    LICENSES.forEach { (name, license) ->
                        Column {
                            Text(name, color = scheme.onSurface, style = MaterialTheme.typography.bodyLarge)
                            Text(license, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                        }
                    }
                    Text(remember { ctx.assets.open("licenses.txt").use { it.readBytes().decodeToString() } }, fontSize = 13.sp, lineHeight = 18.sp)
                }
            }
        },
        confirmButton = { TextButton(close) { Text("OK") } }
    )
}

/** Text in a window that may be longer than its place; a line shows where more of it is hidden. */
@Composable
private fun Scrolling(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val s = rememberScrollState()
    Column(modifier) {
        HorizontalDivider(color = if (s.canScrollBackward) scheme.outlineVariant else Color.Transparent)
        Column(Modifier.weight(1f, false).fillMaxWidth().verticalScroll(s)) { content() }
        HorizontalDivider(color = if (s.canScrollForward) scheme.outlineVariant else Color.Transparent)
    }
}

/**
 * Problems and ideas go to Gallery's page on GitHub, as with Surge. Gallery only opens the form there and fills in the version and the phone; the user
 * writes the rest and sends it, or doesn't.
 */
private fun form(name: String): String {
    val maker = Build.MANUFACTURER.orEmpty().replaceFirstChar { it.uppercase() }
    val phone = if (maker == "Google" || Build.MODEL.startsWith(maker, true)) Build.MODEL else "$maker ${Build.MODEL}"
    return "https://github.com/${com.surge.gallery.data.Updates.REPO}/issues/new?template=$name.yml" +
        if (name == "problem") "&system=" + Uri.encode("Gallery ${BuildConfig.VERSION_NAME} on Android ${Build.VERSION.RELEASE} ($phone)") else ""
}

private fun visit(ctx: Context, url: String) {
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (_: Exception) {
        // no browser: copy it so that it can be pasted somewhere
        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("link", url))
        android.widget.Toast.makeText(ctx, "No app can open links. Link copied.", android.widget.Toast.LENGTH_SHORT).show()
    }
}
