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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.activity.compose.LocalActivity
import androidx.compose.ui.platform.LocalView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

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

/** Without this, a dialog over the full-screen reader brings the system bars back. */
@Composable
private fun StayFullScreen() {
    val dialog = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    val activity = LocalActivity.current?.window ?: return
    LaunchedEffect(dialog) {
        val bars = WindowInsetsCompat.Type.systemBars()
        val fullScreen = ViewCompat.getRootWindowInsets(activity.decorView)?.isVisible(WindowInsetsCompat.Type.statusBars()) == false
        if (fullScreen) WindowCompat.getInsetsController(dialog, dialog.decorView).hide(bars)
    }
}

/** For dialogs with text fields. With safeDrawingPadding(), keeps their buttons clear of the keyboard. */
val AboveKeyboard = DialogProperties(decorFitsSystemWindows = false)

@Composable
fun TextDialog(title: String, label: String, initial: String, confirm: String, onClose: () -> Unit, onConfirm: (String) -> Unit) {
    // Selected, so that typing replaces it.
    var text by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onClose,
        modifier = Modifier.safeDrawingPadding(),
        properties = AboveKeyboard,
        title = { Text(title) },
        text = { StayFullScreen(); OutlinedTextField(text, { text = it }, Modifier.focusRequester(focus), label = { Text(label) }, singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions { if (text.text.isNotBlank()) { onClose(); onConfirm(text.text.trim()) } }) },
        confirmButton = { TextButton({ onClose(); onConfirm(text.text.trim()) }, enabled = text.text.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

@Composable
fun ConfirmDialog(title: String, message: String, confirm: String, onClose: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = { StayFullScreen(); Text(message) },
        confirmButton = { TextButton({ onClose(); onConfirm() }) { Text(confirm) } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}
