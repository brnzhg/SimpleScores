package io.github.brnzhg.simplescores.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import io.github.brnzhg.simplescores.reader.Box
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** An open PDF. Android's renderer handles one page at a time, so everything runs on one queue. */
class PdfDocument private constructor(private val renderer: PdfRenderer) {
    private val queue = Dispatchers.IO.limitedParallelism(1)

    /** The whole page and the part with music on it, both in page units. */
    data class PageBoxes(val full: Box, val content: Box)

    suspend fun measure(page: Int): PageBoxes = withContext(queue) {
        renderer.openPage(page).use {
            val full = it.fullBox()
            val w = MEASURE_WIDTH
            val h = (w * full.height).toInt().coerceAtLeast(1)
            val bitmap = it.draw(full, w, h)
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            bitmap.recycle()
            PageBoxes(full, detectContent(pixels, w, h))
        }
    }

    /** Draws the [crop] part of a page to fill a bitmap; with no crop, the height follows the page. */
    suspend fun render(page: Int, width: Int, height: Int? = null, crop: Box? = null): Bitmap = withContext(queue) {
        renderer.openPage(page).use {
            val box = crop ?: it.fullBox()
            it.draw(box, width, height ?: (width * box.height / box.width).toInt().coerceAtLeast(1))
        }
    }

    fun close() {
        CoroutineScope(queue).launch { renderer.close() }
    }

    private fun PdfRenderer.Page.fullBox() = Box(0f, 0f, 1f, height.toFloat() / width)

    private fun PdfRenderer.Page.draw(box: Box, w: Int, h: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        val matrix = Matrix().apply {
            setTranslate(-box.left * width, -box.top * width)
            postScale(w / (box.width * width), h / (box.height * width))
        }
        render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        return bitmap
    }

    companion object {
        private const val MEASURE_WIDTH = 300

        /** Throws if the file is damaged, isn't a PDF or needs a password. */
        suspend fun open(file: File): PdfDocument = withContext(Dispatchers.IO) { PdfDocument(renderer(file)) }

        fun countPages(file: File): Int = renderer(file).use { it.pageCount }

        private fun renderer(file: File): PdfRenderer {
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            try {
                return PdfRenderer(descriptor)
            } catch (e: Exception) {
                descriptor.close()
                throw e
            }
        }
    }
}
