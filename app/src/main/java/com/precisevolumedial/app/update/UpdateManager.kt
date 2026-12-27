package com.precisevolumedial.app.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import androidx.core.content.IntentCompat
import com.precisevolumedial.app.BuildConfig
import com.precisevolumedial.app.PreciseVolumeDialApplication
import com.precisevolumedial.app.data.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data object CheckFailed : UpdateState
    data class Available(val release: AppRelease, val error: UpdateError? = null) : UpdateState
    data class Downloading(val release: AppRelease, val percent: Int) : UpdateState
    /** Handed to the system installer, which asks the user to confirm. */
    data class Installing(val release: AppRelease) : UpdateState
}

enum class UpdateError { Download, Signature, Install }

/**
 * In-app updates from GitHub releases: check, download and hand the APK to the system installer. Android only
 * accepts it when it is signed with the same key as the installed app.
 */
class UpdateManager(private val context: Context, private val settings: SettingsRepository, private val scope: CoroutineScope) {
    private val client = UpdateClient()
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state
    private val _dialogVisible = MutableStateFlow(false)
    val dialogVisible: StateFlow<Boolean> = _dialogVisible

    private val busy get() = _state.value.let { it is UpdateState.Checking || it is UpdateState.Downloading }

    /** Called when the app opens: at most one silent check a day, and only if the user keeps it on. */
    fun autoCheck() {
        scope.launch {
            val now = System.currentTimeMillis()
            val sinceLast = now - settings.lastUpdateCheck()
            // A negative value means the clock was moved back: check again instead of waiting for it.
            if (settings.settings.first().autoUpdateCheck && sinceLast !in 0 until CheckIntervalMs) check(silent = true)
        }
    }

    fun check(silent: Boolean = false) {
        if (busy) return
        _state.value = UpdateState.Checking
        scope.launch(Dispatchers.IO) {
            try {
                val release = client.latest()
                settings.setLastUpdateCheck(System.currentTimeMillis())
                if (release != null && isNewerVersion(release.version, BuildConfig.VERSION_NAME)) {
                    _state.value = UpdateState.Available(release)
                    _dialogVisible.value = true
                } else {
                    _state.value = UpdateState.UpToDate
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(Tag, "Update check failed", e)
                _state.value = if (silent) UpdateState.Idle else UpdateState.CheckFailed
            }
        }
    }

    fun showDialog() { _dialogVisible.value = true }
    fun hideDialog() { _dialogVisible.value = false }

    fun downloadAndInstall() {
        val release = when (val s = _state.value) {
            is UpdateState.Available -> s.release
            is UpdateState.Installing -> s.release
            else -> return
        }
        _state.value = UpdateState.Downloading(release, 0)
        scope.launch(Dispatchers.IO) {
            val file = File(context.cacheDir, "update.apk")
            var error = UpdateError.Download
            try {
                client.download(release, file) { _state.value = UpdateState.Downloading(release, it) }
                error = UpdateError.Install
                _state.value = UpdateState.Installing(release)
                install(file)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(Tag, "Update failed", e)
                _state.value = UpdateState.Available(release, error)
            } finally {
                file.delete()
            }
        }
    }

    private fun install(file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            // Refuses any APK that is not this same app.
            setAppPackageName(context.packageName)
            setSize(file.length())
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("app", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                // Mutable: the installer adds the result to the intent. It is explicit, so only our receiver gets it.
                val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val result = PendingIntent.getBroadcast(
                    context, id, Intent(context, UpdateReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or mutable,
                )
                session.commit(result.intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    internal fun onInstallStatus(status: Int) {
        val release = (_state.value as? UpdateState.Installing)?.release ?: return
        _state.value = UpdateState.Available(
            release,
            when (status) {
                PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> null
                PackageInstaller.STATUS_FAILURE_CONFLICT -> UpdateError.Signature
                else -> UpdateError.Install
            },
        )
    }

    private companion object {
        const val Tag = "UpdateManager"
        const val CheckIntervalMs = 24 * 60 * 60 * 1000L
    }
}

/** Result of the system installer. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val manager = (context.applicationContext as PreciseVolumeDialApplication).container.updates
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
            val shown = confirm != null && runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
            if (!shown) manager.onInstallStatus(PackageInstaller.STATUS_FAILURE)
            return
        }
        if (status != PackageInstaller.STATUS_SUCCESS) {
            Log.w("UpdateManager", "Install result $status: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        }
        manager.onInstallStatus(status)
    }
}
