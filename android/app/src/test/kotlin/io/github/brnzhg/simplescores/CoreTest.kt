package io.github.brnzhg.simplescores

import io.github.brnzhg.simplescores.data.*
import io.github.brnzhg.simplescores.pdf.detectContent
import io.github.brnzhg.simplescores.reader.*
import kotlinx.serialization.json.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.brnzhg.simplescores.library.dropIndex
import org.junit.Assert.*
import org.junit.Test

class CoreTest {
    private val range = PageRange(2, 6)
    private fun pages(paging: Paging, turn: Paging.(ReaderPosition) -> ReaderPosition, from: ReaderPosition) =
        generateSequence(from) { p -> paging.turn(p).takeIf { it != p } }.toList()

    @Test fun `single pages stop at both ends of the range`() {
        val p = Paging(range, twoPages = false, halfTurns = false)
        assertEquals(listOf(2, 3, 4, 5, 6), pages(p, Paging::next, ReaderPosition(2)).map { it.page })
        assertEquals(listOf(6, 5, 4, 3, 2), pages(p, Paging::previous, ReaderPosition(6)).map { it.page })
    }

    @Test fun `half turns go back exactly the way they came`() {
        val p = Paging(range, twoPages = false, halfTurns = true)
        val forward = pages(p, Paging::next, ReaderPosition(2))
        assertEquals(9, forward.size)
        assertEquals(ReaderPosition(2, half = true), forward[1])
        assertEquals(ReaderPosition(6), forward.last())
        assertEquals(forward.reversed(), pages(p, Paging::previous, forward.last()))
    }

    @Test fun `two pages show every page`() {
        assertEquals(listOf(2, 4, 6), pages(Paging(range, true, false), Paging::next, ReaderPosition(2)).map { it.page })
        assertEquals(listOf(2, 3, 4, 5), pages(Paging(range, true, true), Paging::next, ReaderPosition(2)).map { it.page })
        val even = Paging(PageRange(0, 3), true, false)
        assertEquals(listOf(0, 2), pages(even, Paging::next, ReaderPosition(0)).map { it.page })
    }

    @Test fun `normalize drops a half turn that no longer applies`() {
        assertEquals(ReaderPosition(6), Paging(range, false, true).normalize(ReaderPosition(9, true)))
        assertEquals(ReaderPosition(3), Paging(range, true, true).normalize(ReaderPosition(3, true)))
        assertEquals(ReaderPosition(3, true), Paging(range, false, true).normalize(ReaderPosition(3, true)))
    }

    private val a4 = Box(0f, 0f, 1f, 1.414f)

    @Test fun `layout keeps page shape and maps coordinates both ways`() {
        val crop = Box(0.1f, 0.2f, 0.9f, 1.2f)
        val slot = layoutPages(1600f, 2400f, ReaderPosition(2), Paging(range, false, false)) { crop }.single()
        assertEquals(crop.width / crop.height, slot.dest.width / slot.dest.height, 1e-4f)
        assertTrue(slot.dest.left >= 0 && slot.dest.right <= 1600.01f && slot.dest.bottom <= 2400.01f)
        assertEquals(0.37f, slot.pageX(slot.viewX(0.37f)), 1e-4f)
        assertEquals(0.81f, slot.pageY(slot.viewY(0.81f)), 1e-4f)
    }

    @Test fun `a half turn shows the next page on top of the current one`() {
        val slots = layoutPages(1600f, 2400f, ReaderPosition(3, true), Paging(range, false, true)) { a4 }
        assertEquals(4, slots.single { it.clip.contains(800f, 100f) }.page)
        assertEquals(3, slots.single { it.clip.contains(800f, 2300f) }.page)
    }

    @Test fun `two pages meet in the middle and a last odd page is alone`() {
        val p = Paging(range, true, false)
        val (l, r) = layoutPages(2400f, 1600f, ReaderPosition(2), p) { a4 }
        assertEquals(l.dest.right, r.dest.left, 0.01f)
        assertEquals(listOf(6), layoutPages(2400f, 1600f, ReaderPosition(6), p) { a4 }.map { it.page })
    }

    private fun stroke(id: String, vararg xy: Float) =
        InkStroke(id, InkTool.Pen, "#d32f2f", 0.004f, xy.toList().chunked(2).flatMapIndexed { i, (x, y) -> listOf(x, y, 0.5f, i * 8f) })

    @Test fun `undo and redo`() {
        val a = stroke("a", 0.1f, 0.1f, 0.2f, 0.1f)
        val b = stroke("b", 0.1f, 0.5f, 0.2f, 0.5f)
        val drawn = MarkingsHistory().add(3, a).add(3, b)
        assertEquals(listOf(a), drawn.undo().pages[3])
        assertEquals(drawn.pages, drawn.undo().undo().redo().redo().pages)
        assertFalse(drawn.undo().add(3, b).canRedo)
        assertTrue(drawn.undo().undo().pages.isEmpty())
    }

    @Test fun `erasing hits a line between its points, and one gesture is one undo`() {
        val a = stroke("a", 0.1f, 0.1f, 0.9f, 0.1f)
        val b = stroke("b", 0.1f, 0.5f, 0.9f, 0.5f)
        val drawn = MarkingsHistory().add(0, a).add(0, b)
        assertSame(drawn, drawn.erase(0, 0.5f, 0.3f, 0.01f, "g"))
        val erased = drawn.erase(0, 0.5f, 0.105f, 0.01f, "g").erase(0, 0.5f, 0.5f, 0.01f, "g")
        assertTrue(erased.pages.isEmpty())
        assertEquals(drawn.pages, erased.undo().pages)
    }

    @Test fun `margins are found despite specks`() {
        val w = 100; val h = 140
        val px = IntArray(w * h) { -1 }
        for (y in 20 until 120) for (x in 10 until 90) if (y % 5 == 0) px[y * w + x] = 0xff000000.toInt()
        px[2 * w + 1] = 0xff000000.toInt()
        val box = detectContent(px, w, h)
        assertEquals(0.085f, box.left, 1e-4f)
        assertEquals(0.915f, box.right, 1e-4f)
        assertEquals(0.185f, box.top, 1e-4f)
        assertEquals(Box(0f, 0f, 1f, 1.4f), detectContent(IntArray(w * h) { -1 }, w, h))
    }

    @Test fun `titles are tidied`() {
        assertEquals("Bach Partita No.2", Library.titleFromFileName("Bach_Partita__No.2.PDF"))
        assertEquals("Untitled", Library.titleFromFileName(".pdf"))
    }

    @Test fun `typed tags are tidied, and take the spelling already in use`() {
        assertEquals(listOf("Bach", "solo violin"), addTags(emptyList(), " Bach, solo   violin,, bach ", emptyList()))
        assertEquals(listOf("duo", "Bach"), addTags(listOf("duo"), "bach, DUO", listOf("Bach")))
    }

    @Test fun `the first tag offered is the one Enter should add`() {
        val known = listOf("violoncello", "solo violin", "solo", "Recital")
        fun offers(text: String, chosen: List<String> = emptyList()) = tagOptions(text, known, chosen).map { if (it.isNew) "+${it.tag}" else it.tag }
        assertEquals(known, offers(" "))
        assertEquals(listOf("solo violin", "solo", "+sol"), offers("sol"))
        assertEquals(listOf("solo", "solo violin"), offers("Solo"))
        assertEquals(listOf("+cello", "violoncello"), offers("cello"))
        assertEquals(listOf("solo violin"), offers("solo", listOf("solo")))
        assertEquals(listOf("+duo"), offers("duo"))
    }

    @Test fun `tags are listed by use, ignoring case`() {
        fun piece(vararg tags: String) = Piece(id = "p", title = "", pdf = PdfRef("", 1), tags = tags.toList(), createdAt = 0, updatedAt = 0)
        assertEquals(listOf("solo", "bach", "Duo"), tagsByUse(listOf(piece("Solo", "bach"), piece("solo", "Duo"), piece("solo"))))
    }

    @Test fun `pinned tags come first, in their own order`() {
        fun piece(vararg tags: String) = Piece(id = "p", title = "", pdf = PdfRef("", 1), tags = tags.toList(), createdAt = 0, updatedAt = 0)
        val state = LibraryState(all = listOf(piece("solo", "Quartet"), piece("solo", "duo")), pinned = listOf("quartet", "unused", "duo"))
        assertEquals(listOf("Quartet", "duo"), state.pinnedInUse)
        assertEquals(listOf("quartet", "unused", "duo", "solo"), state.suggestedTags())
        assertEquals(emptyList<TagOption>(), tagOptions("new", listOf("solo"), emptyList(), allowNew = false))
    }

    @Test fun `a dragged tag moves once past the middle of another`() {
        val places = mapOf("a" to Rect(0f, 0f, 50f, 40f), "b" to Rect(60f, 0f, 160f, 40f), "c" to Rect(0f, 50f, 50f, 90f))
        fun drop(tag: String, x: Float, y: Float) = dropIndex(listOf("a", "b", "c"), places, tag, Offset(x, y))
        assertNull(drop("a", 100f, 20f))
        assertEquals(1, drop("a", 120f, 20f))
        assertNull(drop("b", 40f, 20f))
        assertEquals(0, drop("b", 20f, 20f))
        assertEquals(2, drop("a", 10f, 70f))
        assertNull(drop("a", 300f, 300f))
    }

    private fun mark(page: Int, title: String, sub: Boolean = false) = Bookmark("$page$title", page, title, sub)

    @Test fun `bookmarks sort by page and find the current section`() {
        val marks = listOf(mark(8, "Gigue"), mark(2, "Allemande"), mark(5, "Courante a"), mark(5, "Courante b")).inOrder()
        assertEquals(listOf("Allemande", "Courante a", "Courante b", "Gigue"), marks.map { it.title })
        assertNull(marks.current(1))
        assertEquals("Allemande", marks.current(4)?.title)
        assertEquals("Courante b", marks.current(5)?.title)
    }

    @Test fun `numbered bookmarks suggest the next name`() {
        val marks = listOf(mark(1, "Exercise 9"), mark(3, "Coda"))
        assertEquals("Exercise 10", marks.suggestTitle(2))
        assertEquals("", marks.suggestTitle(3))
        assertEquals("", marks.suggestTitle(0))
        assertEquals("", (listOf(mark(1, "No. 1"), mark(5, "No. 2"))).suggestTitle(2))
    }

    @Test fun `filtering keeps the heading above a match`() {
        val marks = listOf(mark(1, "C"), mark(1, "Major", true), mark(2, "Minor", true), mark(3, "G"), mark(3, "Major", true))
        assertEquals(listOf("C", "Minor"), marks.matching("minor").map { it.title })
        assertEquals(listOf("G", "Major"), marks.matching("g major").map { it.title })
        assertEquals(marks, marks.matching(" "))
    }

    /** The web app is tested against the same files. */
    @Test fun `reads and writes the shared examples unchanged`() {
        fun <T> check(name: String, type: kotlinx.serialization.KSerializer<T>) {
            val text = java.io.File("../../docs/examples/$name").readText()
            val written = FormatJson.encodeToString(type, FormatJson.decodeFromString(type, text))
            assertEquals(numbers(FormatJson.parseToJsonElement(text)), numbers(FormatJson.parseToJsonElement(written)))
        }
        check("piece.json", Piece.serializer())
        check("markings.json", MarkingSet.serializer())
        check("tags.json", PinnedTags.serializer())
    }

    /** So that 8 and 8.0 compare equal, as they do in JSON. */
    private fun numbers(e: JsonElement): Any? = when (e) {
        is JsonObject -> e.mapValues { numbers(it.value) }
        is JsonArray -> e.map(::numbers)
        is JsonPrimitive -> if (e.isString) e.content else e.content.toDoubleOrNull() ?: e.content
    }
}
