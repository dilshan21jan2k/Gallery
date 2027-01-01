package com.surge.gallery.ui

import android.content.ClipData
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.surge.gallery.Model
import com.surge.gallery.count
import com.surge.gallery.data.Entry
import com.surge.gallery.data.Item
import com.surge.gallery.data.albumName
import kotlinx.coroutines.launch

/** Windows that ask or offer something. */
sealed class Sheet(val dialog: Boolean = false) {
    class Name(val title: String, val value: String, val yes: String, val cancel: () -> Unit = {}, val ok: (String) -> Unit) : Sheet(true)
    /** Something to agree to. With [no] on the other button there are two answers, and [other] is what that one does. */
    class Ask(val title: String, val text: String, val yes: String, val no: String = "Cancel", val other: () -> Unit = {}, val ok: () -> Unit) : Sheet(true)
    class Crash(val text: String) : Sheet(true)
    /** A new version of Gallery can be installed. */
    class Renew(val news: com.surge.gallery.data.News) : Sheet(true)
    /** Asks for a password. A new one has [least] characters and is typed twice. [ok] says what is wrong with it, or nothing. */
    class Word(val title: String, val text: String, val yes: String, val least: Int = 0, val no: Pair<String, () -> Unit>? = null, val ok: suspend (String) -> String?) : Sheet(true)
    class Move(val items: List<Item>, val copy: Boolean) : Sheet()
}

@Composable
fun Sheets(m: Model) {
    val s = m.sheet ?: return
    androidx.compose.runtime.key(s) {
        if (s.dialog) when (s) {
            is Sheet.Name -> NameDialog(m, s)
            is Sheet.Ask -> AlertDialog(
                { m.sheet = null }, title = { Text(s.title, style = Head, fontSize = 22.sp, lineHeight = 27.sp) }, text = { Text(s.text, fontSize = 15.sp, lineHeight = 21.sp) },
                confirmButton = { Button({ m.sheet = null; s.ok() }) { Text(s.yes) } }, dismissButton = { TextButton({ m.sheet = null; s.other() }) { Text(s.no) } }, containerColor = scheme.surfaceContainerHigh
            )
            is Sheet.Crash -> CrashDialog(m, s)
            is Sheet.Renew -> RenewDialog(m, s.news)
            is Sheet.Word -> WordDialog(m, s)
            else -> Unit
        } else Bottom(m, s)
    }
}

@Composable
private fun NameDialog(m: Model, s: Sheet.Name) {
    var t by remember { mutableStateOf(TextFieldValue(s.value, TextRange(0, s.value.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val no = { m.sheet = null; s.cancel() }
    val go = { t.text.trim().let { if (it.isNotEmpty()) { m.sheet = null; s.ok(it) } } }
    AlertDialog(
        no, title = { Text(s.title, style = Head, fontSize = 22.sp) },
        text = {
            OutlinedTextField(
                t, { t = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true, shape = RoundedCornerShape(18.dp), placeholder = { Text("Name") }, textStyle = TextStyle(fontSize = 17.sp, fontFamily = Sans),
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { go() }
            )
        },
        confirmButton = { Button({ go() }, enabled = t.text.isNotBlank()) { Text(s.yes) } }, dismissButton = { TextButton(no) { Text("Cancel") } }, containerColor = scheme.surfaceContainerHigh
    )
}

@Composable
private fun WordDialog(m: Model, s: Sheet.Word) {
    var one by remember { mutableStateOf("") }
    var two by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var wrong by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val next = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val new = s.least > 0
    // also after a wrong password, so that the next one can be typed right away
    LaunchedEffect(busy) { if (!busy) runCatching { focus.requestFocus() } }
    val full = if (new) one.length >= s.least && two.isNotEmpty() else one.isNotEmpty()
    val go = go@{
        if (busy || !full) return@go
        if (new && one != two) { wrong = "The two aren’t the same"; return@go }
        busy = true
        m.scope.launch { val w = try { s.ok(one) } finally { busy = false }; if (w == null) { if (m.sheet === s) m.sheet = null } else { wrong = w; one = if (new) one else "" } }
        Unit
    }
    @Composable fun field(v: String, hint: String, at: FocusRequester, last: Boolean, change: (String) -> Unit) = OutlinedTextField(
        v, { change(it); wrong = null }, Modifier.fillMaxWidth().focusRequester(at), enabled = !busy, singleLine = true, isError = wrong != null && last, shape = RoundedCornerShape(18.dp), label = { Text(hint) }, textStyle = TextStyle(fontSize = 17.sp, fontFamily = Sans),
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = if (at === focus) ({ IconButton({ show = !show }) { Sym(if (show) Ic.VisibilityOff else Ic.Visibility, label = if (show) "Hide password" else "Show password") } }) else null,
        supportingText = if (last && wrong != null) ({ Text(wrong!!) }) else if (new && !last) ({ Text("At least ${s.least} letters or digits") }) else null,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = if (last) ImeAction.Done else ImeAction.Next), keyboardActions = KeyboardActions(onNext = { next.requestFocus() }, onDone = { go() })
    )
    AlertDialog(
        { if (!busy) m.sheet = null }, title = { Text(s.title, style = Head, fontSize = 22.sp) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(s.text, Modifier.padding(bottom = 12.dp), fontSize = 15.sp, lineHeight = 21.sp)
                field(one, "Password", focus, !new) { one = it }
                if (new) field(two, "Once more", next, true) { two = it }
            }
        },
        confirmButton = { Button({ go() }, enabled = full && !busy) { if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp) else Text(s.yes) } },
        dismissButton = { TextButton({ m.sheet = null; s.no?.second?.invoke() }, enabled = !busy) { Text(s.no?.first ?: "Cancel") } }, containerColor = scheme.surfaceContainerHigh
    )
}

@Composable
private fun CrashDialog(m: Model, s: Sheet.Crash) {
    val ctx = LocalContext.current
    AlertDialog(
        { m.sheet = null }, title = { Text("Gallery stopped last time", style = Head, fontSize = 22.sp, lineHeight = 27.sp) },
        text = { Text("Sorry about that. Copy the details and send them along, then it can be fixed. They hold no photos and no names.", fontSize = 15.sp, lineHeight = 21.sp) },
        confirmButton = {
            Button({
                ctx.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Gallery", s.text))
                m.sheet = null; m.say("Copied")
            }) { Text("Copy details") }
        },
        dismissButton = { TextButton({ m.sheet = null }) { Text("Close") } }, containerColor = scheme.surfaceContainerHigh
    )
}

@Composable
private fun Bottom(m: Model, s: Sheet) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = s !is Sheet.Move)
    val scope = rememberCoroutineScope()
    /** Slides away first, then does it. */
    fun then(f: () -> Unit) { scope.launch { state.hide(); if (m.sheet === s) m.sheet = null; f() } }
    ModalBottomSheet({ if (m.sheet === s) m.sheet = null }, sheetState = state, containerColor = scheme.surfaceContainerLow, shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)) {
        when (s) {
            is Sheet.Move -> MoveSheet(m, s, ::then)
            else -> Unit
        }
    }
}

@Composable
private fun Head(title: String, sub: String?) {
    Box(Modifier.padding(start = 6.dp, end = 6.dp, bottom = if (sub == null) 14.dp else 4.dp)) { Title(title) }
    if (sub != null) Text(sub, Modifier.padding(start = 6.dp, end = 6.dp, bottom = 14.dp), scheme.onSurfaceVariant, fontSize = 15.sp, lineHeight = 20.sp)
}

@Composable
private fun MoveSheet(m: Model, s: Sheet.Move, then: (() -> Unit) -> Unit) {
    val here = s.items.map { it.dir }.distinct().singleOrNull()
    val vault = s.items.any { it.vault != null }
    val shelf = m.shelf(vault)
    val list = remember(shelf.entries) { shelf.entries.flatMap { e -> e.album?.let { listOf(it to "") } ?: e.albums.map { a -> a to e.name } }.filter { it.first != here } }
    fun put(dir: String) { m.sel = null; if (vault) m.shelve(s.items, dir, s.copy) else if (s.copy) m.copyTo(s.items, dir) else m.moveTo(s.items, dir) }
    fun go(dir: String) = then { put(dir) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Head((if (s.copy) "Copy " else "Move ") + count(s.items.size, "item") + " to", null)
        val extra = if (s.copy || vault) 1 else 2
        LazyColumn(verticalArrangement = Arrangement.spacedBy(3.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)) {
            fun shape(i: Int): RoundedCornerShape {
                val a = if (i == 0) 24.dp else 6.dp
                val b = if (i == list.size + extra - 1) 24.dp else 6.dp
                return RoundedCornerShape(a, a, b, b)
            }
            item {
                Line(shape(0), "New album", lead = { Square(Ic.Add) }) {
                    then { m.sheet = Sheet.Name("New album", "", "Create") { t -> shelf.newAlbum(t)?.let(::put) } }
                }
            }
            if (!s.copy && !vault) item {
                Line(shape(1), "Private", "Encrypted, no other app can see it", lead = { Square(Ic.ShieldLock) }) {
                    then {
                        if (m.guarded()) m.sheet = Sheet.Ask(
                            "Move ${count(s.items.size, "item")} to Private?", "The files are encrypted and leave the phone’s folders. If you uninstall Gallery without moving them out first, they are lost.", "Move to Private"
                        ) { m.sel = null; m.hide(s.items) }
                    }
                }
            }
            itemsIndexed(list, { _, p -> p.first }) { i, (dir, group) ->
                val locked = shelf.isLocked(dir)
                val items = shelf.album(dir)
                Line(shape(i + extra), albumName(dir), (if (group.isEmpty()) "" else "$group, ") + if (locked) "Locked" else "%,d".format(items.size), lead = {
                    Face(m, remember(dir) { Entry(album = dir) }, Modifier.size(48.dp), 14.dp, shelf)
                }) { go(dir) }
            }
        }
    }
}

@Composable
private fun Square(icon: Icon) = Box(Modifier.size(48.dp).background(scheme.secondaryContainer, RoundedCornerShape(14.dp)), Alignment.Center) { Sym(icon, true, tint = scheme.onSecondaryContainer) }
