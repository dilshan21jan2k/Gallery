package com.surge.gallery.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.surge.gallery.Model
import com.surge.gallery.count
import com.surge.gallery.data.Entry
import com.surge.gallery.data.Pin
import com.surge.gallery.data.albumName
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

// Private: its albums, its settings, and its PIN.

@Composable
fun PrivatePage(m: Model, p: Page.Private) {
    val s = p.grid
    val shelf = m.safe
    val list = shelf.entries
    var hint by remember { mutableStateOf<String?>(null) }
    val groups = list.count { it.group != null }
    val n = list.sumOf { if (it.group != null) it.albums.size else 1 }
    Room(m, s)
    Column(Modifier.fillMaxSize()) {
        Top(m, s, "Private", hint ?: if (n == 0) "" else (if (groups > 0) count(groups, "group") + ", " else "") + count(n, "album"), p, { list.map { it.key } }) {
            if (!m.vaultBroken) {
                Knob(Ic.Add, "New album") { newAlbum(m) }
                if (n > 1) Dots(m, "Sort albums", icon = Ic.Sort) {
                    orders(shelf.prefs.albumSort, Triple("", "My own order", Ic.DragPan), Triple("recent", "Newest first", Ic.ArrowDownward), Triple("name", "Name", Ic.SortByAlpha), Triple("count", "Most items", Ic.PhotoLibrary)) { k ->
                        s.scroll = 0f
                        shelf.change { it.copy(albumSort = k) }
                    }
                }
                Knob(Ic.Settings, "Private settings") { m.open(Page.Safe()) }
            }
        }
        when {
            m.vaultBroken -> Empty(Ic.SyncProblem, "Private can’t be opened", "The key for these files is missing on this phone. Nothing was deleted.")
            list.isEmpty() -> Empty(Ic.ShieldLock, "Nothing private yet", "Make an album here, or hold one of your albums and choose Move to Private. Its files are encrypted and no other app can open them.") { Next("New album") { newAlbum(m) } }
            else -> AlbumGrid(m, list, s, shelf = shelf, hint = { hint = it }) { openEntry(m, it, shelf) }
        }
    }
}

private fun newAlbum(m: Model) { m.sheet = Sheet.Name("New album", "", "Create") { t -> m.safe.newAlbum(t)?.let { m.open(Page.Album(m, it, true)) } } }

/** All photos, to choose what goes into an album of Private. */
@Composable
fun AddPage(m: Model, p: Page.Add) {
    val s = p.grid
    val list = m.photos
    val sort = m.prefs.photoSort
    Room(m, s, DOCK)
    LaunchedEffect(Unit) { m.sel = Selection(Kind.ADD, s, emptySet()) }
    // closing the selection is the way back here
    LaunchedEffect(p) { snapshotFlow { m.sel?.grid === s }.drop(1).collect { if (!it && !p.going) p.leave() } }
    Column(Modifier.fillMaxSize()) {
        Top(m, s, "Add to ${albumName(p.dir)}", "Tap the photos you want", p, { list.map { it.id } })
        if (list.isEmpty()) Nothing(m) else PhotoGrid(m, list, s, Kind.ADD, Modifier.fillMaxSize(), sort.isEmpty() || sort == "old") { }
    }
}

/* ---------- settings ---------- */

@Composable
fun SafePage(m: Model, p: Page.Safe) {
    val s = m.secret
    val items = m.hidden
    val ctx = LocalContext.current
    Big("Private", p::leave) {
        item { Section("Lock") }
        if (s.pin == null) item {
            Entry(Ic.Password, "Set a PIN", "Until then, your phone’s lock opens it", 0, 1, click = { m.open(Page.Lock(Page.Lock.SET)) })
        } else {
            item { Entry(Ic.Password, "Change PIN", "The PIN that opens Private", 0, 4, click = { m.open(Page.Lock(Page.Lock.CHANGE)) }) }
            item { Toggle(Ic.Fingerprint, "Fingerprint or face", "Opens Private without typing", s.finger, 1, 4) { on -> m.keep { it.copy(finger = on) } } }
            item {
                Toggle(Ic.LockReset, "Help with a forgotten PIN", "Your phone’s lock allows a new one", s.rescue, 2, 4) { on ->
                    if (on) m.keep { it.copy(rescue = true) }
                    else m.sheet = Sheet.Ask("Turn this off?", "Then nobody can open Private without its PIN or your fingerprint. If you forget the PIN, the photos in it are lost.", "Turn off") { m.keep { it.copy(rescue = false) } }
                }
            }
            item { Entry(Ic.LockOpen, "Turn off the PIN", "Your phone’s lock opens it again", 3, 4, click = { m.open(Page.Lock(Page.Lock.OFF)) }) }
        }
        item { Section("Albums") }
        item { Entry(Ic.Add, "New album", "Outside Private, a folder in Pictures", 0, 2, click = { newAlbum(m) }) }
        item { Entry(Ic.Image, "Album covers", "The picture on the front of an album", 1, 2, click = { m.open(Page.Covers()) }) }
        if (items.isNotEmpty()) {
            item { Section("Files") }
            item {
                Entry(Ic.FolderCopy, "Move everything out", "${count(items.size, "item")}, ${android.text.format.Formatter.formatShortFileSize(ctx, items.sumOf { it.size })}. Do this before you uninstall Gallery, or they are lost.", 0, 1, click = {
                    m.sheet = Sheet.Ask("Move everything out of Private?", "All ${count(items.size, "item")} go back to the phone’s folders, where other apps can see them.", "Move out") { p.leave(); m.release(m.safe.entries.flatMap { e -> e.album?.let(::listOf) ?: e.albums }) }
                })
            }
        }
    }
}

/** The albums of Private, to change their covers. */
@Composable
fun CoversPage(m: Model, p: Page.Covers) {
    val shelf = m.safe
    val list = shelf.entries.flatMap { e -> e.album?.let { listOf(it to "") } ?: e.albums.map { it to e.name } }.filter { shelf.album(it.first).isNotEmpty() }
    Column(Modifier.fillMaxSize()) {
        Top(m, null, "Album covers", "Choose an album", p)
        if (list.isEmpty()) Empty(Ic.PhotoLibrary, "No albums yet", "Albums with photos in them show up here.", UNDER)
        else LazyColumn(
            Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 6.dp, 16.dp, 28.dp + foot()), verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            itemsIndexed(list, { _, it -> it.first }) { i, (dir, group) ->
                val a = if (i == 0) 24.dp else 6.dp
                val b = if (i == list.lastIndex) 24.dp else 6.dp
                Line(
                    RoundedCornerShape(a, a, b, b), albumName(dir), (if (group.isEmpty()) "" else "$group, ") + if (shelf.art(dir) != null) "Cover from Gallery" else if (dir in shelf.prefs.covers) "Your own cover" else "Newest photo",
                    lead = { Face(m, remember(dir) { Entry(album = dir) }, Modifier.size(52.dp), 15.dp, shelf) }, end = { Sym(Ic.ChevronRight, tint = scheme.onSurfaceVariant) }
                ) { m.open(Page.Cover(dir, true)) }
            }
        }
    }
}

/* ---------- the PIN ---------- */

/** Typing the PIN: to open Private, or in steps to choose a new one. */
@Composable
fun LockPage(m: Model, p: Page.Lock) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    // CHANGE and OFF first want the PIN there is now
    var why by remember { mutableIntStateOf(p.why) }
    var first by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var wait by remember { mutableIntStateOf(m.secret.waits(System.currentTimeMillis())) }
    val shake = remember { Animatable(0f) }
    val known = m.secret.pin?.length ?: 4
    val setting = why == Page.Lock.SET
    val from = p.why == Page.Lock.OPEN

    fun inside() { p.leave(); m.open(Page.Private(m)) }
    fun no(text: String) {
        wrong = text
        haptic.performHapticFeedback(HapticFeedbackType.Reject)
        scope.launch { shake.snapTo(0f); shake.animateTo(1f, tween(380)); shake.snapTo(0f) }
    }
    fun finger() { if (!m.locked) m.touch?.invoke("Private") { if (!p.going) inside() } }
    fun done() {
        if (busy || p.going) return
        busy = true
        scope.launch {
            val typed = text
            if (!setting) {
                val ok = m.tryPin(typed)
                wait = m.secret.waits(System.currentTimeMillis())
                text = ""
                when {
                    !ok -> no("Wrong PIN")
                    p.why == Page.Lock.CHANGE -> { wrong = null; why = Page.Lock.SET }
                    p.why == Page.Lock.OFF -> if (m.secure()) { m.setPin(null); p.leave(); m.say("PIN turned off") }
                    else -> inside()
                }
            } else if (first == null) { first = typed; text = ""; wrong = null }
            else if (first != typed) { first = null; text = ""; no("The two weren’t the same. Start again.") }
            else {
                m.setPin(typed)
                if (from) inside() else { p.leave(); m.say(if (p.why == Page.Lock.CHANGE) "PIN changed" else "Private now has its own PIN") }
            }
            busy = false
        }
    }
    LaunchedEffect(Unit) { if (from && m.secret.finger && wait == 0) { delay(120); finger() } }
    LaunchedEffect(wait > 0) { while (wait > 0) { delay(1000); wait = m.secret.waits(System.currentTimeMillis()) } }

    fun type(c: Char) {
        val most = if (setting) Pin.LENGTH.last else known
        if (busy || wait > 0 || text.length >= most) return
        haptic.performHapticFeedback(HapticFeedbackType.KeyboardTap)
        wrong = null
        text += c
        if (!setting && text.length == known) done()
    }
    val title = when {
        !setting && p.why == Page.Lock.CHANGE -> "Your PIN now"
        !setting && p.why == Page.Lock.OFF -> "Enter your PIN"
        !setting -> "Private"
        first == null -> if (p.why == Page.Lock.CHANGE || from) "Choose a new PIN" else "Choose a PIN"
        else -> "Type it once more"
    }
    val sub = when {
        wait > 0 -> "Too many tries. Wait ${if (wait > 90) "${(wait + 59) / 60} minutes" else "$wait seconds"}."
        wrong != null -> wrong!!
        setting && first == null -> "4 to 8 digits"
        setting -> "To be sure there is no typo"
        from -> "Enter your PIN"
        else -> "The one that opens Private"
    }
    val bad = wrong != null || wait > 0
    BoxWithConstraints(Modifier.fillMaxSize().clockRoom().footRoom(), Alignment.Center) {
        val low = maxHeight < 560.dp
        val key = minOf(76.dp, (maxWidth - 96.dp) / 3, (maxHeight - if (low) 190.dp else 330.dp) / 4)
        Box(Modifier.align(Alignment.TopStart).padding(8.dp)) { Knob(Ic.ArrowBack, "Back") { p.leave() } }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (!low) Box(Modifier.size(68.dp).background(scheme.primaryContainer, RoundedCornerShape(24.dp)), Alignment.Center) { Sym(Ic.ShieldLock, true, 34.dp, scheme.onPrimaryContainer) }
            AnimatedContent(title, Modifier.padding(top = if (low) 0.dp else 18.dp), { fadeIn(tween(180)) togetherWith fadeOut(tween(115)) }, label = "title") { Title(it, 24) }
            Text(sub, Modifier.padding(top = 4.dp, start = 24.dp, end = 24.dp), if (bad) scheme.error else scheme.onSurfaceVariant, fontSize = 15.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
            Row(
                Modifier.padding(top = 22.dp, bottom = if (low) 14.dp else 30.dp).height(18.dp).offset(x = (kotlin.math.sin(shake.value * 18.85f) * (1 - shake.value) * 14).dp).semantics { contentDescription = count(text.length, "digit") },
                Arrangement.spacedBy(14.dp), Alignment.CenterVertically
            ) {
                val places = if (setting) maxOf(Pin.LENGTH.first, text.length) else known
                repeat(places) { i -> Dot(i < text.length, bad) }
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (r in listOf("123", "456", "789")) Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) { for (c in r) Key(key, c.toString()) { type(c) } }
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    when {
                        setting -> Key(key, null, Ic.Backspace, "Delete a digit", text.isNotEmpty(), quiet = true) { text = text.dropLast(1) }
                        from && m.secret.finger -> Key(key, null, Ic.Fingerprint, "Use the fingerprint", quiet = true) { finger() }
                        else -> Spacer(Modifier.size(key))
                    }
                    Key(key, "0") { type('0') }
                    if (setting) Key(key, null, Ic.Check, "Done", text.length >= Pin.LENGTH.first, strong = true) { done() }
                    else Key(key, null, Ic.Backspace, "Delete a digit", text.isNotEmpty(), quiet = true) { text = text.dropLast(1) }
                }
            }
            Box(Modifier.padding(top = if (low) 4.dp else 18.dp).height(48.dp)) {
                if (!setting && from && m.secret.rescue) TextButton({ m.ask?.invoke("Choose a new PIN for Private") { text = ""; wrong = null; wait = 0; first = null; why = Page.Lock.SET } }) { Text("Forgot the PIN?", fontSize = 15.sp, fontWeight = FontWeight(600)) }
            }
        }
    }
}

@Composable
private fun Dot(on: Boolean, bad: Boolean) {
    val z by animateFloatAsState(if (on) 1f else .62f, label = "dot")
    val c = if (bad) scheme.error else if (on) scheme.primary else scheme.outlineVariant
    Box(Modifier.size(16.dp).graphicsLayer { scaleX = z; scaleY = z }.background(c, CircleShape))
}

/** One key of the pad; like the ones of the phone's own lock it gets less round while a finger is on it. */
@Composable
private fun Key(size: Dp, text: String?, icon: Icon? = null, label: String? = null, on: Boolean = true, strong: Boolean = false, quiet: Boolean = false, click: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val r by animateFloatAsState(if (down) .3f else .5f, tween(if (down) 60 else 240), label = "key")
    val back = if (strong && on) scheme.primary else if (quiet || strong) Color.Transparent else scheme.surfaceContainerHigh
    val ink = if (strong && on) scheme.onPrimary else scheme.onSurface
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * r)).background(back).clickable(source, ripple(), on, role = Role.Button, onClick = click).graphicsLayer { alpha = if (on) 1f else .3f }, Alignment.Center
    ) {
        if (text != null) Text(text, color = ink, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight(500))
        else if (icon != null) Sym(icon, strong, 28.dp, ink, label)
    }
}
