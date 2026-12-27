package io.github.brnzhg.simplescores.data

import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

data class LibraryState(
    val loaded: Boolean = false,
    /** Every known piece, including trashed ones but not purged ones. */
    val all: List<Piece> = emptyList(),
    /** Includes tags no piece has at the moment. */
    val pinned: List<String> = emptyList(),
    val unreadableFiles: Int = 0,
    /** Goes up when PDFs arrive from sync, so that missing thumbnails are tried again. */
    val pdfArrivals: Int = 0,
) {
    val active: List<Piece> get() = all.filter { it.deletedAt == null }.sortedWith(byTitle)
    val trashed: List<Piece> get() = all.filter { it.deletedAt != null }.sortedByDescending { it.deletedAt }
    val tags: List<String> get() = active.flatMap { it.tags }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)
    /** The pinned ones among [tags], in the order they were pinned. */
    val pinnedInUse: List<String> get() = tags.let { all -> pinned.flatMap { pin -> all.filter { it.equals(pin, ignoreCase = true) } } }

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
        val pins = store.loadPinnedTags().items.firstOrNull()?.pinned.orEmpty()
        _state.value = _state.value.copy(loaded = true, all = loaded.items.filterNot { it.purged }, pinned = pins, unreadableFiles = loaded.unreadable.size)
    }

    // Sync

    private val _localChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Fires when something is changed on this device. */
    val localChanges: SharedFlow<Unit> = _localChanges.asSharedFlow()

    private val _replaced = MutableSharedFlow<Set<String>>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Ids of pieces whose markings sync has just replaced. */
    val replacedMarkings: SharedFlow<Set<String>> = _replaced.asSharedFlow()

    private val held = ConcurrentHashMap<String, Int>()
    /** Keeps sync from replacing a marking set that has unsaved strokes, until a matching [release]. */
    fun hold(setId: String) { held.merge(setId, 1, Int::plus) }
    fun release(setId: String) { held.computeIfPresent(setId) { _, n -> (n - 1).takeIf { it > 0 } } }
    fun isHeld(setId: String) = held.containsKey(setId)

    suspend fun <T> withStore(block: (LibraryStore) -> T): T = serially { block(store) }

    suspend fun onSynced(replacedMarkings: Set<String>, pdfsArrived: Boolean) {
        load()
        if (pdfsArrived) _state.value = _state.value.copy(pdfArrivals = _state.value.pdfArrivals + 1)
        if (replacedMarkings.isNotEmpty()) _replaced.emit(replacedMarkings)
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
        _localChanges.tryEmit(Unit)
    }

    suspend fun setPinnedTags(tags: List<String>) = serially {
        // Pins from a newer version of the app aren't ours to replace.
        if (tags == _state.value.pinned || store.loadPinnedTags().unreadable.isNotEmpty()) return@serially
        store.savePinnedTags(PinnedTags(pinned = tags, updatedAt = now()))
        _state.value = _state.value.copy(pinned = tags)
        _localChanges.tryEmit(Unit)
    }

    fun pdfFile(piece: Piece): File = store.pdfFile(piece.pdf.sha256)

    suspend fun markings(pieceId: String): List<MarkingSet> = serially {
        store.loadMarkings(pieceId).items.filter { it.deletedAt == null }.sortedBy { it.createdAt }
    }

    suspend fun saveMarkings(set: MarkingSet) = serially {
        store.saveMarkings(set.copy(updatedAt = now()))
        _localChanges.tryEmit(Unit)
    }

    fun newMarkingSet(pieceId: String, name: String): MarkingSet =
        now().let { MarkingSet(id = newId(), pieceId = pieceId, name = name, createdAt = it, updatedAt = it) }

    private fun put(piece: Piece) {
        store.savePiece(piece)
        _state.value = _state.value.copy(all = _state.value.all.filterNot { it.id == piece.id } + piece)
        _localChanges.tryEmit(Unit)
    }

    // NonCancellable: closing a screen mustn't leave a write half done.
    private suspend fun <T> serially(block: () -> T): T =
        withContext(NonCancellable + queue) { block() }

    companion object {
        fun newId(): String = UUID.randomUUID().toString()

        fun titleFromFileName(name: String): String =
            name.substringAfterLast('/').replace(Regex("\\.pdf$", RegexOption.IGNORE_CASE), "")
                .replace('_', ' ').replace(Regex("\\s+"), " ").trim().ifEmpty { "Untitled" }
    }
}

data class ImportResult(val piece: Piece, val isNew: Boolean)
