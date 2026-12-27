package io.github.brnzhg.simplescores.reader

import io.github.brnzhg.simplescores.data.PageRange

/** With [half] set, the top half of the screen already shows the next page. */
data class ReaderPosition(val page: Int, val half: Boolean = false)

/**
 * What a page turn does.
 *
 * With [halfTurns], a turn advances half a screen: in single-page view the top half changes first,
 * and with [twoPages] the view moves along by one page instead of two.
 */
data class Paging(val range: PageRange, val twoPages: Boolean, val halfTurns: Boolean) {

    fun next(p: ReaderPosition): ReaderPosition = when {
        twoPages -> if (p.page + 1 >= range.last) p else ReaderPosition(minOf(p.page + step, range.last))
        p.page >= range.last -> p
        halfTurns && !p.half -> p.copy(half = true)
        else -> ReaderPosition(p.page + 1)
    }

    fun previous(p: ReaderPosition): ReaderPosition = when {
        twoPages -> ReaderPosition(maxOf(p.page - step, range.first))
        p.half -> p.copy(half = false)
        p.page <= range.first -> p
        halfTurns -> ReaderPosition(p.page - 1, half = true)
        else -> ReaderPosition(p.page - 1)
    }

    /** The nearest position that is valid here, for when the range, rotation or settings change. */
    fun normalize(p: ReaderPosition): ReaderPosition {
        val page = p.page.coerceIn(range.first, range.last)
        return ReaderPosition(page, p.half && halfTurns && !twoPages && page < range.last)
    }

    private val step get() = if (halfTurns) 1 else 2
}
