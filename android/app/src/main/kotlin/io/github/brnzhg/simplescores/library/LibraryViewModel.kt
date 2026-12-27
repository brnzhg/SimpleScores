package io.github.brnzhg.simplescores.library

import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.brnzhg.simplescores.App
import io.github.brnzhg.simplescores.data.ImportResult
import io.github.brnzhg.simplescores.data.Piece
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LibraryViewModel(private val app: App) : ViewModel() {
    val state = app.library.state
    var query by mutableStateOf("")
    var selectedTags by mutableStateOf(emptySet<String>())
    var importing by mutableStateOf(false); private set
    /** The piece whose details are being edited. */
    var editing by mutableStateOf<Piece?>(null)
    /** The piece whose tags are being edited. */
    var tagging by mutableStateOf<Piece?>(null)
    var pinning by mutableStateOf(false)

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    fun toggleTag(tag: String) {
        selectedTags = if (tag in selectedTags) selectedTags - tag else selectedTags + tag
    }

    /** Pieces must have every selected tag, and every word of the query somewhere in their details. */
    fun filter(pieces: List<Piece>): List<Piece> {
        val words = query.trim().lowercase().split(' ').filter { it.isNotEmpty() }
        return pieces.filter { p ->
            val text = (listOf(p.title, p.composer) + p.tags + p.bookmarks.map { it.title }).joinToString(" ").lowercase()
            p.tags.containsAll(selectedTags) && words.all { it in text }
        }
    }

    fun import(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            importing = true
            val results = uris.map { importOne(it) }
            importing = false
            val added = results.filterNotNull().filter { it.isNew }
            val known = results.filterNotNull().filterNot { it.isNew }
            val failed = results.count { it == null }
            if (added.size == 1 && uris.size == 1) editing = added.single().piece
            val parts = buildList {
                if (added.size > 1) add("Added ${added.size} pieces")
                if (known.size == 1) add("“${known.single().piece.title}” is already in your library")
                if (known.size > 1) add("${known.size} were already in your library")
                if (failed > 0) add("$failed couldn't be added (not a PDF, damaged, or password-protected)")
            }
            if (parts.isNotEmpty()) _messages.send(parts.joinToString(". "))
        }
    }

    private suspend fun importOne(uri: Uri): ImportResult? = try {
        withContext(Dispatchers.IO) {
            val resolver = app.contentResolver
            val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: uri.lastPathSegment.orEmpty()
            resolver.openInputStream(uri)!!.use { app.library.import(name, it) }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("Library", "Import failed", e)
        null
    }

    fun save(piece: Piece) = app.scope.launch {
        app.library.update(piece.id) { it.copy(title = piece.title, composer = piece.composer, tags = piece.tags, pages = piece.pages) }
    }

    fun setTags(piece: Piece, tags: List<String>) = app.scope.launch { app.library.update(piece.id) { it.copy(tags = tags) } }

    fun setPinnedTags(tags: List<String>) = app.scope.launch { app.library.setPinnedTags(tags) }

    fun splitOff(piece: Piece) = viewModelScope.launch { editing = app.library.addFromSamePdf(piece) }
    fun trash(piece: Piece) = app.scope.launch { app.library.trash(piece.id) }
    fun restore(piece: Piece) = app.scope.launch { app.library.restore(piece.id) }
    fun purge(piece: Piece) = app.scope.launch { app.library.purge(piece.id) }
}
