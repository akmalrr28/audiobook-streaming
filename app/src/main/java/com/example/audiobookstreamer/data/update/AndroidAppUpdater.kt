package com.example.audiobookstreamer.data.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.audiobookstreamer.BuildConfig
import com.example.audiobookstreamer.data.preferences.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Coordinates in-app GitHub Releases update checks, verified `.apk` downloads,
 * and native Android PackageInstaller handoff via [FileProvider].
 */
class AndroidAppUpdater(
    context: Context,
    private val settingsRepository: SettingsRepository,
    private val checker: GitHubReleaseUpdateChecker = GitHubReleaseUpdateChecker(),
    val currentVersionName: String = BuildConfig.VERSION_NAME
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val updatesDir = File(appContext.cacheDir, UPDATES_DIR_NAME)

    private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    private var checkJob: Job? = null
    private var downloadJob: Job? = null
    private var hasRunStartupCheck = false

    init {
        scope.launch(Dispatchers.IO) {
            cleanupStaleUpdateFiles()
        }
    }

    fun checkForUpdatesIfDue() {
        if (hasRunStartupCheck) return
        hasRunStartupCheck = true
        checkForUpdates(manual = false)
    }

    fun checkForUpdates(manual: Boolean) {
        if (_state.value is AppUpdateState.Downloading || _state.value is AppUpdateState.Verifying) {
            return
        }
        checkJob?.cancel()
        checkJob = scope.launch {
            val nowMs = System.currentTimeMillis()
            if (!manual) {
                val lastCheckMs = runCatching { settingsRepository.getLastUpdateCheckMs() }.getOrDefault(0L)
                if (lastCheckMs > 0L && (nowMs - lastCheckMs) < GitHubReleaseUpdateChecker.AUTO_CHECK_COOLDOWN_MS) {
                    return@launch
                }
            }

            if (manual) {
                _state.value = AppUpdateState.Checking
            }

            when (val result = checker.checkForUpdate(currentVersionName, AppPlatform.ANDROID)) {
                is UpdateCheckResult.UpToDate -> {
                    runCatching { settingsRepository.saveLastUpdateCheckMs(nowMs) }
                    if (manual) {
                        _state.value = AppUpdateState.UpToDate(nowMs)
                    } else if (_state.value is AppUpdateState.Checking) {
                        _state.value = AppUpdateState.Idle
                    }
                }
                is UpdateCheckResult.UpdateAvailable -> {
                    runCatching { settingsRepository.saveLastUpdateCheckMs(nowMs) }
                    val skipped = runCatching { settingsRepository.getSkippedUpdateVersion() }.getOrDefault("")
                    val showNotice = manual || !skipped.equals(result.release.versionName, ignoreCase = true)
                    _state.value = AppUpdateState.Available(
                        release = result.release,
                        showNotice = showNotice
                    )
                }
                is UpdateCheckResult.Error -> {
                    if (manual) {
                        _state.value = AppUpdateState.Error(result.message)
                    }
                }
            }
        }
    }

    fun openAvailableNotice() {
        val current = _state.value
        if (current is AppUpdateState.Available) {
            _state.value = current.copy(showNotice = true)
        }
    }

    fun dismissNotice() {
        val current = _state.value
        when (current) {
            is AppUpdateState.Available -> _state.value = current.copy(showNotice = false)
            is AppUpdateState.ReadyToInstall -> _state.value = AppUpdateState.Available(
                release = current.release,
                showNotice = false
            )
            is AppUpdateState.Error -> {
                val failedRelease = current.release
                _state.value = if (failedRelease != null) {
                    AppUpdateState.Available(release = failedRelease, showNotice = false)
                } else {
                    AppUpdateState.Idle
                }
            }
            else -> Unit
        }
    }

    fun skipVersion(release: ReleaseInfo) {
        scope.launch {
            runCatching { settingsRepository.saveSkippedUpdateVersion(release.versionName) }
            _state.value = AppUpdateState.Available(release = release, showNotice = false)
        }
    }

    fun startDownload(release: ReleaseInfo) {
        downloadJob?.cancel()
        downloadJob = scope.launch {
            val targetFile = File(updatesDir, release.assetName)
            _state.value = AppUpdateState.Downloading(
                release = release,
                downloadedBytes = 0L,
                totalBytes = release.assetSizeBytes
            )
            try {
                val result = checker.downloadAndVerify(
                    release = release,
                    targetFile = targetFile,
                    onProgress = { downloaded, total ->
                        _state.value = AppUpdateState.Downloading(
                            release = release,
                            downloadedBytes = downloaded,
                            totalBytes = total
                        )
                    },
                    onVerifying = {
                        _state.value = AppUpdateState.Verifying(release)
                    }
                )
                result.fold(
                    onSuccess = { apkFile ->
                        val canInstall = canRequestPackageInstalls()
                        _state.value = AppUpdateState.ReadyToInstall(
                            release = release,
                            installerPath = apkFile.absolutePath,
                            needsInstallPermission = !canInstall
                        )
                    },
                    onFailure = { err ->
                        _state.value = AppUpdateState.Error(
                            message = err.message ?: "Failed to download update.",
                            release = release
                        )
                    }
                )
            } catch (_: CancellationException) {
                _state.value = AppUpdateState.Available(release = release, showNotice = true)
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
    }

    fun canRequestPackageInstalls(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appContext.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun refreshInstallPermissionState() {
        val current = _state.value
        if (current is AppUpdateState.ReadyToInstall) {
            _state.value = current.copy(needsInstallPermission = !canRequestPackageInstalls())
        }
    }

    /**
     * Launches the Android system package installer directly for the downloaded APK,
     * or opens the per-app "Install unknown apps" permission toggle if not yet granted.
     *
     * @return `true` if the APK installer was launched; `false` if permission settings were opened.
     */
    fun launchInstallerOrPermission(activityContext: Context, apkPath: String): Boolean {
        val apkFile = File(apkPath)
        if (!apkFile.isFile) {
            _state.value = AppUpdateState.Error("Downloaded update file is missing. Please download again.")
            return false
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !canRequestPackageInstalls()) {
            val current = _state.value
            if (current is AppUpdateState.ReadyToInstall) {
                _state.value = current.copy(needsInstallPermission = true)
            }
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${appContext.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            activityContext.startActivity(settingsIntent)
            return false
        }

        val contentUri = FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activityContext.startActivity(installIntent)
        return true
    }

    private fun cleanupStaleUpdateFiles() {
        if (!updatesDir.isDirectory) return
        updatesDir.listFiles()?.forEach { file ->
            if (file.name.endsWith(".part") || file.name.endsWith(".apk")) {
                val ageMs = System.currentTimeMillis() - file.lastModified()
                if (file.name.endsWith(".part") || ageMs > STALE_APK_MAX_AGE_MS) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    private companion object {
        const val UPDATES_DIR_NAME = "updates"
        const val STALE_APK_MAX_AGE_MS = 24L * 60L * 60L * 1_000L
    }
}
