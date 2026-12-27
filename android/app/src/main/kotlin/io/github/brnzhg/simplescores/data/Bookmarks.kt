package io.github.brnzhg.simplescores.data

/** Bookmarks in reading order. Several on one page keep the order they were added in. */
fun List<Bookmark>.inOrder(): List<Bookmark> = sortedBy { it.page }

/** The section [page] belongs to: the last bookmark on or before it. Expects reading order. */
fun List<Bookmark>.current(page: Int): Bookmark? = lastOrNull { it.page <= page }

/** Guesses the next name in a numbered run, so "Exercise 4" is followed by "Exercise 5". */
fun List<Bookmark>.suggestTitle(page: Int): String {
    val previous = current(page)?.title ?: return ""
    val number = Regex("\\d{1,6}$").find(previous)?.value ?: return ""
    val next = previous.dropLast(number.length) + (number.toInt() + 1)
    return if (any { it.title.equals(next, ignoreCase = true) }) "" else next
}

/** Keeps matches, along with the heading above each so that "minor" still shows which key it's in. */
fun List<Bookmark>.matching(query: String): List<Bookmark> {
    val words = query.trim().lowercase().split(' ').filter { it.isNotEmpty() }
    if (words.isEmpty()) return this
    val kept = mutableListOf<Bookmark>()
    var heading: Bookmark? = null
    for (bookmark in this) {
        if (!bookmark.sub) heading = bookmark
        val above = heading.takeIf { bookmark.sub }
        val text = "${above?.title.orEmpty()} ${bookmark.title}".lowercase()
        if (words.all { it in text }) {
            if (above != null && above !in kept) kept += above
            kept += bookmark
        }
    }
    return kept
}
