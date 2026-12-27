package io.github.brnzhg.simplescores.data

import java.io.File
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

data class LibraryState(
    val loaded: Boolean = false,
    /** Every known piece, including trashed ones but not purged ones. */
    val all: List<Piece> = emptyList(),
    val unreadableFiles: Int = 0,
) {
    val active: List<Piece> get() = all.filter { it.deletedAt == null }.sortedWith(byTitle)
    val trashed: List<Piece> get() = all.filter { it.deletedAt != null }.sortedByDescending { it.deletedAt }
    val tags: List<String> get() = active.flatMap { it.tags }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)

    private companion object {
        val byTitle = compareBy(String.CASE_INSENSITIVE_ORDER, Piece::title)
    }
}

/** The piece library: the only thing that writes to [LibraryStore]. */
class Library(
    private val store: LibraryStore,
    /** Returns the page count, or throws if the file isn't a PDF we can open. */
    private val countPages: (File) -> Int,
    io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** One at a time, so that writes land in the order they were asked for. */
    private val queue = io.limitedParallelism(1)
    private val _state = MutableStateFlow(LibraryState())
    val state: StateFlow<LibraryState> = _state.asStateFlow()

    suspend fun load() = serially {
        val loaded = store.loadPieces()
        _state.value = LibraryState(true, loaded.items.filterNot { it.purged }, loaded.unreadable.size)
    }

    /** Adds a PDF as a new piece, or returns the active piece that already uses the same file. */
    suspend fun import(fileName: String, input: InputStream): ImportResult = serially {
        val sha = store.addPdf(input)
        _state.value.active.firstOrNull { it.pdf.sha256 == sha }?.let { return@serially ImportResult(it, isNew = false) }
        val pageCount = try {
            countPages(store.pdfFile(sha)).also { require(it > 0) }
        } catch (e: Exception) {
            if (_state.value.all.none { it.pdf.sha256 == sha }) store.deletePdf(sha)
            throw e
        }
        val time = now()
        val piece = Piece(
            id = newId(), title = titleFromFileName(fileName), pdf = PdfRef(sha, pageCount),
            createdAt = time, updatedAt = time,
        )
        put(piece)
        ImportResult(piece, isNew = true)
    }

    /** Another piece from the same PDF, for books that hold several. */
    suspend fun addFromSamePdf(source: Piece): Piece = serially {
        val time = now()
        source.copy(id = newId(), title = "${source.title} (copy)", createdAt = time, updatedAt = time).also(::put)
    }

    suspend fun update(id: String, change: (Piece) -> Piece) = serially {
        val current = _state.value.all.firstOrNull { it.id == id } ?: return@serially
        val changed = change(current)
        if (changed != current) put(changed.copy(updatedAt = now()))
    }

    suspend fun trash(id: String) = update(id) { it.copy(deletedAt = now()) }

    suspend fun restore(id: String) = update(id) { it.copy(deletedAt = null) }

    suspend fun purge(id: String) = serially {
        val piece = _state.value.all.firstOrNull { it.id == id } ?: return@serially
        store.savePiece(piece.copy(purged = true, updatedAt = now()))
        store.deleteMarkings(id)
        _state.value = _state.value.copy(all = _state.value.all.filterNot { it.id == id })
        // An unreadable piece might still need the PDF.
        val unused = _state.value.unreadableFiles == 0 && _state.value.all.none { it.pdf.sha256 == piece.pdf.sha256 }
        if (unused) store.deletePdf(piece.pdf.sha256)
    }

    fun pdfFile(piece: Piece): File = store.pdfFile(piece.pdf.sha256)

    suspend fun markings(pieceId: String): List<MarkingSet> = serially {
        store.loadMarkings(pieceId).items.filter { it.deletedAt == null }.sortedBy { it.createdAt }
    }

    suspend fun saveMarkings(set: MarkingSet) = serially { store.saveMarkings(set.copy(updatedAt = now())) }

    fun newMarkingSet(pieceId: String, name: String): MarkingSet =
        now().let { MarkingSet(id = newId(), pieceId = pieceId, name = name, createdAt = it, updatedAt = it) }

    private fun put(piece: Piece) {
        store.savePiece(piece)
        _state.value = _state.value.copy(all = _state.value.all.filterNot { it.id == piece.id } + piece)
    }

    // NonCancellable: closing a screen mustn't leave a write half done.
    private suspend fun <T> serially(block: () -> T): T =
        withContext(NonCancellable + queue) { block() }

    companion object {
        fun newId(): String = UUID.randomUUID().toString()

        fun titleFromFileName(name: String): String =
            name.substringAfterLast('/').replace(Regex("\\.pdf$", RegexOption.IGNORE_CASE), "")
                .replace('_', ' ').replace(Regex("\\s+"), " ").trim().ifEmpty { "Untitled" }

        /** Splits comma-separated tags, dropping blanks and case-insensitive repeats. */
        fun parseTags(text: String): List<String> =
            text.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
    }
}

data class ImportResult(val piece: Piece, val isNew: Boolean)
