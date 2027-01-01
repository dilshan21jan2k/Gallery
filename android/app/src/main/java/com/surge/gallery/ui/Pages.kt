package com.surge.gallery.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.surge.gallery.BuildConfig
import com.surge.gallery.Model
import com.surge.gallery.by
import com.surge.gallery.count
import com.surge.gallery.data.Entry
import com.surge.gallery.data.Item
import com.surge.gallery.data.albumName
import com.surge.gallery.image.Cities
import com.surge.gallery.image.Kinds
import com.surge.gallery.image.Thumbs
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A screen on top of the tabs. [secret] ones close when the app was left for a while; [vault] says that it belongs to Private. */
@Stable
sealed class Page(val secret: Boolean = false, val vault: Boolean = false) {
    val show = Animatable(.1f)
    var going by mutableStateOf(false)
    /** Opened while a photo was open, so it lies above that one. */
    var over by mutableStateOf(false)
    /** Dark at the top whatever the theme is, so the clock has to be white. */
    val dark get() = this is Crop
    var drag by mutableFloatStateOf(0f)
    fun leave() { going = true }
    /** Nothing of what lies under it can be seen. */
    val covers by derivedStateOf { show.value == 1f && !going && drag == 0f }

    class Album(m: Model, dir: String, vault: Boolean = false, secret: Boolean = vault) : Page(secret, vault) {
        var dir by mutableStateOf(dir)
        val grid = GridState(if (m.prefs.dates) TimeLevels else InLevels, m.prefs.inLevel) { l -> m.change { it.copy(inLevel = l) } }
        private val shelf = m.shelf(vault)
        /** Every album remembers its own order. */
        val sort by derivedStateOf { shelf.prefs.sorts[this.dir].orEmpty() }
        fun sort(how: String) = this.dir.let { d -> shelf.change { it.copy(sorts = if (how.isEmpty()) it.sorts - d else it.sorts + (d to how)) } }
        val list by derivedStateOf { shelf.album(this.dir).by(sort) }
    }
    class Group(m: Model, val id: String, vault: Boolean = false) : Page(vault, vault) { val grid = GridState(AlbumLevels, m.prefs.albumLevel) { l -> m.change { it.copy(albumLevel = l) } } }
    class Private(m: Model) : Page(true, true) { val grid = GridState(AlbumLevels, m.prefs.albumLevel) { l -> m.change { it.copy(albumLevel = l) } } }
    /** The settings of Private. */
    class Safe : Page(true, true)
    /** Choosing one of its albums to change the cover. */
    class Covers : Page(true, true)
    /** Typing the PIN of Private: to open it, to choose one, to change it or to turn it off. */
    class Lock(val why: Int) : Page(true, true) { companion object { const val OPEN = 0; const val SET = 1; const val CHANGE = 2; const val OFF = 3 } }
    /** Choosing photos that go into the album [dir] of Private. */
    class Add(m: Model, val dir: String) : Page(true, true) { val grid = GridState(TimeLevels, 2) }
    /** [what] is fav, video, motion, trash, set for the photos in [ids], moments for those that are on Home this time, or town for those taken in the place [title]; [ids] are the ones it had. */
    class Photos(m: Model, val what: String, val title: String = "", val ids: List<Long> = emptyList()) : Page() { val grid = GridState(InLevels, m.prefs.inLevel) { l -> m.change { it.copy(inLevel = l) } } }
    class Search : Page() { val grid = GridState(InLevels, 1); var text by mutableStateOf("") }
    /** Choosing which albums are hidden. */
    class Hide : Page()
    /** Choosing the cover of the album [dir]: any album, then a photo in it, then the part of that photo. */
    class Cover(val dir: String, vault: Boolean = false) : Page(vault, vault)
    class CoverFrom(m: Model, val dir: String, val from: String, vault: Boolean = false) : Page(vault, vault) { val grid = GridState(InLevels, m.prefs.inLevel) }
    /** The part of [item] for the cover of the album [dir], or of the [person] whose face is at [spot]. */
    class Crop(val dir: String, val item: Item, vault: Boolean = false, val person: Long? = null, val spot: android.graphics.RectF? = null) : Page(vault, vault)
    /** Everybody in the photos. [picked] are the ones to do something with, null while nobody is being picked. */
    class Everybody(start: Set<Long>? = null) : Page() { var picked by mutableStateOf(start) }
    /** The people who were taken out of the list. */
    class Removed : Page()
    /** Giving [who] a name, with the contacts that fit. */
    class Naming(val who: com.surge.gallery.image.Person) : Page()
    /** The photos of one person. */
    class Someone(m: Model, id: Long) : Page() {
        var id by mutableStateOf(id)
        /** Who is asked about on this visit; most of the time nobody. */
        var ask by mutableStateOf<com.surge.gallery.image.Person?>(null)
        var asked = false
        val grid = GridState(InLevels, m.prefs.inLevel) { l -> m.change { it.copy(inLevel = l) } }
    }
    /** Choosing the photo for the cover of a person. */
    class FaceFrom(m: Model, val id: Long) : Page() { val grid = GridState(InLevels, m.prefs.inLevel) }
    /** All towns the photos were taken in. */
    class Towns : Page()
    /** All photos on a map, or the surroundings of [at]. */
    class Map(val at: DoubleArray? = null) : Page() { var look: Look? = null }
    /** Choosing where the photo [id] was taken; [at] is where it says so far. */
    class Where(val id: Long, val at: DoubleArray?) : Page() { var look: Look? = null; var spot by mutableStateOf<com.surge.gallery.image.Spot?>(null) }
    class Clean : Page() { var keep by mutableStateOf(emptySet<Long>()) }
    class Settings : Page()
    class Setting(val what: com.surge.gallery.ui.Setting) : Page()
    /** Choosing the albums that are backed up. It counts when the page is left. */
    class Chosen(val first: Set<String> = emptySet(), start: Boolean = false, /** Before the first backup: it starts from here, and nothing is chosen without that. */ val begin: Boolean = false) : Page() {
        var picked by mutableStateOf(first); var fresh by mutableStateOf(start); var go = false
    }
    /** Choosing how often they are backed up. */
    class Often : Page()
    /** What the Drive has, and what of it is brought back. [found]: it came up by itself, right after connecting. */
    class Restore(val found: Boolean = false) : Page() {
        var boxes by mutableStateOf<List<com.surge.gallery.data.Roll.Box>?>(null)
        /** The people of each phone. */
        var people by mutableStateOf(emptyList<com.surge.gallery.data.Cloud.Kept>())
        var trouble by mutableStateOf("")
        var picked by mutableStateOf(emptySet<String>())
        /** Looks again. */
        var round by mutableIntStateOf(0)
    }
    /** What was deleted on this phone and is still in the Drive. */
    class Gone : Page() {
        var boxes by mutableStateOf<List<com.surge.gallery.data.Roll.Gone>?>(null)
        var trouble by mutableStateOf("")
        var picked by mutableStateOf(emptySet<String>())
        var round by mutableIntStateOf(0)
    }
    /** Getting the key to Gallery's page on GitHub, for the updates. */
    class Key : Page() { var busy by mutableStateOf(false); var wrong by mutableStateOf<String?>(null) }
    /** Choosing the tab Gallery opens with. */
    class Start : Page()
    /** Choosing the album for the moments on Home. */
    class From : Page()
    /** Choosing how the maps look. */
    class Skins : Page()
}

/** Starts at full speed, so that something moves in the very first moment, and comes to rest softly. */
val Quick = CubicBezierEasing(.2f, .4f, .2f, 1f)

/** False while a tab is out of sight; then it doesn't draw again for every small picture that arrives. */
val LocalLive = staticCompositionLocalOf<State<Boolean>> { mutableStateOf(true) }

/** Whether the tabs or a page are what lies on top, and not under another page. */
val LocalFront = staticCompositionLocalOf<() -> Boolean> { { true } }

/** How much of the bottom the floating bar takes, above the gesture bar. */
val DOCK = 76.dp

/** From the gesture bar to the upper edge of the floating bar. */
val BAR = 68.dp

/** For what lies under something else: not read out, and a keyboard doesn't get there either (the tabs would slide to it). */
fun Modifier.silent(on: Boolean) = if (on) focusProperties { onEnter = { cancelFocusChange() } }.focusGroup().clearAndSetSemantics { } else this

/** Not drawn while it is [hidden] completely: the phone would paint all of it again with every step of whatever moves above it. It keeps its picture, so it is back at once. */
private fun Modifier.unless(hidden: () -> Boolean) = drawWithContent { if (!hidden()) drawContent() }.graphicsLayer { }

/** Everything that is on screen. */
@Composable
fun Screen(m: Model) {
    // what lies under an open photo or page
    fun under(p: Page?): Boolean = p?.over != true && m.viewer?.covers == true || m.pages.let { l -> (l.indexOf(p) + 1 until l.size).any { l[it].covers } }
    val pics = remember { GridState(TimeLevels, m.prefs.photoLevel) { l -> m.change { it.copy(photoLevel = l) } } }
    val albs = remember { GridState(AlbumLevels, m.prefs.albumLevel) { l -> m.change { it.copy(albumLevel = l) } } }
    PredictiveBackHandler(m.canGoBack && m.sheet == null && !m.locked) { steps ->
        val v = m.viewer
        val p = m.pages.lastOrNull { !it.going }
        val over = p?.over == true
        try {
            steps.collect { e ->
                if (m.menu != null) Unit
                else if (v != null && !over) { if (v.info == 0f) v.away = Offset(0f, e.progress * 160) }
                else if (m.sel == null && m.choosing == null) p?.drag = e.progress
            }
            m.back()
        } catch (e: CancellationException) {
            v?.away = Offset.Zero
            p?.drag = 0f
        }
    }
    Box(Modifier.fillMaxSize().background(scheme.surface).silent(m.locked)) {
        // what is covered isn't read out by TalkBack either
        val full = m.viewer != null
        Box(Modifier.fillMaxSize().unless { under(null) }.silent(full || m.pages.any { !it.going })) { CompositionLocalProvider(LocalFront provides remember { { m.pages.none { !it.going } } }) { Tabs(m, pics, albs) { under(null) } } }
        val top = m.pages.lastOrNull { !it.going }
        for (p in m.pages) key(p) { Box(Modifier.fillMaxSize().zIndex(if (p.over) 2f else 0f).unless { under(p) }.silent(full && !p.over || (top != null && p !== top))) { CompositionLocalProvider(LocalFront provides remember { { m.pages.lastOrNull { !it.going } === p } }, LocalLive provides remember { derivedStateOf { !under(p) } }) { PageBox(m, p) } } }
        m.viewer?.let { key(it) { Box(Modifier.fillMaxSize().zIndex(1f).silent(top?.over == true)) { Viewer(m, it) } } }
        Box(Modifier.fillMaxSize().zIndex(3f)) { Notes(m) }
        Box(Modifier.fillMaxSize().zIndex(4f)) { Menus(m) }
        // sheets have windows of their own, which would lie on top of the lock screen
        if (!m.locked) Sheets(m)
    }
}

@Composable
private fun PageBox(m: Model, p: Page) {
    val move = with(LocalDensity.current) { 44.dp.toPx() }
    LaunchedEffect(p.going) {
        if (p.going) {
            if (m.sel != null) m.sel = null
            p.show.animateTo(0f, tween(170, easing = Quick))
            m.pages.remove(p)
            if (m.pages.none { it.secret }) m.thumbs.dropPrivate()
        } else p.show.animateTo(1f, tween(240, easing = Quick))
    }
    Box(Modifier.fillMaxSize().graphicsLayer {
        val s = p.show.value
        alpha = s
        translationX = (1 - s) * move + p.drag * move * .5f
        scaleX = 1 - .07f * p.drag; scaleY = scaleX
        shape = RoundedCornerShape(32.dp * p.drag); clip = p.drag > 0f
    }.background(scheme.surface).pointerInput(Unit) { }) {
        when (p) {
            is Page.Album -> AlbumPage(m, p)
            is Page.Group -> GroupPage(m, p)
            is Page.Private -> PrivatePage(m, p)
            is Page.Safe -> SafePage(m, p)
            is Page.Lock -> LockPage(m, p)
            is Page.Covers -> CoversPage(m, p)
            is Page.Add -> AddPage(m, p)
            is Page.Photos -> PhotosPage(m, p)
            is Page.Search -> SearchPage(m, p)
            is Page.Clean -> CleanPage(m, p)
            is Page.Hide -> HidePage(m, p)
            is Page.Cover -> CoverPage(m, p)
            is Page.CoverFrom -> CoverFromPage(m, p)
            is Page.Crop -> CropPage(m, p)
            is Page.Map -> MapPage(m, p)
            is Page.Where -> WherePage(m, p)
            is Page.Settings -> SettingsHome(m, p)
            is Page.Setting -> SettingPage(m, p)
            is Page.Towns -> TownsPage(m, p)
            is Page.Start -> StartPage(m, p)
            is Page.Key -> KeyPage(m, p)
            is Page.Chosen -> ChosenPage(m, p)
            is Page.Often -> OftenPage(m, p)
            is Page.Restore -> RestorePage(m, p)
            is Page.Gone -> GonePage(m, p)
            is Page.Skins -> SkinPage(m, p)
            is Page.From -> FromPage(m, p)
            is Page.Everybody -> EverybodyPage(m, p)
            is Page.Removed -> RemovedPage(m, p)
            is Page.Naming -> NamingPage(m, p)
            is Page.Someone -> SomeonePage(m, p)
            is Page.FaceFrom -> FaceFromPage(m, p)
        }
        PageBar(m, p)
    }
}

/* ---------- header and tabs ---------- */

/** Title and buttons; while picking, what is picked. */
@Composable
fun Top(m: Model, grid: GridState?, title: String, sub: String, page: Page? = null, all: () -> List<Any> = { emptyList() }, ends: @Composable RowScope.() -> Unit = {}) {
    val sel = m.sel?.takeIf { it.grid === grid && grid != null }
    AnimatedContent(sel != null, transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(135)) }, label = "top") { on ->
        Row(
            Modifier.fillMaxWidth().clockRoom().height(62.dp).padding(start = if (on || page != null) 8.dp else 20.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (on) {
                val n = sel?.ids?.size ?: 0
                Knob(Ic.Close, "Close selection") { m.sel = null }
                Column(Modifier.weight(1f).padding(start = 6.dp)) {
                    if (sel?.kind == Kind.ADD) { Title(title, 19); Text(if (n > 0) "%,d selected".format(n) else sub, color = scheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1) }
                    else Title(if (n > 0) "%,d selected".format(n) else "Select items", 19)
                }
                val every = all()
                AllButton(n > 0 && n >= every.size) { sel?.pick(if (sel.ids.size >= every.size) emptySet() else every.toSet()) }
            } else {
                if (page != null) Knob(Ic.ArrowBack, "Back") { page.leave() }
                Column(Modifier.weight(1f).padding(start = if (page != null) 6.dp else 0.dp)) {
                    Title(title, if (page != null) 19 else 22)
                    if (sub.isNotEmpty()) Text(sub, color = scheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1)
                }
                ends()
            }
        }
    }
}

@Composable
private fun Tabs(m: Model, pics: GridState, albs: GridState, under: () -> Boolean) {
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(m.tab) { 4 }
    // only what is needed at first; the other tabs get ready right after, so the first swipe finds them there
    var all by remember { mutableStateOf(false) }
    LaunchedEffect(m.settled) { if (m.settled) { delay(500); all = true } }
    LaunchedEffect(m.tab) { if (pager.targetPage != m.tab) pager.animateScrollToPage(m.tab, animationSpec = tween(330, easing = GridState.Ease)) }
    LaunchedEffect(pager) {
        snapshotFlow { if (pager.isScrollInProgress) -1 else pager.currentPage }.collectLatest { i ->
            if (i < 0) return@collectLatest
            // between the finger and the slide after it, or a tap that takes over, there can be a moment of rest
            withFrameNanos { }
            // a swipe ended here; a tap on the bar has set the tab already
            if (m.tab != i) { m.sel = null; m.tab = i }
            if (m.prefs.last != m.tab) m.change { it.copy(last = m.tab) }
        }
    }
    val sel = m.sel?.takeIf { it.grid === pics || it.grid === albs }
    Room(m, pics, DOCK)
    Room(m, albs, DOCK)
    Box(Modifier.fillMaxSize()) {
        HorizontalPager(pager, Modifier.fillMaxSize().preferredFrameRate(FrameRateCategory.High), beyondViewportPageCount = if (all) 3 else 0, userScrollEnabled = m.sel == null && m.prefs.swipeTabs, key = { it }) { t ->
            val live = remember(pager) { derivedStateOf { abs(pager.currentPage + pager.currentPageOffsetFraction - t) < .999f && !under() } }
            CompositionLocalProvider(LocalLive provides live) {
                Column(Modifier.fillMaxSize().silent(m.tab != t)) {
                    when (t) {
                        0 -> Home(m)
                        1 -> Pictures(m, pics)
                        2 -> Albums(m, albs)
                        else -> More(m)
                    }
                }
            }
        }
        Veil(m)
        Dock(Modifier.align(Alignment.BottomCenter)) {
            // the same bar all the time: only what is in it changes
            Crossfade(sel != null, animationSpec = tween(195), label = "bar") { on ->
                if (on) {
                    var last by remember { mutableStateOf(sel) }
                    SideEffect { if (sel != null) last = sel }
                    Row(Modifier.fillMaxSize().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) { (sel ?: last)?.let { Acts(m, it) } }
                } else TabRow(m, pager) { i ->
                    if (m.tab != i) { m.sel = null; m.tab = i }
                    else scope.launch { when (i) { 1 -> pics.toTop(); 2 -> albs.toTop() } }
                }
            }
        }
    }
}

/** Tells when all is known that stands on the first page; its pictures are on their way then. */
@Composable
fun Settle(m: Model, full: Boolean) { if (full && !m.settled) LaunchedEffect(Unit) { m.settle() } }

/**
 * Lies over the first page until it is complete, and then goes away at once: photos, places, people and covers come from different files, and the page would fall into place
 * piece by piece in front of the user. Below it everything is drawn already, since only what is drawn asks for its pictures. Mostly nobody sees it, as the start screen of
 * Android is still there.
 */
@Composable
private fun Veil(m: Model) {
    val a by animateFloatAsState(if (m.settled) 0f else 1f, if (m.curtain) snap() else tween(180), label = "veil")
    if (a == 0f) { SideEffect { m.bare = true }; return }
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(m.lib != null) {
        if (m.lib == null) { delay(500L * com.surge.gallery.BuildConfig.SLOW); late = true }
        // whatever is missing, the photos are there
        else { delay(1500L * com.surge.gallery.BuildConfig.SLOW); m.settle(0) }
    }
    Box(Modifier.fillMaxSize().clockRoom().padding(top = 62.dp).graphicsLayer { alpha = a }.background(scheme.surface)) { if (late && m.lib == null) Middle(bar = true) { LoadingIndicator() } }
}

/** The bar that floats over the bottom of the tabs. */
@Composable
fun Dock(modifier: Modifier, content: @Composable () -> Unit) {
    val dark = scheme.surface.luminance() < .5f
    val line = scheme.outlineVariant.copy(alpha = if (dark) .35f else .5f)
    Box(
        modifier.footRoom().padding(start = 16.dp, end = 16.dp, bottom = 8.dp).widthIn(max = 520.dp).fillMaxWidth().height(60.dp)
            .graphicsLayer { shadowElevation = 7.dp.toPx(); shape = CircleShape; clip = true; ambientShadowColor = Color(0x55000000); spotShadowColor = Color(0x88000000) }
            .background(scheme.surfaceContainer).border(.7.dp, line, CircleShape).pointerInput(Unit) { detectTapGestures { } }
    ) { content() }
}

@Composable
private fun Tip(m: Model, id: String, text: String) {
    if (id in m.prefs.tips) return
    Row(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 12.dp).fillMaxWidth().background(scheme.tertiaryContainer, RoundedCornerShape(22.dp)).padding(start = 16.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text, Modifier.weight(1f), scheme.onTertiaryContainer, fontSize = 15.sp, lineHeight = 20.sp)
        Knob(Ic.Close, "Close tip", scheme.onTertiaryContainer) { m.change { it.copy(tips = it.tips + id) } }
    }
}

@Composable
private fun Pictures(m: Model, s: GridState) {
    Settle(m, m.lib != null)
    val list = m.photos
    val sort = m.prefs.photoSort
    Top(m, s, "Photos", "", all = { m.shown.map { it.id } }) {
        Knob(Ic.Search, "Search") { m.open(Page.Search()) }
        SortPhotos(m, s, sort) { k -> m.change { it.copy(photoSort = k) } }
    }
    if (list.isEmpty()) return Nothing(m)
    Tip(m, "pinch", "Pinch in or out to change the layout.")
    PhotoGrid(m, list, s, Kind.PHOTO, Modifier.fillMaxSize(), dated(sort), LocalContext.current.let { ctx -> { at(ctx, it, sort) } }) { m.viewer = ViewerState(m, { m.photos }, it.id, s) }
}

/** The button that sorts the photos of a page. */
@Composable
private fun SortPhotos(m: Model, s: GridState, now: String, set: (String) -> Unit) = Dots(m, "Sort photos", icon = Ic.Sort) {
    orders(now, Triple("", "Newest first", Ic.ArrowDownward), Triple("old", "Oldest first", Ic.ArrowUpward), Triple("name", "Name", Ic.SortByAlpha), Triple("size", "Largest first", Ic.SdCard)) { s.scroll = 0f; set(it) }
}

/** Photos are only below their dates while they are in the order of them. */
private fun dated(sort: String) = sort.isEmpty() || sort == "old"

/** What the handle at the side says at a photo. */
private fun at(ctx: android.content.Context, it: Item, sort: String) = when (sort) { "name" -> it.name.take(1).uppercase(); "size" -> android.text.format.Formatter.formatShortFileSize(ctx, it.size); else -> Dates.month(it.day / 100) }

@Composable
fun Nothing(m: Model) {
    if (m.lib == null) Middle(bar = true) { LoadingIndicator() } else Empty(Ic.PhotoLibrary, "No pictures yet", "Photos and videos on this phone show up here.", bar = true)
}

@Composable
private fun Albums(m: Model, s: GridState) {
    var hint by remember { mutableStateOf<String?>(null) }
    val list = m.entries
    Settle(m, m.lib != null)
    val groups = list.count { it.group != null }
    val n = list.sumOf { if (it.group != null) it.albums.size else 1 }
    Top(m, s, "Albums", hint ?: if (m.lib == null) "" else ((if (groups > 0) count(groups, "group") + ", " else "") + count(n, "album")), all = { list.map { it.key } }) {
        Knob(Ic.Add, "New album") { m.sheet = Sheet.Name("New album", "", "Create") { m.newAlbum(it)?.let { m.say("Album created. Move or copy photos into it.") } } }
        Dots(m, "Sort albums", icon = Ic.Sort) {
            orders(m.prefs.albumSort, Triple("", "My own order", Ic.DragPan), Triple("recent", "Newest first", Ic.ArrowDownward), Triple("name", "Name", Ic.SortByAlpha), Triple("count", "Most items", Ic.PhotoLibrary)) { k ->
                s.scroll = 0f
                m.change { it.copy(albumSort = k) }
            }
        }
        Dots(m, "More options") {
            listOf(
                Pick(Ic.Checklist, "Select") { m.sel = Selection(Kind.ALBUM, s, emptySet()) },
                Pick(Ic.Merge, "Merge same names", m.prefs.merge) { m.change { it.copy(merge = !it.merge) }; m.say(if (m.prefs.merge) "Albums with the same name are shown as one" else "Every album is shown on its own") },
                Pick(Ic.VisibilityOff, "Hide albums") { m.open(Page.Hide()) },
                Pick(Ic.Settings, "Settings") { m.open(Page.Settings()) }
            )
        }
    }
    if (list.isEmpty()) return Nothing(m)
    if (n > 1) Tip(m, "drag", "Hold an album and drag it onto another to make a group. Pinching works here too.")
    AlbumGrid(m, list, s, hint = { hint = it }) { e -> openEntry(m, e) }
}

fun openEntry(m: Model, e: Entry, shelf: Model.Shelf = m.shelf) {
    val dir = e.album ?: return m.open(Page.Group(m, e.group!!, shelf.vault))
    if (shelf.vault) return m.open(Page.Album(m, dir, true))
    if (m.isLocked(dir)) m.ask?.invoke("${albumName(dir)} is locked") { m.open(Page.Album(m, dir, secret = true)) }
    else m.open(Page.Album(m, dir))
}

/* ---------- More ---------- */

/** The kinds of photos that have a card on the More tab: what [Model.kind] knows them by, how they are called and their picture. */
private class Shelfful(val what: String, val title: String, val icon: Icon, val none: String, val hint: String)
private val kinds = listOf(
    Shelfful("video", "Videos", Ic.Videocam, "No videos", "Videos on this phone show up here."),
    Shelfful("motion", "Motion photos", Ic.MotionPhotosOn, "No motion photos", "Photos that hold a short moving clip show up here."),
    Shelfful("selfie", "Selfies", Ic.PhotoCameraFront, "No selfies", "Photos taken with the front camera show up here."),
    Shelfful("portrait", "Portrait", Ic.FramePerson, "No portraits", "Photos taken in the camera’s portrait mode show up here."),
    Shelfful("pano", "Panorama", Ic.PanoramaHorizontal, "No panoramas", "Wide photos taken in the camera’s panorama mode show up here."),
    Shelfful("sphere", "Photo sphere", Ic.PanoramaPhotosphere, "No photo spheres", "Photos that show everything around you show up here."),
)

/** Everything fits on the screen without scrolling: what is left between the cards goes to the map. */
@Composable
private fun More(m: Model) {
    Top(m, null, "More", "") { Knob(Ic.Settings, "Settings") { m.open(Page.Settings()) } }
    val shown = m.shown
    val rev = m.info.rev
    // counted in the background: this tab is always there, and with many photos it would hold up whatever moves right now
    val sums by produceState<Pair<Int, List<Int>>?>(null, shown, rev, m.info.known && m.lib != null) { if (m.info.known && m.lib != null) value = withContext(Dispatchers.Default) { shown.count { it.fav } to kinds.map { k -> m.kind(k.what, shown).size } } }
    val spots = places(m, 1500)
    Settle(m, sums != null && spots != null)
    fun much(n: Int?) = if (n == null) "" else count(n, "item")
    // before Private was opened, the names and the number of its albums are nobody's business
    val priv = remember(m.hidden) { m.hidden.distinctBy { it.dir }.size }
    val sim = m.info.spare
    BoxWithConstraints(Modifier.fillMaxSize().footRoom().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = DOCK + 6.dp)) {
        val big = LocalDensity.current.fontScale.coerceIn(1f, 2f)
        val gap = 10.dp
        // cards with the icon above the words need this much; otherwise it goes next to them
        val tall = 28.dp + 27.dp + 8.dp + 40.dp * big
        val low = 24.dp + 37.dp * big
        val four = @Composable { h: Dp ->
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                Row(Modifier.height(h), Arrangement.spacedBy(gap)) {
                    Card(Ic.Favorite, "Favorites", much(sums?.first), h < tall) { m.open(Page.Photos(m, "fav")) }
                    Card(Ic.ShieldLock, "Private", if (priv > 0) count(priv, "album") else "Encrypted", h < tall) { m.enter() }
                }
                Row(Modifier.height(h), Arrangement.spacedBy(gap)) {
                    Card(Ic.CleaningServices, "Clean up", when { sim == null -> "Still looking"; sim == 0 -> "All clean"; else -> count(sim, "similar shot") }, h < tall) { m.open(Page.Clean()) }
                    Card(Ic.Delete, "Trash", count(m.lib?.trashed?.size ?: 0, "item"), h < tall) { m.open(Page.Photos(m, "trash")) }
                }
            }
        }
        // the titles of the media types and of the map, with the room around them
        val head = 21.dp * big + 22.dp
        val title = @Composable { t: String, top: Dp -> Text(t, Modifier.padding(start = 6.dp, top = top, bottom = 8.dp).height(21.dp * big), scheme.onSurface, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight(600), maxLines = 1) }
        // the words about the backup at the end
        val foot = 36.dp * big + 22.dp
        // one card, cut through into two columns with three rows: only its own corners are really round
        val cut = 3.dp
        val rows = kinds.size / 2
        val types = @Composable { h: Dp ->
            Column(verticalArrangement = Arrangement.spacedBy(cut)) {
                for ((r, row) in kinds.indices.chunked(2).withIndex()) Row(Modifier.height(h), Arrangement.spacedBy(cut)) {
                    for ((c, i) in row.withIndex()) Piece(kinds[i], much(sums?.second?.get(i)), r == 0 && c == 0, r == 0 && c == 1, r == rows - 1 && c == 1, r == rows - 1 && c == 0) { m.open(Page.Photos(m, kinds[i].what)) }
                }
            }
        }
        fun high(h: Dp) = h * rows + cut * (rows - 1)
        // a row as high as it looks best, and as low as it may get
        val up = 22.dp + 36.dp * big
        val side = 10.dp + 36.dp * big
        if (maxWidth > maxHeight * 1.2f) {
            // on its side: the cards on the left, the map with the rest below it on the right
            val s = ((maxHeight * .5f - head - cut * (rows - 1)) / rows).coerceIn(side, up)
            val need = (low - 5.dp) * 2 + gap + head + high(s)
            val full = maxOf(need, maxHeight)
            Row(Modifier.fillMaxSize().then(if (need > maxHeight) Modifier.verticalScroll(rememberScrollState()).height(need) else Modifier), Arrangement.spacedBy(gap)) {
                Column(Modifier.weight(1.3f)) { four((full - head - high(s) - gap) / 2); title("Media types", 14.dp); types(s) }
                Column(Modifier.weight(1f)) { title("Map", 0.dp); MapCard(m, spots, Modifier.weight(1f).fillMaxWidth()); BackupWords(m, Modifier.height(foot)) }
            }
        } else {
            val free = maxHeight - gap - head * 2 - foot
            // the map gets what the cards leave; when that is too little they get lower
            val s = if (free - high(up) - low * 2 >= 120.dp) up else side
            val h = if (free - high(s) - tall * 2 >= 130.dp) tall else low
            val map = free - high(s) - h * 2
            // only with very large text or on a very small phone it can't fit, and has to scroll all the same
            val tight = map < 64.dp
            Column(Modifier.fillMaxSize().then(if (tight) Modifier.verticalScroll(rememberScrollState()) else Modifier)) {
                four(h)
                title("Media types", 14.dp)
                types(s)
                title("Map", 14.dp)
                MapCard(m, spots, Modifier.height(if (tight) 130.dp else map))
                BackupWords(m, Modifier.height(foot))
            }
        }
    }
}

@Composable
private fun Words(title: String, sub: String, size: Float, modifier: Modifier) = Column(modifier) {
    // a long name on a narrow piece gets a little smaller before anything is left out
    Text(title, color = scheme.onSurface, autoSize = TextAutoSize.StepBased((size - 3.5f).sp, size.sp, .5.sp), fontSize = size.sp, lineHeight = (size + 5).sp, fontWeight = FontWeight(600), maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(sub, color = scheme.onSurfaceVariant, fontSize = (size * .55f + 4.9f).sp, lineHeight = (size * .55f + 8.9f).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** [flat] has the icon next to the words instead of above them. */
@Composable
fun RowScope.Card(icon: Icon, title: String, sub: String, flat: Boolean = false, click: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressed()
    val r by animateDpAsState(if (down) 16.dp else 28.dp, label = "card")
    Box(
        Modifier.weight(1f).fillMaxHeight().then(if (flat) Modifier else Modifier.heightIn(min = 103.dp)).clip(RoundedCornerShape(r)).background(scheme.surfaceContainer)
            .clickable(source, androidx.compose.material3.ripple(), onClick = click), propagateMinConstraints = true
    ) {
        if (flat) Row(Modifier.fillMaxSize().padding(start = 14.dp, end = 8.dp), Arrangement.spacedBy(11.dp), Alignment.CenterVertically) {
            Sym(icon, true, 25.dp, scheme.primary)
            Words(title, sub, 15.5f, Modifier.weight(1f))
        } else Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp), Arrangement.SpaceBetween) {
            Sym(icon, true, 27.dp, scheme.primary)
            Words(title, sub, 17f, Modifier.padding(top = 8.dp))
        }
    }
}

/** One of the pieces of the card with the media types. Its corners are round where the card's are: at the top left [a], top right [b], bottom right [c] or bottom left [d]. */
@Composable
private fun RowScope.Piece(k: Shelfful, sub: String, a: Boolean, b: Boolean, c: Boolean, d: Boolean, click: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressed()
    val small by animateDpAsState(if (down) 18.dp else 6.dp, label = "piece")
    val big = 28.dp
    val large = LocalDensity.current.fontScale > 1.15f
    fun r(on: Boolean) = if (on) big else small
    Row(
        Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(r(a), r(b), r(c), r(d))).background(scheme.surfaceContainer).clickable(source, androidx.compose.material3.ripple(), onClick = click).padding(start = if (large) 13.dp else 18.dp, end = if (large) 5.dp else 8.dp),
        Arrangement.spacedBy(if (large) 9.dp else 14.dp), Alignment.CenterVertically
    ) {
        Sym(k.icon, true, 24.dp, scheme.primary)
        Words(k.title, sub, 15f, Modifier.weight(1f))
    }
}

@Composable
private fun MutableInteractionSource.collectIsPressed() = collectIsPressedAsState()

/* ---------- pages with photos ---------- */

/** Room at the end of a page's grid for the gesture bar and the action bar. */
@Composable
fun Room(m: Model, s: GridState, always: Dp? = null) {
    val d = LocalDensity.current
    val nav = with(d) { foot().roundToPx() }
    val b = nav + with(d) { (always ?: if (m.sel?.grid === s) DOCK else 8.dp).toPx() }
    SideEffect { s.bottom = b }
}

@Composable
private fun AlbumPage(m: Model, p: Page.Album) {
    val s = p.grid
    val shelf = m.shelf(p.vault)
    val list = p.list
    val sort = p.sort
    Room(m, s)
    Column(Modifier.fillMaxSize()) {
        Top(m, s, albumName(p.dir), count(list.size, "item"), p, { list.map { it.id } }) {
            if (p.vault) Knob(Ic.AddPhotoAlternate, "Add photos") { m.open(Page.Add(m, p.dir)) }
            if (list.size > 1) SortPhotos(m, s, sort, p::sort)
            Dots(m, "Album options") { albumMenu(m, p, s, list) }
        }
        if (list.isEmpty()) {
            Empty(Ic.PhotoLibrary, "Empty album", if (p.vault) "Add photos from your other albums. They are encrypted and leave the phone’s folders." else "Select photos anywhere and choose Move or Copy.", UNDER, more = if (p.vault) ({ Next("Add photos") { m.open(Page.Add(m, p.dir)) } }) else null)
        } else PhotoGrid(m, list, s, if (p.vault) Kind.PRIVATE else Kind.PHOTO, Modifier.fillMaxSize(), dated(sort), LocalContext.current.let { ctx -> { at(ctx, it, sort) } }) { one ->
            m.viewer = ViewerState(m, { p.list }, one.id, s)
        }
    }
    // the last photo left, and nobody made this album to be filled
    val gone = p.vault && list.isEmpty() && p.dir !in shelf.prefs.made
    LaunchedEffect(gone) { if (gone) p.leave() }
}

@Composable
private fun PhotosPage(m: Model, p: Page.Photos) {
    val s = p.grid
    val kind = remember(p) { kinds.firstOrNull { it.what == p.what } }
    fun get(): List<Item> = when (p.what) {
        "fav" -> m.shown.filter { it.fav }
        "set", "moments" -> p.ids.mapNotNull { m.lib?.byId?.get(it) }
        // a better name for the town may be found meanwhile; then the photos it had stay
        "town" -> { m.info.rev; m.shown.filter { m.info.place(it.id) == p.title }.ifEmpty { val on = p.ids.toSet(); m.shown.filter { it.id in on } } }
        "trash" -> m.lib?.trashed.orEmpty()
        else -> { m.info.rev; m.kind(p.what) }
    }
    val shown = m.shown
    val gone = m.lib?.trashed
    val rev = m.info.rev
    val town = p.what == "town"
    val list = remember(shown, gone, if (kind != null || town) rev else 0) { get() }
    // the last of these photos went away
    if (town || p.what == "set" || p.what == "moments") LaunchedEffect(list.isEmpty()) { if (list.isEmpty()) p.leave() }
    val trash = p.what == "trash"
    Room(m, s)
    Column(Modifier.fillMaxSize()) {
        Top(m, s, kind?.title ?: when (p.what) { "fav" -> "Favorites"; "set", "moments" -> p.title; "town" -> Cities.town(p.title); else -> "Trash" }, count(list.size, if (p.what == "moments") "random photo" else "item") + (if (town) Cities.country(p.title).let { if (it.isEmpty()) "" else ", $it" } else "") + if (trash && list.isNotEmpty()) ", deleted for good after 30 days" else "", p, { list.map { it.id } }) {
            val at = if (town) list.firstNotNullOfOrNull { m.info.at(it.id) } else null
            if (at != null) Knob(Ic.Map, "Show on the map") { m.open(Page.Map(at)) }
            if (!trash && list.size > 1) Knob(Ic.PlayArrow, "Slideshow", fill = true) { m.viewer = ViewerState(m, { get() }, list[0].id, s).apply { show = true } }
        }
        if (list.isEmpty()) {
            if (!trash && kind == null && p.what != "fav") return@Column
            val (i, h, t) = when {
                kind != null -> Triple(kind.icon, kind.none, kind.hint)
                p.what == "fav" -> Triple(Ic.Favorite, "No favorites", "Tap the heart on a photo you love.")
                else -> Triple(Ic.Delete, "Trash is empty", "Deleted photos wait here for 30 days.")
            }
            Empty(i, h, t, UNDER)
        } else PhotoGrid(m, list, s, if (trash) Kind.TRASH else Kind.PHOTO, Modifier.fillMaxSize()) { m.viewer = ViewerState(m, { get() }, it.id, s) }
    }
}

@Composable
private fun GroupPage(m: Model, p: Page.Group) {
    val shelf = m.shelf(p.vault)
    val g = shelf.entries.firstOrNull { it.group == p.id }
    LaunchedEffect(g == null) { if (g == null) p.leave() }
    val s = p.grid
    Room(m, s)
    if (g == null) return
    Column(Modifier.fillMaxSize()) {
        Top(m, s, g.name, count(g.albums.size, "album"), p, { g.albums }) {
            Dots(m, "Group options") {
                listOf(
                    Pick(Ic.Checklist, "Select") { m.sel = Selection(Kind.GROUP, s, emptySet(), p.id, p.vault) },
                    Pick(Ic.Edit, "Rename group") { rename(m, g, shelf) },
                    Pick(Ic.Ungroup, "Ungroup") { shelf.ungroup(p.id) },
                    Pick(Ic.Lock, "Lock all") { if (m.secure()) m.lock(g.albums, true) }.takeIf { !p.vault && g.albums.any { !m.isLocked(it) } }
                )
            }
        }
        AlbumGrid(m, remember(g.albums) { g.albums.map { Entry(album = it) } }, s, group = p.id, shelf = shelf) { openEntry(m, it, shelf) }
    }
}

/* ---------- search ---------- */

@Composable
private fun SearchPage(m: Model, p: Page.Search) {
    val focus = remember { FocusRequester() }
    val keys = LocalFocusManager.current
    LaunchedEffect(Unit) { if (p.text.isEmpty()) { delay(250); runCatching { focus.requestFocus() } } }
    val shown = m.shown
    val rev = m.info.rev
    var words by remember { mutableStateOf<Pair<List<Item>, Array<String>>?>(null) }
    var chips by remember { mutableStateOf<List<String>>(emptyList()) }
    // what was found, and whether anything was asked for: until the answer is there, the words on the empty page stay as they are
    var found by remember { mutableStateOf<List<Item>>(emptyList()) }
    var asked by remember { mutableStateOf(false) }
    val known = m.persons
    LaunchedEffect(shown, rev, known) {
        delay(if (words == null) 0 else 600)
        withContext(Dispatchers.Default) {
            val who = HashMap<Long, String>()
            for (p in known) if (p.name.isNotEmpty()) for (id in p.ids) who[id] = who[id].orEmpty() + " " + p.name.lowercase()
            words = shown to Array(shown.size) { i -> describe(m, shown[i]) + who[shown[i].id].orEmpty() }
            val towns = shown.mapNotNull { m.info.place(it.id) }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(6).map { Cities.town(it.key) }
            chips = (known.filter { it.name.isNotEmpty() }.take(4).map { it.name } + listOf("Videos", "Screenshots").filter { c -> words!!.second.any { c.lowercase() in it } } + towns + shown.map { it.day / 10000 }.distinct().take(4).map { it.toString() }).distinct()
        }
    }
    LaunchedEffect(p.text, words) {
        val (l, w) = words ?: return@LaunchedEffect
        val q = p.text.lowercase().split(' ', ',').filter { it.isNotBlank() }
        found = if (q.isEmpty()) emptyList() else withContext(Dispatchers.Default) { l.filterIndexed { i, _ -> q.all { it in w[i] } } }
        asked = q.isNotEmpty()
    }
    Room(m, p.grid)
    Column(Modifier.fillMaxSize()) {
        if (m.sel?.grid === p.grid) Top(m, p.grid, "", "", p, { found.map { it.id } })
        else Row(Modifier.fillMaxWidth().clockRoom().padding(start = 8.dp, end = 16.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Knob(Ic.ArrowBack, "Back") { p.leave() }
            Row(Modifier.padding(start = 4.dp).weight(1f).height(54.dp).background(scheme.surfaceContainerHigh, CircleShape).padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    p.text, { p.text = it }, Modifier.weight(1f).focusRequester(focus), singleLine = true, cursorBrush = SolidColor(scheme.primary),
                    textStyle = TextStyle(scheme.onSurface, fontSize = 17.sp, fontFamily = Sans), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions { keys.clearFocus() },
                    decorationBox = { f -> Box(contentAlignment = Alignment.CenterStart) { if (p.text.isEmpty()) Text("Kandy, July 2025, Camera…", color = scheme.onSurfaceVariant, fontSize = 17.sp, maxLines = 1); f() } }
                )
                if (p.text.isNotEmpty()) Knob(Ic.Close, "Clear") { p.text = "" }
            }
        }
        // what they say is looked up first; their room is there from the start, or everything below would jump when they come
        val row = chips.isNotEmpty() || shown.isNotEmpty()
        if (row && m.sel?.grid !== p.grid) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 12.dp).heightIn(min = 40.dp), Arrangement.spacedBy(8.dp)) {
            for (c in chips) {
                val on = p.text.trim().equals(c, true)
                Box(
                    Modifier.clip(RoundedCornerShape(if (on) 20.dp else 14.dp)).background(if (on) scheme.primary else scheme.surfaceContainerHigh)
                        .clickable { p.text = if (on) "" else c; keys.clearFocus() }.heightIn(min = 40.dp).padding(horizontal = 15.dp), Alignment.Center
                ) { Text(c, color = if (on) scheme.onPrimary else scheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight(500)) }
            }
        }
        // the room that the row above leaves below itself
        val above = if (row) 12.dp else 10.dp
        if (found.isEmpty()) if (asked) Empty(Ic.Search, "No matches", "Try a name, a town, a month or an album.", above) else Empty(Ic.Search, "Search your photos", "By name, place, date, album or file. It all runs on the phone.", above)
        else {
            Text(count(found.size, "item"), Modifier.padding(start = 20.dp, bottom = 8.dp), scheme.onSurfaceVariant, fontSize = 14.sp)
            PhotoGrid(m, found, p.grid, Kind.PHOTO, Modifier.fillMaxSize()) { keys.clearFocus(); m.viewer = ViewerState(m, { found.mapNotNull { f -> m.lib?.byId?.get(f.id) } }, it.id, p.grid) }
        }
    }
}

/** What a search can find a photo by. */
private fun describe(m: Model, it: Item): String = buildString {
    append(it.name).append(' ').append(albumName(it.dir)).append(' ').append(Dates.words(it.day))
    m.info.place(it.id)?.let { p -> append(' ').append(Cities.full(p)) }
    append(if (it.video) " videos" else " photos")
    if (it.fav) append(" favorites")
    if (it.motion) append(" motion")
    m.info.kinds(it).let { k ->
        if (k and Kinds.SELFIE != 0) append(" selfies")
        if (k and Kinds.PORTRAIT != 0) append(" portraits")
        if (k and Kinds.PANO != 0) append(" panoramas")
        if (k and Kinds.SPHERE != 0) append(" photo spheres")
    }
    if (it.gif) append(" gifs")
    if (it.raw) append(" raw")
    if (it.name.startsWith("Screenshot")) append(" screenshots")
}.lowercase()

/* ---------- clean up ---------- */

@Composable
private fun CleanPage(m: Model, p: Page.Clean) {
    val all = m.info.similar
    val lib = m.lib
    val sets = remember(all, lib) { all?.sets.orEmpty().map { l -> l.mapNotNull { lib?.byId?.get(it.id) } }.filter { it.size > 1 } }
    val go = sets.flatMap { it.drop(1) }.filter { it.id !in p.keep && !it.fav }
    Column(Modifier.fillMaxSize()) {
        Top(m, null, "Similar shots", if (sets.isEmpty()) "" else "${count(sets.size, "set")}, the sharpest one is kept", p)
        when {
            all == null -> Middle { LoadingIndicator() }
            sets.isEmpty() -> Empty(Ic.Check, "All clean", "No similar shots left.")
            else -> LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 28.dp)) {
                items(sets, { it[0].id }) { l ->
                    val town = m.info.rev.let { m.info.place(l[0].id)?.let(Cities::town) }
                    Label(Dates.day(l[0].day) + (town?.let { ", $it" } ?: ""))
                    Column(Modifier.padding(bottom = 14.dp), Arrangement.spacedBy(6.dp)) {
                        l.chunked(3).forEachIndexed { r, row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                row.forEachIndexed { c, it -> Shot(m, p, l, it, r == 0 && c == 0) }
                                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
        }
        if (sets.isNotEmpty()) Box(Modifier.fillMaxWidth().footRoom().padding(16.dp, 8.dp, 16.dp, 12.dp)) {
            Button({ m.trash(go) }, Modifier.fillMaxWidth().height(56.dp), go.isNotEmpty()) { Text(if (go.isEmpty()) "Nothing to move" else "Move ${count(go.size, "photo")} to Trash", fontSize = 16.sp, fontWeight = FontWeight(600)) }
        }
    }
}

@Composable
private fun RowScope.Shot(m: Model, p: Page.Clean, set: List<Item>, it: Item, best: Boolean) {
    val keep = best || it.fav || it.id in p.keep
    val c = scheme
    Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(18.dp)).background(c.surfaceContainerHigh)
        .clickable { if (best || it.fav) m.viewer = ViewerState(m, { set }, it.id, null) else p.keep = if (it.id in p.keep) p.keep - it.id else p.keep + it.id }
        .drawBehind {
            m.thumbs.tick
            val t = m.thumbs.get(it, Thumbs.M) ?: m.thumbs.near(it)
            if (t != null) drawIntoCanvas { cv -> t.draw(cv.nativeCanvas, 0f, 0f, size.width, size.height, 0f, if (keep) 1f else .35f) }
        }) {
        Text(
            if (best) "Best" else if (keep) "Keep" else "Delete",
            Modifier.align(Alignment.BottomStart).padding(8.dp).background(if (keep) c.primary else c.error, RoundedCornerShape(10.dp)).padding(horizontal = 9.dp, vertical = 2.dp),
            if (keep) c.onPrimary else c.onError, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight(600)
        )
        if (!best) Box(Modifier.align(Alignment.TopEnd).size(40.dp).clip(CircleShape).clickable { m.viewer = ViewerState(m, { set }, it.id, null) }, Alignment.Center) {
            Box(Modifier.size(26.dp).background(Color(0x77000000), CircleShape), Alignment.Center) { Sym(Ic.Visibility, true, 17.dp, Color.White, "View") }
        }
    }
}

/* ---------- hidden albums ---------- */

@Composable
private fun HidePage(m: Model, p: Page.Hide) {
    val lib = m.lib
    val group = remember(m.prefs.order) { m.prefs.order.filter { it.group != null }.flatMap { e -> e.albums.map { it to e.name } }.toMap() }
    // the ones that are hidden when the page opens stand first
    val list = remember(lib) { (lib?.albums?.keys.orEmpty() + m.prefs.made).sortedWith(compareBy({ it !in m.prefs.tucked }, { albumName(it).lowercase() })) }
    Column(Modifier.fillMaxSize()) {
        Top(m, null, "Hide albums", "", p)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 28.dp + foot()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            item { Text("Hidden albums and their photos don’t show up anywhere in Gallery. The files stay where they are, and other apps still see them.", Modifier.padding(start = 6.dp, end = 6.dp, bottom = 14.dp), scheme.onSurfaceVariant, fontSize = 14.sp, lineHeight = 19.sp) }
            itemsIndexed(list, { _, it -> it }) { i, dir ->
                val a = if (i == 0) 24.dp else 6.dp
                val b = if (i == list.lastIndex) 24.dp else 6.dp
                val off = dir in m.prefs.tucked
                val flip = { m.tuck(listOf(dir), !off, true) }
                Line(
                    RoundedCornerShape(a, a, b, b), albumName(dir), (group[dir]?.let { "$it, " } ?: "") + if (m.isLocked(dir)) "Locked" else count(lib?.albums?.get(dir)?.size ?: 0, "item"),
                    lead = { Face(m, remember(dir) { Entry(album = dir) }, Modifier.size(48.dp).graphicsLayer { alpha = if (off) .45f else 1f }, 14.dp) }, end = { Switch(off, { flip() }) }
                ) { flip() }
            }
        }
    }
}

/* ---------- bars that float over everything ---------- */

/** On pages without tabs the bar shows up in its place when something is picked. */
@Composable
private fun BoxScope.PageBar(m: Model, p: Page) {
    val grid = when (p) { is Page.Album -> p.grid; is Page.Group -> p.grid; is Page.Private -> p.grid; is Page.Photos -> p.grid; is Page.Search -> p.grid; is Page.Add -> p.grid; is Page.Someone -> p.grid; else -> return }
    val sel = m.sel?.takeIf { it.grid === grid }
    var last by remember { mutableStateOf(sel) }
    SideEffect { if (sel != null) last = sel }
    AnimatedVisibility(sel != null, Modifier.align(Alignment.BottomCenter), fadeIn(tween(190)) + scaleIn(tween(225, easing = GridState.Ease), .94f), fadeOut(tween(145))) {
        Dock(Modifier) { Row(Modifier.fillMaxSize().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) { (sel ?: last)?.let { Acts(m, it) } } }
    }
}

@Composable
fun RowScope.Do(icon: Icon, text: String, on: Boolean = true, click: () -> Unit) {
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(22.dp)).clickable(on, onClick = click).padding(2.dp, 6.dp).graphicsLayer { alpha = if (on) 1f else .38f },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Sym(icon, tint = scheme.onSurface)
        Text(text, Modifier.padding(top = 1.dp), scheme.onSurface, fontSize = 11.5.sp, lineHeight = 15.sp, fontWeight = FontWeight(500), maxLines = 1, softWrap = false)
    }
}

@Composable
private fun RowScope.Acts(m: Model, sel: Selection) {
    val ctx = LocalContext.current
    val n = sel.ids.size
    val any = n > 0
    fun done(f: () -> Unit) { m.sel = null; f() }
    when (sel.kind) {
        Kind.PHOTO -> {
            fun items() = sel.ids.mapNotNull { m.lib?.byId?.get(it) }.sortedByDescending { it.date }
            Do(Ic.Share, "Share", any) { val l = items(); done { m.share(ctx, l) } }
            Do(Ic.DriveFileMove, "Move", any) { m.sheet = Sheet.Move(items(), false) }
            // on the page of a person there is something else to do, so copying goes into the menu
            val who = m.pages.lastOrNull { !it.going } as? Page.Someone
            if (who == null) Do(Ic.ContentCopy, "Copy", any) { m.sheet = Sheet.Move(items(), true) }
            Do(Ic.Favorite, "Favorite", any) { val l = items(); done { m.favorite(l, l.any { !it.fav }) } }
            Do(Ic.Delete, "Delete", any) { m.bin(items()) { m.sel = null } }
            if (who != null) More(m, sel, any) {
                listOf(
                    Pick(Ic.PersonOff, "Not this person") { val l = items().map { it.id }; done { m.notThem(l, who.id) } },
                    Pick(Ic.ContentCopy, "Copy to an album") { m.sheet = Sheet.Move(items(), true) }
                )
            }
        }
        Kind.TRASH -> {
            fun items() = m.lib?.trashed.orEmpty().filter { it.id in sel.ids }
            Do(Ic.RestoreFromTrash, "Restore", any) { val l = items(); done { m.restore(l) } }
            Do(Ic.Delete, "Delete forever", any) {
                val l = items()
                m.sheet = Sheet.Ask("Delete ${count(l.size, "item")} forever?", "They can’t be restored after this.", "Delete") { done { m.deleteForever(l) } }
            }
        }
        Kind.PRIVATE -> {
            fun items() = m.hidden.filter { it.id in sel.ids }
            Do(Ic.LockOpen, "Move out", any) { val l = items(); done { m.unhide(l) } }
            Do(Ic.Share, "Share", any) { val l = items(); done { m.share(ctx, l) } }
            Do(Ic.Favorite, "Favorite", any) { val l = items(); done { m.favorite(l, l.any { !it.fav }) } }
            Do(Ic.Delete, "Delete", any) { val l = items(); deleteForever(m, l.size) { done { m.deletePrivate(l) } } }
            More(m, sel, any) {
                listOf(
                    Pick(Ic.DriveFileMove, "Move to another album") { m.sheet = Sheet.Move(items(), false) },
                    Pick(Ic.ContentCopy, "Copy to another album") { m.sheet = Sheet.Move(items(), true) }
                )
            }
        }
        Kind.ADD -> {
            val p = m.pages.lastOrNull { it is Page.Add } as? Page.Add
            Button({
                val l = sel.ids.mapNotNull { m.lib?.byId?.get(it) }
                if (p != null) { p.leave(); done { m.hide(l, p.dir) } }
            }, Modifier.weight(1f).height(48.dp), any && p?.going == false) { Text(if (any) "Move ${count(n, "item")} here" else "Choose photos", fontSize = 16.sp, fontWeight = FontWeight(600)) }
        }
        Kind.ALBUM, Kind.GROUP -> {
            val shelf = m.shelf(sel.vault)
            val picked = shelf.entries.filter { it.key in sel.ids }
            val flat = if (sel.kind == Kind.GROUP) sel.ids.map { it as String } else picked.flatMap { e -> e.album?.let { listOf(it) } ?: e.albums }
            val locked = flat.isNotEmpty() && flat.all(shelf::isLocked)
            val one = if (sel.kind == Kind.GROUP) flat.singleOrNull()?.let { Entry(album = it) } else picked.singleOrNull()
            if (sel.vault) Do(Ic.LockOpen, "Move out", any) { done { m.release(flat) } }
            else Do(if (locked) Ic.LockOpen else Ic.Lock, if (locked) "Unlock" else "Lock", any) {
                if (m.secure()) if (locked) m.ask?.invoke("Unlock") { done { m.lock(flat, false) } } else done { m.lock(flat, true) }
            }
            when {
                sel.kind == Kind.GROUP -> Do(Ic.Ungroup, if (sel.vault) "Ungroup" else "Move out", any) { done { shelf.leaveGroup(sel.group!!, flat) } }
                one?.group != null -> Do(Ic.Ungroup, "Ungroup") { done { shelf.ungroup(one.group) } }
                else -> Do(Ic.Folder, "Group", n > 1 && picked.none { it.group != null }) {
                    m.sheet = Sheet.Name("New group", "", "Create") { t -> done { shelf.group(flat, t) } }
                }
            }
            if (sel.vault) Do(Ic.Share, "Share", any) { val l = flat.flatMap(shelf::album); if (l.isEmpty()) m.say("There is nothing in it yet") else done { m.share(ctx, l) } }
            else Do(Ic.VisibilityOff, "Hide", any) { done { m.tuck(flat, true) } }
            Do(Ic.Delete, "Delete", any) {
                if (sel.vault) deleteForever(m, flat.sumOf { shelf.album(it).size }) { done { m.dropSecret(flat) } }
                else m.sheet = Sheet.Ask("Move ${count(flat.size, "album")} to Trash?", "The photos and videos inside stay in the Trash for 30 days.", "Move to Trash") { done { m.trashAlbums(flat) } }
            }
            More(m, sel, any && (!sel.vault || one != null)) {
                listOf(
                    one?.album?.let { a -> Pick(Ic.Image, "Change cover") { m.sel = null; cover(m, a, shelf) } },
                    if (one != null) Pick(Ic.Edit, "Rename") { rename(m, one, shelf) } else null,
                    if (sel.vault) null else Pick(Ic.ShieldLock, "Move to Private") { toPrivate(m, flat) }
                )
            }
        }
        Kind.PICK -> Unit
    }
}

/** The last button of the bar, with what doesn't fit into it. */
@Composable
private fun RowScope.More(m: Model, sel: Selection, on: Boolean, rows: () -> List<Pick?>) {
    var at by remember { mutableStateOf(Rect.Zero) }
    Box(Modifier.weight(1f).onGloballyPositioned { at = it.boundsInRoot() }) {
        Row { Do(Ic.MoreVert, "More", on) { m.menu = Menu(sel, at, true, rows().filterNotNull()) } }
    }
}

private fun deleteForever(m: Model, n: Int, ok: () -> Unit) {
    if (n == 0) return ok()
    m.sheet = Sheet.Ask("Delete ${count(n, "item")} forever?", "Private files don’t go to the Trash. They can’t be restored after this.", "Delete", ok = ok)
}

/** Opens the page to choose a cover; a locked album asks first, as its photos would be on screen. */
private fun cover(m: Model, dir: String, shelf: Model.Shelf) {
    val go = { m.open(Page.Cover(dir, shelf.vault)) }
    if (shelf.isLocked(dir)) m.ask?.invoke("${albumName(dir)} is locked") { go() } else go()
}

private fun albumMenu(m: Model, p: Page.Album, s: GridState, list: List<Item>): List<Pick?> {
    val dir = p.dir
    val shelf = m.shelf(p.vault)
    val some = list.isNotEmpty()
    val locked = shelf.isLocked(dir)
    return listOf(
        Pick(Ic.Checklist, "Select") { m.sel = Selection(if (p.vault) Kind.PRIVATE else Kind.PHOTO, s, emptySet()) }.takeIf { some },
        Pick(Ic.PlayArrow, "Slideshow") { m.viewer = ViewerState(m, { p.list }, list[0].id, s).apply { show = true } }.takeIf { list.size > 1 },
        Pick(Ic.Image, "Change cover") { m.open(Page.Cover(dir, p.vault)) }.takeIf { some || !p.vault },
        Pick(Ic.Edit, "Rename") { rename(m, Entry(album = dir), shelf) },
        if (p.vault) null else if (locked) Pick(Ic.LockOpen, "Remove lock") { m.lock(listOf(dir), false) } else Pick(Ic.Lock, "Lock") { if (m.secure()) m.lock(listOf(dir), true) },
        if (p.vault) null else Pick(Ic.VisibilityOff, "Hide album") { p.leave(); m.tuck(listOf(dir), true) },
        if (p.vault) Pick(Ic.LockOpen, "Move out of Private") { m.release(listOf(dir)) } else Pick(Ic.ShieldLock, "Move to Private") { toPrivate(m, listOf(dir)) { p.leave() } }.takeIf { some },
        if (p.vault) Pick(Ic.Delete, "Delete album") { deleteForever(m, list.size) { m.dropSecret(listOf(dir)) } } else null
    )
}

fun rename(m: Model, e: Entry, shelf: Model.Shelf = m.shelf) {
    if (e.album != null && shelf.fixed(e.album)) return m.say("${shelf.title(e)} belongs to the phone or another app, so its name stays")
    m.sheet = Sheet.Name(if (e.group != null) "Rename group" else "Rename album", shelf.title(e), "Rename") { t -> m.sel = null; if (t != shelf.title(e)) shelf.rename(e, t) }
}

fun toPrivate(m: Model, dirs: List<String>, then: () -> Unit = {}) {
    if (!m.guarded()) return
    val items = dirs.flatMap { m.album(it) }
    if (items.isEmpty()) return m.say("There is nothing in it yet")
    m.sheet = Sheet.Ask(
        "Move ${if (dirs.size == 1) albumName(dirs[0]) else count(dirs.size, "album")} to Private?",
        "The files are encrypted and leave the phone’s folders, so no other app can see them. If you uninstall Gallery without moving them out first, they are lost.", "Move to Private"
    ) { m.sel = null; then(); m.hide(items) }
}

/** Short messages with Undo, and the progress of longer jobs. */
@Composable
private fun BoxScope.Notes(m: Model) {
    val note = m.note
    var last by remember { mutableStateOf(note) }
    SideEffect { if (note != null) last = note }
    LaunchedEffect(note) { if (note != null) { delay(if (note.undo != null || note.show != null) 5500 else 3000); if (m.note === note) m.note = null } }
    val tabs = m.viewer == null && m.pages.none { !it.going }
    // above the window with the details, so that it doesn't cover what was just changed
    val high by remember { derivedStateOf { m.viewer?.let { it.info > .5f && !it.wide } == true } }
    val up: Dp = if (high) with(LocalDensity.current) { (m.viewer!!.size.height / 2).toDp() + 8.dp } else if (m.viewer != null) 150.dp else if (tabs || m.sel != null || m.choosing != null) DOCK + 4.dp else 16.dp
    val w = m.work
    // light on the black behind a photo, whatever the theme
    val flip = m.viewer != null && scheme.surface.luminance() > .5f
    val bar = if (flip) scheme.surface else scheme.inverseSurface
    val ink = if (flip) scheme.onSurface else scheme.inverseOnSurface
    val accent = if (flip) scheme.primary else scheme.inversePrimary
    AnimatedVisibility(w != null || note != null, Modifier.align(Alignment.BottomCenter), fadeIn(tween(180)) + slideInVertically(tween(230)) { it / 3 }, fadeOut(tween(180))) {
        Row(
            (if (high) Modifier else Modifier.footRoom()).padding(start = 16.dp, end = 16.dp, bottom = up).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(bar).padding(start = 18.dp, end = 8.dp).heightIn(min = 54.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val n = note ?: last
            if (w != null) {
                Column(Modifier.weight(1f).padding(vertical = 12.dp, horizontal = 0.dp)) {
                    Text(if (w.total > 1) "${w.text} ${w.done + 1} of ${w.total}" else w.text, color = ink, fontSize = 15.sp)
                    Box(Modifier.padding(top = 8.dp, end = 10.dp).fillMaxWidth().height(4.dp).background(ink.copy(alpha = .25f), CircleShape)) {
                        Box(Modifier.fillMaxWidth(((w.done + .5f) / w.total.coerceAtLeast(1)).coerceIn(0f, 1f)).height(4.dp).background(accent, CircleShape))
                    }
                }
                TextButton({ m.stop() }) { Text("Stop", color = accent, fontWeight = FontWeight(650), fontSize = 15.sp) }
            } else if (n != null) {
                Text(n.text, Modifier.weight(1f).padding(vertical = 14.dp), ink, fontSize = 15.sp, lineHeight = 20.sp)
                if (n.undo != null) TextButton({ m.note = null; m.scope.launch { n.undo.invoke(); m.say("Undone") } }) { Text("Undo", color = accent, fontWeight = FontWeight(650), fontSize = 15.sp) }
                else if (n.show != null) TextButton({ m.note = null; n.show.invoke() }) { Text("Show", color = accent, fontWeight = FontWeight(650), fontSize = 15.sp) }
                else Spacer(Modifier.width(8.dp))
            }
        }
    }
}
