package com.surge.gallery.data

import android.content.Context
import android.util.AtomicFile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.Executors

/** A place on the Albums page: one album (its folder) or a group of them. */
@Serializable
data class Entry(val album: String? = null, val group: String? = null, val name: String = "", val albums: List<String> = emptyList()) {
    val key: String get() = album ?: ("group:" + group)
}

/** What Gallery itself remembers. The photos and folders stay where they are on the phone. */
@Serializable
data class Prefs(
    val order: List<Entry> = emptyList(),
    val locked: Set<String> = emptySet(),
    /** Albums made here that are still empty. */
    val made: List<String> = emptyList(),
    /** "" is the user's own order, else "name", "recent" or "count". */
    val albumSort: String = "",
    /** The Photos tab: "" is newest first, else "old", "name" or "size". */
    val photoSort: String = "",
    /** The same inside an album, for those that don't show the newest first. */
    val sorts: Map<String, String> = emptyMap(),
    val photoLevel: Int = 1,
    val albumLevel: Int = 0,
    val inLevel: Int = 1,
    /** "" follows the phone, else "light" or "dark". */
    val theme: String = "",
    /** "" follows the wallpaper, else one of the palettes. */
    val colors: String = "",
    /** A black background in the dark theme. */
    val black: Boolean = false,
    /** "" is the font of the phone, else one of ui/Theme.kt's. */
    val font: String = "",
    /** Show the extra brightness of HDR photos. */
    val hdr: Boolean = true,
    val appLock: Boolean = false,
    val shareNoPlace: Boolean = true,
    val tips: Set<String> = emptySet(),
    val muted: Boolean = true,
    /** Videos start by themselves when they are opened. */
    val autoPlay: Boolean = true,
    /** Videos play one after the other, silently, where photos are listed. */
    val gridPlay: Boolean = true,
    /** Maps and place names may come from the internet. */
    val online: Boolean = true,
    /** How the maps look: "" takes the colors of the app, else one of ui/MapUi.kt's. */
    val skin: String = "",
    /** Hidden albums: they and their photos show up nowhere until they are switched on again. */
    val tucked: Set<String> = emptySet(),
    /** An album and the photo the user chose for its cover, which may be from any album. */
    val covers: Map<String, Long> = emptyMap(),
    /** The file with the part of that photo that was cut out for it, in the folder covers. */
    val cuts: Map<String, String> = emptyMap(),
    /** An album and which of the covers that Gallery brings along it has, see ui/Arts.kt. It takes the place of the one above. */
    val arts: Map<String, String> = emptyMap(),
    /** The tab Gallery opens with, or -1 for the one that was open [last]. */
    val start: Int = 0,
    val last: Int = 0,
    val swipeTabs: Boolean = true,
    /** Albums of the same name next to each other are shown as one. */
    val merge: Boolean = false,
    val askTrash: Boolean = false,
    /** Albums show their photos under dates. */
    val dates: Boolean = false,
    /** Motion photos move by themselves when they are opened. */
    val playMotion: Boolean = false,
    val strip: Boolean = true,
    /** The album the moments on Home come from: "" is what the camera took, "*" is all of them. */
    val homeFrom: String = "",
    /** Videos open in another app. */
    val otherPlayer: Boolean = false,
) {
    fun groupOf(dir: String): Entry? = order.firstOrNull { it.group != null && dir in it.albums }

    /** Drops groups that have nothing left in them. */
    fun tidy() = copy(order = order.filter { it.group == null || it.albums.isNotEmpty() })

    fun without(dirs: Collection<String>) = copy(
        order = order.filter { it.album == null || it.album !in dirs }.map { e -> if (e.group == null) e else e.copy(albums = e.albums.filter { it !in dirs }) },
        locked = locked - dirs.toSet(), made = made - dirs.toSet(), tucked = tucked - dirs.toSet(), covers = covers - dirs.toSet(), cuts = cuts - dirs.toSet(), arts = arts - dirs.toSet(),
        sorts = sorts - dirs.toSet()
    ).tidy()

    /** A new, empty album goes to the front, also when one of that name was there before. */
    fun withNew(dir: String) = without(listOf(dir)).let { it.copy(locked = locked, made = it.made + dir, order = listOf(Entry(album = dir)) + it.order) }

    /** The folder [from] is now [to]. */
    fun renamed(from: String, to: String): Prefs {
        fun f(s: String) = if (s == from) to else s
        return copy(
            order = order.map { it.copy(album = it.album?.let(::f), albums = it.albums.map(::f)) },
            locked = locked.map(::f).toSet(), made = made.map(::f), tucked = tucked.map(::f).toSet(), covers = covers.mapKeys { f(it.key) }, cuts = cuts.mapKeys { f(it.key) }, arts = arts.mapKeys { f(it.key) },
            sorts = sorts.mapKeys { f(it.key) }
        )
    }

    /** Adds the albums the page doesn't know yet, at the end, so nothing the user sorted moves. */
    fun withAll(dirs: Collection<String>): Prefs {
        val known = HashSet<String>()
        order.forEach { e -> e.album?.let(known::add); known += e.albums }
        val fresh = dirs.filter { it !in known }
        return if (fresh.isEmpty()) this else copy(order = order + fresh.map { Entry(album = it) })
    }

    /** Puts [a] and [b] together: into [b] when it is a group, else into a new group in [b]'s place. */
    fun merged(a: String, b: String, id: String, name: String): Prefs {
        val moved = order.firstOrNull { it.key == a }?.album ?: return this
        val rest = order.filter { it.key != a }
        return copy(order = rest.map { e ->
            when {
                e.key != b -> e
                e.group != null -> e.copy(albums = listOf(moved) + e.albums)
                else -> Entry(group = id, name = name, albums = listOf(e.album!!, moved))
            }
        })
    }

    fun ungrouped(id: String) = copy(order = order.flatMap { e -> if (e.group == id) e.albums.map { Entry(album = it) } else listOf(e) })

    fun movedOut(id: String, dirs: Collection<String>) = copy(order = order.flatMap { e ->
        if (e.group == id) listOf(e.copy(albums = e.albums.filter { it !in dirs })) + dirs.map { Entry(album = it) } else listOf(e)
    }).tidy()

    fun grouped(dirs: List<String>, id: String, name: String): Prefs {
        val at = order.indexOfFirst { it.album in dirs }.coerceAtLeast(0)
        val rest = order.filter { it.album == null || it.album !in dirs }.toMutableList()
        rest.add(at.coerceAtMost(rest.size), Entry(group = id, name = name, albums = dirs))
        return copy(order = rest)
    }
}

class Store(ctx: Context) {
    private val file = AtomicFile(File(ctx.filesDir, "state.json"))
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val disk = Executors.newSingleThreadExecutor()

    fun load(): Prefs = runCatching { json.decodeFromString<Prefs>(file.readFully().decodeToString()) }.getOrDefault(Prefs())

    fun save(p: Prefs) = disk.execute {
        val out = file.startWrite()
        try {
            out.write(json.encodeToString(Prefs.serializer(), p).encodeToByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
        }
    }
}
