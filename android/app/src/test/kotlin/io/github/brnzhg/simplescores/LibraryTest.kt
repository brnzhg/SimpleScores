package io.github.brnzhg.simplescores

import io.github.brnzhg.simplescores.data.*
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LibraryTest {
    @get:Rule val temp = TemporaryFolder()
    private var clock = 1000L
    private fun open() = Library(LibraryStore(temp.root), { f -> if (f.readText().startsWith("%PDF")) 12 else error("not a PDF") }, now = { clock++ })
        .also { runBlocking { it.load() } }
    private suspend fun Library.add(name: String, body: String = "%PDF $name") = import(name, body.byteInputStream())
    private fun pdfs() = File(temp.root, "pdfs").listFiles().orEmpty().size

    @Test fun `pieces survive a restart`() = runBlocking {
        val library = open()
        val piece = library.add("Partita.pdf").piece
        library.update(piece.id) { it.copy(composer = "Bach", tags = listOf("solo"), pages = PageRange(1, 4)) }
        val again = open().state.value.active.single()
        assertEquals("Partita", again.title)
        assertEquals("Bach", again.composer)
        assertEquals(PageRange(1, 4), again.range)
        assertEquals("%PDF Partita.pdf", open().pdfFile(again).readText())
    }

    @Test fun `the same PDF is imported once`() = runBlocking {
        val library = open()
        val first = library.add("a.pdf", "%PDF x")
        val second = library.add("b.pdf", "%PDF x")
        assertTrue(first.isNew); assertFalse(second.isNew)
        assertEquals(first.piece, second.piece)
        assertEquals(1, pdfs())
    }

    @Test fun `a file that isn't a PDF leaves nothing behind`() = runBlocking {
        val library = open()
        assertTrue(runCatching { library.add("a.pdf", "hello") }.isFailure)
        assertEquals(0, pdfs())
        assertTrue(library.state.value.all.isEmpty())
    }

    @Test fun `trash can be restored, and purging keeps a PDF another piece uses`() = runBlocking {
        val library = open()
        val a = library.add("a.pdf").piece
        val b = library.addFromSamePdf(a)
        library.trash(a.id)
        assertEquals(listOf(b.id), library.state.value.active.map { it.id })
        library.restore(a.id)
        assertEquals(2, library.state.value.active.size)
        library.purge(a.id)
        assertEquals(1, pdfs())
        library.purge(b.id)
        assertEquals(0, pdfs())
        assertTrue(open().state.value.all.isEmpty())
        assertEquals("purged records are kept for sync", 2, LibraryStore(temp.root).loadPieces().items.size)
    }

    @Test fun `markings round trip`() = runBlocking {
        val library = open()
        val piece = library.add("a.pdf").piece
        val stroke = InkStroke("s", InkTool.Highlighter, "#ffeb3b", 0.02f, listOf(0.12345f, 0.5f, 0.75f, 0f, 0.2f, 0.5f, 1f, 16f))
        val set = library.newMarkingSet(piece.id, "Lesson").copy(pages = mapOf(3 to listOf(stroke)))
        library.saveMarkings(set)
        val read = open().markings(piece.id).single()
        assertEquals(set.pages, read.pages)
        assertEquals("Lesson", read.name)
    }

    @Test fun `damaged and newer files are reported, not overwritten`() = runBlocking {
        val library = open()
        val a = library.add("a.pdf").piece
        val b = library.add("b.pdf").piece
        val fileA = File(temp.root, "pieces/${a.id}/piece.json").apply { writeText("{oops") }
        File(temp.root, "pieces/${b.id}/piece.json").apply { writeText(readText().replace("\"format\":1", "\"format\":99")) }
        val state = open().state.value
        assertEquals(2, state.unreadableFiles)
        assertTrue(state.all.isEmpty())
        assertEquals("{oops", fileA.readText())
    }
}
