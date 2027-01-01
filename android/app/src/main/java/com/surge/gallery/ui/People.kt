package com.surge.gallery.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.surge.gallery.Model
import com.surge.gallery.count
import com.surge.gallery.data.Card
import com.surge.gallery.data.Contact
import com.surge.gallery.data.Contacts
import com.surge.gallery.image.People
import com.surge.gallery.image.Person
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Who is in the photos: the row on Home, the pages with everybody and with those who were removed, the page of one person, and giving them a name.

/** What somebody is called for short, or how often they show up while nobody has given them a name. */
private val Person.words get() = first.ifEmpty { last }.ifEmpty { count(ids.size, "photo") }

/** The round picture of somebody. */
@Composable
fun Portrait(m: Model, p: Person, modifier: Modifier) {
    val photo = m.lib?.byId?.get(p.photo)
    val b by produceState(m.people.ready(p), p.face) { value = m.people.picture(p, photo) ?: value }
    val on by animateFloatAsState(if (b != null) 1f else 0f, if (m.settled) spring() else snap(), label = "face")
    Box(modifier.clip(CircleShape).background(scheme.surfaceContainerHigh), Alignment.Center) {
        val pic: Bitmap? = b
        if (pic == null) Sym(Ic.Person, true, 34.dp, scheme.outline)
        else androidx.compose.foundation.Image(pic.asImageBitmap(), null, Modifier.fillMaxSize(), alpha = on, contentScale = ContentScale.Crop)
    }
}

/** Opens the window with what can be done with somebody, right at their picture. */
private fun held(m: Model, p: Person, me: Any, at: Rect, more: Boolean) {
    m.menu = Menu(me, at, false, listOfNotNull(
        Pick(Ic.IdCard, if (p.name.isEmpty()) "Add name" else "Edit name") { m.open(Page.Naming(p)) },
        if (more) Pick(Ic.Checklist, "Select more") { val on = m.pages.lastOrNull { !it.going } as? Page.Everybody; if (on != null) on.picked = setOf(p.id) else m.open(Page.Everybody(setOf(p.id))) } else null,
        Pick(Ic.PersonRemove, "Remove from People") { m.removePeople(listOf(p.id)) }
    ), true)
}

/** The picture of somebody with what is written below it. Touch and hold makes it stand out, and a window opens at it. */
@Composable
private fun Head(m: Model, p: Person, modifier: Modifier, face: Modifier, says: String, more: Boolean, picked: Boolean? = null, tap: () -> Unit, words: @Composable () -> Unit) {
    val me = remember(p.id) { Any() }
    var at by remember { mutableStateOf(Rect.Zero) }
    val up by animateFloatAsState(if (m.menu?.owner === me) 1f else 0f, spring(.65f, 420f), label = "up")
    val on by animateFloatAsState(if (picked == true) 1f else 0f, tween(190), label = "on")
    val holds = if (picked != null) null else ({ held(m, p, me, at, more) })
    Column(
        modifier.combinedClickable(remember { MutableInteractionSource() }, null, role = Role.Button, onLongClickLabel = "Options", onLongClick = holds, onClick = tap)
            .semantics(true) { contentDescription = says; if (picked != null) selected = picked },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(face.onGloballyPositioned { at = it.boundsInRoot() }) {
            val z = 1 + .06f * up - .12f * on
            Portrait(m, p, Modifier.fillMaxSize().graphicsLayer { scaleX = z; scaleY = z })
            if (picked != null) Box(Modifier.padding(2.dp).background(scheme.surface, CircleShape).padding(2.dp)) { Round(picked, 24.dp) }
            else if (m.cards[p.id]?.birthday?.on(LocalDate.now()) == true) Box(Modifier.align(Alignment.BottomEnd).size(34.dp).background(scheme.surface, CircleShape).padding(3.dp).background(scheme.primary, CircleShape), Alignment.Center) { Sym(Ic.Cake, true, 17.dp, scheme.onPrimary) }
        }
        words()
    }
}

/** The row on Home, with faces of this [size]. The ones in most photos come first. */
@Composable
fun PeopleRow(m: Model, size: Dp) {
    val l = m.persons
    val todo = m.people.todo
    val part = todo?.let { (a, b) -> (a * 100L / b.coerceAtLeast(1)).toInt().coerceIn(0, 99) }
    val cake = l.filter { it.name.isNotEmpty() && m.cards[it.id]?.birthday?.on(LocalDate.now()) == true }
    val note = if (cake.isNotEmpty()) cake.joinToString(" and ") { it.first.ifEmpty { it.last } }.let { "$it: birthday today" } else part?.let { "Looking through your photos, $it%" }
    Shelf("People", if (l.isEmpty() && m.removed.isEmpty()) null else ({ m.open(Page.Everybody()) }), note) {
        val row = rememberLazyListState()
        // somebody who gets ahead of the first one comes in at the left, and isn't hidden there
        remember(l) { Snapshot.withoutReadObservation { if (row.firstVisibleItemIndex == 0 && row.firstVisibleItemScrollOffset == 0) row.requestScrollToItem(0) } }
        if (l.isNotEmpty()) LazyRow(state = row, contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(if (l.size > 40) l.subList(0, 40) else l, { it.id }) { p ->
                Head(m, p, Modifier.animateItem().width(size), Modifier.size(size), if (p.name.isEmpty()) "Person without a name, ${count(p.ids.size, "photo")}" else p.name, l.size > 1, tap = { m.open(Page.Someone(m, p.id)) }) {
                    Text(p.words, Modifier.padding(top = 7.dp), if (p.name.isEmpty()) scheme.onSurfaceVariant else scheme.onSurface, fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight(if (p.name.isEmpty()) 450 else 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        } else Row(Modifier.padding(horizontal = 14.dp), Arrangement.spacedBy(12.dp)) {
            for (i in 0..2) Box(Modifier.weight(1f, false).size(size).aspectRatio(1f).background(scheme.surfaceContainer, CircleShape), Alignment.Center) { Sym(Ic.Person, true, 40.dp, scheme.outlineVariant) }
        }
        if (l.isEmpty() && m.met) Below(
            if (todo != null || !m.people.asked) "Faces are found by this phone itself, without the internet. The first look takes a while and goes on while the phone is charging."
            else if (m.removed.isNotEmpty()) "Everybody was removed from here. Touch People to bring somebody back."
            else "Nobody yet. People show up here once they are in ${People.LEAST} photos.", Modifier.padding(top = 10.dp)
        )
    }
}

/** Quiet words on Home. */
@Composable
fun Below(text: String, modifier: Modifier = Modifier, lines: (Int) -> Unit = { }) =
    Text(text, modifier.padding(horizontal = 18.dp), scheme.onSurfaceVariant, fontSize = 13.5.sp, lineHeight = 18.sp, onTextLayout = { lines(it.lineCount) })

/** What can be done in Gallery, for the two lines at the top of Home. Each fills one line and a good part of the second. */
val Hints = listOf(
    "Touch and hold somebody to change their name or to remove them. Removed people can always be brought back.",
    "Pinch in or out with two fingers to see your photos smaller or larger. It works in every album, too.",
    "Link somebody to a contact to call or message them from here. On their birthday a small cake shows up.",
    "Drag an album onto another one to put both into a group. Drop it between two others to give it a new place.",
    "Touch the icon at the top of an open photo to see who is in it. Touch a name for all photos of them.",
    "Touch and hold a photo, then slide over others to select them all. Share, move or delete them in one go.",
    "Is somebody here twice? Touch and hold them, touch Select more, and make both the same person.",
    "Pull an open photo up to see when and where it was taken. Pull it down to go back to the others.",
    "Albums in Private are encrypted, and no other app can see them. You find Private on the More tab.",
    "The map on the More tab shows where your photos were taken. Touch a place to see all photos from there.",
    "The moments on Home are other photos every time. Choose the album they come from in the settings, under General.",
    "Back up your albums to Google Drive in full quality. Which ones and how often is up to you, in the settings.",
    "Every album can have its own order. Touch the sort icon at the top to see the oldest or largest photos first.",
    "Deleted photos wait in the Trash on the More tab for 30 days. Until then you can bring any of them back.",
    "Albums you rarely need can be hidden. Nothing gets deleted, and you can show them again at any time.",
    "Videos play by themselves in the grid, one after the other and without sound. The settings turn that off.",
    "Want another cover? Open the album, touch the three dots, then Change cover, and choose any photo.",
    "The search at the top finds photos by person, place, date and album. Try a name together with a year.",
    "Want a photo on paper or as a PDF? Open it, touch the three dots at the top, then Print, and choose where to.",
    "Like it darker or more colorful? Theme, colors and font are in the settings, under Appearance.",
    "A locked album stays in its place, but it only opens with your fingerprint or the PIN of your phone.",
    "The people and their names can be backed up to your Google Drive, encrypted with your own password.",
    "Gallery learns from you: now and then it asks on somebody’s page “Is this them, too?”. Yes brings the photos in.",
    "Pull an open photo down and use a second finger: you can turn it, make it larger and move it around freely.",
    "Camera, Screenshots and Downloads have covers made for them. Open the album, then the three dots, Change cover.",
    "Double tap an open photo to see it closer, or use two fingers. Then even the smallest details are sharp.",
)

/** Somebody in a page full of people: the name, and below it in how many photos they are. */
@Composable
private fun Tile(m: Model, p: Person, modifier: Modifier, more: Boolean, picked: Boolean?, tap: () -> Unit) =
    Head(m, p, modifier, Modifier.fillMaxWidth().aspectRatio(1f), "${p.name.ifEmpty { "Person without a name" }}, ${count(p.ids.size, "photo")}", more, picked, tap) {
        // most names are too long for one line next to two others: the first name gets one, and the last name another
        val both = p.first.isNotEmpty() && p.last.isNotEmpty()
        listOf(p.first, p.last).filter { it.isNotEmpty() }.forEachIndexed { i, n ->
            Text(n, Modifier.padding(top = if (i == 0) 7.dp else 0.dp), scheme.onSurface, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight(600), textAlign = TextAlign.Center, maxLines = if (both) 1 else 2, overflow = TextOverflow.Ellipsis)
        }
        Text(count(p.ids.size, "photo"), Modifier.padding(top = if (p.name.isEmpty()) 7.dp else 0.dp), scheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1)
    }

/** Everybody, three in a row. */
@Composable
fun EverybodyPage(m: Model, p: Page.Everybody) {
    val l = m.persons
    val s = rememberLazyGridState()
    remember(l) { Snapshot.withoutReadObservation { if (s.firstVisibleItemIndex == 0 && s.firstVisibleItemScrollOffset == 0) s.requestScrollToItem(0) } }
    val on = p.picked
    // somebody may have become part of somebody else meanwhile
    val now = remember(on, l) { on?.let { x -> l.mapNotNullTo(HashSet()) { o -> o.id.takeIf { it in x } } } }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (now != null) Row(Modifier.fillMaxWidth().clockRoom().height(62.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Knob(Ic.Close, "Close selection") { p.picked = null }
                Box(Modifier.weight(1f).padding(start = 6.dp)) { Title(if (now.isEmpty()) "Select people" else "%,d selected".format(now.size), 19) }
                AllButton(l.isNotEmpty() && now.size == l.size) { p.picked = if (now.size == l.size) emptySet() else l.mapTo(HashSet()) { it.id } }
            } else Top(m, null, "People", if (l.size == 1) "1 person" else "%,d people".format(l.size), p) {
                if (l.isNotEmpty() || m.removed.isNotEmpty()) Dots(m, "More options") {
                    listOf(
                        if (l.isNotEmpty()) Pick(Ic.Checklist, "Select people") { p.picked = emptySet() } else null,
                        if (m.removed.isNotEmpty()) Pick(Ic.PersonOff, "Removed people") { m.open(Page.Removed()) } else null
                    )
                }
            }
            if (l.isEmpty()) Empty(
                Ic.Groups, "Nobody here", if (m.removed.isNotEmpty()) "Everybody was removed from here. You can bring them back." else "People show up here once they are in ${People.LEAST} photos.", UNDER,
                more = if (m.removed.isNotEmpty()) ({ Next("Removed people") { m.open(Page.Removed()) } }) else null
            ) else LazyVerticalGrid(
                GridCells.Adaptive(104.dp), Modifier.fillMaxSize(), s,
                PaddingValues(16.dp, 8.dp, 16.dp, (if (now != null) DOCK + 28.dp else 28.dp) + foot()), verticalArrangement = Arrangement.spacedBy(18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                items(l, { it.id }) { one ->
                    Tile(m, one, Modifier.animateItem(), l.size > 1, now?.contains(one.id)) { if (now != null) p.picked = if (one.id in now) now - one.id else now + one.id else m.open(Page.Someone(m, one.id)) }
                }
            }
        }
        AnimatedVisibility(now != null, Modifier.align(Alignment.BottomCenter), fadeIn(tween(190)) + scaleIn(tween(225, easing = GridState.Ease), .94f), fadeOut(tween(145))) {
            val n = now?.size ?: 0
            Dock(Modifier) {
                Row(Modifier.fillMaxSize().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Do(Ic.Merge, "Same person", n > 1) { m.together(now.orEmpty()) { p.picked = null } }
                    Do(Ic.PersonRemove, "Remove", n > 0) { m.removePeople(now.orEmpty()); p.picked = null }
                }
            }
        }
    }
}

/** The people who were taken out of the list; a touch brings one back. */
@Composable
fun RemovedPage(m: Model, p: Page.Removed) {
    val l = m.removed
    Column(Modifier.fillMaxSize()) {
        Top(m, null, "Removed people", if (l.isEmpty()) "" else "Touch somebody to bring them back", p)
        if (l.isEmpty()) Empty(Ic.Person, "Nobody here", "People you remove are kept here, so you can bring them back.")
        else LazyVerticalGrid(
            GridCells.Adaptive(104.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 28.dp + foot()),
            verticalArrangement = Arrangement.spacedBy(18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            items(l, { it.id }) { one ->
                Column(
                    Modifier.animateItem().clickable(remember { MutableInteractionSource() }, null, role = Role.Button) { m.bringBack(one) }.semantics(true) { contentDescription = "Bring back ${one.name.ifEmpty { "this person" }}, ${count(one.ids.size, "photo")}" },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Portrait(m, one, Modifier.fillMaxWidth().aspectRatio(1f))
                    Text(one.words, Modifier.padding(top = 7.dp), scheme.onSurface, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight(600), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** One person: a card with who they are and how to reach them, and all their photos. */
@Composable
fun SomeonePage(m: Model, p: Page.Someone) {
    val now = m.person(p.id)
    var last by remember { mutableStateOf(now) }
    if (now != null) last = now
    // the last photo went away, or the person was removed or put together with another one
    LaunchedEffect(now == null) { if (now == null) p.leave() }
    val one = last ?: return
    fun photos() = (m.person(p.id) ?: one).ids.mapNotNull { m.lib?.byId?.get(it) }
    val list = remember(one, m.shown) { photos() }
    Room(m, p.grid)
    Column(Modifier.fillMaxSize()) {
        Top(m, p.grid, count(list.size, "photo"), "", p, { list.map { it.id } }) {
            if (list.size > 1) Knob(Ic.PlayArrow, "Slideshow", fill = true) { m.viewer = ViewerState(m, ::photos, list[0].id, p.grid).apply { show = true } }
            Dots(m, "More options") {
                listOf(
                    Pick(Ic.IdCard, if (one.name.isEmpty()) "Add name" else "Edit name") { m.open(Page.Naming(one)) },
                    Pick(Ic.Image, "Change cover") { m.open(Page.FaceFrom(m, one.id)) },
                    if (one.cut != null) Pick(Ic.RestartAlt, "Reset cover") { m.resetFace(one) } else null,
                    if (one.link != null) Pick(Ic.LinkOff, "Disconnect contact") { m.unlink(one) } else null,
                    Pick(Ic.PersonRemove, "Remove from People") { m.removePeople(listOf(one.id)) }
                )
            }
        }
        Profile(m, p, one)
        Maybe(m, p, one)
        PhotoGrid(m, list, p.grid, Kind.PHOTO, Modifier.fillMaxSize()) { m.viewer = ViewerState(m, ::photos, it.id, p.grid) }
    }
}

/** The card at the top of somebody's page: picture, name, birthday, and the ways to reach them. */
@Composable
private fun Profile(m: Model, p: Page.Someone, one: Person) {
    val ctx = LocalContext.current
    val card = m.cards[one.id]
    Row(
        Modifier.padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 14.dp).fillMaxWidth().background(scheme.surfaceContainer, RoundedCornerShape(32.dp)).padding(14.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically
    ) {
        // smaller on a narrow screen, so that the buttons beside it have room
        Portrait(m, one, Modifier.weight(.36f, false).widthIn(max = 140.dp).aspectRatio(1f))
        Column(Modifier.weight(.64f)) {
            Text(one.name.ifEmpty { "Who is this?" }, color = scheme.onSurface, fontSize = 22.sp, lineHeight = 26.sp, style = Head, maxLines = 2, overflow = TextOverflow.Ellipsis)
            card?.birthday?.let { b ->
                val now = LocalDate.now()
                val today = b.on(now)
                Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    Sym(Ic.Cake, true, 17.dp, scheme.primary, "Birthday")
                    Text(if (today) b.age(now)?.let { "Turns $it today" } ?: "Birthday today" else Dates.birthday(b), color = if (today) scheme.primary else scheme.onSurfaceVariant, fontSize = 14.5.sp, lineHeight = 19.sp, fontWeight = FontWeight(if (today) 600 else 450), maxLines = 1)
                }
            }
            Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(10.dp)) {
                when {
                    one.name.isEmpty() -> Way("Add name", Ic.PersonAdd) { m.open(Page.Naming(one)) }
                    card == null -> Way(if (one.link != null && !Contacts.allowed(ctx)) "Show contact" else "Connect contact", Ic.Contacts) {
                        if (one.link != null && !Contacts.allowed(ctx)) m.wish?.invoke(true) { } else m.open(Page.Naming(one))
                    }
                    else -> {
                        if (card.numbers.isNotEmpty()) {
                            Reach(m, Ic.Call, "Call", card) { m.reach(ctx, it, false) }
                            Reach(m, Ic.Chat, "Message", card) { m.reach(ctx, it, true) }
                        }
                        Circle(Ic.Share, "Send photos") { m.sel = Selection(Kind.PHOTO, p.grid, emptySet()); m.say("Choose the photos, then touch Share") }
                    }
                }
            }
        }
    }
}

/** "Is this Ana, too?" Gallery asks where it isn't sure, but only now and then, and about one face at a time. */
@Composable
private fun Maybe(m: Model, p: Page.Someone, one: Person) {
    if (one.name.isEmpty()) return
    LaunchedEffect(p, one.id) {
        if (p.asked) return@LaunchedEffect
        // the page is there first
        delay(350)
        p.asked = true
        if (!m.quiz.due()) return@LaunchedEffect
        // not always the likeliest one, or it would be the same face again until it gets an answer
        p.ask = m.maybe(one).take(3).randomOrNull() ?: return@LaunchedEffect
        m.quiz.rest()
    }
    val next = p.ask
    var last by remember { mutableStateOf(next) }
    if (next != null) last = next
    val name = one.first.ifEmpty { one.last }
    AnimatedVisibility(next != null && !p.going, enter = expandVertically(tween(260)) + fadeIn(tween(260)), exit = shrinkVertically(tween(240)) + fadeOut(tween(160))) {
        val who = last ?: return@AnimatedVisibility
        Row(
            Modifier.padding(start = 12.dp, end = 12.dp, bottom = 14.dp).fillMaxWidth().background(scheme.surfaceContainer, RoundedCornerShape(32.dp)).padding(14.dp),
            Arrangement.spacedBy(16.dp), Alignment.CenterVertically
        ) {
            Portrait(m, who, Modifier.size(84.dp).clip(CircleShape).clickable(onClickLabel = "Show the photo", role = Role.Image) {
                fun photos() = who.ids.mapNotNull { m.lib?.byId?.get(it) }
                if (photos().isNotEmpty()) m.viewer = ViewerState(m, ::photos, who.photo.takeIf { it in who.ids } ?: who.ids[0], null)
            }.semantics { contentDescription = "Who is this?" })
            // only the first touch counts, while it goes away
            fun reply(yes: Boolean) { if (p.ask == null) return; p.ask = null; m.answer(one, who.id, yes) }
            Column(Modifier.weight(1f)) {
                Row {
                    Column(Modifier.weight(1f).padding(top = 5.dp)) {
                        Text("Is this $name, too?", color = scheme.onSurface, fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight(600), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("Yes adds ${count(who.ids.size, "photo")}", color = scheme.onSurfaceVariant, fontSize = 13.5.sp, lineHeight = 18.sp)
                    }
                    Knob(Ic.Close, "Close") { if (p.ask != null) { p.ask = null; m.quiz.close(one.id, who.id) } }
                }
                Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton({ reply(false) }, Modifier.weight(1f)) { Text("No", fontSize = 15.sp, fontWeight = FontWeight(600)) }
                    Button({ reply(true) }, Modifier.weight(1f)) { Text("Yes", fontSize = 15.sp, fontWeight = FontWeight(600)) }
                }
            }
        }
    }
}

@Composable
private fun Way(text: String, icon: Icon, click: () -> Unit) = FilledTonalButton(click, contentPadding = PaddingValues(start = 14.dp, end = 18.dp)) {
    Sym(icon, true, 20.dp, scheme.onSecondaryContainer)
    Text(text, Modifier.padding(start = 8.dp), fontSize = 14.5.sp, lineHeight = 18.sp, fontWeight = FontWeight(600), maxLines = 2)
}

@Composable
private fun Circle(icon: Icon, label: String, modifier: Modifier = Modifier, click: () -> Unit) =
    Box(modifier.size(48.dp).clip(CircleShape).background(scheme.secondaryContainer).clickable(role = Role.Button, onClick = click), Alignment.Center) { Sym(icon, true, 22.dp, scheme.onSecondaryContainer, label) }

/** A way to reach somebody. With several numbers it asks for the right one first. */
@Composable
private fun Reach(m: Model, icon: Icon, label: String, card: Card, go: (String) -> Unit) {
    val me = remember { Any() }
    var at by remember { mutableStateOf(Rect.Zero) }
    Circle(icon, label, Modifier.onGloballyPositioned { at = it.boundsInRoot() }) {
        if (card.numbers.size == 1) go(card.numbers[0].text)
        else m.menu = Menu(me, at, false, card.numbers.map { n -> Pick(icon, n.text + if (n.kind.isEmpty()) "" else "  ${n.kind}") { go(n.text) } }, true)
    }
}

/** The small picture of a contact, or the first letter of the name. */
@Composable
private fun Mug(c: Contact) {
    val ctx = LocalContext.current
    val b by produceState<Bitmap?>(null, c.photo) { value = c.photo?.let { u -> withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openInputStream(Uri.parse(u))?.use(BitmapFactory::decodeStream) }.getOrNull() } } }
    Box(Modifier.size(44.dp).clip(CircleShape).background(scheme.secondaryContainer), Alignment.Center) {
        val pic = b
        if (pic != null) androidx.compose.foundation.Image(pic.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(c.name.take(1).uppercase(), color = scheme.onSecondaryContainer, fontSize = 18.sp, fontWeight = FontWeight(600))
    }
}

/** Giving somebody a name. The contacts that fit are listed below while it is typed; touching one takes over the name and connects the two. */
@Composable
fun NamingPage(m: Model, p: Page.Naming) {
    val who = p.who
    val ctx = LocalContext.current
    var first by remember { mutableStateOf(TextFieldValue(who.first, TextRange(who.first.length))) }
    var last by remember { mutableStateOf(TextFieldValue(who.last, TextRange(who.last.length))) }
    val focus = remember { FocusRequester() }
    val keys = LocalFocusManager.current
    val may = remember(m.phonebook) { Contacts.allowed(ctx) }
    val book by produceState<List<Contact>?>(null, may, m.phonebook) { value = if (may) withContext(Dispatchers.IO) { runCatching { Contacts.all(ctx) }.getOrDefault(emptyList()) } else null }
    var fits by remember { mutableStateOf<List<Contact>>(emptyList()) }
    LaunchedEffect(book, first.text, last.text) { val l = book; fits = if (l == null) emptyList() else withContext(Dispatchers.Default) { Contacts.match(l, first.text, last.text) } }
    LaunchedEffect(Unit) {
        delay(250)
        // asked once by itself, right where it is of use; after that there is a button for it
        if (!may && "contacts" !in m.prefs.tips && m.wish != null) {
            m.change { it.copy(tips = it.tips + "contacts") }
            m.wish?.invoke(false) { runCatching { focus.requestFocus() } }
        } else runCatching { focus.requestFocus() }
    }
    val new = first.text.trim() != who.first || last.text.trim() != who.last
    val save = { if (new && !p.going) { keys.clearFocus(); p.leave(); m.call(who, first.text.trim(), last.text.trim()) } }
    @Composable fun field(label: String, v: TextFieldValue, modifier: Modifier, action: ImeAction, set: (TextFieldValue) -> Unit) = OutlinedTextField(
        v, set, modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(18.dp), label = { Text(label) }, textStyle = TextStyle(fontSize = 17.sp, fontFamily = Sans),
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words, imeAction = action), keyboardActions = KeyboardActions(onDone = { save() })
    )
    Column(Modifier.fillMaxSize().imePadding()) {
        Top(m, null, if (who.name.isEmpty()) "Add name" else "Edit name", "", p) { Button(save, Modifier.padding(end = 8.dp), enabled = new && !p.going) { Text("Save", fontSize = 15.sp, fontWeight = FontWeight(600)) } }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 24.dp + foot()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            item(key = "name") {
                Row(Modifier.padding(bottom = 16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                    Portrait(m, who, Modifier.size(104.dp))
                    Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
                        field("First name", first, Modifier.focusRequester(focus), ImeAction.Next) { first = it }
                        field("Last name", last, Modifier, ImeAction.Done) { last = it }
                    }
                }
            }
            if (!may) item(key = "ask") {
                Line(RoundedCornerShape(24.dp), "Suggest names from your contacts", "Your contacts are only read. You can then also call or write to people from here.", Ic.Contacts) { m.wish?.invoke(true) { } }
            } else if (fits.isNotEmpty()) {
                item(key = "head") { Label("From your contacts") }
                itemsIndexed(fits, { _, c -> c.link }) { i, c ->
                    val a = if (i == 0) 24.dp else 6.dp
                    val b = if (i == fits.lastIndex) 24.dp else 6.dp
                    Line(RoundedCornerShape(a, a, b, b), c.name, c.number, lead = { Mug(c) }, end = { if (c.link == who.link) Sym(Ic.Check, true, 22.dp, scheme.primary, "Connected") }) {
                        if (!p.going) { keys.clearFocus(); p.leave(); m.call(who, c.first, c.last, c.link) }
                    }
                }
            } else if (book != null) item(key = "none") {
                Text(
                    if (first.text.isBlank() && last.text.isBlank()) "Type a name, and the contacts that fit show up here." else "No contact fits. You can save the name without one.",
                    Modifier.padding(horizontal = 6.dp), scheme.onSurfaceVariant, fontSize = 14.5.sp, lineHeight = 20.sp
                )
            }
        }
    }
}

/** The photos of somebody, to take one as their cover. */
@Composable
fun FaceFromPage(m: Model, p: Page.FaceFrom) {
    val one = m.person(p.id)
    LaunchedEffect(one == null) { if (one == null) p.leave() }
    val list = remember(one, m.shown) { one?.ids.orEmpty().mapNotNull { m.lib?.byId?.get(it) } }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize()) {
        Top(m, null, "Choose a cover", one?.name?.ifEmpty { null }?.let { "for $it" } ?: "Any photo with this person", p) {
            if (one?.cut != null && !p.going) FilledTonalButton(
                { scope.launch { m.people.cover(p.id); p.leave() } }, Modifier.padding(end = 8.dp), contentPadding = PaddingValues(start = 14.dp, end = 18.dp),
                colors = ButtonDefaults.filledTonalButtonColors(scheme.surfaceContainerHigh, scheme.onSurface)
            ) {
                Sym(Ic.RestartAlt, size = 20.dp)
                Text("Reset", Modifier.padding(start = 8.dp), fontSize = 14.5.sp, fontWeight = FontWeight(600))
            }
        }
        PhotoGrid(m, list, p.grid, Kind.PICK, Modifier.fillMaxSize()) { if (!p.going) m.open(Page.Crop("", it, person = p.id, spot = m.people.spot(p.id, it.id))) }
    }
}
