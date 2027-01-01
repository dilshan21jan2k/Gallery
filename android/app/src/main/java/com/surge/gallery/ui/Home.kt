package com.surge.gallery.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.surge.gallery.Model
import com.surge.gallery.data.Item
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** How many photos the strip has. */
const val MANY = 60

/** All of it fits on the screen without scrolling: a hint, the people, the places on small maps, and in what is left at the bottom the moments: photos to swipe through. */
@Composable
fun Home(m: Model) {
    val shown = m.shown
    val from = m.homeDir
    val strip = with(LocalDensity.current) { remember { StripState(28.dp.toPx()) } }
    var none by remember { mutableStateOf(false) }
    LaunchedEffect(shown, from) {
        if (shown.isEmpty()) return@LaunchedEffect
        if (strip.items.isEmpty()) m.picked?.let(strip::set)
        // the ones on screen stay where they are when only others came or went
        val on = strip.seen()
        val l = withContext(Dispatchers.Default) { some(if (from == null) shown else m.album(from), on, m.dice, MANY) }
        strip.set(l)
        none = l.isEmpty()
    }
    Top(m, null, "Home", "") { Knob(Ic.Search, "Search") { m.open(Page.Search()) } }
    Settle(m, m.lib != null && (shown.isEmpty() || m.towns != null && m.met && (none || strip.items.isNotEmpty())))
    if (shown.isEmpty()) return Nothing(m)
    BoxWithConstraints(Modifier.fillMaxSize().footRoom().padding(bottom = DOCK + 6.dp)) {
        val big = LocalDensity.current.fontScale.coerceIn(1f, 2f)
        // the words: two lines of the hint, three titles and a line of names, each with the room around it
        val words = 36.dp * big + 14.dp + (21.dp * big + 16.dp) * 3 + 18.dp * big + 7.dp + GAP * 2
        val free = maxHeight - words
        // on a small phone everything gets a little lower, so that there is still something to see of the photos
        val (face, card) = SIZES.firstOrNull { (a, b) -> free - a - b >= 200.dp } ?: SIZES.last()
        // only on its side, or with very large words on a very small phone, it has to scroll all the same
        val tight = free - face - card < 104.dp
        Column(Modifier.fillMaxSize().then(if (tight) Modifier.verticalScroll(rememberScrollState()) else Modifier)) {
            // a new version of Gallery takes the place of the hint, and leads to its page
            Below(m.hint, Modifier.padding(top = 2.dp, bottom = 12.dp).then(if (m.told != null) Modifier.clickable(onClickLabel = "Open Updates", role = Role.Button) { m.open(Page.Setting(Setting.UPDATES)) } else Modifier))
            PeopleRow(m, face)
            TownRow(m, card)
            if (!none) {
                Heading("Moments", if (strip.items.isEmpty()) null else ({ m.open(Page.Photos(m, "moments", "Moments", strip.items.map { it.id })) }))
                Strip(m, strip, Modifier.padding(top = 4.dp).then(if (tight) Modifier.height(180.dp) else Modifier.weight(1f)))
            }
        }
    }
}

/** Between the parts of Home. */
private val GAP = 12.dp
/** How large the faces are and how high the maps, for less and less room. */
private val SIZES = listOf(118.dp to 124.dp, 108.dp to 112.dp, 96.dp to 104.dp, 84.dp to 92.dp)

/** Picks [n] photos at random, but always the same ones for the same [dice]. Those in [keep] stay, in their order, as long as they are still there. */
fun some(all: List<Item>, keep: List<Long>, dice: Long, n: Int): List<Item> {
    val still = all.filter { !it.video }
    val by = if (keep.isEmpty()) emptyMap() else keep.toSet().let { k -> still.filter { it.id in k }.associateBy { it.id } }
    // numbers that look random but depend on nothing else than the photo and the dice
    fun mix(id: Long): Long { var x = id * -0x61c8864680b583ebL xor dice; x = (x xor (x ushr 30)) * -0x40a7b892e31b1a47L; x = (x xor (x ushr 27)) * -0x6b2fb644ecceee15L; return x xor (x ushr 31) }
    val first = keep.distinct().mapNotNull { by[it] }
    return first + still.asSequence().filter { it.id !in by }.map { mix(it.id) to it }.sortedBy { it.first }.take((n - first.size).coerceAtLeast(0)).map { it.second }
}

/** A part of Home: its title, with a word on what is going on in it, and what it holds. */
@Composable
fun Shelf(title: String, all: (() -> Unit)?, note: String? = null, content: @Composable () -> Unit) {
    Column(Modifier.padding(bottom = GAP)) {
        Heading(title, all, note)
        Column(Modifier.padding(top = 4.dp)) { content() }
    }
}

/** The title of such a part. With [all] it leads to a page of its own. */
@Composable
private fun Heading(title: String, all: (() -> Unit)?, note: String? = null) = Row(verticalAlignment = Alignment.CenterVertically) {
    Row(
        Modifier.padding(start = 10.dp).clip(CircleShape).then(if (all != null) Modifier.clickable(onClick = all) else Modifier).padding(start = 8.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, color = scheme.onSurface, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight(600))
        if (all != null) Sym(Ic.ChevronRight, size = 20.dp, tint = scheme.onSurfaceVariant, label = "Show all")
    }
    if (note != null) Text(note, Modifier.weight(1f).padding(start = 8.dp, end = 18.dp), scheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 17.sp, textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis)
}
