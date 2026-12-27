package io.github.brnzhg.simplescores

import io.github.brnzhg.simplescores.data.*
import io.github.brnzhg.simplescores.sync.Remote
import io.github.brnzhg.simplescores.sync.SyncEngine
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FakeDrive : Remote {
    class Stored(val id: String, val path: String, var bytes: ByteArray, var trashed: Boolean = false)
    val files = mutableListOf<Stored>()
    var writes = 0
    /** Fails once this many more writes have been made. */
    var failAfter = Int.MAX_VALUE
    var beforeUpdate: () -> Unit = {}

    private fun write() { if (failAfter-- <= 0) throw IOException("connection lost"); writes++ }
    private fun live(id: String) = files.first { it.id == id }
    fun paths() = files.filterNot { it.trashed }.map { it.path }
    fun put(path: String, bytes: ByteArray) { files += Stored("f${files.size}", path, bytes) }

    override suspend fun list() = synchronized(files) { files.filterNot { it.trashed }.map { Remote.Entry(it.id, it.path, SyncEngine.md5(it.bytes)) } }
    override suspend fun md5(id: String): String { beforeUpdate(); return SyncEngine.md5(live(id).bytes) }
    override suspend fun <T> download(id: String, read: (InputStream) -> T): T = read(live(id).bytes.inputStream())
    override suspend fun create(path: String, name: String, content: Remote.Content) = synchronized(files) {
        write()
        put(path, when (content) { is Remote.Content.Bytes -> content.bytes; is Remote.Content.Pdf -> content.file.readBytes() })
    }
    override suspend fun update(id: String, bytes: ByteArray) = synchronized(files) { write(); live(id).bytes = bytes }
    override suspend fun trash(id: String) = synchronized(files) { write(); live(id).trashed = true }
}

class SyncTest {
    @get:Rule val temp = TemporaryFolder()
    private val drive = FakeDrive()
    private var clock = 1000L

    inner class Tablet(val name: String) {
        val dir = temp.newFolder(name)
        val library = Library(LibraryStore(File(dir, "library")), { 12 }, now = { clock++ }).also { runBlocking { it.load() } }
        suspend fun sync() = SyncEngine(library, drive, File(dir, "sync/base.json"), name).run()
        suspend fun add(title: String) = library.import("$title.pdf", "%PDF $title".byteInputStream()).piece
        suspend fun draw(set: MarkingSet, id: String) = library.saveMarkings(set.copy(pages = set.pages + (0 to set.pages[0].orEmpty() + stroke(id))))
        suspend fun sets(piece: Piece) = library.markings(piece.id)
        fun titles() = library.state.value.active.map { it.title }
        fun hasPdf(piece: Piece) = library.pdfFile(piece).exists()
    }

    private fun stroke(id: String) = InkStroke(id, InkTool.Pen, "#000000", 0.003f, listOf(0.1f, 0.2f, 1f, 0f))
    private fun MarkingSet.strokes() = pages[0].orEmpty().map { it.id }

    /** Two tablets that both have a piece with one set of markings. */
    private suspend fun pair(): Triple<Tablet, Tablet, Piece> {
        val a = Tablet("A"); val b = Tablet("B")
        val piece = a.add("Partita")
        a.draw(a.library.newMarkingSet(piece.id, "Lesson"), "first")
        a.sync(); b.sync()
        return Triple(a, b, piece)
    }

    @Test fun `a library reaches another tablet, and then nothing more is written`() = runBlocking {
        val (a, b, piece) = pair()
        assertEquals(listOf("Partita"), b.titles())
        assertEquals(listOf("first"), b.sets(piece).single().strokes())
        assertEquals("%PDF Partita", b.library.pdfFile(piece).readText())
        val writes = drive.writes
        a.sync(); b.sync(); a.sync()
        assertEquals(writes, drive.writes)
    }

    @Test fun `edits go both ways`() = runBlocking {
        val (a, b, piece) = pair()
        b.library.update(piece.id) { it.copy(composer = "Bach", bookmarks = listOf(Bookmark("m", 3, "Gigue"))) }
        a.draw(a.sets(piece).single(), "second")
        b.sync(); a.sync(); b.sync()
        assertEquals("Bach", a.library.state.value.active.single().composer)
        assertEquals("Gigue", a.library.state.value.active.single().bookmarks.single().title)
        assertEquals(listOf("first", "second"), b.sets(piece).single().strokes())
    }

    @Test fun `markings changed on both tablets are both kept`() = runBlocking {
        val (a, b, piece) = pair()
        a.draw(a.sets(piece).single(), "fromA")
        b.draw(b.sets(piece).single(), "fromB")
        a.sync(); b.sync(); a.sync(); b.sync()
        val expected = mapOf("Lesson" to listOf("first", "fromA"), "Lesson (B)" to listOf("first", "fromB"))
        for (tablet in listOf(a, b)) assertEquals(expected, tablet.sets(piece).associate { it.name to it.strokes() })
    }

    @Test fun `the later edit of a piece's details wins on both`() = runBlocking {
        val (a, b, piece) = pair()
        a.library.update(piece.id) { it.copy(title = "Earlier") }
        b.library.update(piece.id) { it.copy(title = "Later") }
        b.sync(); a.sync(); b.sync()
        assertEquals(listOf("Later"), a.titles())
        assertEquals(listOf("Later"), b.titles())
    }

    @Test fun `new strokes beat deleting the set`() = runBlocking {
        val (a, b, piece) = pair()
        a.library.saveMarkings(a.sets(piece).single().copy(deletedAt = 5))
        b.draw(b.sets(piece).single(), "fromB")
        a.sync(); b.sync(); a.sync()
        assertEquals(listOf("first", "fromB"), a.sets(piece).single().strokes())
    }

    @Test fun `deleting forever reaches a tablet that was offline and edited the piece`() = runBlocking {
        val (a, b, piece) = pair()
        b.library.update(piece.id) { it.copy(title = "Edited offline") }
        b.draw(b.sets(piece).single(), "offline")
        a.library.trash(piece.id); a.library.purge(piece.id)
        a.sync(); b.sync(); a.sync(); b.sync()
        for (tablet in listOf(a, b)) {
            assertTrue(tablet.library.state.value.all.isEmpty())
            assertFalse(tablet.hasPdf(piece))
        }
        assertEquals(listOf("pieces/${piece.id}/piece.json"), drive.paths())
    }

    @Test fun `a PDF isn't uploaded again for a piece deleted elsewhere`() = runBlocking {
        val (a, b, piece) = pair()
        a.library.purge(piece.id); a.sync()
        val before = drive.writes
        b.sync()
        assertEquals(before, drive.writes)
        assertFalse(b.hasPdf(piece))
    }

    @Test fun `purging one of two pieces keeps the PDF they share`() = runBlocking {
        val (a, b, piece) = pair()
        val second = a.library.addFromSamePdf(piece)
        a.library.purge(piece.id)
        a.sync(); b.sync()
        assertEquals(listOf(second.id), b.library.state.value.active.map { it.id })
        assertTrue(b.hasPdf(second))
        assertTrue(drive.paths().any { it.startsWith("pdfs/") })
    }

    @Test fun `pinned tags sync, and the later change wins`() = runBlocking {
        val a = Tablet("A"); val b = Tablet("B")
        a.library.setPinnedTags(listOf("Quartet")); a.sync(); b.sync()
        assertEquals(listOf("Quartet"), b.library.state.value.pinned)
        a.library.setPinnedTags(listOf("Quartet", "practice"))
        b.library.setPinnedTags(emptyList())
        a.sync(); b.sync(); a.sync()
        assertEquals(emptyList<String>(), a.library.state.value.pinned)
        val before = drive.writes
        a.sync(); b.sync()
        assertEquals(before, drive.writes)
    }

    @Test fun `files deleted by hand in Drive are put back`() = runBlocking {
        val (a, b, piece) = pair()
        drive.files.forEach { it.trashed = true }
        a.sync(); b.sync()
        assertEquals(3, drive.paths().size)
        assertEquals(listOf("first"), b.sets(piece).single().strokes())
    }

    @Test fun `a sync cut off anywhere is completed by the next`() = runBlocking {
        for (cut in 0..4) {
            drive.files.clear()
            val a = Tablet("A$cut"); val b = Tablet("B$cut")
            val piece = a.add("One")
            a.add("Two")
            a.draw(a.library.newMarkingSet(piece.id, "Lesson"), "s")
            drive.failAfter = cut
            assertTrue("cut at $cut", runCatching { a.sync() }.isFailure)
            drive.failAfter = Int.MAX_VALUE
            b.sync(); a.sync(); b.sync()
            assertEquals(listOf("One", "Two"), b.titles())
            assertTrue(b.library.state.value.active.all(b::hasPdf))
            assertEquals(5, drive.paths().size)
            assertEquals(drive.paths().toSet().size, drive.paths().size)
        }
    }

    @Test fun `a set being drawn on isn't replaced`() = runBlocking {
        val (a, b, piece) = pair()
        a.draw(a.sets(piece).single(), "fromA"); a.sync()
        val open = b.sets(piece).single()
        b.library.hold(open.id)
        assertEquals(1, b.sync().skipped)
        assertEquals(listOf("first"), b.sets(piece).single().strokes())
        b.draw(open, "fromB"); b.library.release(open.id)
        b.sync()
        assertEquals(setOf("Lesson", "Lesson (B)"), b.sets(piece).map { it.name }.toSet())
    }

    @Test fun `a file that changes just before we write isn't overwritten`() = runBlocking {
        val (a, b, piece) = pair()
        a.library.update(piece.id) { it.copy(title = "From A") }
        val entry = drive.files.first { it.path.endsWith("piece.json") }
        val other = entry.bytes.decodeToString().replace("Partita", "Sneaked in").replace(Regex("\"updatedAt\":\\d+"), "\"updatedAt\":999999").toByteArray()
        drive.beforeUpdate = { entry.bytes = other }
        assertEquals(1, a.sync().skipped)
        drive.beforeUpdate = {}
        a.sync(); b.sync()
        assertEquals(listOf("Sneaked in"), a.titles())
        assertEquals(listOf("Sneaked in"), b.titles())
    }

    @Test fun `bad files in Drive are left alone`() = runBlocking {
        val (a, _, piece) = pair()
        val id = "11111111-1111-1111-1111-111111111111"
        drive.put("pieces/../../../evil.json", "{}".toByteArray())
        drive.put("pieces/$id/piece.json", "{broken".toByteArray())
        drive.put("pieces/$id/markings/$id.json", drive.files.first { "markings" in it.path }.bytes)
        val newer = drive.files.first { it.path.endsWith("${piece.id}/piece.json") }
        newer.bytes = newer.bytes.decodeToString().replace("\"format\":1", "\"format\":2").toByteArray()
        a.sync()
        assertEquals(listOf("Partita"), a.titles())
        assertFalse(File(temp.root, "evil.json").exists())
        assertFalse(File(a.dir, "library/pieces/$id/piece.json").exists())
        a.library.update(piece.id) { it.copy(title = "Mine") }
        a.sync()
        assertTrue(newer.bytes.decodeToString().contains("\"format\":2"))
    }
}
