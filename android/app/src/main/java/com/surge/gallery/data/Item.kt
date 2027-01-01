package com.surge.gallery.data

import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.runtime.Immutable

/** One photo or video. Private ones have a negative id and [vault] set to their encrypted file. */
@Immutable
data class Item(
    val id: Long,
    val path: String,
    val dir: String,
    /** When it was taken, in milliseconds; the file's own date when the photo doesn't say. */
    val date: Long,
    val modified: Long,
    val size: Long,
    /** Size as shown, after rotation. */
    val w: Int,
    val h: Int,
    val dur: Long,
    val mime: String,
    val video: Boolean,
    val fav: Boolean,
    val rot: Int = 0,
    val expires: Long = 0,
    val vault: String? = null,
    /** Local day as yyyymmdd. */
    val day: Int = 0,
) {
    val name: String get() = path.substringAfterLast('/')
    val gif: Boolean get() = mime == "image/gif"
    /** A drawing made of lines and shapes instead of pixels. */
    val svg: Boolean get() = mime == "image/svg+xml"
    /** A kind of file that can be see-through. Most of them aren't: every screenshot is a PNG, too. */
    val glass: Boolean get() = mime in GLASS
    val raw: Boolean get() = "dng" in mime || "raw" in mime
    val motion: Boolean get() = !video && isMotionName(name)
    val aspect: Float get() = if (w > 0 && h > 0) w / h.toFloat() else 1f
    val uri: Uri
        get() = ContentUris.withAppendedId(
            if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id
        )
}

private val GLASS = setOf("image/png", "image/webp", "image/gif", "image/svg+xml", "image/avif", "image/x-icon", "image/vnd.microsoft.icon", "image/apng")

/** Pixel writes "PXL_….MP.jpg", older Pixels "MVIMG_…". */
fun isMotionName(name: String) =
    name.contains(".MP.") || name.contains(".MP~") || name.startsWith("MVIMG_") || name.contains("_MP.")

private val nice = mapOf("Download" to "Downloads", "0" to "Internal storage", "DCIM" to "DCIM")

fun albumName(dir: String): String = dir.substringAfterLast('/').let { nice[it] ?: it }
