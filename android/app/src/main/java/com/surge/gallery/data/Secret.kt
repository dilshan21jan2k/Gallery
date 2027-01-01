package com.surge.gallery.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * What Gallery remembers about Private: where its albums stand, and its PIN. It is encrypted together with the photos, so
 * not even the names of the albums can be read from outside.
 */
@Serializable
data class Secret(
    /** Only the parts about albums are used: their order, groups, covers and sorting. */
    val shelf: Prefs = Prefs(),
    /** Without one the phone's own lock opens Private. */
    val pin: Pin? = null,
    /** The fingerprint or face opens it as well, not only the PIN. */
    val finger: Boolean = true,
    /** A forgotten PIN can be replaced with the phone's own lock. */
    val rescue: Boolean = true,
    /** Wrong tries in a row, and until when the next one has to wait. */
    val wrong: Int = 0,
    val until: Long = 0,
) {
    /** After five wrong tries there is a pause, and it gets longer with every further one. */
    fun missed(now: Long): Secret {
        val n = wrong + 1
        return copy(wrong = n, until = if (n < 5) 0 else now + (30_000L shl (n - 5).coerceAtMost(5)))
    }

    /** How many seconds are left of the pause. A clock that was turned back doesn't make it longer than it can be. */
    fun waits(now: Long): Int = (((until - now + 999) / 1000).coerceAtLeast(0)).let { if (it > 960) 0 else it.toInt() }

    fun text(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
        fun of(text: String): Secret = json.decodeFromString(serializer(), text)
    }
}

/** A PIN, kept in a form that can check it but not show it. */
@Serializable
data class Pin(val length: Int, val salt: String, val hash: String) {
    fun fits(digits: String) = digits.length == length && MessageDigest.isEqual(Base64.getDecoder().decode(hash), stir(digits, Base64.getDecoder().decode(salt)))

    companion object {
        val LENGTH = 4..8

        fun of(digits: String): Pin {
            val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val b = Base64.getEncoder()
            return Pin(digits.length, b.encodeToString(salt), b.encodeToString(stir(digits, salt)))
        }

        // The files are encrypted with a key that never leaves the phone, not with the PIN; this only keeps the PIN itself
        // unreadable, and it has to be quick, as it runs every time Private is opened.
        private fun stir(digits: String, salt: ByteArray): ByteArray =
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(digits.toCharArray(), salt, 10_000, 256)).encoded
    }
}
