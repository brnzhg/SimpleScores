package io.github.brnzhg.simplescores.library

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.brnzhg.simplescores.data.Piece
import io.github.brnzhg.simplescores.data.TagOption
import io.github.brnzhg.simplescores.data.addTags
import io.github.brnzhg.simplescores.data.tagOptions
import io.github.brnzhg.simplescores.ui.AboveKeyboard

/** The tags being edited, and what is typed in the box. [known] is every tag in the library, most used first. */
class TagEditor(initial: List<String>, private val known: List<String>, private val allowNew: Boolean = true, private val onChange: (List<String>) -> Unit = {}) {
    var tags by mutableStateOf(initial); private set
    var text by mutableStateOf(""); private set
    val options: List<TagOption> by derivedStateOf { tagOptions(text, known, tags, allowNew) }

    /** A comma adds what's before it just as typed. */
    fun type(value: String) {
        if (!allowNew) {
            text = value
            return
        }
        if (',' in value) set(addTags(tags, value.substringBeforeLast(','), known))
        text = value.substringAfterLast(',').trimStart()
    }

    fun add(tag: String) {
        set(addTags(tags, tag, known))
        text = ""
    }

    /** Adds the first option, if anything is typed. */
    fun confirm() {
        if (text.isNotBlank()) options.firstOrNull()?.let { add(it.tag) }
        text = ""
    }

    fun remove(tag: String) = set(tags - tag)

    fun move(tag: String, to: Int) {
        if (to in tags.indices) set((tags - tag).toMutableList().apply { add(to, tag) })
    }

    private fun set(new: List<String>) {
        if (new == tags) return
        tags = new
        onChange(new)
    }
}

/** Changes are saved as they're made. */
@Composable
fun TagsDialog(piece: Piece, known: List<String>, onChange: (List<String>) -> Unit, onClose: () -> Unit) {
    val editor = remember(piece.id) { TagEditor(piece.tags, known, onChange = onChange) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    TagEditorDialog("Tags for ${piece.title}", "Add a tag", editor, Modifier.focusRequester(focus), onClose)
}

/** Works like tagging a piece, but choosing among the tags there are. */
@Composable
fun PinnedTagsDialog(pinned: List<String>, known: List<String>, onChange: (List<String>) -> Unit, onClose: () -> Unit) {
    val editor = remember { TagEditor(pinned, known, allowNew = false, onChange) }
    TagEditorDialog("Pinned tags", "Find a tag to pin", editor, onClose = onClose) {
        Text("These come first in your library, and when you tag a piece.", Modifier.padding(bottom = 12.dp))
    }
}

@Composable
private fun TagEditorDialog(title: String, label: String, editor: TagEditor, modifier: Modifier = Modifier, onClose: () -> Unit, above: @Composable () -> Unit = {}) {
    AlertDialog(
        onDismissRequest = onClose,
        modifier = Modifier.safeDrawingPadding(),
        properties = AboveKeyboard,
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                above()
                TagField(editor, label, modifier, onEmptyDone = onClose) {
                    // A fixed height, so that the dialog keeps still while typing.
                    FlowRow(Modifier.fillMaxWidth().height(112.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                        editor.options.forEachIndexed { i, option -> Option(editor, option, i == 0) }
                    }
                }
            }
        },
        confirmButton = { TextButton({ editor.confirm(); onClose() }) { Text("Done") } },
    )
}

/** For use among other fields: suggestions stay on one line. */
@Composable
fun CompactTagField(editor: TagEditor) = TagField(editor, "Add a tag") {
    LazyRow(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(editor.options, key = { _, it -> it.tag }) { i, option -> Option(editor, option, i == 0) }
    }
}

@Composable
private fun TagField(editor: TagEditor, label: String, modifier: Modifier = Modifier, onEmptyDone: (() -> Unit)? = null, options: @Composable () -> Unit) {
    if (editor.tags.isNotEmpty()) ChosenTags(editor)
    OutlinedTextField(
        editor.text, editor::type, modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        // The keyboard stays up, ready for another.
        keyboardActions = KeyboardActions(onDone = {
            if (editor.text.isNotBlank()) editor.confirm() else onEmptyDone?.invoke() ?: defaultKeyboardAction(ImeAction.Done)
        }),
    )
    options()
}

@Composable
private fun Option(editor: TagEditor, option: TagOption, first: Boolean) = FilterChip(
    // The filled one is what Enter will add.
    selected = first && editor.text.isNotBlank(),
    onClick = { editor.add(option.tag) },
    label = { Text(if (option.isNew) "New tag “${option.tag}”" else option.tag) },
    leadingIcon = if (option.isNew) ({ Icon(Icons.Default.Add, null, Modifier.size(18.dp)) }) else null,
)

/** Hold and drag to reorder. */
@Composable
private fun ChosenTags(editor: TagEditor) {
    val haptics = LocalHapticFeedback.current
    val places = remember { mutableStateMapOf<String, Rect>() }
    var dragged by remember { mutableStateOf<String?>(null) }
    /** Where the middle of the dragged tag is, following the finger. */
    var middle by remember { mutableStateOf(Offset.Zero) }

    FlowRow(Modifier.fillMaxWidth().padding(bottom = 4.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
        editor.tags.forEachIndexed { i, tag ->
            key(tag) {
                val lifted = dragged == tag
                Surface(
                    Modifier
                        .onPlaced { places[tag] = it.boundsInParent() }
                        .zIndex(if (lifted) 1f else 0f)
                        .graphicsLayer {
                            val place = places[tag]
                            if (lifted && place != null) {
                                translationX = middle.x - place.center.x
                                translationY = middle.y - place.center.y
                            }
                        }
                        .pointerInput(tag) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    middle = places.getValue(tag).center
                                    dragged = tag
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                },
                                onDragEnd = { dragged = null },
                                onDragCancel = { dragged = null },
                            ) { _, by ->
                                middle += by
                                dropIndex(editor.tags, places, tag, middle)?.let { editor.move(tag, it) }
                            }
                        }
                        .semantics {
                            customActions = listOf(
                                CustomAccessibilityAction("Move earlier") { editor.move(tag, i - 1); true },
                                CustomAccessibilityAction("Move later") { editor.move(tag, i + 1); true },
                            )
                        },
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shadowElevation = if (lifted) 6.dp else 0.dp,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tag, Modifier.weight(1f, fill = false).padding(start = 12.dp), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        IconButton({ editor.remove(tag) }, Modifier.size(40.dp)) { Icon(Icons.Default.Close, "Remove $tag", Modifier.size(18.dp)) }
                    }
                }
            }
        }
    }
}

/** Where to move [tag] when its middle is dragged to [at], or null to leave it. Past halfway counts, or it would flicker. */
internal fun dropIndex(tags: List<String>, places: Map<String, Rect>, tag: String, at: Offset): Int? {
    val from = tags.indexOf(tag)
    val own = places[tag] ?: return null
    val to = tags.indices.firstOrNull { it != from && places[tags[it]]?.contains(at) == true } ?: return null
    val target = places.getValue(tags[to])
    val passed = when {
        target.top >= own.bottom || target.bottom <= own.top -> true
        to > from -> at.x > target.center.x
        else -> at.x < target.center.x
    }
    return to.takeIf { passed }
}
