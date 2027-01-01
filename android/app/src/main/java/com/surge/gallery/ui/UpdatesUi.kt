package com.surge.gallery.ui

import android.content.ClipboardManager
import android.content.Context
import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.surge.gallery.Model
import com.surge.gallery.data.News
import com.surge.gallery.data.Updates
import com.surge.gallery.data.Updates.State
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private fun bytes(ctx: Context, n: Long) = Formatter.formatShortFileSize(ctx, n)

/** One line about new versions for the list of settings. */
fun updatesLine(m: Model): String {
    val u = m.updates
    return when (val s = u.state) {
        is State.Ready -> "Gallery ${s.news.version} is ready to install"
        is State.Found -> "Gallery ${s.news.version} is available"
        is State.Loading -> "Gallery ${s.news.version} is being downloaded"
        else -> if (u.kept.snag != null) "The key for GitHub doesn’t work any more" else Setting.UPDATES.summary
    }
}

/** "January 2, 2028" for "2028-01-02" */
private fun dayText(day: String): String? = runCatching { LocalDate.parse(day).format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(Locale.getDefault(), "MMMMdyyyy"))) }.getOrNull()

/** Settings, Updates: the same page as in Surge, and the key that the private page on GitHub asks for. */
fun LazyListScope.updates(m: Model) {
    val u = m.updates
    item { Section("New versions") }
    // the key is only spoken of when GitHub wants one
    val n = if (u.kept.shut || u.keyed) 3 else 2
    item { VersionRow(m, n) }
    item { Toggle(Ic.CloudDownload, "Download updates automatically", "In the background, but not on mobile data. You choose when to install.", u.kept.auto, 1, n) { on -> u.set { it.copy(auto = on) } } }
    if (n == 3) item {
        val k = u.kept
        Entry(
            Ic.Key, "Key for GitHub",
            when {
                k.snag != null -> k.snag.text
                u.locked -> "Needed once, as Gallery’s page on GitHub is private"
                else -> dayText(k.ends)?.let { "Works until $it" } ?: "Saved on this phone"
            },
            2, 3, click = { m.open(Page.Key()) }
        )
    }
    val new = when (val s = u.state) { is State.Found -> s.news; is State.Loading -> s.news; is State.Ready -> s.news; is State.Going -> s.news; else -> null }
    val notes = new?.notes ?: u.notes
    if (notes.isNotEmpty()) {
        item { Section(if (new != null) "New in Gallery ${new.version}" else "New in this version") }
        item { Column(Modifier.fillMaxWidth().background(scheme.surfaceContainer, RoundedCornerShape(26.dp)).padding(horizontal = 21.dp, vertical = 18.dp)) { Points(notes) } }
    }
}

@Composable
private fun VersionRow(m: Model, n: Int) {
    val ctx = LocalContext.current
    val u = m.updates
    var result by remember { mutableStateOf<String?>(null) }
    val s = u.state
    Entry(
        Ic.SystemUpdateAlt, "Gallery ${Updates.current}",
        when (s) {
            State.None -> result ?: "You get new versions from Gallery’s page on GitHub."
            State.Looking -> "Looking for a newer version…"
            is State.Found -> if (s.missed) "Gallery ${s.news.version} couldn’t be downloaded. Try again later." else "Gallery ${s.news.version} is available (${bytes(ctx, s.news.size)})."
            is State.Loading -> "Downloading Gallery ${s.news.version}… ${(u.share * 100).toInt()}%"
            is State.Ready -> "Gallery ${s.news.version} is ready to install."
            is State.Going -> "Installing Gallery ${s.news.version}…"
        },
        0, n
    ) {
        when (s) {
            State.None -> if (u.locked || u.kept.snag != null) Small("Set up") { m.open(Page.Key()) } else Small("Check") {
                m.scope.launch {
                    result = null
                    result = try { if (u.look()) null else "This is the newest version." } catch (e: CancellationException) { throw e } catch (e: Updates.Trouble) { e.why.text }
                }
            }
            is State.Found -> Small("Download") { u.load() }
            is State.Ready -> Button({ m.sheet = Sheet.Renew(s.news) }, Modifier.height(38.dp * LocalDensity.current.fontScale.coerceIn(1f, 2f)), contentPadding = PaddingValues(horizontal = 16.dp)) { Text("Update", fontSize = 14.sp, lineHeight = 19.sp) }
            else -> LoadingIndicator(Modifier.size(40.dp))
        }
    }
}

@Composable
private fun Points(notes: List<String>) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    notes.forEach { Row { Text("•", Modifier.width(16.dp), scheme.onSurfaceVariant, fontSize = 15.sp, lineHeight = 21.sp); Text(it, Modifier.weight(1f), scheme.onSurface, fontSize = 15.sp, lineHeight = 21.sp) } }
}

/** What is new, and the last word before it is installed. */
@Composable
fun RenewDialog(m: Model, n: News) {
    val ctx = LocalContext.current
    val u = m.updates
    val allowed = remember { u.allowed }
    val later = { m.sheet = null; u.later(n) }
    AlertDialog(
        later, icon = { Sym(Ic.SystemUpdateAlt) }, title = { Text("Update to Gallery ${n.version}?", style = Head, fontSize = 22.sp, lineHeight = 27.sp) },
        text = {
            Column(Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * .5f).dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp)) {
                if (n.notes.isNotEmpty()) Points(n.notes)
                Text("Gallery closes for this, and you can open it again after a moment. Your photos, albums and settings stay as they are." + if (m.roll.going != null) " The backup that is running stops, and the next one goes on from there." else "", fontSize = 15.sp, lineHeight = 21.sp)
                if (!allowed) Text("Android asks for your permission once: on the next page, turn on “Allow from this source” for Gallery, then come back.", fontSize = 15.sp, lineHeight = 21.sp)
            }
        },
        confirmButton = {
            Button({
                m.sheet = null
                when {
                    m.work != null -> m.say("Gallery is still working. Try it again in a moment.")
                    // not allowed yet: Android's page with the switch opens, and the update goes on when the user is back
                    !allowed && runCatching { ctx.startActivity(u.askToAllow()) }.isSuccess -> Unit
                    else -> m.scope.launch { if (!u.install()) m.say("The update couldn’t be started. Try it again.") }
                }
            }) { Text(if (allowed) "Update" else "Continue") }
        },
        dismissButton = { TextButton(later) { Text("Later") } }, containerColor = scheme.surface
    )
}

/** What has to be done once at GitHub. The key is never shown or typed: it is copied there and taken from the clipboard here. */
@Composable
fun KeyPage(m: Model, p: Page.Key) = Big("Key for GitHub", p::leave) {
    val u = m.updates
    item {
        Text(
            "Gallery’s page on GitHub is private. With this key Gallery can read that page and nothing else. It is saved encrypted on this phone only. Don’t send it to anybody.",
            Modifier.padding(start = 8.dp, end = 8.dp, bottom = 18.dp), scheme.onSurfaceVariant, fontSize = 15.sp, lineHeight = 21.sp
        )
    }
    item { Step(1, "Make the key", "Sign in to GitHub if it asks you to. Almost everything is filled in already. Under Repository access, choose “Only select repositories”, then Gallery. At the bottom, touch Generate token, twice.") { Go(m, Updates.MAKE) } }
    item {
        val ctx = LocalContext.current
        Step(2, "Bring it here", "GitHub shows the key only once. Touch the copy icon next to it, come back to this page, and paste it.") {
            Button({
                val board = ctx.getSystemService(ClipboardManager::class.java)
                val text = runCatching { board.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString() }.getOrNull().orEmpty()
                p.busy = true
                m.scope.launch {
                    try {
                        p.wrong = u.unlock(text)
                        if (p.wrong == null) { runCatching { board.clearPrimaryClip() }; m.say("The key works. New versions arrive by themselves."); p.leave() }
                    } finally { p.busy = false }
                }
            }, Modifier.padding(top = 12.dp).heightIn(min = 48.dp), enabled = !p.busy) { Text(if (p.busy) "One moment…" else "Paste the key") }
            p.wrong?.let { Text(it, Modifier.padding(top = 10.dp), scheme.error, fontSize = 15.sp, lineHeight = 21.sp) }
        }
    }
    if (u.keyed) item {
        TextButton({ m.sheet = Sheet.Ask("Remove the key?", "Gallery can’t look for new versions without it. On GitHub the key stays until you delete it there.", "Remove") { u.forget(); p.leave() } }, Modifier.padding(start = 8.dp)) { Text("Remove the key from this phone") }
    }
}
