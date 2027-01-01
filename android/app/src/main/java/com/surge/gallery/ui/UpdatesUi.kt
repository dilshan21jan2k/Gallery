package com.surge.gallery.ui

import android.content.Context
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
        else -> Setting.UPDATES.summary
    }
}

/** Settings, Updates: the same page as in Surge. */
fun LazyListScope.updates(m: Model) {
    val u = m.updates
    item { Section("New versions") }
    item { VersionRow(m) }
    item { Toggle(Ic.CloudDownload, "Download updates automatically", "In the background, but not on mobile data. You choose when to install.", u.kept.auto, 1, 2) { on -> u.set { it.copy(auto = on) } } }
    val new = when (val s = u.state) { is State.Found -> s.news; is State.Loading -> s.news; is State.Ready -> s.news; is State.Going -> s.news; else -> null }
    val notes = new?.notes ?: u.notes
    if (notes.isNotEmpty()) {
        item { Section(if (new != null) "New in Gallery ${new.version}" else "New in this version") }
        item { Column(Modifier.fillMaxWidth().background(scheme.surfaceContainer, RoundedCornerShape(26.dp)).padding(horizontal = 21.dp, vertical = 18.dp)) { Points(notes) } }
    }
}

@Composable
private fun VersionRow(m: Model) {
    val ctx = LocalContext.current
    val u = m.updates
    var result by remember { mutableStateOf<String?>(null) }
    val s = u.state
    Entry(
        Ic.SystemUpdateAlt, "Gallery ${Updates.current}",
        when (s) {
            State.None -> result ?: "Touch Check to look for a new version."
            State.Looking -> "Looking for a newer version…"
            is State.Found -> if (s.missed) "Gallery ${s.news.version} couldn’t be downloaded. Try again later." else "Gallery ${s.news.version} is available (${bytes(ctx, s.news.size)})."
            is State.Loading -> "Downloading Gallery ${s.news.version}… ${(u.share * 100).toInt()}%"
            is State.Ready -> "Gallery ${s.news.version} is ready to install."
            is State.Going -> "Installing Gallery ${s.news.version}…"
        },
        0, 2
    ) {
        when (s) {
            State.None -> Small("Check") {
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
