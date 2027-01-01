package com.surge.gallery.image

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.print.pdf.PrintedPdfDocument
import com.surge.gallery.Model
import com.surge.gallery.data.Item
import com.surge.gallery.data.Vault
import java.io.FileOutputStream
import java.util.concurrent.Executors

/** Opens Android's own window for printing, with the choice of a printer or a PDF file, the paper, its direction and how many. The paper lies the way the photo does. */
fun print(m: Model, ctx: Context, it: Item) {
    val screen = generateSequence(ctx) { c -> (c as? ContextWrapper)?.baseContext }.firstOrNull { c -> c is Activity }
    val wide = it.aspect > 1f
    try {
        screen!!.getSystemService(PrintManager::class.java)!!.print(
            it.name, Sheet(screen, it, m.vault) { m.say("This photo can’t be printed") },
            PrintAttributes.Builder().setMediaSize(if (wide) PrintAttributes.MediaSize.UNKNOWN_LANDSCAPE else PrintAttributes.MediaSize.UNKNOWN_PORTRAIT).setColorMode(PrintAttributes.COLOR_MODE_COLOR).build()
        )
    } catch (e: Exception) { m.say("This phone can’t print") }
}

/** One photo on one page: all of it, in the middle and as large as the paper allows. */
class Sheet(private val ctx: Context, private val item: Item, private val vault: Vault, private val failed: () -> Unit) : PrintDocumentAdapter() {
    private val main = Handler(Looper.getMainLooper())
    private val work = Executors.newSingleThreadExecutor()
    private var paper: PrintAttributes? = null
    /** Kept until the window is closed: it asks again after every change of the paper. */
    private var photo: Bitmap? = null

    override fun onLayout(old: PrintAttributes?, now: PrintAttributes, stop: CancellationSignal?, tell: LayoutResultCallback, more: Bundle?) {
        if (stop?.isCanceled == true) return tell.onLayoutCancelled()
        paper = now
        tell.onLayoutFinished(PrintDocumentInfo.Builder(item.name).setContentType(PrintDocumentInfo.CONTENT_TYPE_PHOTO).setPageCount(1).build(), now != old)
    }

    override fun onWrite(pages: Array<out PageRange>, to: ParcelFileDescriptor, stop: CancellationSignal?, tell: WriteResultCallback) {
        val paper = paper ?: return tell.onWriteFailed(null)
        work.execute {
            val well = runCatching { if (stop?.isCanceled != true) FileOutputStream(to.fileDescriptor).use { write(paper, it) } }.isSuccess
            main.post { if (stop?.isCanceled == true) tell.onWriteCancelled() else if (well) tell.onWriteFinished(arrayOf(PageRange.ALL_PAGES)) else { tell.onWriteFailed(null); failed() } }
        }
    }

    override fun onFinish() { work.execute { photo?.recycle(); photo = null }; work.shutdown() }

    internal fun write(paper: PrintAttributes, out: java.io.OutputStream) {
        val doc = PrintedPdfDocument(ctx, paper)
        try {
            val page = doc.startPage(1)
            // this one leaves out the edges that the printer can't reach, and the canvas begins at its corner
            val room = page.info.contentRect.run { RectF(0f, 0f, width().toFloat(), height().toFloat()) }
            val b = photo ?: load().also { photo = it }
            val k = minOf(room.width() / b.width, room.height() / b.height)
            val w = b.width * k
            val h = b.height * k
            val x = room.centerX() - w / 2
            val y = room.centerY() - h / 2
            page.canvas.drawBitmap(b, null, RectF(x, y, x + w, y + h), Paint(Paint.FILTER_BITMAP_FLAG))
            doc.finishPage(page)
            doc.writeTo(out)
        } finally { doc.close() }
    }

    /** Sharp enough for a whole page, upright, without extra brightness and in the colors that printers know. */
    private fun load(): Bitmap {
        val b = read(item, vault, true) { w, h -> LONG / maxOf(w, h).toFloat() }
        val back = backing(b)
        val out = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888, false, ColorSpace.get(ColorSpace.Named.SRGB))
        Canvas(out).apply { drawColor(if (back != 0) back else Color.WHITE); drawBitmap(b, 0f, 0f, null) }
        b.recycle()
        return out
    }

    companion object {
        /** The long side in pixels: A4 with 300 of them to an inch. */
        const val LONG = 3508
    }
}
