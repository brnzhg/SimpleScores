package io.github.brnzhg.simplescores.ui

import android.text.format.DateUtils
import android.view.KeyEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.brnzhg.simplescores.data.Settings
import io.github.brnzhg.simplescores.data.SettingsStore
import io.github.brnzhg.simplescores.sync.SyncManager
import io.github.brnzhg.simplescores.sync.SyncProblem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(store: SettingsStore, sync: SyncManager, onBack: () -> Unit) {
    val settings by store.state.collectAsStateWithLifecycle()
    /** True while waiting for the "next page" key, false for "previous page". */
    var learning by remember { mutableStateOf<Boolean?>(null) }

    KeyHandler { event ->
        val forNext = learning
        if (forNext == null || event.keyCode == KeyEvent.KEYCODE_BACK) return@KeyHandler false
        // Act on release, so that the release isn't taken as a press on this screen.
        if (event.action == KeyEvent.ACTION_UP) {
            store.update { it.withKey(event.keyCode, forNext) }
            learning = null
        }
        true
    }

    Scaffold(topBar = {
        TopAppBar({ Text("Settings") }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
            SyncSettings(sync)

            Heading("Reading")
            Toggle("Half-page turns", "The top of the next page appears while you finish the current one", settings.halfTurns) { on -> store.update { it.copy(halfTurns = on) } }
            Toggle("Two pages in landscape", null, settings.twoPagesInLandscape) { on -> store.update { it.copy(twoPagesInLandscape = on) } }
            Toggle("Draw with finger", "Fingers draw instead of turning pages. A pen always draws.", settings.drawWithFinger) { on -> store.update { it.copy(drawWithFinger = on) } }

            Heading("Pedal")
            PedalKey("Next page", settings.nextKeys, learning == true) { learning = if (learning == true) null else true }
            PedalKey("Previous page", settings.previousKeys, learning == false) { learning = if (learning == false) null else false }
            TextButton({
                learning = null
                store.update { it.copy(nextKeys = Settings.defaultNextKeys, previousKeys = Settings.defaultPreviousKeys) }
            }, Modifier.padding(horizontal = 8.dp)) { Text("Reset pedal") }
        }
    }
}

@Composable
private fun SyncSettings(sync: SyncManager) {
    val status by sync.status.collectAsStateWithLifecycle()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { sync.onSignInResult(it.data) }
    val connect = { sync.connect { launcher.launch(IntentSenderRequest.Builder(it).build()) } }

    Heading("Google Drive")
    if (!status.enabled) {
        ListItem(
            supportingContent = { Text(status.message ?: "Backs up your library and keeps your devices in step. SimpleScores can only see its own files in your Drive.") },
            trailingContent = { Button(connect, enabled = !status.running) { Text("Connect") } },
        ) { Text("Sync with Google Drive") }
    } else {
        ListItem(
            supportingContent = {
                Text(status.message ?: when {
                    status.running -> "Syncing…"
                    status.lastSuccess == 0L -> "Not synced yet"
                    else -> "Last synced " + DateUtils.getRelativeTimeSpanString(status.lastSuccess, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString().replaceFirstChar { it.lowercase() }
                })
            },
            trailingContent = {
                if (status.problem == SyncProblem.SignIn) Button(connect) { Text("Sign in") }
                else OutlinedButton(sync::requestSync, enabled = !status.running) { Text("Sync now") }
            },
        ) { Text(status.account?.let { "Connected as $it" } ?: "Connected") }
        TextButton(sync::disconnect, Modifier.padding(horizontal = 8.dp)) { Text("Stop syncing on this device") }
    }
}

@Composable
private fun Heading(text: String) =
    Text(text, Modifier.padding(16.dp, 24.dp, 16.dp, 8.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

@Composable
private fun Toggle(title: String, detail: String?, on: Boolean, onChange: (Boolean) -> Unit) = ListItem(
    modifier = Modifier.clickable { onChange(!on) },
    supportingContent = detail?.let { { Text(it) } },
    trailingContent = { Switch(on, onChange) },
) { Text(title) }

@Composable
private fun PedalKey(title: String, keys: Set<Int>, learning: Boolean, onLearn: () -> Unit) = ListItem(
    supportingContent = {
        Text(if (learning) "Press the pedal now…" else keys.sorted().joinToString(", ") { keyName(it) })
    },
    trailingContent = { OutlinedButton(onLearn) { Text(if (learning) "Cancel" else "Assign") } },
) { Text(title) }

private fun keyName(key: Int) = KeyEvent.keyCodeToString(key).removePrefix("KEYCODE_").removePrefix("DPAD_")
    .replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
