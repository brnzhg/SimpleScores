package io.github.brnzhg.simplescores.reader

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.ink.strokes.Stroke
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.brnzhg.simplescores.App
import io.github.brnzhg.simplescores.data.Bookmark
import io.github.brnzhg.simplescores.data.InkStroke
import io.github.brnzhg.simplescores.data.InkTool
import io.github.brnzhg.simplescores.data.Library
import io.github.brnzhg.simplescores.data.MarkingSet
import io.github.brnzhg.simplescores.data.Piece
import io.github.brnzhg.simplescores.data.Settings
import io.github.brnzhg.simplescores.data.current
import io.github.brnzhg.simplescores.data.inOrder
import io.github.brnzhg.simplescores.pdf.PdfDocument
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class ReaderViewModel(private val app: App, private val pieceId: String) : ViewModel(), InkSurface.Callbacks {
    data class PageImage(val page: Int, val width: Int, val height: Int, val crop: Box)

    var piece by mutableStateOf<Piece?>(null); private set
    var error by mutableStateOf<String?>(null); private set
    var position by mutableStateOf(ReaderPosition(0)); private set
    var controlsVisible by mutableStateOf(false)
    var bookmarksOpen by mutableStateOf(false)

    var markingSets by mutableStateOf<List<MarkingSet>>(emptyList()); private set
    /** Null until the first mark is made on a piece that has no sets. */
    var currentSetId by mutableStateOf<String?>(null); private set
    var history by mutableStateOf(MarkingsHistory()); private set

    /** Null is the eraser. */
    var style by mutableStateOf<InkStyle?>(InkStyle(InkTool.Pen, "#d32f2f", PEN_WIDTHS[1]))

    // Observable, since slots() is read while composing.
    private var viewWidth by mutableStateOf(0)
    private var viewHeight by mutableStateOf(0)
    private var settings by mutableStateOf(app.settings.state.value)

    val images = mutableStateMapOf<PageImage, ImageBitmap>()
    private val boxes = mutableStateMapOf<Int, PdfDocument.PageBoxes>()
    private val inkCache = HashMap<String, Stroke>()

    private var document: PdfDocument? = null
    private var renderJob: Job? = null
    private var saveJob: Job? = null
    private var unsaved: MarkingSet? = null

    init {
        viewModelScope.launch {
            try {
                val found = app.library.state.value.all.first { it.id == pieceId }
                document = PdfDocument.open(app.library.pdfFile(found))
                markingSets = app.library.markings(pieceId)
                val lastSet = app.settings.lastMarkingSet(pieceId)
                show(markingSets.firstOrNull { it.id == lastSet } ?: markingSets.firstOrNull())
                position = ReaderPosition(app.settings.lastPage(pieceId) ?: found.range.first)
                piece = found
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = if (app.sync.status.value.enabled) "This score hasn't finished downloading yet. Try again in a moment."
                    else "This score couldn't be opened. Its PDF may be missing or damaged."
                return@launch
            }
            launch { app.library.replacedMarkings.collect { if (pieceId in it) reloadMarkings() } }
            app.library.state.collect { state ->
                state.all.firstOrNull { it.id == pieceId }?.let {
                    if (it != piece) {
                        piece = it
                        refresh()
                    }
                }
            }
        }
    }

    // Pages

    fun onViewChanged(width: Int, height: Int, settings: Settings) {
        if (width == viewWidth && height == viewHeight && settings == this.settings) return
        viewWidth = width
        viewHeight = height
        this.settings = settings
        refresh()
    }

    private fun paging(piece: Piece) =
        Paging(piece.range, settings.twoPagesInLandscape && viewWidth > viewHeight, settings.halfTurns)

    fun slots(): List<Slot> = piece?.let { slotsAt(it, position) }.orEmpty()

    private fun slotsAt(piece: Piece, at: ReaderPosition): List<Slot> =
        layoutPages(viewWidth.toFloat(), viewHeight.toFloat(), at, paging(piece)) { page ->
            // Unmeasured pages are only guessed at until refresh() gets to them.
            boxes[page]?.let { if (piece.cropMargins) it.content else it.full } ?: Box(0f, 0f, 1f, 1.414f)
        }

    fun isMeasured(page: Int) = page in boxes

    fun imageKey(slot: Slot) = PageImage(
        slot.page, slot.dest.width.roundToInt().coerceAtLeast(1), slot.dest.height.roundToInt().coerceAtLeast(1), slot.crop,
    )

    override fun onNext() = moveTo { next(it) }
    override fun onPrevious() = moveTo { previous(it) }
    fun goToPage(page: Int) = moveTo { ReaderPosition(page) }
    override fun onToggleControls() {
        if (bookmarksOpen) bookmarksOpen = false else controlsVisible = !controlsVisible
    }

    private fun moveTo(turn: Paging.(ReaderPosition) -> ReaderPosition) {
        val piece = piece ?: return
        position = paging(piece).turn(position)
        refresh()
    }

    /** Draws what is on screen first, then the pages a turn away in each direction. */
    private fun refresh() {
        val piece = piece ?: return
        val document = document ?: return
        if (viewWidth <= 0 || viewHeight <= 0) return
        val paging = paging(piece)
        position = paging.normalize(position)
        app.settings.savePlace(pieceId, position.page, currentSetId)

        val next = paging.next(position)
        val nearby = listOf(position, next, paging.next(next), paging.previous(position)).distinct()
        renderJob?.cancel()
        renderJob = viewModelScope.launch {
            for (at in nearby) for (page in slotsAt(piece, at).map { it.page }) {
                if (page !in boxes) boxes[page] = document.measure(page)
            }
            val wanted = nearby.flatMap { slotsAt(piece, it) }.map(::imageKey).distinct()
            (images.keys - wanted.toSet()).forEach(images::remove)
            for (key in wanted) if (key !in images) {
                images[key] = document.render(key.page, key.width, key.height, key.crop).asImageBitmap().also { it.prepareToDraw() }
            }
        }
    }

    fun toggleCrop() = changePiece { it.copy(cropMargins = !it.cropMargins) }

    private fun changePiece(change: (Piece) -> Piece) {
        app.scope.launch { app.library.update(pieceId, change) }
    }

    // Bookmarks

    /** In reading order, without any outside the piece's page range. */
    val bookmarks: List<Bookmark> by derivedStateOf {
        piece?.let { p -> p.bookmarks.filter { it.page in p.range.first..p.range.last }.inOrder() }.orEmpty()
    }

    fun openBookmark(bookmark: Bookmark) {
        bookmarksOpen = false
        goToPage(bookmark.page)
    }

    fun addBookmark(page: Int, title: String) {
        // Usually another of the same kind as the one before it.
        val sub = bookmarks.current(page)?.sub ?: false
        changePiece { it.copy(bookmarks = it.bookmarks + Bookmark(Library.newId(), page, title, sub)) }
    }

    fun changeBookmark(id: String, change: (Bookmark) -> Bookmark) =
        changePiece { p -> p.copy(bookmarks = p.bookmarks.map { if (it.id == id) change(it) else it }) }

    fun deleteBookmark(id: String) = changePiece { p -> p.copy(bookmarks = p.bookmarks.filterNot { it.id == id }) }

    // Markings

    /** Built once per stroke; strokes never change after they are drawn. */
    fun ink(stroke: InkStroke): Stroke = inkCache.getOrPut(stroke.id) { InkBrushes.toInk(stroke) }

    override fun onStroke(page: Int, stroke: InkStroke) = change(history.add(page, stroke))

    override fun onErase(page: Int, x: Float, y: Float, radius: Float, gesture: Any) =
        change(history.erase(page, x, y, radius, gesture))

    fun undo() = change(history.undo())
    fun redo() = change(history.redo())

    fun selectSet(id: String) {
        flush()
        show(markingSets.first { it.id == id })
    }

    fun addSet(name: String) {
        flush()
        val set = app.library.newMarkingSet(pieceId, name)
        markingSets = markingSets + set
        show(set)
        save(set)
    }

    fun renameSet(name: String) {
        flush()
        currentSet()?.let { save(it.copy(name = name)) }
    }

    fun deleteSet() {
        flush()
        val set = currentSet() ?: return
        save(set.copy(deletedAt = System.currentTimeMillis()))
        markingSets = markingSets - markingSets.first { it.id == set.id }
        show(markingSets.firstOrNull())
    }

    private fun show(set: MarkingSet?) {
        currentSetId = set?.id
        history = MarkingsHistory(set?.pages.orEmpty())
        inkCache.clear()
        if (piece != null) app.settings.savePlace(pieceId, position.page, currentSetId)
    }

    private fun currentSet(): MarkingSet? =
        markingSets.firstOrNull { it.id == currentSetId }?.copy(pages = history.pages)

    private fun change(new: MarkingsHistory) {
        if (new === history) return
        if (currentSetId == null) {
            val set = app.library.newMarkingSet(pieceId, "Markings")
            markingSets = markingSets + set
            currentSetId = set.id
            app.settings.savePlace(pieceId, position.page, set.id)
        }
        history = new
        if (unsaved == null) currentSetId?.let(app.library::hold)
        unsaved = currentSet()
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(SAVE_DELAY_MS)
            flush()
        }
    }

    /** Saves now. Called when the app goes to the background too, as it may not come back. */
    fun flush() {
        val set = unsaved ?: return
        unsaved = null
        save(set, held = true)
    }

    /** Picks up what another device changed. The set being drawn on is never replaced underneath. */
    private suspend fun reloadMarkings() {
        val fresh = app.library.markings(pieceId)
        val editing = unsaved
        markingSets = if (editing == null) fresh else fresh.filterNot { it.id == editing.id } + editing
        val shown = markingSets.firstOrNull { it.id == currentSetId }
        if (shown == null) show(markingSets.firstOrNull()) else if (editing == null && shown.pages != history.pages) show(shown)
    }

    private fun save(set: MarkingSet, held: Boolean = false) {
        markingSets = markingSets.map { if (it.id == set.id) set else it }
        app.scope.launch {
            app.library.saveMarkings(set)
            if (held) app.library.release(set.id)
        }
    }

    override fun onCleared() {
        flush()
        document?.close()
    }

    companion object {
        val PEN_WIDTHS = listOf(0.0022f, 0.0036f, 0.006f)
        const val HIGHLIGHTER_WIDTH = 0.022f
        private const val SAVE_DELAY_MS = 800L
    }
}
