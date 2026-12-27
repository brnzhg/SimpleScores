package io.github.brnzhg.simplescores.sync

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import io.github.brnzhg.simplescores.App
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class SyncProblem { SignIn, Offline, Failed }

data class SyncStatus(
    val enabled: Boolean = false,
    val account: String? = null,
    val running: Boolean = false,
    val lastSuccess: Long = 0,
    val problem: SyncProblem? = null,
    val message: String? = null,
)

/** Decides when to sync: on opening the app, shortly after a change, on leaving, and now and then between. */
class SyncManager(private val app: App) {
    private val prefs = app.getSharedPreferences("sync", Context.MODE_PRIVATE)
    private val baseFile = File(app.filesDir, "sync/base.json")
    private val google = Identity.getAuthorizationClient(app)
    private val mutex = Mutex()
    private var polling: Job? = null

    private val _status = MutableStateFlow(
        SyncStatus(prefs.getBoolean("enabled", false), prefs.getString("email", null), lastSuccess = prefs.getLong("lastSuccess", 0)),
    )
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    @OptIn(FlowPreview::class)
    suspend fun watchForChanges() = app.library.localChanges.debounce(CHANGE_DELAY_MS).collect { requestSync() }

    fun onForeground() {
        polling?.cancel()
        polling = app.scope.launch {
            while (true) {
                sync()
                delay(POLL_MS)
            }
        }
    }

    /** Android may stop the app at any time from here, so the last changes are left to WorkManager. */
    fun onBackground() {
        polling?.cancel()
        if (!status.value.enabled) return
        val work = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            .setInitialDelay(3, TimeUnit.SECONDS).build()
        WorkManager.getInstance(app).enqueueUniqueWork("sync", ExistingWorkPolicy.REPLACE, work)
    }

    fun requestSync() {
        app.scope.launch { sync() }
    }

    /** Asks Google for access. [launch] shows its sign-in screen, if one is needed. */
    fun connect(launch: (PendingIntent) -> Unit) {
        app.scope.launch {
            _status.update { it.copy(message = null) }
            try {
                val result = google.authorize(request).await()
                val signIn = result.pendingIntent
                if (result.hasResolution() && signIn != null) launch(signIn) else onConnected()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                signInFailed(e)
            }
        }
    }

    fun onSignInResult(data: Intent?) {
        try {
            if (google.getAuthorizationResultFromIntent(data!!).accessToken == null) throw IOException("No access was granted")
        } catch (e: Exception) {
            signInFailed(e)
            return
        }
        onConnected()
    }

    private fun signInFailed(e: Exception) {
        Log.w(TAG, "Sign-in failed", e)
        _status.update { it.copy(message = "Google sign-in didn't finish. (${e.message})") }
    }

    private fun onConnected() {
        prefs.edit { putBoolean("enabled", true) }
        _status.update { it.copy(enabled = true, problem = null, message = null) }
        requestSync()
    }

    fun disconnect() {
        app.scope.launch {
            mutex.withLock {
                prefs.edit { clear() }
                baseFile.delete()
                _status.value = SyncStatus()
            }
            WorkManager.getInstance(app).cancelUniqueWork("sync")
        }
    }

    /** Returns what went wrong, if anything. */
    suspend fun sync(): SyncProblem? = mutex.withLock {
        if (!status.value.enabled) return null
        _status.update { it.copy(running = true) }
        try {
            val drive = DriveRemote(::token)
            val account = drive.account()
            // What was synced with one account says nothing about another.
            if (prefs.getString("account", null) != account.id) baseFile.delete()
            prefs.edit { putString("account", account.id).putString("email", account.email) }
            _status.update { it.copy(account = account.email) }

            SyncEngine(app.library, drive, baseFile, deviceName()).run()
            val now = System.currentTimeMillis()
            prefs.edit { putLong("lastSuccess", now) }
            _status.update { it.copy(running = false, lastSuccess = now, problem = null, message = null) }
            null
        } catch (e: CancellationException) {
            _status.update { it.copy(running = false) }
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Sync failed", e)
            val (problem, message) = when (e) {
                is SignInNeeded -> SyncProblem.SignIn to "Sign in again to keep syncing"
                is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException ->
                    SyncProblem.Offline to "Offline. Changes will sync when you're back online."
                else -> SyncProblem.Failed to "Sync didn't finish, and will be tried again. (${e.message?.take(160)})"
            }
            _status.update { it.copy(running = false, problem = problem, message = message) }
            problem
        }
    }

    private suspend fun token(rejected: String?): String {
        if (rejected != null) google.clearToken(ClearTokenRequest.builder().setToken(rejected).build()).await()
        val result = try {
            google.authorize(request).await()
        } catch (e: com.google.android.gms.common.api.ApiException) {
            // 7 is NETWORK_ERROR
            throw if (e.statusCode == 7) java.net.ConnectException(e.message) else IOException(e)
        }
        if (result.hasResolution()) throw SignInNeeded()
        return result.accessToken ?: throw SignInNeeded()
    }

    private fun deviceName(): String =
        Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL

    private companion object {
        const val TAG = "Sync"
        const val CHANGE_DELAY_MS = 4_000L
        const val POLL_MS = 120_000L
        /** Only files this app made or was given, not the rest of the person's Drive. */
        val request: AuthorizationRequest =
            AuthorizationRequest.builder().setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.file"))).build()
    }
}

class SyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = when ((applicationContext as App).sync.sync()) {
        null, SyncProblem.SignIn -> Result.success()
        else -> if (runAttemptCount < 5) Result.retry() else Result.success()
    }
}

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { continuation.resume(it) }
    addOnFailureListener { continuation.resumeWithException(it) }
}
