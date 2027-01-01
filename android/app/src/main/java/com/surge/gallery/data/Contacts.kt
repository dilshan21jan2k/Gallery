package com.surge.gallery.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.DisplayNameSources
import androidx.compose.runtime.Immutable
import java.text.Normalizer
import java.time.LocalDate
import java.time.MonthDay
import android.provider.ContactsContract.Contacts as Book

// The phone's contacts, only ever read and never copied: a person in Gallery just remembers which contact belongs to them.

/** Somebody in the contacts. [link] finds them again, also after a change; [photo] is where their small picture is. */
@Immutable
class Contact(val link: String, val first: String, val last: String, val number: String? = null, val photo: String? = null) {
    val name = "$first $last".trim()
    val words by lazy { Contacts.words(name) }
}

/** What Gallery shows of the contact somebody is connected with. */
@Immutable
data class Card(val link: String, val numbers: List<Number>, val birthday: Birthday?) {
    @Immutable data class Number(val text: String, val kind: String)
}

@Immutable
data class Birthday(val year: Int?, val month: Int, val day: Int) {
    /** February 29 is celebrated on the 28th in a year without it. */
    fun on(now: LocalDate) = MonthDay.of(month, day).atYear(now.year) == now
    fun age(now: LocalDate) = year?.let { now.year - it }?.takeIf { it in 1..130 }

    companion object {
        private val form = Regex("""^(\d{4}|-)?-?(\d{2})-?(\d{2})(?:\D.*)?$""")
        /** "1990-05-14", "19900514" and, without a year, "--05-14". */
        fun of(text: String?): Birthday? {
            val (y, m, d) = form.find(text?.trim() ?: return null)?.destructured ?: return null
            return runCatching { MonthDay.of(m.toInt(), d.toInt()); Birthday(y.toIntOrNull()?.takeIf { it > 1604 }, m.toInt(), d.toInt()) }.getOrNull()
        }
    }
}

object Contacts {
    /** Tests put their own in the place of these. */
    var allowed: (Context) -> Boolean = { it.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED }
    var all: (Context) -> List<Contact> = ::read
    var card: (Context, String) -> Card? = ::look

    private inline fun Context.each(uri: Uri, what: Array<String>, where: String? = null, args: Array<String>? = null, sort: String? = null, f: (android.database.Cursor) -> Unit) {
        contentResolver.query(uri, what, where, args, sort)?.use { while (it.moveToNext()) f(it) }
    }

    private fun read(ctx: Context): List<Contact> {
        val number = HashMap<Long, String>()
        ctx.each(Phone.CONTENT_URI, arrayOf(Phone.CONTACT_ID, Phone.NUMBER), null, null, "${Phone.IS_SUPER_PRIMARY} DESC, ${Phone.IS_PRIMARY} DESC, ${Phone._ID}") { it.getString(1)?.let { n -> number.putIfAbsent(it.getLong(0), n) } }
        val family = HashMap<Long, String>()
        ctx.each(Data.CONTENT_URI, arrayOf(Data.CONTACT_ID, StructuredName.FAMILY_NAME), "${Data.MIMETYPE}=?", arrayOf(StructuredName.CONTENT_ITEM_TYPE)) { if (!it.getString(1).isNullOrBlank()) family.putIfAbsent(it.getLong(0), it.getString(1).trim()) }
        val out = ArrayList<Contact>()
        // those who are only a number or an address have no name to offer
        ctx.each(Book.CONTENT_URI, arrayOf(Book._ID, Book.LOOKUP_KEY, Book.DISPLAY_NAME_PRIMARY, Book.PHOTO_THUMBNAIL_URI), "${Book.DISPLAY_NAME_SOURCE}>=${DisplayNameSources.ORGANIZATION}", null, Book.SORT_KEY_PRIMARY) {
            val id = it.getLong(0)
            val name = it.getString(2)?.trim()
            if (!name.isNullOrEmpty() && it.getString(1) != null) {
                val (a, b) = split(name, family[id])
                out += Contact(Book.getLookupUri(id, it.getString(1)).toString(), a, b, number[id], it.getString(3))
            }
        }
        return out
    }

    /** The name just as the contacts show it, cut in two where the family name begins. */
    fun split(name: String, family: String?): Pair<String, String> {
        val at = if (family.isNullOrEmpty()) -1 else name.lastIndexOf(family)
        return if (at <= 0) name to "" else name.substring(0, at).trim().trimEnd(',') to name.substring(at)
    }

    private fun look(ctx: Context, link: String): Card? {
        val uri = Book.lookupContact(ctx.contentResolver, Uri.parse(link)) ?: return null
        val id = ContentUris.parseId(uri).toString()
        var key = link
        ctx.each(uri, arrayOf(Book._ID, Book.LOOKUP_KEY)) { if (it.getString(1) != null) key = Book.getLookupUri(it.getLong(0), it.getString(1)).toString() }
        val numbers = LinkedHashMap<String, Card.Number>()
        ctx.each(Phone.CONTENT_URI, arrayOf(Phone.NUMBER, Phone.TYPE, Phone.LABEL), "${Phone.CONTACT_ID}=?", arrayOf(id), "${Phone.IS_SUPER_PRIMARY} DESC, ${Phone.IS_PRIMARY} DESC, ${Phone._ID}") {
            val n = it.getString(0)?.trim().orEmpty()
            // several apps keep the same number, with and without the country
            if (n.isNotEmpty()) numbers.putIfAbsent(n.filter(Char::isDigit).takeLast(9).ifEmpty { n }, Card.Number(n, Phone.getTypeLabel(ctx.resources, it.getInt(1), it.getString(2)).toString()))
        }
        var day: Birthday? = null
        ctx.each(Data.CONTENT_URI, arrayOf(Event.START_DATE), "${Data.CONTACT_ID}=? AND ${Data.MIMETYPE}=? AND ${Event.TYPE}=${Event.TYPE_BIRTHDAY}", arrayOf(id, Event.CONTENT_ITEM_TYPE)) {
            val b = Birthday.of(it.getString(0))
            if (b != null && (day == null || day.year == null)) day = b
        }
        return Card(key, numbers.values.toList(), day)
    }

    /* ---------- finding them by what is typed ---------- */

    private val marks = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val gaps = Regex("[\\s.,'’\"()\\-_/]+")
    fun words(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(marks, "").lowercase().split(gaps).filter { it.isNotEmpty() }

    /** The contacts whose names are like what was typed, the likeliest first: every word typed has to fit one of theirs, and one slip in it is fine. */
    fun match(l: List<Contact>, first: String, last: String, most: Int = 24): List<Contact> {
        val typed = words("$first $last")
        if (typed.isEmpty()) return emptyList()
        return l.mapNotNull { c ->
            val left = c.words.toMutableList()
            var sum = 0
            for ((i, t) in typed.withIndex()) {
                val best = left.indices.maxByOrNull { fits(t, left[it]) } ?: return@mapNotNull null
                val n = fits(t, left[best])
                if (n == 0) return@mapNotNull null
                sum += n * 2 + if (i == 0 && left[best] == c.words[0]) 1 else 0
                left.removeAt(best)
            }
            c to sum
        }.sortedWith(compareByDescending<Pair<Contact, Int>> { it.second }.thenBy { it.first.name.lowercase() }).take(most).map { it.first }
    }

    private fun fits(t: String, w: String) = when {
        t == w -> 5
        w.startsWith(t) -> 4
        t.length >= 4 && (-1..1).any { d -> val n = t.length + d; n <= w.length && slip(t, w.substring(0, n)) } -> 2
        t.length >= 3 && t in w -> 1
        else -> 0
    }

    /** One letter wrong, missing, too many, or two of them the wrong way round. */
    private fun slip(a: String, b: String): Boolean {
        var i = 0
        while (i < a.length && i < b.length && a[i] == b[i]) i++
        val x = a.substring(i); val y = b.substring(i)
        return x.drop(1) == y.drop(1) || x.drop(1) == y || x == y.drop(1) || x.length > 1 && y.length > 1 && x[0] == y[1] && x[1] == y[0] && x.drop(2) == y.drop(2)
    }
}
