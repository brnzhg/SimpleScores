package io.github.brnzhg.simplescores.ui

import android.view.KeyEvent
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.isSystemInDarkTheme
import android.os.Build
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.window.DialogProperties

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val colors = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colors, content = content)
}

/** Keys reach the most recently added handler before anything else on screen sees them. */
class KeyHandlers {
    private val handlers = mutableListOf<(KeyEvent) -> Boolean>()
    fun add(handler: (KeyEvent) -> Boolean) { handlers += handler }
    fun remove(handler: (KeyEvent) -> Boolean) { handlers -= handler }
    fun dispatch(event: KeyEvent): Boolean = handlers.lastOrNull()?.invoke(event) ?: false
}

val LocalKeyHandlers = staticCompositionLocalOf<KeyHandlers> { error("No KeyHandlers") }

@Composable
fun KeyHandler(handler: (KeyEvent) -> Boolean) {
    val handlers = LocalKeyHandlers.current
    val current by rememberUpdatedState(handler)
    DisposableEffect(handlers) {
        val stable: (KeyEvent) -> Boolean = { current(it) }
        handlers.add(stable)
        onDispose { handlers.remove(stable) }
    }
}

/** For dialogs with text fields. With safeDrawingPadding(), keeps their buttons clear of the keyboard. */
val AboveKeyboard = DialogProperties(decorFitsSystemWindows = false)

@Composable
fun TextDialog(title: String, label: String, initial: String, confirm: String, onClose: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onClose,
        modifier = Modifier.safeDrawingPadding(),
        properties = AboveKeyboard,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, Modifier.focusRequester(focus), label = { Text(label) }, singleLine = true) },
        confirmButton = { TextButton({ onClose(); onConfirm(text.trim()) }, enabled = text.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

@Composable
fun ConfirmDialog(title: String, message: String, confirm: String, onClose: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = { TextButton({ onClose(); onConfirm() }) { Text(confirm) } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}
