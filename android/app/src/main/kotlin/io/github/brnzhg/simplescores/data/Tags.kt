package io.github.brnzhg.simplescores.data

/** Something the tag box offers: a tag from the library, or a new one. */
data class TagOption(val tag: String, val isNew: Boolean)

/** Every tag in use, the most used first. Spellings that differ only in case count as one. */
fun tagsByUse(pieces: List<Piece>): List<String> =
    pieces.flatMap { it.tags }.groupBy { it.lowercase() }.entries
        .sortedWith(compareByDescending<Map.Entry<String, List<String>>> { it.value.size }.thenBy { it.key })
        .map { (_, uses) -> uses.groupingBy { it }.eachCount().maxBy { it.value }.key }

/** What to suggest when tagging a piece: pinned tags, then the rest by use. */
fun LibraryState.suggestedTags(): List<String> = (pinned + tagsByUse(active)).distinctBy { it.lowercase() }

/**
 * What to offer once [text] is typed. Enter takes the first, so tags that start with the text come
 * before making a new one, and tags that merely contain it come after.
 */
fun tagOptions(text: String, known: List<String>, chosen: List<String>, allowNew: Boolean = true): List<TagOption> {
    val typed = tidyTag(text)
    val free = known.filter { !chosen.has(it) }
    if (typed.isEmpty()) return free.map { TagOption(it, false) }
    val (starting, others) = free.partition { it.startsWith(typed, ignoreCase = true) }
    val exact = starting.filter { it.equals(typed, ignoreCase = true) }
    return buildList {
        (exact + (starting - exact.toSet())).mapTo(this) { TagOption(it, false) }
        if (allowNew && exact.isEmpty() && !chosen.has(typed)) add(TagOption(typed, true))
        others.filter { it.contains(typed, ignoreCase = true) }.mapTo(this) { TagOption(it, false) }
    }
}

/** Adds comma-separated tags as typed, but in the spelling the library already uses. */
fun addTags(chosen: List<String>, text: String, known: List<String>): List<String> =
    text.split(',').map(::tidyTag).filter { it.isNotEmpty() }.fold(chosen) { tags, typed ->
        if (tags.has(typed)) tags else tags + (known.firstOrNull { it.equals(typed, ignoreCase = true) } ?: typed)
    }

private fun List<String>.has(tag: String) = any { it.equals(tag, ignoreCase = true) }

private fun tidyTag(text: String) = text.replace(',', ' ').trim().replace(Regex("\\s+"), " ")
