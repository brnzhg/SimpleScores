package io.github.brnzhg.simplescores.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.brnzhg.simplescores.R
import io.github.brnzhg.simplescores.data.Bookmark
import io.github.brnzhg.simplescores.data.current
import io.github.brnzhg.simplescores.data.matching
import io.github.brnzhg.simplescores.data.suggestTitle
import io.github.brnzhg.simplescores.ui.TextDialog
import kotlin.math.ceil

private val RowHeight = 48.dp
private val ColumnWidth = 260.dp
private const val FILTER_FROM = 12

/** Filled in when a page on screen is bookmarked. */
@Composable
fun BookmarksButton(vm: ReaderViewModel, modifier: Modifier, overPage: Boolean) {
    val pages = vm.slots().map { it.page }
    val marked = vm.bookmarks.any { it.page in pages }
    IconButton(
        { vm.bookmarksOpen = true },
        if (overPage) modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.7f)) else modifier,
    ) {
        Icon(
            painterResource(if (marked) R.drawable.ic_bookmark else R.drawable.ic_bookmark_outline), "Bookmarks",
            tint = if (overPage) Color(0xFF24435C).copy(alpha = 0.6f) else LocalContentColor.current,
        )
    }
}

/**
 * The piece's contents. The list runs down one column and on into the next, and the panel widens to
 * fit, so that even a long list can mostly be seen at once. Pages can still be turned beside it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookmarksPanel(vm: ReaderViewModel, onTyping: (Boolean) -> Unit, modifier: Modifier) {
    val piece = vm.piece ?: return
    var filter by remember { mutableStateOf("") }
    /** The page being bookmarked. */
    var adding by remember { mutableStateOf<Int?>(null) }
    var renaming by remember { mutableStateOf<Bookmark?>(null) }
    val page = vm.position.page
    val visiblePages = vm.slots().map { it.page }.sorted()
    fun numberOf(page: Int) = page - piece.range.first + 1
    val current = vm.bookmarks.current(page)
    val shown = vm.bookmarks.matching(filter)
    DisposableEffect(Unit) { onDispose { onTyping(false) } }

    // Opening a dialog can bring the system bars back for a moment. Going by whether we asked for them,
    // rather than whether they're there, keeps the list from reflowing behind the dialog.
    var filtering by remember { mutableStateOf(false) }
    val insets = WindowInsets.displayCutout.let {
        if (vm.controlsVisible) it.union(WindowInsets.systemBarsIgnoringVisibility) else it
    }
    BoxWithConstraints(
        modifier.fillMaxHeight().windowInsetsPadding(insets).then(if (filtering) Modifier.imePadding() else Modifier),
    ) {
        val filterable = vm.bookmarks.size >= FILTER_FROM
        val listHeight = maxHeight - 72.dp - if (filterable) 72.dp else 0.dp
        val rows = (listHeight / RowHeight).toInt().coerceAtLeast(1)
        // Sized for the whole list, so that the panel doesn't jump about while filtering.
        val columns = ceil(vm.bookmarks.size / rows.toFloat()).toInt().coerceAtLeast(1)
        val panelWidth = (ColumnWidth * columns + 16.dp).coerceIn(minOf(360.dp, maxWidth), maxWidth)
        val columnWidth = maxOf(ColumnWidth, (panelWidth - 16.dp) / columns)

        Surface(Modifier.width(panelWidth).fillMaxHeight(), shadowElevation = 8.dp, color = MaterialTheme.colorScheme.surface) {
            Column {
                Row(Modifier.height(64.dp).padding(start = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    visiblePages.forEachIndexed { i, visible ->
                        TextButton({ adding = visible }) {
                            if (i == 0) {
                                Icon(Icons.Default.Add, null)
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(if (i == 0) "Bookmark page ${numberOf(visible)}" else "Page ${numberOf(visible)}")
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton({ vm.bookmarksOpen = false }) { Icon(Icons.Default.Close, "Close bookmarks") }
                }
                if (filterable) OutlinedTextField(
                    filter, { filter = it },
                    Modifier.padding(horizontal = 16.dp).widthIn(max = 400.dp).fillMaxWidth().height(56.dp).onFocusChanged { filtering = it.isFocused; onTyping(it.isFocused) },
                    placeholder = { Text("Filter") }, singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    trailingIcon = { if (filter.isNotEmpty()) IconButton({ filter = "" }) { Icon(Icons.Default.Close, "Clear filter") } },
                )
                if (filterable) Spacer(Modifier.height(16.dp))
                if (shown.isEmpty()) Text(
                    if (vm.bookmarks.isEmpty()) "Mark movements, exercises or anywhere you want to jump to. Turn to the page, then add a bookmark." else "No matches",
                    Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium,
                ) else {
                    val start = remember { (shown.indexOfFirst { it.page == current?.page } / rows * rows).coerceAtLeast(0) }
                    val hasSubs = shown.any { it.sub }
                    LazyHorizontalGrid(
                        GridCells.Fixed(rows), Modifier.height(RowHeight * rows).fillMaxWidth(),
                        state = rememberLazyGridState(start), contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        items(shown, key = { it.id }) { mark ->
                            BookmarkRow(
                                vm, mark, ::numberOf, isCurrent = mark.page == current?.page, isHeading = hasSubs && !mark.sub,
                                visiblePages, { renaming = mark }, Modifier.width(columnWidth),
                            )
                        }
                    }
                }
            }
        }
    }
    adding?.let { target ->
        TextDialog("Bookmark page ${numberOf(target)}", "Name", vm.bookmarks.suggestTitle(target), "Add", { adding = null }) { vm.addBookmark(target, it) }
    }
    renaming?.let { mark ->
        TextDialog("Rename bookmark", "Name", mark.title, "Rename", { renaming = null }) { title -> vm.changeBookmark(mark.id) { it.copy(title = title) } }
    }
}

@Composable
private fun BookmarkRow(
    vm: ReaderViewModel, mark: Bookmark, numberOf: (Int) -> Int, isCurrent: Boolean, isHeading: Boolean,
    visiblePages: List<Int>, onRename: () -> Unit, modifier: Modifier,
) {
    var menu by remember { mutableStateOf(false) }
    val background = if (isCurrent) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
    Row(
        modifier.height(RowHeight).clip(MaterialTheme.shapes.small).background(background)
            .clickable { vm.openBookmark(mark) }.semantics { selected = isCurrent }
            .padding(start = if (mark.sub) 28.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            mark.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontWeight = if (isHeading) FontWeight.Bold else FontWeight.Normal,
        )
        Text("${numberOf(mark.page)}", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box {
            IconButton({ menu = true }) {
                Icon(Icons.Default.MoreVert, "Options for ${mark.title}", tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
            }
            DropdownMenu(menu, { menu = false }) {
                @Composable fun item(text: String, action: () -> Unit) = DropdownMenuItem({ Text(text) }, { menu = false; action() })
                item("Rename…", onRename)
                item(if (mark.sub) "Make a heading" else "Move under heading above") { vm.changeBookmark(mark.id) { it.copy(sub = !it.sub) } }
                for (target in visiblePages) if (target != mark.page) {
                    item("Move to page ${numberOf(target)}") { vm.changeBookmark(mark.id) { it.copy(page = target) } }
                }
                item("Delete") { vm.deleteBookmark(mark.id) }
            }
        }
    }
}
