package io.github.brnzhg.simplescores.reader

import android.graphics.Matrix
import android.graphics.Paint
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.brnzhg.simplescores.App
import io.github.brnzhg.simplescores.R
import io.github.brnzhg.simplescores.data.InkTool
import io.github.brnzhg.simplescores.data.Settings
import io.github.brnzhg.simplescores.ui.ConfirmDialog
import io.github.brnzhg.simplescores.ui.KeyHandler
import io.github.brnzhg.simplescores.ui.TextDialog
import kotlin.math.roundToInt

@Composable
fun ReaderScreen(app: App, pieceId: String, onBack: () -> Unit) {
    val vm = viewModel(key = pieceId) { ReaderViewModel(app, pieceId) }
    val settings by app.settings.state.collectAsStateWithLifecycle()
    var size by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(size, settings) { vm.onViewChanged(size.width, size.height, settings) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.flush() }
    ReadingWindow(barsVisible = vm.controlsVisible)
    BackHandler(vm.bookmarksOpen) { vm.bookmarksOpen = false }
    var typing by remember { mutableStateOf(false) }
    KeyHandler { event ->
        if (typing) return@KeyHandler false
        val turn: () -> Unit = when (event.keyCode) {
            in settings.nextKeys -> vm::onNext
            in settings.previousKeys -> vm::onPrevious
            else -> return@KeyHandler false
        }
        // One turn per press, however long the pedal is held.
        if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) turn()
        true
    }

    Box(Modifier.fillMaxSize().background(Color.White).onSizeChanged { size = it }) {
        val slots = vm.slots()
        Pages(vm, slots)
        AndroidView(
            factory = { InkSurface(it, vm) },
            modifier = Modifier.fillMaxSize(),
            update = {
                it.slots = slots
                it.style = vm.style
                it.drawWithFinger = settings.drawWithFinger
            },
        )
        vm.error?.let { Text(it, Modifier.align(Alignment.Center).padding(32.dp), color = Color.Black) }
        if (vm.controlsVisible || vm.error != null) {
            TopControls(vm, onBack, Modifier.align(Alignment.TopCenter))
        }
        if (vm.controlsVisible) {
            BottomControls(vm, settings, { app.settings.update { s -> s.copy(drawWithFinger = !s.drawWithFinger) } }, Modifier.align(Alignment.BottomCenter))
        }
        // The button stays in the same corner whether the toolbar, the panel or just the page is showing.
        if (vm.piece != null && !vm.controlsVisible && !vm.bookmarksOpen) {
            BookmarksButton(vm, Modifier.align(Alignment.TopEnd).padding(8.dp), overPage = true)
        }
        if (vm.bookmarksOpen) BookmarksPanel(vm, onTyping = { typing = it }, Modifier.align(Alignment.TopEnd))
    }
}

@Composable
private fun Pages(vm: ReaderViewModel, slots: List<Slot>) {
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    val matrix = remember { Matrix() }
    Canvas(Modifier.fillMaxSize()) {
        for (slot in slots) {
            if (!vm.isMeasured(slot.page)) continue
            clipRect(slot.clip.left, slot.clip.top, slot.clip.right, slot.clip.bottom) {
                val key = vm.imageKey(slot)
                vm.images[key]?.let {
                    drawImage(it, dstOffset = IntOffset(slot.dest.left.roundToInt(), slot.dest.top.roundToInt()), dstSize = IntSize(key.width, key.height))
                }
                val scale = slot.scale / InkBrushes.UNITS
                matrix.setScale(scale, scale)
                matrix.postTranslate(slot.viewX(0f), slot.viewY(0f))
                drawIntoCanvas { canvas ->
                    val native = canvas.nativeCanvas
                    native.save()
                    native.clipRect(slot.dest.left, slot.dest.top, slot.dest.right, slot.dest.bottom)
                    native.concat(matrix)
                    for (stroke in vm.history.pages[slot.page].orEmpty()) {
                        paint.color = InkBrushes.color(stroke.tool, stroke.color)
                        native.drawPath(vm.outline(stroke), paint)
                    }
                    native.restore()
                }
            }
        }
        // Marks where the next page ends and the current one begins.
        if (vm.position.half && slots.size == 2) {
            drawLine(Color(0xFF1976D2), Offset(0f, slots[0].clip.bottom), Offset(size.width, slots[0].clip.bottom), 2.dp.toPx())
        }
    }
}

/** Full screen, and stays on while a score is open. */
@Composable
private fun ReadingWindow(barsVisible: Boolean) {
    val window = LocalActivity.current?.window ?: return
    val bars = WindowInsetsCompat.Type.systemBars()
    DisposableEffect(Unit) {
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            WindowCompat.getInsetsController(window, window.decorView).show(bars)
        }
    }
    LaunchedEffect(barsVisible) {
        WindowCompat.getInsetsController(window, window.decorView).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (barsVisible) show(bars) else hide(bars)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopControls(vm: ReaderViewModel, onBack: () -> Unit, modifier: Modifier) {
    Surface(modifier.fillMaxWidth(), shadowElevation = 4.dp) {
        TopAppBar(
            title = { Text(vm.piece?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = {
                IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to library") }
            },
            actions = {
                val piece = vm.piece ?: return@TopAppBar
                FilterChip(piece.cropMargins, vm::toggleCrop, { Text("Crop margins") })
                Spacer(Modifier.width(8.dp))
                MarkingSetMenu(vm)
                BookmarksButton(vm, Modifier.padding(end = 4.dp), overPage = false)
            },
        )
    }
}

@Composable
private fun MarkingSetMenu(vm: ReaderViewModel) {
    var open by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<String?>(null) }
    val current = vm.markingSets.firstOrNull { it.id == vm.currentSetId }
    Box {
        TextButton({ open = true }) {
            Text(current?.name ?: "Markings")
            Icon(Icons.Default.ArrowDropDown, "Choose markings")
        }
        DropdownMenu(open, { open = false }) {
            @Composable fun item(text: String, action: () -> Unit) =
                DropdownMenuItem({ Text(text) }, { open = false; action() })
            for (set in vm.markingSets) {
                DropdownMenuItem(
                    { Text(set.name) }, { open = false; vm.selectSet(set.id) },
                    leadingIcon = { RadioButton(set.id == vm.currentSetId, null) },
                )
            }
            if (vm.markingSets.isNotEmpty()) HorizontalDivider()
            item("New markings…") { dialog = "new" }
            if (current != null) {
                item("Rename…") { dialog = "rename" }
                item("Delete…") { dialog = "delete" }
            }
        }
    }
    val close = { dialog = null }
    when (dialog) {
        "new" -> TextDialog("New markings", "Name", "", "Create", close) { vm.addSet(it) }
        "rename" -> TextDialog("Rename markings", "Name", current?.name.orEmpty(), "Rename", close) { vm.renameSet(it) }
        "delete" -> ConfirmDialog("Delete “${current?.name}”?", "Everything drawn in it will be removed. The score isn't affected.", "Delete", close) { vm.deleteSet() }
    }
}

private val penColors = listOf("#000000" to "Black", "#d32f2f" to "Red", "#1565c0" to "Blue", "#2e7d32" to "Green")
private val highlighterColors = listOf("#ffeb3b" to "Yellow", "#ff80ab" to "Pink")
private val widthNames = listOf("Thin", "Medium", "Thick")

@Composable
private fun BottomControls(vm: ReaderViewModel, settings: Settings, onToggleFinger: () -> Unit, modifier: Modifier) {
    val piece = vm.piece ?: return
    val style = vm.style
    var penWidth by remember { mutableFloatStateOf(style?.takeIf { it.tool == InkTool.Pen }?.width ?: ReaderViewModel.PEN_WIDTHS[1]) }
    Surface(modifier.fillMaxWidth(), shadowElevation = 4.dp) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for ((hex, name) in penColors) {
                    Swatch(hex, "$name pen", 1f, style?.tool == InkTool.Pen && style.color == hex) { vm.style = InkStyle(InkTool.Pen, hex, penWidth) }
                }
                for ((hex, name) in highlighterColors) {
                    Swatch(hex, "$name highlighter", 0.5f, style?.tool == InkTool.Highlighter && style.color == hex) {
                        vm.style = InkStyle(InkTool.Highlighter, hex, ReaderViewModel.HIGHLIGHTER_WIDTH)
                    }
                }
                FilledIconToggleButton(style == null, { vm.style = null }) { Icon(painterResource(R.drawable.ic_eraser), "Eraser") }
                Spacer(Modifier.width(12.dp))
                ReaderViewModel.PEN_WIDTHS.forEachIndexed { i, width ->
                    FilterChip(style?.tool == InkTool.Pen && style.width == width, {
                        penWidth = width
                        val color = style?.takeIf { it.tool == InkTool.Pen }?.color ?: penColors[1].first
                        vm.style = InkStyle(InkTool.Pen, color, width)
                    }, { Text(widthNames[i]) })
                }
                Spacer(Modifier.width(12.dp))
                IconButton(vm::undo, enabled = vm.history.canUndo) { Icon(painterResource(R.drawable.ic_undo), "Undo") }
                IconButton(vm::redo, enabled = vm.history.canRedo) { Icon(painterResource(R.drawable.ic_redo), "Redo") }
                Spacer(Modifier.width(12.dp))
                FilterChip(settings.drawWithFinger, onToggleFinger, { Text("Draw with finger") })
            }
            val range = piece.range
            if (range.last > range.first) Row(verticalAlignment = Alignment.CenterVertically) {
                var dragged by remember { mutableStateOf<Float?>(null) }
                val shown = dragged ?: vm.position.page.toFloat()
                Text("${shown.roundToInt() - range.first + 1} / ${range.last - range.first + 1}", Modifier.widthIn(min = 72.dp))
                Slider(
                    shown, { dragged = it },
                    onValueChangeFinished = { dragged?.let { vm.goToPage(it.roundToInt()) }; dragged = null },
                    valueRange = range.first.toFloat()..range.last.toFloat(),
                )
            }
        }
    }
}

@Composable
private fun Swatch(hex: String, name: String, alpha: Float, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(onClick = onClick).semantics {
            contentDescription = name
            this.selected = selected
        },
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Box(Modifier.size(40.dp).border(3.dp, MaterialTheme.colorScheme.primary, CircleShape))
        Box(Modifier.size(28.dp).clip(CircleShape).background(Color(android.graphics.Color.parseColor(hex)).copy(alpha = alpha)).border(1.dp, Color(0x33000000), CircleShape))
    }
}
