package io.github.brnzhg.simplescores.reader

import io.github.brnzhg.simplescores.data.InkStroke
import kotlin.math.hypot

typealias PageMarkings = Map<Int, List<InkStroke>>

/** The markings being edited, with undo and redo. Immutable. */
data class MarkingsHistory(
    val pages: PageMarkings = emptyMap(),
    private val undo: List<Edit> = emptyList(),
    private val redo: List<Edit> = emptyList(),
) {
    data class Edit(val page: Int, val before: List<InkStroke>, val after: List<InkStroke>, val gesture: Any?)

    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    fun add(page: Int, stroke: InkStroke): MarkingsHistory = edit(page, pages[page].orEmpty() + stroke, gesture = null)

    /** Removes strokes within [radius] of a point. Removals sharing a [gesture] are undone together. */
    fun erase(page: Int, x: Float, y: Float, radius: Float, gesture: Any): MarkingsHistory {
        val current = pages[page].orEmpty()
        val kept = current.filterNot { it.isNear(x, y, radius) }
        return if (kept.size == current.size) this else edit(page, kept, gesture)
    }

    fun undo(): MarkingsHistory {
        val last = undo.lastOrNull() ?: return this
        return copy(pages = pages.with(last.page, last.before), undo = undo.dropLast(1), redo = redo + last)
    }

    fun redo(): MarkingsHistory {
        val last = redo.lastOrNull() ?: return this
        return copy(pages = pages.with(last.page, last.after), undo = undo + last, redo = redo.dropLast(1))
    }

    private fun edit(page: Int, after: List<InkStroke>, gesture: Any?): MarkingsHistory {
        val last = undo.lastOrNull()
        val merged = if (gesture != null && last?.gesture == gesture && last.page == page) {
            undo.dropLast(1) + last.copy(after = after)
        } else {
            (undo + Edit(page, pages[page].orEmpty(), after, gesture)).takeLast(MAX_UNDO)
        }
        return MarkingsHistory(pages.with(page, after), merged, emptyList())
    }

    private companion object {
        const val MAX_UNDO = 200
    }
}

private fun PageMarkings.with(page: Int, strokes: List<InkStroke>): PageMarkings =
    if (strokes.isEmpty()) this - page else this + (page to strokes)

fun InkStroke.isNear(x: Float, y: Float, radius: Float): Boolean {
    val reach = radius + width / 2
    if (pointCount == 1) return hypot(x(0) - x, y(0) - y) <= reach
    return (1 until pointCount).any { distanceToSegment(x, y, x(it - 1), y(it - 1), x(it), y(it)) <= reach }
}

private fun distanceToSegment(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
    val dx = bx - ax
    val dy = by - ay
    val lengthSquared = dx * dx + dy * dy
    val t = if (lengthSquared == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / lengthSquared).coerceIn(0f, 1f)
    return hypot(px - (ax + t * dx), py - (ay + t * dy))
}
