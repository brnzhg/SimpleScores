package io.github.brnzhg.simplescores

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.brnzhg.simplescores.library.LibraryScreen
import io.github.brnzhg.simplescores.library.LibraryViewModel
import io.github.brnzhg.simplescores.library.TrashScreen
import io.github.brnzhg.simplescores.reader.ReaderScreen
import io.github.brnzhg.simplescores.ui.AppTheme
import io.github.brnzhg.simplescores.ui.KeyHandlers
import io.github.brnzhg.simplescores.ui.LocalKeyHandlers
import io.github.brnzhg.simplescores.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    private val app get() = application as App
    private val library: LibraryViewModel by viewModels { viewModelFactory { initializer { LibraryViewModel(app) } } }
    private val keyHandlers = KeyHandlers()
    private var screen by mutableStateOf(LIBRARY)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) importFrom(intent) else screen = savedInstanceState.getString("screen", LIBRARY)
        setContent {
            AppTheme {
                CompositionLocalProvider(LocalKeyHandlers provides keyHandlers) {
                    Surface(color = MaterialTheme.colorScheme.background) { Screens() }
                }
            }
        }
    }

    @Composable
    private fun Screens() {
        val goHome = { screen = LIBRARY }
        BackHandler(screen != LIBRARY) { goHome() }
        val loaded = library.state.collectAsStateWithLifecycle().value.loaded
        when (val current = screen) {
            LIBRARY -> LibraryScreen(app, library, { screen = it.id }, { screen = TRASH }, { screen = SETTINGS })
            TRASH -> TrashScreen(library, goHome)
            SETTINGS -> SettingsScreen(app.settings, app.sync, goHome)
            else -> if (loaded) ReaderScreen(app, current, goHome)
        }
    }

    override fun onStart() {
        super.onStart()
        app.sync.onForeground()
    }

    override fun onStop() {
        super.onStop()
        app.sync.onBackground()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        importFrom(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("screen", screen)
    }

    @SuppressLint("RestrictedApi") // A false alarm: this is Activity's public method.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = keyHandlers.dispatch(event) || super.dispatchKeyEvent(event)

    /** PDFs opened with, or shared to, the app. */
    private fun importFrom(intent: Intent) {
        val uris = when (intent.action) {
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> return
        }
        screen = LIBRARY
        library.import(uris)
    }

    private companion object {
        // Any other value is the id of the piece being read.
        const val LIBRARY = "library"
        const val TRASH = "trash"
        const val SETTINGS = "settings"
    }
}
