package com.surge.gallery.ui

import android.text.format.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Dates the way the phone's language writes them. */
object Dates {
    private val cache = HashMap<String, DateTimeFormatter>()
    private fun f(skeleton: String): DateTimeFormatter =
        cache.getOrPut(skeleton + Locale.getDefault()) { DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(Locale.getDefault(), skeleton)) }

    private fun date(day: Int) = LocalDate.of(day / 10000, (day / 100 % 100).coerceIn(1, 12), (day % 100).coerceIn(1, 28)).let { d ->
        if (day % 100 > 28) d.plusDays((day % 100 - 28).toLong()) else d
    }

    fun day(day: Int): String {
        val d = date(day)
        val now = LocalDate.now()
        return when {
            d == now -> "Today"
            d == now.minusDays(1) -> "Yesterday"
            d.year == now.year -> d.format(f("EEEdMMM"))
            else -> d.format(f("EEEdMMMyyyy"))
        }
    }

    /** "Today", or the name of the day. */
    fun name(day: Int): String {
        val d = date(day)
        val now = LocalDate.now()
        return if (d == now) "Today" else if (d == now.minusDays(1)) "Yesterday" else d.format(f("EEEE"))
    }

    /** "December 28, 2026" */
    fun full(day: Int): String = date(day).format(f("dMMMMyyyy"))
    /** Always with the year. */
    fun long(d: LocalDate): String = d.format(f("dMMMyyyy"))

    fun birthday(b: com.surge.gallery.data.Birthday): String = java.time.MonthDay.of(b.month, b.day).atYear(b.year ?: 2024).format(f(if (b.year != null) "dMMMMyyyy" else "dMMMM"))

    /** From yyyymm. */
    fun month(m: Int): String = date(m * 100 + 1).format(f("MMMMyyyy"))
    fun head(key: Int, by: Int) = when (by) { Level.DAY -> day(key); Level.MONTH -> month(key); else -> key.toString() }
    fun time(ctx: android.content.Context, ms: Long): String = DateFormat.getTimeFormat(ctx).format(java.util.Date(ms))
    /** Everything someone may type to find this day. */
    fun words(day: Int): String = date(day).run { format(DateTimeFormatter.ofPattern("EEEE d MMMM MMM yyyy", Locale.getDefault())) }

    fun daysLeft(ms: Long): Int = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.now(), Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()).toInt().coerceAtLeast(0)
    fun length(ms: Long): String {
        val s = (ms + 500) / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }
}
