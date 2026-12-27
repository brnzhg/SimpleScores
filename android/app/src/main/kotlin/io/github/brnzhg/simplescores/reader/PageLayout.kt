package io.github.brnzhg.simplescores.reader

data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    fun contains(x: Float, y: Float) = x >= left && x < right && y >= top && y < bottom
}

/**
 * A page on screen. [dest] is where the visible part of the page, [crop], lands in view pixels;
 * only the part inside [clip] is shown. [crop] is in page units (fractions of the page's width).
 */
data class Slot(val page: Int, val crop: Box, val dest: Box, val clip: Box) {
    /** Pixels per page width. */
    val scale get() = dest.width / crop.width
    fun pageX(viewX: Float) = (viewX - dest.left) / scale + crop.left
    fun pageY(viewY: Float) = (viewY - dest.top) / scale + crop.top
    fun viewX(pageX: Float) = (pageX - crop.left) * scale + dest.left
    fun viewY(pageY: Float) = (pageY - crop.top) * scale + dest.top
}

fun layoutPages(
    width: Float,
    height: Float,
    position: ReaderPosition,
    paging: Paging,
    cropOf: (page: Int) -> Box,
): List<Slot> {
    if (width <= 0 || height <= 0) return emptyList()
    val screen = Box(0f, 0f, width, height)
    val next = position.page + 1
    val hasNext = next <= paging.range.last
    fun slot(page: Int, area: Box, clip: Box, align: Float) = cropOf(page).let { Slot(page, it, fit(it, area, align), clip) }

    return when {
        paging.twoPages && hasNext -> {
            // The pages meet in the middle, like an open book.
            val left = Box(0f, 0f, width / 2, height)
            val right = Box(width / 2, 0f, width, height)
            listOf(slot(position.page, left, left, 1f), slot(next, right, right, 0f))
        }
        position.half && hasNext -> listOf(
            slot(next, screen, Box(0f, 0f, width, height / 2), 0.5f),
            slot(position.page, screen, Box(0f, height / 2, width, height), 0.5f),
        )
        else -> listOf(slot(position.page, screen, screen, 0.5f))
    }
}

/** The largest placement of [content] in [area], keeping its shape. [align]: 0 is left, 1 is right. */
private fun fit(content: Box, area: Box, align: Float): Box {
    val scale = minOf(area.width / content.width, area.height / content.height)
    val w = content.width * scale
    val h = content.height * scale
    val left = area.left + (area.width - w) * align
    val top = area.top + (area.height - h) / 2
    return Box(left, top, left + w, top + h)
}
