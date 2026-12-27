package io.github.brnzhg.simplescores.pdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import io.github.brnzhg.simplescores.data.Library
import io.github.brnzhg.simplescores.data.Piece
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** First-page pictures for the library, kept in the cache folder. */
class Thumbnails(private val dir: File, private val library: Library) {
    private val memory = LruCache<String, Bitmap>(80)
    private val io = Dispatchers.IO.limitedParallelism(3)

    fun cached(piece: Piece): Bitmap? = memory[key(piece)]

    suspend fun load(piece: Piece): Bitmap? = cached(piece) ?: withContext(io) {
        val file = File(dir, "${key(piece)}.png")
        val bitmap = BitmapFactory.decodeFile(file.path) ?: try {
            val document = PdfDocument.open(library.pdfFile(piece))
            try {
                document.render(piece.range.first, WIDTH)
            } finally {
                document.close()
            }.also { b ->
                dir.mkdirs()
                file.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        bitmap?.also { memory.put(key(piece), it) }
    }

    private fun key(piece: Piece) = "${piece.pdf.sha256}-${piece.range.first}"

    private companion object {
        const val WIDTH = 400
    }
}
