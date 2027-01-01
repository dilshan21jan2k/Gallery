package com.surge.gallery

import android.os.SystemClock
import kotlinx.coroutines.delay

/** Knows whether somebody moves something on the screen right now. Work that can wait does so meanwhile, and a movement never has to share the phone with it. */
object Hands {
    @Volatile private var down = false
    @Volatile private var last = -10_000L

    /** A finger is on the glass, or has just left it. */
    fun touch(on: Boolean) { down = on; stir() }
    /** Something still glides on by itself. */
    fun stir() { last = SystemClock.uptimeMillis() }

    /** A finger is on the glass right now. */
    val held get() = down && SystemClock.uptimeMillis() - last < 5_000

    // a finger that rests somewhere for long doesn't hold everything up
    val busy get() = (SystemClock.uptimeMillis() - last).let { it in 0..900 || down && it in 0..5_000 }

    /** Comes back in a quiet moment; after [most] milliseconds in any case, or things would never get done while somebody looks at photos for an hour. */
    suspend fun rest(most: Long = 15_000) {
        // counted, and not looked up on the clock: it ends even where the clock stands still, as in the tests
        var left = most / 80
        while (busy && left-- > 0) delay(80)
    }
}
