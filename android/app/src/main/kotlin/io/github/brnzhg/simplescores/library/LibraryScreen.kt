package io.github.brnzhg.simplescores.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.brnzhg.simplescores.App
import io.github.brnzhg.simplescores.R
import io.github.brnzhg.simplescores.data.LibraryState
import io.github.brnzhg.simplescores.data.PageRange
import io.github.brnzhg.simplescores.data.Piece
import io.github.brnzhg.simplescores.data.suggestedTags
import io.github.brnzhg.simplescores.data.tagsByUse
import io.github.brnzhg.simplescores.ui.AboveKeyboard
import io.github.brnzhg.simplescores.ui.ConfirmDialog
import io.github.brnzhg.simplescores.ui.SyncButton

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(app: App, vm: LibraryViewModel, onOpen: (Piece) -> Unit, onTrash: () -> Unit, onSettings: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.import(it) }
    val addMusic = { picker.launch(arrayOf("application/pdf")) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm) { vm.messages.collect { snackbar.showSnackbar(it) } }
    // A tag disappears with its last piece, and mustn't stay selected.
    LaunchedEffect(state.tags) { vm.selectedTags = vm.selectedTags.intersect(state.tags.toSet()) }

    Scaffold(
        topBar = {
            Column(Modifier.statusBarsPadding().padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        vm.query, { vm.query = it }, Modifier.weight(1f).padding(vertical = 8.dp),
                        placeholder = { Text("Search titles, composers and tags", maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        trailingIcon = { if (vm.query.isNotEmpty()) IconButton({ vm.query = "" }) { Icon(Icons.Default.Close, "Clear search") } },
                        shape = MaterialTheme.shapes.extraLarge,
                    )
                    SyncButton(app.sync, onSettings)
                    Menu("More") { item ->
                        item("Trash", onTrash)
                        item("Settings", onSettings)
                    }
                }
                if (state.tags.isNotEmpty()) TagRow(state, vm)
                if (vm.importing) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton({ Text("Add music") }, { Icon(Icons.Default.Add, "Add music") }, addMusic)
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val shown = vm.filter(state.active)
        when {
            !state.loaded -> {}
            state.active.isEmpty() -> Message(padding, "Your library is empty", "Add PDFs from this device, or open one in another app and share it to SimpleScores.")
            shown.isEmpty() -> Message(padding, "No matches", "Try fewer words or tags.")
            else -> LazyVerticalGrid(
                GridCells.Adaptive(180.dp), Modifier.padding(padding),
                contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 96.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(shown, key = { it.id }) { PieceCard(app, vm, it, onOpen) }
            }
        }
        if (state.unreadableFiles > 0) LaunchedEffect(state.unreadableFiles) {
            snackbar.showSnackbar("${state.unreadableFiles} pieces couldn't be read. They may need a newer version of the app.")
        }
    }
    vm.editing?.let { piece -> EditDialog(piece, state.suggestedTags(), { vm.editing = null }) { vm.save(it) } }
    vm.tagging?.let { piece -> TagsDialog(piece, state.suggestedTags(), { vm.setTags(piece, it) }) { vm.tagging = null } }
    if (vm.pinning) PinnedTagsDialog(state.pinned, tagsByUse(state.active), { vm.setPinnedTags(it) }) { vm.pinning = false }
}

/** Tags to filter by, pinned ones first. */
@Composable
private fun TagRow(state: LibraryState, vm: LibraryViewModel) = Row(verticalAlignment = Alignment.CenterVertically) {
    val pinned = state.pinnedInUse
    LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        items(pinned) { tag ->
            FilterChip(tag in vm.selectedTags, { vm.toggleTag(tag) }, { Text(tag) }, leadingIcon = { PinIcon("Pinned", Modifier.size(16.dp)) })
        }
        if (pinned.isNotEmpty() && pinned.size < state.tags.size) item { VerticalDivider(Modifier.height(24.dp).padding(horizontal = 4.dp)) }
        items(state.tags - pinned.toSet()) { tag -> FilterChip(tag in vm.selectedTags, { vm.toggleTag(tag) }, { Text(tag) }) }
    }
    IconButton({ vm.pinning = true }) { PinIcon("Choose pinned tags", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
}

/** Each has its own painter: one shared between sizes keeps a single cached image, so some pins come out too big. */
@Composable
private fun PinIcon(description: String, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) =
    Icon(painterResource(R.drawable.ic_pin), description, modifier, tint)

@Composable
private fun PieceCard(app: App, vm: LibraryViewModel, piece: Piece, onOpen: (Piece) -> Unit) {
    Card({ onOpen(piece) }) {
        Thumbnail(app, piece, Modifier.fillMaxWidth().aspectRatio(0.8f))
        Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(piece.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (piece.composer.isNotEmpty()) Text(piece.composer, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (piece.tags.isNotEmpty()) Text(
                    piece.tags.joinToString(" · "), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Menu("Options for ${piece.title}") { item ->
                item("Edit tags") { vm.tagging = piece }
                item("Edit details") { vm.editing = piece }
                item("Add another piece from this PDF") { vm.splitOff(piece) }
                item("Move to trash") { vm.trash(piece) }
            }
        }
    }
}

@Composable
private fun Thumbnail(app: App, piece: Piece, modifier: Modifier) {
    val arrivals = app.library.state.collectAsStateWithLifecycle().value.pdfArrivals
    val bitmap by produceState(app.thumbnails.cached(piece), piece.pdf.sha256, piece.range.first, arrivals) { value = app.thumbnails.load(piece) }
    Box(modifier.background(Color.White)) {
        bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), Alignment.TopCenter, ContentScale.Crop) }
    }
}

@Composable
private fun Menu(description: String, items: @Composable (item: @Composable (String, () -> Unit) -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(Icons.Default.MoreVert, description) }
        DropdownMenu(open, { open = false }) {
            items { text, action -> DropdownMenuItem({ Text(text) }, { open = false; action() }) }
        }
    }
}

@Composable
private fun Message(padding: PaddingValues, title: String, text: String) {
    Column(Modifier.padding(padding).fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun EditDialog(piece: Piece, knownTags: List<String>, onClose: () -> Unit, onSave: (Piece) -> Unit) {
    var title by remember(piece.id) { mutableStateOf(piece.title) }
    var composer by remember(piece.id) { mutableStateOf(piece.composer) }
    val tags = remember(piece.id) { TagEditor(piece.tags, knownTags) }
    var first by remember(piece.id) { mutableStateOf((piece.range.first + 1).toString()) }
    var last by remember(piece.id) { mutableStateOf((piece.range.last + 1).toString()) }
    val count = piece.pdf.pageCount
    val from = first.toIntOrNull()
    val to = last.toIntOrNull()
    val validRange = from != null && to != null && from in 1..to && to <= count

    AlertDialog(
        onDismissRequest = onClose,
        modifier = Modifier.safeDrawingPadding(),
        properties = AboveKeyboard,
        title = { Text("Piece details") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                val words = KeyboardOptions(capitalization = KeyboardCapitalization.Words)
                OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("Title") }, singleLine = true, keyboardOptions = words)
                OutlinedTextField(composer, { composer = it }, Modifier.fillMaxWidth(), label = { Text("Composer") }, singleLine = true, keyboardOptions = words)
                if (count > 1) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val number = KeyboardOptions(keyboardType = KeyboardType.Number)
                    OutlinedTextField(first, { first = it }, Modifier.weight(1f), label = { Text("First page") }, singleLine = true, isError = !validRange, keyboardOptions = number)
                    OutlinedTextField(
                        last, { last = it }, Modifier.weight(1f), label = { Text("Last page") }, singleLine = true, isError = !validRange, keyboardOptions = number,
                        supportingText = { Text("The PDF has $count pages") },
                    )
                }
                CompactTagField(tags)
            }
        },
        confirmButton = {
            TextButton({
                onClose()
                tags.confirm()
                val range = PageRange(from!! - 1, to!! - 1).takeUnless { it == PageRange(0, count - 1) }
                onSave(piece.copy(title = title.trim(), composer = composer.trim(), tags = tags.tags, pages = range))
            }, enabled = title.isNotBlank() && validRange) { Text("Save") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(vm: LibraryViewModel, onBack: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    var purging by remember { mutableStateOf<Piece?>(null) }
    Scaffold(topBar = {
        TopAppBar({ Text("Trash") }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { padding ->
        if (state.trashed.isEmpty()) Message(padding, "Trash is empty", "Pieces you delete wait here until you remove them for good.")
        LazyColumn(Modifier.padding(padding)) {
            items(state.trashed, key = { it.id }) { piece ->
                ListItem(
                    supportingContent = { if (piece.composer.isNotEmpty()) Text(piece.composer) },
                    trailingContent = {
                        Row {
                            TextButton({ vm.restore(piece) }) { Text("Restore") }
                            TextButton({ purging = piece }) { Text("Delete forever") }
                        }
                    },
                ) { Text(piece.title) }
            }
        }
    }
    purging?.let { piece ->
        ConfirmDialog("Delete “${piece.title}” forever?", "The score and all its markings will be removed. This can't be undone.", "Delete forever", { purging = null }) { vm.purge(piece) }
    }
}
