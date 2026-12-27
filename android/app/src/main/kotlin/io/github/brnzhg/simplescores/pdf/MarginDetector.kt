package io.github.brnzhg.simplescores.pdf

import io.github.brnzhg.simplescores.reader.Box

/**
 * Finds the part of a page that has music on it, in page units (fractions of the page's width).
 *
 * [pixels] is an ARGB rendering of the page; a small one is enough. A row or column counts only if
 * several pixels in it are dark, so specks in a scan don't keep a margin from being cropped.
 */
fun detectContent(pixels: IntArray, width: Int, height: Int): Box {
    val full = Box(0f, 0f, 1f, height.toFloat() / width)
    val rows = IntArray(height)
    val columns = IntArray(width)
    for (y in 0 until height) for (x in 0 until width) {
        val c = pixels[y * width + x]
        val brightness = ((c shr 16 and 0xff) * 3 + (c shr 8 and 0xff) * 6 + (c and 0xff)) / 10
        if (brightness < DARK) {
            rows[y]++
            columns[x]++
        }
    }
    val top = rows.indexOfFirst { it >= MIN_DARK }
    val left = columns.indexOfFirst { it >= MIN_DARK }
    if (top < 0 || left < 0) return full
    val bottom = rows.indexOfLast { it >= MIN_DARK } + 1
    val right = columns.indexOfLast { it >= MIN_DARK } + 1
    val scale = 1f / width
    val box = Box(
        maxOf(0f, left * scale - PADDING),
        maxOf(0f, top * scale - PADDING),
        minOf(full.right, right * scale + PADDING),
        minOf(full.bottom, bottom * scale + PADDING),
    )
    // A nearly blank page would be blown up to a few huge notes.
    return if (box.width < MIN_SIZE || box.height < MIN_SIZE) full else box
}

private const val DARK = 170
private const val MIN_DARK = 3
private const val PADDING = 0.015f
private const val MIN_SIZE = 0.4f
