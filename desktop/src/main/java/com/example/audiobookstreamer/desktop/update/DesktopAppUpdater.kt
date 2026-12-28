package com.example.audiobookstreamer.desktop.update

import com.example.audiobookstreamer.core.CoreLogger
import com.example.audiobookstreamer.data.update.AppPlatform
import com.example.audiobookstreamer.data.update.AppUpdateState
import com.example.audiobookstreamer.data.update.GitHubReleaseUpdateChecker
import com.example.audiobookstreamer.data.update.ReleaseInfo
import com.example.audiobookstreamer.data.update.UpdateCheckResult
import com.example.audiobookstreamer.desktop.data.DesktopAppPaths
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.util.Properties

object DesktopBuildInfo {
    val VERSION_NAME: String by lazy {
        runCatching {
            val props = Properties()
            DesktopBuildInfo::class.java.classLoader
                ?.getResourceAsStream("version.properties")
                ?.use { props.load(it) }
            props.getProperty("appVersionName")?.trim()?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: "1.2.0"
    }
}

/**
 * Coordinates in-app GitHub Releases update checks, verified `.msi` downloads,
 * and direct Windows MSI in-place upgrade launch (`msiexec /i`).
 */
class DesktopAppUpdater(
    private val paths: DesktopAppPaths,
    private val checker: GitHubReleaseUpdateChecker = GitHubReleaseUpdateChecker(),
    val currentVersionName: String = DesktopBuildInfo.VERSION_NAME
) : Closeable {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    private var checkJob: Job? = null
    private var downloadJob: Job? = null
    private var hasRunStartupCheck = false

    init {
        scope.launch { cleanupStaleUpdateFiles() }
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
            val meta = readMeta()
            if (!manual && meta.lastCheckMs > 0L &&
                (nowMs - meta.lastCheckMs) < GitHubReleaseUpdateChecker.AUTO_CHECK_COOLDOWN_MS
            ) {
                return@launch
            }

            if (manual) {
                _state.value = AppUpdateState.Checking
            }

            when (val result = checker.checkForUpdate(currentVersionName, AppPlatform.WINDOWS_X64)) {
                is UpdateCheckResult.UpToDate -> {
                    writeMeta(meta.copy(lastCheckMs = nowMs))
                    if (manual) {
                        _state.value = AppUpdateState.UpToDate(nowMs)
                    } else if (_state.value is AppUpdateState.Checking) {
                        _state.value = AppUpdateState.Idle
                    }
                }
                is UpdateCheckResult.UpdateAvailable -> {
                    writeMeta(meta.copy(lastCheckMs = nowMs))
                    val showNotice = manual || !meta.skippedVersion.equals(result.release.versionName, ignoreCase = true)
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
            val meta = readMeta()
            writeMeta(meta.copy(skippedVersion = release.versionName))
            _state.value = AppUpdateState.Available(release = release, showNotice = false)
        }
    }

    fun startDownload(release: ReleaseInfo) {
        downloadJob?.cancel()
        downloadJob = scope.launch {
            val targetFile = File(paths.updatesDir, release.assetName)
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
                    onSuccess = { msiFile ->
                        _state.value = AppUpdateState.ReadyToInstall(
                            release = release,
                            installerPath = msiFile.absolutePath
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

    /**
     * Launches the verified Windows `.msi` installer (`msiexec /i`) and invokes [onBeforeExit]
     * so the running app releases locked binaries cleanly during the in-place upgrade.
     */
    fun launchMsiInstallerAndExit(msiPath: String, onBeforeExit: () -> Unit) {
        val msiFile = File(msiPath)
        if (!msiFile.isFile) {
            _state.value = AppUpdateState.Error("Downloaded installer file is missing. Please download again.")
            return
        }
        runCatching {
            ProcessBuilder("msiexec", "/i", msiFile.absolutePath)
                .start()
            onBeforeExit()
        }.onFailure { err ->
            CoreLogger.e(TAG, "Failed launching MSI installer", err)
            _state.value = AppUpdateState.Error("Couldn't launch Windows installer: ${err.message}")
        }
    }

    private data class UpdateMeta(
        val skippedVersion: String = "",
        val lastCheckMs: Long = 0L
    )

    private fun readMeta(): UpdateMeta {
        if (!paths.updateMetaFile.isFile) return UpdateMeta()
        return runCatching {
            val json = JSONObject(paths.updateMetaFile.readText(Charsets.UTF_8))
            UpdateMeta(
                skippedVersion = json.optString("skippedVersion", ""),
                lastCheckMs = json.optLong("lastCheckMs", 0L)
            )
        }.getOrDefault(UpdateMeta())
    }

    private fun writeMeta(meta: UpdateMeta) {
        runCatching {
            paths.updateMetaFile.parentFile?.mkdirs()
            val json = JSONObject().apply {
                put("skippedVersion", meta.skippedVersion)
                put("lastCheckMs", meta.lastCheckMs)
            }
            paths.updateMetaFile.writeText(json.toString(2), Charsets.UTF_8)
        }
    }

    private fun cleanupStaleUpdateFiles() {
        if (!paths.updatesDir.isDirectory) return
        paths.updatesDir.listFiles()?.forEach { file ->
            if (file.name.endsWith(".part") || file.name.endsWith(".msi")) {
                val ageMs = System.currentTimeMillis() - file.lastModified()
                if (file.name.endsWith(".part") || ageMs > STALE_MSI_MAX_AGE_MS) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    override fun close() {
        scope.cancel()
    }

    private companion object {
        const val TAG = "DesktopUpdater"
        const val STALE_MSI_MAX_AGE_MS = 24L * 60L * 60L * 1_000L
    }
}
