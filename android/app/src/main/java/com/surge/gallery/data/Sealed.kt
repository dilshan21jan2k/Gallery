package com.surge.gallery.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** The password doesn't open it. A damaged file looks just the same. */
class WrongWord : Exception("Wrong password")

/** Not a backup of Gallery, or one of a newer version. */
class Strange(text: String) : Exception(text)

/**
 * A file that only the password opens: "GALLERYB", the version, how the key is made from the password (rounds and salt), a number
 * that is used only once, and then the content in AES-256-GCM. Nothing of it can be read or changed without the password.
 */
object Sealed {
    private val MAGIC = "GALLERYB".toByteArray()
    private const val HEAD = 8 + 1 + 4 + 16 + 12
    /** Makes trying out passwords slow. */
    const val ROUNDS = 600_000

    /** What the password became. It is kept instead of the password, so that the daily backup can work without asking. */
    class Key(val salt: ByteArray, val rounds: Int, val bytes: ByteArray)

    private fun some(n: Int) = ByteArray(n).also { SecureRandom().nextBytes(it) }

    fun key(word: String, salt: ByteArray = some(16), rounds: Int = ROUNDS): Key {
        // the same letters can be written in several ways
        val s = PBEKeySpec(java.text.Normalizer.normalize(word, java.text.Normalizer.Form.NFC).toCharArray(), salt, rounds, 256)
        try { return Key(salt, rounds, SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(s).encoded) } finally { s.clearPassword() }
    }

    fun close(data: ByteArray, k: Key): ByteArray {
        val head = ByteBuffer.allocate(HEAD).put(MAGIC).put(1).putInt(k.rounds).put(k.salt).put(some(12)).array()
        return head + cipher(Cipher.ENCRYPT_MODE, head, k).doFinal(data)
    }

    /** What is in the file, and the key that opened it. */
    fun open(file: ByteArray, word: String): Pair<ByteArray, Key> {
        if (file.size < HEAD + 16 || !file.copyOf(8).contentEquals(MAGIC)) throw Strange("This isn’t a backup of Gallery")
        if (file[8] != 1.toByte()) throw Strange("This backup was made by a newer version of Gallery")
        val rounds = ByteBuffer.wrap(file, 9, 4).int
        if (rounds !in 1..20_000_000) throw Strange("The backup is damaged")
        val head = file.copyOf(HEAD)
        val k = key(word, file.copyOfRange(13, 29), rounds)
        return try { cipher(Cipher.DECRYPT_MODE, head, k).doFinal(file, HEAD, file.size - HEAD) to k } catch (e: GeneralSecurityException) { throw WrongWord() }
    }

    private fun cipher(mode: Int, head: ByteArray, k: Key) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(k.bytes, "AES"), GCMParameterSpec(128, head, 29, 12))
        updateAAD(head)
    }
}

/** Keeps something so that only this phone can read it. */
interface Chest {
    fun close(b: ByteArray): ByteArray
    fun open(b: ByteArray): ByteArray

    companion object { var make: () -> Chest = { PhoneChest } }
}

/** With a key that never leaves the phone's secure chip. */
private object PhoneChest : Chest {
    private const val NAME = "gallery_backup"
    private fun key(): SecretKey {
        val all = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (all.getKey(NAME, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    override fun close(b: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.ENCRYPT_MODE, key()); iv + doFinal(b) }
    override fun open(b: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12)); doFinal(b, 12, b.size - 12) }
}
