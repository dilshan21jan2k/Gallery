package com.surge.gallery.data

import android.content.Context
import kotlin.random.Random

/** When Gallery asks "Is this Ana, too?": at some visits to a person's page, with a few quiet ones in between, and never again about a face where that was closed. */
class Quiz(ctx: Context) {
    private val keep = ctx.getSharedPreferences("quiz", Context.MODE_PRIVATE)
    private val shut: Set<String> get() = keep.getStringSet("shut", null).orEmpty()

    /** Called once per visit. */
    fun due(): Boolean {
        val left = keep.getInt("left", -1).let { if (it < 0) Random.nextInt(1, 4) else it }
        if (left > 0) keep.edit().putInt("left", left - 1).apply()
        return left == 0
    }

    /** It was asked: the next visits are quiet. */
    fun rest() = keep.edit().putInt("left", Random.nextInt(3, 8)).apply()

    fun closed(id: Long, who: Long) = "$id $who" in shut
    fun close(id: Long, who: Long) = keep.edit().putStringSet("shut", (shut + "$id $who").toList().takeLast(400).toSet()).apply()
}
