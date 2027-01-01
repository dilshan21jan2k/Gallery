package com.surge.gallery.image

import android.graphics.Bitmap
import android.graphics.Canvas
import com.caverock.androidsvg.SVG
import com.surge.gallery.data.Item
import com.surge.gallery.data.Vault
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPInputStream

/**
 * An SVG file: a drawing made of lines and shapes, which Android can't read by itself. It has no size in pixels, so [w] and [h] are as large as it is worth
 * zooming into, and it is drawn anew for every size that is needed. Nothing is loaded from anywhere else, whatever the file asks for.
 */
class Drawing private constructor(private val svg: SVG, val w: Int, val h: Int) {
    fun draw(w: Int, h: Int): Bitmap = Bitmap.createBitmap(w.coerceAtLeast(1), h.coerceAtLeast(1), Bitmap.Config.ARGB_8888).also { svg.renderToCanvas(Canvas(it)) }

    companion object {
        private const val LONG = 4096
        /** Larger ones would take the phone minutes. */
        private const val MOST = 24 shl 20
        private val ENTITY = Regex("<!ENTITY\\s+[^>]*>")

        fun of(item: Item, vault: Vault) = of(if (item.vault != null) vault.open(item).use { it.readBytes() } else File(item.path).run { check(length() < MOST) { "too large" }; readBytes() })

        fun of(raw: ByteArray): Drawing {
            val zip = raw.size > 2 && raw[0] == 0x1F.toByte() && raw[1] == 0x8B.toByte()
            val b = if (!zip) raw else GZIPInputStream(ByteArrayInputStream(raw)).use { i -> ByteArrayOutputStream().also { o -> val p = ByteArray(1 shl 16); while (o.size() < MOST) { val n = i.read(p); if (n < 0) break; o.write(p, 0, n) } }.toByteArray() }
            check(b.size < MOST) { "too large" }
            // some programs shorten long words like this. One that is made of others can blow up to gigabytes, and no program needs that
            check(b.none { it == 0.toByte() }) { "not a plain drawing" }
            check(ENTITY.findAll(String(b, Charsets.ISO_8859_1)).none { '&' in it.value || '%' in it.value || "SYSTEM" in it.value || "PUBLIC" in it.value }) { "not a plain drawing" }
            val svg = SVG.getFromInputStream(ByteArrayInputStream(b))
            val dw = svg.documentWidth
            val dh = svg.documentHeight
            val box = svg.documentViewBox
            if (box == null) svg.setDocumentViewBox(0f, 0f, if (dw > 0) dw else 512f, if (dh > 0) dh else 512f)
            val a = (if (dw > 0 && dh > 0) dw / dh else if (box != null && box.width() > 0 && box.height() > 0) box.width() / box.height() else 1f).coerceIn(.02f, 50f)
            svg.setDocumentWidth("100%")
            svg.setDocumentHeight("100%")
            return if (a >= 1) Drawing(svg, LONG, (LONG / a).toInt()) else Drawing(svg, (LONG * a).toInt(), LONG)
        }
    }
}
