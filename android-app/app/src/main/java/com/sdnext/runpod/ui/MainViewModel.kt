package com.sdnext.runpod.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sdnext.runpod.data.AppConfig
import com.sdnext.runpod.data.GallerySaver
import com.sdnext.runpod.data.GpuCandidate
import com.sdnext.runpod.data.GpuTier
import com.sdnext.runpod.data.MainTab
import com.sdnext.runpod.data.ModelProfile
import com.sdnext.runpod.data.PodLogEvent
import com.sdnext.runpod.data.PodLogFilter
import com.sdnext.runpod.data.PodLogLine
import com.sdnext.runpod.data.RemoteMediaItem
import com.sdnext.runpod.data.RunPodClient
import com.sdnext.runpod.data.RunPodPod
import com.sdnext.runpod.data.VaultStore
import com.sdnext.runpod.data.WebDavClient
import com.sdnext.runpod.data.WebUiProbeState
import com.sdnext.runpod.data.filterPodLogLines
import com.sdnext.runpod.service.PodMonitorService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class MainUiState(
    val config: AppConfig = AppConfig(),
    val selectedTab: MainTab = MainTab.PODS,
    val pods: List<RunPodPod> = emptyList(),
    val gpus: List<GpuCandidate> = emptyList(),
    val isLoadingPods: Boolean = false,
    val isLoadingGpus: Boolean = false,
    val isProvisioning: Boolean = false,
    val podActionInFlightId: String? = null,
    val webUiProbe: WebUiProbeState = WebUiProbeState.IDLE,
    val bootElapsedSec: Int = 0,
    val bootWarning: String? = null,
    val webUiReloadToken: Int = 0,
    val isWebUiFullscreen: Boolean = false,
    val galleryItems: List<RemoteMediaItem> = emptyList(),
    val isLoadingGallery: Boolean = false,
    val isSyncingGallery: Boolean = false,
    val statusBanner: String? = null,
    val errorMessage: String? = null,
    val isTestingApiKey: Boolean = false,
    val apiKeyTestStatus: String? = null,
    val logPodId: String = "",
    val logLines: List<PodLogLine> = emptyList(),
    val isLogStreaming: Boolean = false,
    val logFilter: PodLogFilter = PodLogFilter.ALL,
    val logStatus: String? = null,
    val logError: String? = null,
    val showLogsModal: Boolean = false,
    val sdnextFileLog: String = "",
    val isLoadingSdnextFileLog: Boolean = false
) {
    val activePod: RunPodPod?
        get() = pods.firstOrNull { it.id == config.activePodId }
            ?: pods.firstOrNull { it.isRunning }
            ?: pods.firstOrNull()

    val currentPhaseSummary: String?
        get() = RunPodClient.extractBootPhase(logLines)

    val resolvedWebUiUrl: String
        get() {
            val manual = config.manualWebUiUrl.trim()
            if (manual.isNotBlank()) return manual
            val pod = activePod
            return pod?.webUiUrl ?: ""
        }

    val resolvedWebDavUrl: String
        get() {
            val manual = config.manualWebUiUrl.trim()
            if (manual.isNotBlank() && manual.contains("-7860.")) {
                return manual.replace("-7860.", "-7861.")
            }
            return activePod?.webDavUrl.orEmpty()
        }
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val vault = VaultStore(application)
    private val runPod = RunPodClient()
    val webDav = WebDavClient()

    private val _uiState = MutableStateFlow(MainUiState(config = vault.load()))
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastEvents = _toastEvents.asSharedFlow()

    private var probeJob: Job? = null
    private var logJob: Job? = null
    private var podsAutoRefreshJob: Job? = null
    private var provisionJob: Job? = null
    private var logSeq = 0L

    init {
        val cfg = _uiState.value.config
        if (cfg.runpodApiKey.isNotBlank()) {
            refreshPods(autoJumpIfReady = false)
            startPodsAutoRefresh()
        } else if (cfg.manualWebUiUrl.isNotBlank()) {
            selectTab(MainTab.WEBUI)
            startWebUiPolling()
        }
    }

    fun selectTab(tab: MainTab) {
        _uiState.update { it.copy(selectedTab = tab) }
        when (tab) {
            MainTab.WEBUI -> {
                podsAutoRefreshJob?.cancel()
                startWebUiPolling()
                _uiState.value.activePod?.id?.let { ensureLogStreamForPod(it) }
            }
            MainTab.GALLERY -> {
                podsAutoRefreshJob?.cancel()
                refreshGallery()
            }
            MainTab.PODS -> {
                if (_uiState.value.config.runpodApiKey.isNotBlank()) {
                    refreshPods(false)
                    startPodsAutoRefresh()
                }
            }
            MainTab.SETTINGS -> podsAutoRefreshJob?.cancel()
        }
    }

    private fun startPodsAutoRefresh() {
        podsAutoRefreshJob?.cancel()
        podsAutoRefreshJob = viewModelScope.launch {
            while (isActive) {
                delay(10_000)
                val s = _uiState.value
                if (s.selectedTab != MainTab.PODS || s.config.runpodApiKey.isBlank()) break
                refreshPods(autoJumpIfReady = false, silent = true)
            }
        }
    }

    fun setFullscreen(fullscreen: Boolean) {
        _uiState.update { it.copy(isWebUiFullscreen = fullscreen) }
    }

    fun updateConfig(transform: (AppConfig) -> AppConfig, persist: Boolean = true) {
        _uiState.update { state ->
            val updated = transform(state.config)
            if (persist) vault.save(updated)
            state.copy(config = updated)
        }
    }

    fun saveSettings(newConfig: AppConfig) {
        val cleaned = newConfig.copy(
            runpodApiKey = RunPodClient.sanitizeApiKey(newConfig.runpodApiKey),
            hfToken = newConfig.hfToken.trim(),
            civitaiToken = newConfig.civitaiToken.trim()
        )
        vault.save(cleaned)
        _uiState.update { it.copy(config = cleaned, errorMessage = null, apiKeyTestStatus = null) }
        emitToast("Settings saved securely")
        if (cleaned.runpodApiKey.isNotBlank()) {
            refreshPods(false)
            if (_uiState.value.selectedTab == MainTab.PODS) startPodsAutoRefresh()
        }
    }

    fun testRunPodKey(rawKey: String) {
        val clean = RunPodClient.sanitizeApiKey(rawKey)
        if (clean.isBlank()) {
            _uiState.update { it.copy(apiKeyTestStatus = "Enter a RunPod API key first.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isTestingApiKey = true, apiKeyTestStatus = null, errorMessage = null) }
            runPod.verifyApiKey(clean)
                .onSuccess { accountId ->
                    _uiState.update { state ->
                        val updatedConfig = state.config.copy(runpodApiKey = clean)
                        vault.save(updatedConfig)
                        state.copy(
                            config = updatedConfig,
                            isTestingApiKey = false,
                            apiKeyTestStatus = "Connected (Account: $accountId)"
                        )
                    }
                    emitToast("RunPod API key verified and saved")
                    refreshPods(false)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isTestingApiKey = false,
                            apiKeyTestStatus = "Error: ${err.message ?: "Verification failed"}"
                        )
                    }
                }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun refreshPods(autoJumpIfReady: Boolean = false, silent: Boolean = false) {
        val apiKey = _uiState.value.config.runpodApiKey
        if (apiKey.isBlank()) {
            _uiState.update { it.copy(pods = emptyList(), isLoadingPods = false) }
            return
        }
        viewModelScope.launch {
            if (!silent) {
                _uiState.update { it.copy(isLoadingPods = true, errorMessage = null) }
            }
            runPod.fetchMyPods(apiKey)
                .onSuccess { pods ->
                    _uiState.update { s ->
                        val activeId = s.config.activePodId.takeIf { id -> pods.any { it.id == id } }
                            ?: pods.firstOrNull { it.isRunning }?.id
                            ?: pods.firstOrNull()?.id.orEmpty()
                        if (activeId != s.config.activePodId) {
                            vault.setActivePodId(activeId)
                        }
                        s.copy(
                            pods = pods,
                            isLoadingPods = false,
                            config = s.config.copy(activePodId = activeId)
                        )
                    }
                    val active = _uiState.value.activePod
                    if (active != null) {
                        ensureLogStreamForPod(active.id)
                    }
                    if (active != null && active.isRunning) {
                        val probe = runPod.probeWebUi(active.webUiUrl, _uiState.value.config.gradioAuth)
                        _uiState.update { it.copy(webUiProbe = probe) }
                        val statusSub = if (probe == WebUiProbeState.READY || probe == WebUiProbeState.AUTH_REQUIRED) {
                            "$${String.format("%.2f", active.costPerHr)}/hr • Tap to open WebUI"
                        } else {
                            "$${String.format("%.2f", active.costPerHr)}/hr • Booting SD.Next"
                        }
                        PodMonitorService.start(
                            getApplication(),
                            active.id,
                            "SD.Next • ${active.gpuDisplayName}",
                            statusSub
                        )
                        if (autoJumpIfReady) {
                            openPodInWebUi(active.id)
                        }
                    } else {
                        PodMonitorService.stop(getApplication())
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingPods = false,
                            errorMessage = if (silent) it.errorMessage else (err.message ?: "Failed to load pods")
                        )
                    }
                }
        }
    }

    fun refreshAvailableGpus() {
        val cfg = _uiState.value.config
        if (cfg.runpodApiKey.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Enter your RunPod API Key in Settings first.") }
            return
        }
        val tier = GpuTier.fromId(cfg.defaultGpuTier)
        val profile = ModelProfile.fromId(cfg.modelProfile)
        val minVram = if (tier == GpuTier.AUTO) profile.recommendedVramGb else tier.minVramGb
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingGpus = true, errorMessage = null) }
            runPod.fetchAvailableGpus(cfg.runpodApiKey, minVram, cfg.maxUsdPerHr, cfg.cloudType)
                .onSuccess { list ->
                    _uiState.update { it.copy(gpus = list, isLoadingGpus = false) }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoadingGpus = false, errorMessage = err.message ?: "GPU query failed") }
                }
        }
    }

    fun cancelProvisioning() {
        provisionJob?.cancel()
        provisionJob = null
        _uiState.update { it.copy(isProvisioning = false, statusBanner = null) }
        emitToast("GPU auto-retry cancelled")
    }

    fun provisionBestOrSelectedGpu(selectedGpu: GpuCandidate? = null) {
        val initialCfg = _uiState.value.config
        if (initialCfg.runpodApiKey.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Add your RunPod API Key in Settings first.") }
            return
        }
        provisionJob?.cancel()
        provisionJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isProvisioning = true,
                    errorMessage = null,
                    statusBanner = "Selecting optimal RunPod GPU..."
                )
            }
            var attempt = 1
            while (isActive) {
                val cfg = _uiState.value.config
                val tier = GpuTier.fromId(cfg.defaultGpuTier)
                val profile = ModelProfile.fromId(cfg.modelProfile)
                val minVram = if (tier == GpuTier.AUTO) profile.recommendedVramGb else tier.minVramGb

                val candidatesResult = if (selectedGpu != null) {
                    Result.success(listOf(selectedGpu))
                } else {
                    runPod.fetchAvailableGpus(cfg.runpodApiKey, minVram, cfg.maxUsdPerHr, cfg.cloudType)
                }

                if (candidatesResult.isFailure) {
                    val msg = candidatesResult.exceptionOrNull()?.message ?: "GPU query failed"
                    if (msg.contains("401") || msg.contains("403") || msg.contains("Unauthorized", ignoreCase = true)) {
                        _uiState.update {
                            it.copy(isProvisioning = false, statusBanner = null, errorMessage = msg)
                        }
                        return@launch
                    }
                    _uiState.update {
                        it.copy(statusBanner = "Attempt #$attempt query failed ($msg) — retrying in 5s...")
                    }
                    attempt++
                    delay(5_000L)
                    continue
                }
                val candidates = candidatesResult.getOrDefault(emptyList())

                if (candidates.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            statusBanner = "No GPUs >= ${minVram}GB under $${String.format("%.2f", cfg.maxUsdPerHr)}/hr (${cfg.cloudType}) — retrying in 5s (attempt #$attempt)..."
                        )
                    }
                    attempt++
                    delay(5_000L)
                    continue
                }

                var lastDeployErr: String? = null
                for (gpu in candidates.take(5)) {
                    if (!isActive) return@launch
                    _uiState.update {
                        it.copy(statusBanner = "Deploying ${gpu.displayName} ($${String.format("%.2f", gpu.pricePerHr)}/hr)...")
                    }
                    val createRes = runPod.createPod(cfg, gpu)
                    if (createRes.isSuccess) {
                        val podId = createRes.getOrThrow()
                        vault.setActivePodId(podId)
                        _uiState.update {
                            it.copy(
                                isProvisioning = false,
                                statusBanner = "Pod $podId created! Booting SD.Next...",
                                config = it.config.copy(activePodId = podId, manualWebUiUrl = ""),
                                selectedTab = MainTab.WEBUI,
                                webUiProbe = WebUiProbeState.BOOTING,
                                bootElapsedSec = 0
                            )
                        }
                        PodMonitorService.start(
                            getApplication(),
                            podId,
                            "SD.Next Booting • ${gpu.displayName}",
                            "$${String.format("%.2f", gpu.pricePerHr)}/hr • Installing stack"
                        )
                        ensureLogStreamForPod(podId, forceRestart = true)
                        refreshPods(false)
                        startWebUiPolling()
                        return@launch
                    } else {
                        val errMsg = createRes.exceptionOrNull()?.message ?: "Pod deployment failed"
                        if (errMsg.contains("401") || errMsg.contains("403") || errMsg.contains("Unauthorized", ignoreCase = true)) {
                            _uiState.update {
                                it.copy(isProvisioning = false, statusBanner = null, errorMessage = errMsg)
                            }
                            return@launch
                        }
                        lastDeployErr = errMsg
                    }
                }

                _uiState.update {
                    it.copy(
                        statusBanner = "${lastDeployErr ?: "No GPU capacity right now"} — retrying in 5s (attempt #$attempt)..."
                    )
                }
                attempt++
                delay(5_000L)
            }
        }
    }

    fun openPodInWebUi(podId: String) {
        podsAutoRefreshJob?.cancel()
        vault.setActivePodId(podId)
        _uiState.update {
            it.copy(
                config = it.config.copy(activePodId = podId, manualWebUiUrl = ""),
                selectedTab = MainTab.WEBUI,
                webUiProbe = WebUiProbeState.BOOTING,
                bootElapsedSec = 0
            )
        }
        ensureLogStreamForPod(podId)
        startWebUiPolling()
    }

    fun resumePod(podId: String) {
        val apiKey = _uiState.value.config.runpodApiKey
        viewModelScope.launch {
            _uiState.update { it.copy(podActionInFlightId = podId, errorMessage = null) }
            runPod.resumePod(apiKey, podId)
                .onSuccess {
                    emitToast("Resuming pod $podId...")
                    openPodInWebUi(podId)
                    refreshPods(false)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "Resume failed") }
                }
            _uiState.update { it.copy(podActionInFlightId = null) }
        }
    }

    fun stopPod(podId: String) {
        val apiKey = _uiState.value.config.runpodApiKey
        viewModelScope.launch {
            _uiState.update { it.copy(podActionInFlightId = podId, errorMessage = null) }
            runPod.stopPod(apiKey, podId)
                .onSuccess {
                    emitToast("Pod $podId stopped")
                    PodMonitorService.stop(getApplication())
                    refreshPods(false)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "Stop failed") }
                }
            _uiState.update { it.copy(podActionInFlightId = null) }
        }
    }

    fun terminatePod(podId: String) {
        val apiKey = _uiState.value.config.runpodApiKey
        viewModelScope.launch {
            _uiState.update { it.copy(podActionInFlightId = podId, errorMessage = null) }
            runPod.terminatePod(apiKey, podId)
                .onSuccess {
                    emitToast("Pod $podId terminated")
                    if (_uiState.value.config.activePodId == podId) {
                        vault.setActivePodId("")
                        PodMonitorService.stop(getApplication())
                    }
                    refreshPods(false)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "Terminate failed") }
                }
            _uiState.update { it.copy(podActionInFlightId = null) }
        }
    }

    fun startWebUiPolling() {
        probeJob?.cancel()
        val url = _uiState.value.resolvedWebUiUrl
        if (url.isBlank()) {
            _uiState.update { it.copy(webUiProbe = WebUiProbeState.IDLE, bootWarning = null) }
            return
        }
        _uiState.update { it.copy(bootWarning = null) }
        probeJob = viewModelScope.launch {
            var elapsed = 0
            var lastUptimeSec = -1
            var restartCount = 0
            while (isActive) {
                val cfg = _uiState.value.config
                val currentUrl = _uiState.value.resolvedWebUiUrl
                if (currentUrl.isBlank()) break
                val state = runPod.probeWebUi(currentUrl, cfg.gradioAuth)
                val prevState = _uiState.value.webUiProbe
                _uiState.update {
                    it.copy(
                        webUiProbe = state,
                        bootElapsedSec = elapsed,
                        bootWarning = if (state == WebUiProbeState.READY || state == WebUiProbeState.AUTH_REQUIRED) null else it.bootWarning,
                        webUiReloadToken = if (prevState != WebUiProbeState.READY && state == WebUiProbeState.READY) {
                            it.webUiReloadToken + 1
                        } else {
                            it.webUiReloadToken
                        }
                    )
                }
                if (state == WebUiProbeState.READY || state == WebUiProbeState.AUTH_REQUIRED) {
                    _uiState.update { it.copy(statusBanner = null, bootWarning = null) }
                    val active = _uiState.value.activePod
                    if (active != null && active.isRunning) {
                        PodMonitorService.start(
                            getApplication(),
                            active.id,
                            "SD.Next Live • ${active.gpuDisplayName}",
                            "$${String.format("%.2f", active.costPerHr)}/hr • Ready"
                        )
                    }
                    break
                }
                if (elapsed > 0 && elapsed % 15 == 0 && cfg.runpodApiKey.isNotBlank() && cfg.manualWebUiUrl.isBlank()) {
                    runPod.fetchMyPods(cfg.runpodApiKey).onSuccess { pods ->
                        _uiState.update { it.copy(pods = pods) }
                        val active = pods.firstOrNull { it.id == cfg.activePodId } ?: pods.firstOrNull()
                        if (active != null) {
                            if (!active.isRunning) {
                                _uiState.update {
                                    it.copy(bootWarning = "Pod status is '${active.desiredStatus}' (not RUNNING).")
                                }
                            } else if (lastUptimeSec > 10 && active.uptimeSeconds in 0 until lastUptimeSec) {
                                restartCount++
                                _uiState.update {
                                    it.copy(bootWarning = "Container restarted #$restartCount (uptime reset to ${active.uptimeSeconds}s). Check RunPod container logs or tap Stop Pod.")
                                }
                            }
                            lastUptimeSec = active.uptimeSeconds
                        }
                    }
                }
                delay(5000)
                elapsed += 5
            }
        }
    }

    fun forceReloadWebUi() {
        _uiState.update { it.copy(webUiReloadToken = it.webUiReloadToken + 1) }
        startWebUiPolling()
    }

    fun refreshGallery() {
        val cfg = _uiState.value.config
        val davUrl = _uiState.value.resolvedWebDavUrl
        if (davUrl.isBlank()) {
            _uiState.update { it.copy(galleryItems = emptyList()) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingGallery = true, errorMessage = null) }
            webDav.listAllOutputs(davUrl, cfg.webdavUser, cfg.webdavPass)
                .onSuccess { items ->
                    _uiState.update { it.copy(galleryItems = items, isLoadingGallery = false) }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingGallery = false,
                            errorMessage = "WebDAV Gallery unavailable yet (${err.message}). Make sure POD_WEBDAV_ENABLED=1 and pod is finished booting."
                        )
                    }
                }
        }
    }

    fun downloadMediaItem(item: RemoteMediaItem) {
        val cfg = _uiState.value.config
        val davUrl = _uiState.value.resolvedWebDavUrl
        if (davUrl.isBlank()) return
        viewModelScope.launch {
            webDav.downloadToDeviceGallery(getApplication(), davUrl, item, cfg.webdavUser, cfg.webdavPass)
                .onSuccess {
                    val synced = vault.getSyncedFileNames().toMutableSet().apply { add(item.name) }
                    vault.setSyncedFileNames(synced)
                    emitToast("Saved ${item.name} to Pictures/SDNext")
                }
                .onFailure { err ->
                    emitToast("Download failed: ${err.message}")
                }
        }
    }

    fun syncAllOutputsToDevice() {
        val cfg = _uiState.value.config
        val davUrl = _uiState.value.resolvedWebDavUrl
        val items = _uiState.value.galleryItems
        if (davUrl.isBlank() || items.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncingGallery = true) }
            val synced = vault.getSyncedFileNames().toMutableSet()
            var count = 0
            for (item in items) {
                if (item.name in synced) continue
                val res = webDav.downloadToDeviceGallery(
                    getApplication(), davUrl, item, cfg.webdavUser, cfg.webdavPass
                )
                if (res.isSuccess) {
                    synced.add(item.name)
                    count++
                }
            }
            vault.setSyncedFileNames(synced)
            _uiState.update { it.copy(isSyncingGallery = false) }
            emitToast(if (count > 0) "Synced $count new file(s) to Pictures/SDNext" else "All outputs already synced")
        }
    }

    fun uploadFileToPod(uri: Uri, targetFolder: String, displayName: String) {
        val cfg = _uiState.value.config
        val davUrl = _uiState.value.resolvedWebDavUrl
        if (davUrl.isBlank()) {
            emitToast("No active pod WebDAV URL")
            return
        }
        viewModelScope.launch {
            emitToast("Uploading $displayName to $targetFolder...")
            webDav.uploadFromUri(getApplication(), davUrl, targetFolder, displayName, uri, cfg.webdavUser, cfg.webdavPass)
                .onSuccess { emitToast("Uploaded $displayName -> $targetFolder/") }
                .onFailure { err -> emitToast("Upload failed: ${err.message}") }
        }
    }

    fun saveBase64Download(dataUrl: String, fileName: String, mimeType: String?) {
        viewModelScope.launch {
            GallerySaver.saveBase64DataUrl(getApplication(), dataUrl, fileName, mimeType)
                .onSuccess { emitToast("Saved $fileName to Pictures/SDNext") }
                .onFailure { err -> emitToast("Save failed: ${err.message}") }
        }
    }

    fun emitToast(msg: String) {
        _toastEvents.tryEmit(msg)
    }

    fun openPodLogs(podId: String? = null) {
        val targetId = podId?.takeIf { it.isNotBlank() } ?: _uiState.value.activePod?.id.orEmpty()
        _uiState.update { it.copy(showLogsModal = true) }
        if (targetId.isNotBlank()) {
            ensureLogStreamForPod(targetId)
        }
        if (_uiState.value.logFilter == PodLogFilter.SDNEXT_FILE) {
            fetchSdnextFileLog()
        }
    }

    fun closePodLogs() {
        _uiState.update { it.copy(showLogsModal = false) }
    }

    fun setLogFilter(filter: PodLogFilter) {
        _uiState.update { it.copy(logFilter = filter) }
        if (filter == PodLogFilter.SDNEXT_FILE) {
            fetchSdnextFileLog()
        }
    }

    fun clearLogLines() {
        _uiState.update { it.copy(logLines = emptyList()) }
    }

    fun reconnectLogs() {
        val targetId = _uiState.value.logPodId.ifBlank { _uiState.value.activePod?.id.orEmpty() }
        if (targetId.isNotBlank()) {
            ensureLogStreamForPod(targetId, forceRestart = true)
        }
        if (_uiState.value.logFilter == PodLogFilter.SDNEXT_FILE) {
            fetchSdnextFileLog()
        }
    }

    fun ensureLogStreamForPod(podId: String, forceRestart: Boolean = false) {
        val apiKey = _uiState.value.config.runpodApiKey
        if (podId.isBlank() || apiKey.isBlank()) return
        val current = _uiState.value
        if (!forceRestart && current.logPodId == podId && logJob?.isActive == true) {
            return
        }
        logJob?.cancel()
        val samePod = current.logPodId == podId
        _uiState.update {
            it.copy(
                logPodId = podId,
                logLines = if (samePod && !forceRestart) it.logLines else emptyList(),
                sdnextFileLog = if (samePod && !forceRestart) it.sdnextFileLog else "",
                isLogStreaming = true,
                logError = null,
                logStatus = "Connecting to RunPod logs..."
            )
        }
        logJob = viewModelScope.launch {
            runPod.streamPodLogs(apiKey = apiKey, podId = podId, source = null, tail = 1000)
                .collect { event ->
                    when (event) {
                        is PodLogEvent.Entry -> {
                            val seqLine = event.line.copy(id = "${++logSeq}")
                            _uiState.update { state ->
                                val nextLines = (state.logLines + seqLine).takeLast(3000)
                                val msg = seqLine.message
                                val nextWarning = when {
                                    msg.contains("container exited with code", ignoreCase = true) ||
                                        msg.contains("SD.Next installer failed", ignoreCase = true) ||
                                        msg.contains("PyTorch / CUDA verification failed", ignoreCase = true) -> {
                                        "$msg — check Pod Logs for the cause."
                                    }
                                    else -> state.bootWarning
                                }
                                state.copy(
                                    logLines = nextLines,
                                    logError = null,
                                    isLogStreaming = true,
                                    bootWarning = nextWarning
                                )
                            }
                        }
                        is PodLogEvent.Status -> {
                            _uiState.update { it.copy(logStatus = event.message) }
                        }
                        is PodLogEvent.Error -> {
                            _uiState.update {
                                it.copy(
                                    logError = event.message,
                                    isLogStreaming = !event.isAuthError
                                )
                            }
                        }
                    }
                }
        }
    }

    fun exportLogsText(): String {
        val s = _uiState.value
        if (s.logFilter == PodLogFilter.SDNEXT_FILE) {
            return s.sdnextFileLog
        }
        val filtered = filterPodLogLines(s.logLines, s.logFilter)
        return filtered.joinToString("\n") { entry ->
            listOfNotNull(
                entry.timestamp.takeIf { it.isNotBlank() },
                "[${entry.source}]",
                entry.message
            ).joinToString(" ")
        }
    }

    fun saveLogsToUri(uri: Uri) {
        val text = exportLogsText()
        if (text.isBlank()) {
            emitToast("No logs to save yet")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { os ->
                    os.write(text.toByteArray(Charsets.UTF_8))
                } ?: error("Cannot open destination file")
            }.onSuccess {
                emitToast("Logs saved to file")
            }.onFailure { err ->
                emitToast("Save failed: ${err.message}")
            }
        }
    }

    fun fetchSdnextFileLog() {
        val s = _uiState.value
        val cfg = s.config
        val targetPod = s.pods.firstOrNull { it.id == s.logPodId } ?: s.activePod
        val davUrl = targetPod?.webDavUrl ?: s.resolvedWebDavUrl
        if (davUrl.isBlank()) {
            _uiState.update {
                it.copy(sdnextFileLog = "No active pod WebDAV URL (port 7861) yet.")
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingSdnextFileLog = true) }
            webDav.fetchTextTail(davUrl, "sdnext.log", cfg.webdavUser, cfg.webdavPass)
                .onSuccess { text ->
                    _uiState.update {
                        it.copy(
                            isLoadingSdnextFileLog = false,
                            sdnextFileLog = text.ifBlank { "(sdnext.log is currently empty)" }
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingSdnextFileLog = false,
                            sdnextFileLog = "sdnext.log unavailable yet: ${err.message}\n(Note: port 7861 WebDAV starts once deploy-sdnext.sh finishes system deps.)"
                        )
                    }
                }
        }
    }

    override fun onCleared() {
        probeJob?.cancel()
        logJob?.cancel()
        podsAutoRefreshJob?.cancel()
        provisionJob?.cancel()
        super.onCleared()
    }
}
