package io.github.brnzhg.simplescores.ui

import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.brnzhg.simplescores.R
import io.github.brnzhg.simplescores.sync.SyncManager
import io.github.brnzhg.simplescores.sync.SyncProblem
import io.github.brnzhg.simplescores.sync.SyncStatus
import kotlinx.coroutines.delay

private const val ABOUT_SYNC = "Backs up your library and keeps your devices in step. SimpleScores can only see its own files in your Drive."

/** Shows at a glance whether the library is synced. Tapping it gives the details. */
@Composable
fun SyncButton(sync: SyncManager, onSettings: () -> Unit) {
    val status by sync.status.collectAsStateWithLifecycle()
    val connect = rememberConnect(sync)
    var open by remember { mutableStateOf(false) }
    val label = when {
        !status.enabled -> "Sync with Drive"
        status.running -> "Syncing…"
        status.problem == SyncProblem.SignIn -> "Sign in to sync"
        status.problem == SyncProblem.Offline -> "Offline"
        status.problem == SyncProblem.Failed -> "Sync problem"
        else -> syncedText(status)
    }
    val color = when {
        !status.enabled -> MaterialTheme.colorScheme.primary
        status.needsAttention -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val density = LocalDensity.current
    val wide = with(density) { LocalWindowInfo.current.containerSize.width.toDp() } >= 600.dp

    Box {
        TextButton(
            { open = true }, Modifier.semantics { contentDescription = label },
            colors = ButtonDefaults.textButtonColors(contentColor = color), contentPadding = PaddingValues(horizontal = 12.dp),
        ) {
            Box(Modifier.size(24.dp), Alignment.Center) {
                if (status.running) CircularProgressIndicator(Modifier.size(18.dp), color, strokeWidth = 2.dp)
                else Icon(painterResource(when {
                    !status.enabled || status.lastSuccess == 0L -> R.drawable.ic_cloud
                    status.problem != null -> R.drawable.ic_cloud_off
                    else -> R.drawable.ic_cloud_done
                }), null)
            }
            // A fixed width, so that the search box beside it keeps still.
            if (wide) Text(label, Modifier.padding(start = 8.dp).width(with(density) { 124.sp.toDp() }), maxLines = 1)
        }
        DropdownMenu(open, { open = false }) {
            Column(Modifier.width(320.dp).padding(16.dp, 8.dp), Arrangement.spacedBy(8.dp)) {
                Text(if (status.enabled) "Google Drive" else "Sync with Google Drive", style = MaterialTheme.typography.titleMedium)
                if (status.enabled) status.account?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                Text(
                    detail(status), style = MaterialTheme.typography.bodyMedium,
                    color = if (status.needsAttention) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SyncAction(status, sync, connect)
                    if (status.enabled) TextButton({ open = false; onSettings() }) { Text("Settings") }
                }
            }
        }
    }
}

/** The Google Drive part of the settings screen. */
@Composable
fun SyncSettings(sync: SyncManager) {
    val status by sync.status.collectAsStateWithLifecycle()
    val connect = rememberConnect(sync)
    ListItem(
        supportingContent = { Text(detail(status)) },
        trailingContent = { SyncAction(status, sync, connect) },
    ) { Text(if (!status.enabled) "Sync with Google Drive" else status.account?.let { "Connected as $it" } ?: "Connected") }
    if (status.enabled) TextButton(sync::disconnect, Modifier.padding(horizontal = 8.dp)) { Text("Stop syncing on this device") }
}

@Composable
private fun SyncAction(status: SyncStatus, sync: SyncManager, connect: () -> Unit) = when {
    !status.enabled -> Button(connect) { Text("Connect") }
    status.problem == SyncProblem.SignIn -> Button(connect) { Text("Sign in") }
    else -> OutlinedButton(sync::requestSync, enabled = !status.running) { Text("Sync now") }
}

private val SyncStatus.needsAttention get() = enabled && !running && (problem == SyncProblem.SignIn || problem == SyncProblem.Failed)

@Composable
private fun detail(status: SyncStatus): String = when {
    !status.enabled -> status.message ?: ABOUT_SYNC
    status.running -> "Syncing…"
    status.message != null -> status.message + if (status.lastSuccess > 0) " Last s${syncedText(status).drop(1)}." else ""
    else -> "${syncedText(status)}. Changes sync by themselves."
}

@Composable
private fun rememberConnect(sync: SyncManager): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { sync.onSignInResult(it.data) }
    return { sync.connect { launcher.launch(IntentSenderRequest.Builder(it).build()) } }
}

/** "Synced 5 min. ago", kept up to date while it's on screen. */
@Composable
private fun syncedText(status: SyncStatus): String {
    val now by produceState(System.currentTimeMillis(), status.lastSuccess) {
        while (true) {
            value = System.currentTimeMillis()
            delay(15_000)
        }
    }
    return when {
        status.lastSuccess == 0L -> "Not synced yet"
        now - status.lastSuccess < DateUtils.MINUTE_IN_MILLIS -> "Synced just now"
        else -> "Synced " + DateUtils.getRelativeTimeSpanString(
            status.lastSuccess, now, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE,
        ).toString().replace("Yesterday", "yesterday")
    }
}
