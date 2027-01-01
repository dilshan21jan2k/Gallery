package com.surge.gallery.image

import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/** Google's plus codes, "6MR226F9+RQ" or "26F9+RQ Galle", written after their public description. */
object Plus {
    private const val SET = "23456789CFGHJMPQRVWX"
    // everything is counted in whole numbers of the smallest cell, so that nothing is lost to rounding
    private const val LAT = 25_000_000L
    private const val LON = 8_192_000L

    class Cell(val south: Double, val west: Double, val north: Double, val east: Double) {
        val lat get() = minOf((south + north) / 2, 90.0)
        val lon get() = minOf((west + east) / 2, 180.0)
    }

    fun valid(code: String): Boolean {
        val c = code.uppercase(Locale.ROOT)
        val p = c.indexOf('+')
        if (p < 2 || p != c.lastIndexOf('+') || p > 8 || p % 2 != 0) return false
        val zero = c.indexOf('0')
        if (zero >= 0) {
            if (zero < 2 || zero % 2 != 0 || p != 8 || c.length > 9 || c.substring(zero, 8).any { it != '0' }) return false
        }
        if (c.length - p == 2 || c.any { it != '+' && it != '0' && it !in SET }) return false
        return p < 8 || SET.indexOf(c[0]) < 9 && SET.indexOf(c[1]) < 18
    }

    fun full(code: String) = code.indexOf('+') == 8

    fun decode(code: String): Cell {
        val c = code.uppercase(Locale.ROOT).filter { it != '+' && it != '0' }.take(15)
        var lat = -90 * LAT
        var lon = -180 * LON
        var a = 400 * LAT
        var b = 400 * LON
        for (i in 0 until minOf(10, c.length) step 2) {
            a /= 20; b /= 20
            lat += SET.indexOf(c[i]) * a
            lon += SET.indexOf(c[i + 1]) * b
        }
        for (i in 10 until c.length) {
            a /= 5; b /= 4
            val d = SET.indexOf(c[i])
            lat += d / 4 * a
            lon += d % 4 * b
        }
        fun lat(v: Long) = v / LAT.toDouble()
        fun lon(v: Long) = v / LON.toDouble()
        return Cell(lat(lat), lon(lon), lat(lat + a), lon(lon + b))
    }

    /** The ten letters that stand for about 14 by 14 meters. */
    fun encode(lat: Double, lon: Double): String {
        var a = (floor(lat * LAT + 1e-5).toLong() + 90 * LAT).coerceIn(0, 180 * LAT - 1) / 3125
        var b = Math.floorMod(floor(lon * LON + 1e-5).toLong() + 180 * LON, 360 * LON) / 1024
        val c = CharArray(10)
        for (i in 4 downTo 0) {
            c[i * 2] = SET[(a % 20).toInt()]; a /= 20
            c[i * 2 + 1] = SET[(b % 20).toInt()]; b /= 20
        }
        return String(c, 0, 8) + "+" + String(c, 8, 2)
    }

    /** A code without its first letters means the place nearest to a town. */
    fun near(short: String, lat: Double, lon: Double): Cell {
        val miss = 8 - short.indexOf('+')
        if (miss <= 0) return decode(short)
        val c = decode(encode(lat.coerceIn(-90.0, 90.0), lon).filter { it != '+' }.take(miss).let { p -> (p + short.replace("+", "")).let { it.take(8) + "+" + it.drop(8) } })
        var size = 400.0
        repeat(miss / 2) { size /= 20 }
        val y = if (lat + size / 2 < c.lat && c.lat - size >= -90) -size else if (lat - size / 2 > c.lat && c.lat + size <= 90) size else 0.0
        val x = if (lon + size / 2 < c.lon) -size else if (lon - size / 2 > c.lon) size else 0.0
        return Cell(c.south + y, c.west + x, c.north + y, c.east + x)
    }

    /** The plus code in what someone typed, and the town that stands next to it. */
    fun split(text: String): Pair<String, String>? {
        val words = text.trim().split(Regex("[\\s,]+"))
        val i = words.indexOfFirst { '+' in it && valid(it) }
        if (i < 0) return null
        return words[i].uppercase(Locale.ROOT) to text.trim().replaceFirst(words[i], "").trim(' ', ',')
    }
}

/** Reads a spot on earth out of text: plain numbers, degrees with minutes and seconds, or a link from a map. */
object Coordinates {
    private const val N = """(-?\d{1,3}(?:\.\d+)?)"""
    private val links = listOf("!3d$N!4d$N", "[?&](?:q|ll|query|center|destination|daddr|mlat)=(?:loc:)?$N(?:,|%2C|&mlon=)\\+?$N", "@$N,$N", "geo:$N,$N").map(::Regex)
    private const val ANGLE = """([+-]?\d{1,3}(?:\.\d+)?)(?:\s*°)?(?:\s*(\d{1,2}(?:\.\d+)?)\s*'(?:\s*(\d{1,2}(?:\.\d+)?)\s*")?)?"""
    // the letter stands before both or after both
    private val pairs = listOf("""([NSEW])\s*$ANGLE()""", """()$ANGLE(?:\s*([NSEW]))?""").map { Regex("""\(?\s*$it(\s*[,;/]\s*|\s+|)$it\s*\)?""") }

    fun parse(text: String): DoubleArray? {
        val t = text.trim()
        if (t.startsWith("geo:") || "://" in t) {
            for (l in links) l.find(t)?.let { return check(it.groupValues[1].toDouble(), it.groupValues[2].toDouble()) }
            return null
        }
        val clean = t.uppercase(Locale.ROOT).replace(Regex("[′’‘ʹ´`]"), "'").replace(Regex("[″”“ʺ]|''"), "\"").replace('º', '°').replace('−', '-')
        val g = pairs.firstNotNullOfOrNull { it.matchEntire(clean) }?.groupValues ?: return null
        // two numbers need something between them, or "1234" would be two of them
        if (g[6].isEmpty() && g[1].isEmpty() && g[5].isEmpty() && '°' !in clean) return null
        val a = part(g, 1) ?: return null
        val b = part(g, 7) ?: return null
        val swap = a.second == 'E' || a.second == 'W' || b.second == 'N' || b.second == 'S'
        if (swap && (a.second == 'N' || a.second == 'S' || b.second == 'E' || b.second == 'W')) return null
        return if (swap) check(b.first, a.first) else check(a.first, b.first)
    }

    private fun part(g: List<String>, i: Int): Pair<Double, Char?>? {
        val side = (g[i] + g[i + 4]).let { if (it.length > 1) return null else it.firstOrNull() }
        val d = g[i + 1].toDouble()
        val m = g[i + 2].ifEmpty { "0" }.toDouble()
        val s = g[i + 3].ifEmpty { "0" }.toDouble()
        if (m >= 60 || s >= 60) return null
        val v = (abs(d) + m / 60 + s / 3600) * if (g[i + 1].startsWith("-")) -1 else 1
        return (if (side == 'S' || side == 'W') -abs(v) else v) to side
    }

    private fun check(lat: Double, lon: Double) = if (abs(lat) <= 90 && abs(lon) <= 180) doubleArrayOf(lat, lon) else null

    /** "6.02452, 80.21942": five digits are about a meter. */
    fun text(lat: Double, lon: Double, digits: Int = 5) = "%.${digits}f, %.${digits}f".format(Locale.US, lat, lon)
}
